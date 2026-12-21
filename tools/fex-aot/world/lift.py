"""Offline x86-64 -> C -> LLVM IR -> AArch64 experiment for the 1.02 simulation driver."""
import argparse
from collections import Counter
import json
from pathlib import Path
import subprocess

from capstone import Cs, CS_ARCH_X86, CS_MODE_64, CS_OP_IMM, CS_OP_MEM, CS_OP_REG
from elftools.elf.elffile import ELFFile

WORLD = 0xdb7e80
OBJECT_CALL = 0xdb86a9
PRISONER, GUARD, NEEDS = 0xc89460, 0xbd1ef0, 0xc1dfd0
# Pinned, explicitly reviewed bodies. Only actual vtable targets select actors.
QUERIES = {
    0xa6ef00: 28, 0xb78540: 8, 0xda4210: 12, 0xb447b0: 5, 0xdc9f60: 5,
    0xba9310: 27, 0xce8570: 51, 0xd9d670: 130, 0xd9e970: 122,
    0xbdc650: 106, 0xbdc6c0: 12, 0xbdcf50: 35,
    0xb5aa00: 98, 0xd50c40: 98, 0xb4b290: 114,
    0xc6fcf0: 123, 0xc1d940: 16, 0xd9e9f0: 23, 0xdc2b10: 65, 0xdc9da0: 21,
}
UPDATES = {0xc1de20: 429, 0xc70f90: 277, 0xc70c50: 121, 0xc7c9d0: 138}
STATUS = {
    0xd1a6c0: 29, 0xd1a740: 14, 0xd1a900: 81, 0xdca270: 16,
    0xdc7c80: 12, 0xd33e80: 4, 0xc7a450: 44, 0xc6c170: 46,
    0xb15940: 29, 0xb15990: 335, 0xb1b090: 37,
    0xc70640: 173, 0xc76570: 288, 0xc7a4d0: 232,
}
# Reuse the guest return PC. The last target is still an external callback.
TAIL_CALLS = {0xd9ea02: 0xd9e970, 0xdc9db0: 0xdc2b10, 0xc6c18d: 0xd1a6c0,
              0xb1b0b0: 0xb15990, 0xc706b3: 0xc9c710}
EXPANDED = QUERIES.keys() | UPDATES.keys() | STATUS.keys()
REGIONS = {**QUERIES, **UPDATES, **STATUS, NEEDS: 0x218, PRISONER: 0xccf, GUARD: 0xe12}
ACTORS = (PRISONER, GUARD)
# The staff helper has internal linkage and no dynamic symbol.
HELPERS = {0xdc9580: 7, 0xbf79c0: 64, 0xdc82b0: 28, 0xdc7d70: 27,
           0xa741b0: 15, 0xd9b8e0: 123, 0xb327a0: 56, 0xc1d950: 28}
REGS = "rax rcx rdx rbx rsp rbp rsi rdi r8 r9 r10 r11 r12 r13 r14 r15".split()
ALIASES = {r: r for r in REGS}
ALIASES.update({"e"+r[1:]: r for r in REGS[:8]})
ALIASES.update({r+"d": r for r in REGS[8:]})
ALIASES.update(cl="rcx", al="rax", dl="rdx", bpl="rbp", dil="rdi", sil="rsi", dx="rdx", cx="rcx")
ALIASES.update({r+"b": r for r in REGS[8:]})
COND = dict(e="z", ne="!z", s="s", g="!lt && !z", ge="!lt", l="lt", le="lt || z",
            a="!b && !z", ae="!b", b="b", be="b || z")


def read_functions(path):
    decoder = Cs(CS_ARCH_X86, CS_MODE_64)
    decoder.detail = True
    functions = {}
    with path.open("rb") as stream:
        elf = ELFFile(stream)
        if elf['e_machine'] != 'EM_X86_64' or elf['e_entry'] != 0x6d2ba0:
            raise ValueError("Expected The Jailhouse 1.02 x86-64 ELF")
        notes = elf.get_section_by_name('.note.gnu.build-id')
        if not notes or not any(n['n_type'] == 'NT_GNU_BUILD_ID' and
                                n['n_desc'] == 'd28a902c76760c7a6bfd0b91526d0323712c74e8'
                                for n in notes.iter_notes()):
            raise ValueError("Unsupported game build")
        symbols = {sym['st_value']: sym for sym in elf.get_section_by_name('.dynsym').iter_symbols()
                   if sym['st_info']['type'] == 'STT_FUNC' and sym['st_size']}
        if symbols[WORLD].name != '_ZN5World6UpdateEf':
            raise ValueError("Unexpected World::Update entry")
        for addr, size in {**HELPERS, **REGIONS, WORLD: 4548}.items():
            if addr not in (0xd9b8e0, 0xdc2b10, 0xb15940, 0xb15990) and symbols[addr]['st_size'] != size:
                raise ValueError(f"Function size mismatch at {addr:x}")
            stream.seek(next(elf.address_offsets(addr)))
            code = stream.read(size)
            ins = {i.address: i for i in decoder.disasm(code, addr)}
            if sum(i.size for i in ins.values()) != size:
                raise ValueError(f"Incomplete decoding at {addr:x}")
            functions[addr] = reachable(addr, ins)
    return functions


def reachable(start, instructions):
    # Ordinary flow only. Do not enter C++ unwind landing pads by linear sweep.
    pending, live = [start], {}
    while pending:
        pc = pending.pop()
        if pc in live:
            continue
        i = instructions[pc]
        live[pc] = i
        if i.mnemonic.startswith('j'):
            if i.operands[0].type != CS_OP_IMM:
                raise ValueError(f"Indirect jump at {pc:x}")
            if pc in TAIL_CALLS:
                if i.mnemonic != 'jmp' or i.operands[0].imm != TAIL_CALLS[pc]:
                    raise ValueError(f'Unexpected tail at {pc:x}')
                continue
            pending.append(i.operands[0].imm)
        if i.mnemonic not in ('jmp', 'ret', 'repz ret') and not (
                i.mnemonic == 'call' and i.operands[0].type == CS_OP_IMM and i.operands[0].imm == 0x667410):
            pending.append(pc + i.size)
    return dict(sorted(live.items()))


def reg(i, n):
    name = i.reg_name(n)
    if name.startswith('xmm'):
        lane = int(name[3:])
        if lane >= 8:
            raise ValueError(f'Untracked register {name}')
        return f'c->x[{lane}]'
    return 'c->' + ALIASES[name]


def address(i, op):
    m = op.mem
    terms = [f'{m.disp}ULL']
    if m.segment:
        if i.reg_name(m.segment) != 'fs':
            raise ValueError(i.op_str)
        terms.append("c->fs")
    if m.base:
        terms.append(hex(i.address+i.size) if i.reg_name(m.base) == 'rip' else reg(i, m.base))
    if m.index:
        terms.append(f"{reg(i, m.index)}*{m.scale}")
    return '(' + '+'.join(terms) + ')'


def read(i, op):
    if op.type == CS_OP_IMM:
        return f'({op.imm}ULL)'
    if op.type == CS_OP_REG:
        return f'((U{op.size}){reg(i, op.reg)})'
    if op.type == CS_OP_MEM:
        return f'M{op.size}({address(i, op)})'
    raise ValueError(i.op_str)


def write(i, op, val):
    if op.type == CS_OP_MEM:
        return f'{read(i, op)} = {val};'
    dest = reg(i, op.reg)
    if op.size in (1, 2):
        mask = (1 << (op.size * 8)) - 1
        return f'{dest} = ({dest} & ~{mask}ULL) | (U{op.size})({val});'
    return f'{dest} = (U{op.size})({val});'


def lower(i, owner):
    # A helper can run on either the outer shadow or the shared actor state.
    # LLVM removes self-assignment when a helper inlines into a shared region.
    flush = '' if owner in REGIONS else '*live = *c; '
    reload = '' if owner in REGIONS else ' *c = *live;'
    m, ops = i.mnemonic, i.operands
    nxt = i.address + i.size
    def r(n):
        return read(i, ops[n])
    def w(v):
        return write(i, ops[0], v)
    if m == 'nop':
        return ';'
    if m in ('ret', 'repz ret'):
        return 'c->rsp += 8; *live = *c; return;' if owner == WORLD else 'c->rsp += 8; return;'
    if m == 'push':
        return f'c->rsp -= 8; M8(c->rsp) = {r(0)};'
    if m == 'pop':
        return w('M8(c->rsp)') + ' c->rsp += 8;'
    if m == 'lea':
        return w(address(i, ops[1]))
    if m in ('mov', 'movabs', 'movzx', 'movapd', 'movaps', 'movsd', 'movss'):
        if m in ('movss', 'movsd') and all(o.type == CS_OP_REG for o in ops):
            raise ValueError('scalar register merge unsupported')
        return w(r(1))
    if m == 'movsxd':
        return w(f'(S4){r(1)}')
    if m == 'cdqe':
        return 'c->rax = (S4)c->rax;'
    if m in ('cmpltss', 'cmpless'):
        cond = '<' if m == 'cmpltss' else '<='
        # Legacy scalar compare writes only the low lane, including on NaN.
        return w(f'({r(0)} & ~((U16)0xffffffff)) | '
                 f'(as_f4({r(0)}) {cond} as_f4({r(1)}) ? 0xffffffffU : 0U)')
    if m in ('pxor', 'andps', 'andnps', 'orps'):
        op = {'pxor': '^', 'andps': '&', 'andnps': '&', 'orps': '|'}[m]
        inv = '~' if m == 'andnps' else ''
        return w(f'{inv}{r(0)} {op} {r(1)}')
    if m == 'call':
        # Preserve the actual guest return address and the stack visible to nested calls.
        target = ops[0].imm if ops[0].type == CS_OP_IMM else None
        prefix = f'c->rsp -= 8; M8(c->rsp) = {nxt:#x}; '
        if target in HELPERS:
            return prefix + f'fn_{target:x}(c, dispatch, live);'
        if i.address == OBJECT_CALL:
            if bytes(i.bytes) != bytes.fromhex('ff5020'):
                raise ValueError('Unexpected object dispatch')
            cases = ' '.join(f'case {addr:#x}: fn_{addr:x}(live, dispatch); break;' for addr in ACTORS)
            return (f'U8 target = {r(0)}; ' + prefix + '*live = *c; switch (target) { ' +
                    cases + ' default: dispatch(live, target); break; } *c = *live;')
        if target in REGIONS:
            body = f'fn_{target:x}(live, dispatch);'
            if target in EXPANDED and owner not in EXPANDED:
                body = 'ENTER_CLUSTER(); ' + body + ' LEAVE_CLUSTER();'
            return prefix + flush + body + reload
        if target == 0x667410:
            return prefix + flush + 'dispatch(live, 0x667410); __builtin_trap();'
        return prefix + flush + f'dispatch(live, {r(0)});' + reload
    if i.address in TAIL_CALLS:
        target = TAIL_CALLS[i.address]
        if target in REGIONS:
            return f'fn_{target:x}(live, dispatch); return;'
        return f'dispatch(live, {target:#x}); return;'
    if m == 'cmovb' and ops[1].type == CS_OP_REG and ops[0].size == 8:
        return f'if (b) {w(r(1))}'
    if m == 'jmp':
        return f'goto L{ops[0].imm:x};'
    if m.startswith('j'):
        return f'if ({COND[m[1:]]}) goto L{ops[0].imm:x};'
    if m.startswith('set'):
        return w(COND[m[3:]])
    n = ops[0].size
    if m in ('test', 'cmp', 'xor', 'sub', 'add', 'and', 'or'):
        op = {'test': '&', 'cmp': '-', 'xor': '^', 'sub': '-', 'add': '+', 'and': '&', 'or': '|'}[m]
        s = f'U{n} a={r(0)}, v=(U{n}){r(1)}, result=a {op} v; z=!result; s=(S{n})result<0; '
        if op == '-':
            s += f'b=a<v; lt=(S{n})a<(S{n})v; '
        elif op == '+':
            s += f'b=result<a; lt=s ^ ((S{n})(~(a^v)&(a^result))<0); '
        else:
            s += 'b=0; lt=s; '
        return s + ('' if m in ('test', 'cmp') else w('result'))
    if m == 'shl' and n == 8 and ops[1].type == CS_OP_REG and i.reg_name(ops[1].reg) == 'cl':
        return w(f'{r(0)} << ({r(1)} & 63)')
    if m == 'maxss':
        # SSE MAXSS selects the source bits for unordered or equal operands.
        merged = w(f'({r(0)} & ~((U16)0xffffffff)) | (U4){r(1)}')
        return f'if (!(as_f4({r(0)}) > as_f4({r(1)}))) {{ {merged} }}'
    if m == 'imul':
        if len(ops) == 2 and n == 4:
            return w(f'{r(0)} * {r(1)}')
        if len(ops) == 1 and n == 4:
            return f'U8 product=(S8)(S4)c->rax*(S4){r(0)}; c->rax=(U4)product; c->rdx=product>>32;'
        if len(ops) == 3 and n == 8:
            return w(f'{r(1)} * {r(2)}')
    if m in ('sar', 'shr', 'shl') and ops[1].type == CS_OP_IMM:
        op = '<<' if m == 'shl' else '>>'
        return w(f'({"S" if m=="sar" else "U"}{n}){r(0)} {op} {r(1)}')
    if m in ('ucomiss', 'ucomisd'):
        k = 4 if m == 'ucomiss' else 8
        return (f'F{k} a=as_f{k}({r(0)}), v=as_f{k}({r(1)}); '
                'z=!(a<v || a>v); b=!(a>=v); s=lt=0;')
    if m == 'cvtsd2ss':
        return f'set_f4(&{reg(i, ops[0].reg)}, as_f8({r(1)}));'
    if m == 'cvttss2si' and n == 4:
        return w(f'trunc_i32(as_f4({r(1)}))')
    if m in ('cvtss2sd', 'cvtsi2ss', 'cvtsi2sd', 'cvttsd2si'):
        if m == 'cvttsd2si' and n == 4:
            return w(f'trunc_i32(as_f8({r(1)}))')
        if m != 'cvttsd2si':
            size = 4 if m.endswith('ss') else 8
            src = f'as_f4({r(1)})' if m == 'cvtss2sd' else f'(S4){r(1)}'
            return f'set_f{size}(&{reg(i, ops[0].reg)}, {src});'
    if m[:3] in ('mul', 'div', 'add', 'sub') and m[3:] in ('ss', 'sd'):
        k = 4 if m[3:] == 'ss' else 8
        op = dict(mul='*', div='/', add='+', sub='-')[m[:3]]
        return f'set_f{k}(&{reg(i, ops[0].reg)}, as_f{k}({r(0)}) {op} as_f{k}({r(1)}));'
    raise ValueError(f"Unsupported instruction at {i.address:x}: {m} {i.op_str}")


def generate(functions, lower_op=lower):
    lines = ['#include "abi.h"']
    lines += ['#ifdef COUNT_BOUNDARIES', 'void cluster_enter(void); void cluster_leave(void);',
              '#define ENTER_CLUSTER cluster_enter', '#define LEAVE_CLUSTER cluster_leave',
              '#else', '#define ENTER_CLUSTER() ((void)0)', '#define LEAVE_CLUSTER() ((void)0)', '#endif']
    for addr in sorted(functions.keys() & REGIONS.keys()):
        lines.append(f'static void fn_{addr:x}(Cpu *, Dispatch);')
    for addr, code in functions.items():
        name = 'void world_update' if addr == WORLD else f'static void fn_{addr:x}'
        # Only the outer driver uses a shadow copy. Actors and needs make
        # frequent callbacks and intentionally share the same register file.
        if addr in REGIONS:
            lines += [name + '(Cpu *restrict live, Dispatch dispatch) {',
                      '    Cpu *c = live;']
        elif addr == WORLD:
            lines += [name + '(Cpu *restrict live, Dispatch dispatch) {',
                      '    Cpu local = *live; Cpu *c = &local;']
        else:
            lines.append(f'static inline __attribute__((always_inline)) void fn_{addr:x}(Cpu *c, Dispatch dispatch, Cpu *live) {{')
        lines.append('    int z, s, b, lt;')
        labels = {i.operands[0].imm for i in code.values() if i.mnemonic.startswith('j')}
        for pc, i in code.items():
            label = f'L{pc:x}:' if pc in labels else '    '
            lines.append(f'{label} {{ {lower_op(i, addr)} }}')
        lines.append('}')
    return '\n'.join(lines) + '\n'


def build(elf, clang, out):
    functions = read_functions(elf)
    source = generate(functions)
    out.mkdir(parents=True, exist_ok=True)
    (out/'world.c').write_text(source)
    common = [clang, '--target=aarch64-linux-gnu', '-O3', '-ffreestanding', '-fno-stack-protector',
              '-fno-strict-aliasing', '-ffp-contract=off', '-fno-pic', '-Werror=uninitialized',
              '-Werror=return-type']
    subprocess.run(common + ['-I', Path(__file__).resolve().parent, '-S', '-emit-llvm', out/'world.c', '-o', out/'world.ll'], check=True)
    subprocess.run(common + ['-I', Path(__file__).resolve().parent, '-DCOUNT_BOUNDARIES',
                             '-c', out/'world.c', '-o', out/'count.o'], check=True)
    subprocess.run(common + ['-c', out/'world.ll', '-o', out/'world.o'], check=True)
    subprocess.run([clang, '--target=aarch64-linux-gnu', '-nostdlib', '-static', '-fuse-ld=lld',
                    '-Wl,-Ttext=0x4000000,-e,world_update', out/'world.o', '-o', out/'world.elf'], check=True)
    calls = Counter(tail=len(TAIL_CALLS))
    for addr, code in functions.items():
        for i in code.values():
            if i.mnemonic == 'call':
                t = i.operands[0]
                if i.address == OBJECT_CALL:
                    calls['guarded'] += 1
                elif t.type != CS_OP_IMM:
                    calls['virtual'] += 1
                elif t.imm in REGIONS:
                    calls['native'] += 1
                else:
                    calls['inline' if t.imm in HELPERS else 'external'] += 1
    # Report static reachability separately from execution counts.
    report = dict(instructions={hex(a): len(c) for a,c in functions.items()}, calls=dict(calls))
    (out/'coverage.json').write_text(json.dumps(report, indent=2))
    print(f"functions={len(functions)} instructions={sum(report['instructions'].values())} "
          f"calls={report['calls']}")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('elf', type=Path)
    parser.add_argument('clang', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    build(args.elf, args.clang, args.output)
