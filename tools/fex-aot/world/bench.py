"""Build two local-only test runners with the same guest memory fixture."""
import argparse
from pathlib import Path
import subprocess
from elftools.elf.elffile import ELFFile
from lift import TAIL_CALLS, CS_OP_IMM, CS_OP_MEM, HELPERS, REGIONS, WORLD, read_functions

HERE = Path(__file__).resolve().parent


def prepare(elf, out):
    functions = read_functions(elf)
    targets = {i.operands[0].imm for fn in functions.values() for i in fn.values()
               if i.mnemonic == 'call' and i.operands[0].type == CS_OP_IMM} - functions.keys()
    targets.update(set(TAIL_CALLS.values()) - functions.keys())
    with elf.open("rb") as stream:
        image = ELFFile(stream)

        def read(addr, size):
            stream.seek(next(image.address_offsets(addr)))
            data = stream.read(size)
            if len(data) != size:
                raise ValueError("incomplete ELF")
            return data

        # Keep the live functions at their original guest addresses.
        sections = {t: 'xor %eax,%eax; ret' for t in targets | {0x650000}}
        sections[0xce5e30] = 'mov $0x1500000,%eax; ret'
        sections[0x667410] = 'ud2'
        sections[0xdd8530] = 'pxor %xmm0,%xmm0; xor %eax,%eax; ret'
        sections[0x6d2ba0] = '.global _start\n_start: jmp run'
        # The grouped staff check depends on the real break-state getters.
        # Keep their complete signatures in the disposable guest.
        for addr, n in {**HELPERS, **REGIONS, WORLD: 4548,
                        0xd13940: 12, 0xd17220: 8, 0xdc9580: 8}.items():
            sections[addr] = '.byte ' + ','.join(map(str, read(addr, n)))
        asm = ['.section .fixture,"aw",@nobits', '.space 0x600000', '.text']
        for addr, body in sorted(sections.items()):
            asm.append(f'.org {addr:#x}-0x600000')
            if addr == WORLD:
                asm.append('.global original\noriginal:')
            asm.append(body)
        (out/'fixture.S').write_text('\n'.join(asm)+'\n')
        constants = {}
        for i in (ins for code in functions.values() for ins in code.values()):
            for op in i.operands:
                if op.type == CS_OP_MEM and i.reg_name(op.mem.base) == 'rip':
                    loc = i.address + i.size + op.mem.disp
                    if 0x1000000 <= loc < 0x1400000:
                        constants[loc] = int.from_bytes(read(loc, 8), 'little')
        (out/'constants.h').write_text('static void init_constants(void) {\n' +
           ''.join(f'  M8({addr:#x}) = {val:#x}ULL;\n' for addr, val in constants.items()) + '}\n')


def compile_bench(elf, clang, out):
    prepare(elf, out)
    x86 = [clang, '--target=x86_64-linux-gnu', '-fuse-ld=lld', '-nostdlib', '-fno-builtin']
    stub = out/'stub.c'
    stub.write_text('void mmap(void){} void printf(void){} void clock_gettime(void){} '
                    'void fflush(void){} void _exit(void){}\n')
    subprocess.run(x86+['-shared', '-Wl,-soname,libc.so.6', stub, '-o', out/'libstub.so'], check=True)
    shared = ['-O3', '-fno-strict-aliasing', '-I', out,
              HERE/'bench.c']
    layout = ('-Wl,--section-start=.text=0x600000,--section-start=.fixture=0x1000000,'
              '--section-start=.bss=0x3000000')
    subprocess.run(x86+['-no-pie', layout, out/'fixture.S',
                        *shared, out/'libstub.so', '-o', out/'guest'], check=True)
    for name, flags in [('native', []), ('count', ['-DCOUNT_BOUNDARIES'])]:
        obj = 'count.o' if name == 'count' else 'world.o'
        subprocess.run([clang, '--target=aarch64-linux-android30', *flags, *shared,
                        out/obj, '-o', out/name], check=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('elf', type=Path)
    parser.add_argument('clang', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    compile_bench(args.elf, args.clang, args.output)
