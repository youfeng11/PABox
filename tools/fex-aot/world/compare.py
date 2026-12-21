"""Differential execution of original x86-64 and generated ARM64 in isolated address spaces."""
import argparse
from collections import Counter
import random
from pathlib import Path
from struct import pack, pack_into, unpack

from elftools.elf.elffile import ELFFile
import unicorn as uc
from unicorn import x86_const as x, arm64_const as a
from lift import TAIL_CALLS, WORLD, REGS, REGIONS, PRISONER, GUARD, read_functions, CS_OP_IMM

BASE = 0x3000000
APP, TABLE, OBJS = BASE + 0x6000, BASE + 0xa000, BASE + 0x50000
VTABLE, SLOTS, ACTIVE = BASE+0x7000, BASE+0x8000, BASE+0x8100
STACK, TLS = BASE + 0x70ff8, BASE + 0x72000
CPU, BRIDGE, RETURN, NATIVE_STACK = 0x5000000, 0x5001000, 0x5002000, 0x5100000
VEHICLE, UPDATE = 0x5003000, 0x5003010
ON_UPDATE, ACTION, OTHER = 0x5003020, 0x5003030, 0x5003040
# Out-of-line actor callees are deterministic fixtures, not full AI bodies.
NEED_DEF, NEED_TOTALS = BASE+0x39000, BASE+0x3a000
GP = [getattr(x, 'UC_X86_REG_'+r.upper()) for r in REGS]
XMM = [getattr(x, 'UC_X86_REG_XMM'+str(i)) for i in range(8)]


def q(value):
    return pack('<Q', value)


def fixture(seed, actors):
    rng = random.Random(seed)
    buf = bytearray(0x73000)

    def put(addr, fmt, *values):
        pack_into('<'+fmt, buf, addr-BASE, *values)

    count = seed % 16
    put(TLS+40, 'Q', rng.getrandbits(64))
    put(STACK, 'Q', RETURN)
    put(APP+0x198, 'Q', BASE)
    put(APP+0x190, 'Q', seed % 2)
    put(APP+0x1644, 'i', rng.randrange(500))
    put(BASE+0x80, 'd', rng.choice([0., 59.97, 86399.98, 3600., 2159999999.9]))
    put(BASE+0x8c, 'f', rng.choice([0., 1., 3., 10.]))
    put(BASE+0x46a4, 'iQQ', count, SLOTS, ACTIVE)
    put(BASE+0x48dc, 'I', seed % 6)
    put(BASE+0x4874, 'I', seed % 7)
    put(BASE+0x4914, 'f', rng.choice([0., 1., 10.]))
    put(BASE+0x4930, 'f', .5)
    put(BASE+0x493c, 'If', rng.randrange(4), .02)
    put(BASE+0x4954, 'f', rng.choice([0., 1., 100.]))
    put(BASE+0x4990, 'Q', SLOTS)
    put(BASE+0x499c, 'If', rng.randrange(count+1), rng.choice([0., 1.]))
    put(BASE+0x4b40, 'Q', SLOTS)
    put(BASE+0x4b4c, 'I', rng.randrange(count+1))
    for off in (0x481f, 0x482a, 0x4884, 0x4911, 0x4945, 0x494a):
        put(BASE+off, 'B', rng.randrange(2))
    put(VTABLE+0x20, 'Q', UPDATE)
    put(VTABLE+0xc8, 'Q', VEHICLE)
    types = [105, 107, 120, 131, 113, 110, 115, 114, 371, 111, 109, 109, 109, -1, 999]
    for kind in set(types+[0]):
        if 0 <= kind < 400:
            put(TABLE+408*kind, 'Q', APP)
            put(TABLE+408*kind+0x98, 'Q', rng.choice([0, 2, 4096, 4098]))
    for j in range(count):
        obj = OBJS+j*8192
        put(SLOTS+8*j, 'Q', obj)
        put(ACTIVE+j, 'B', rng.random() < .8)
        put(obj, 'Q', VTABLE)
        put(obj+0x40, 'i', rng.choice(types))
        put(obj+0x68, 'f', rng.choice([0., .5, 1., 5., float('nan')]))
        put(obj+0x211, 'B', rng.randrange(2))
        put(obj+0x338, 'iii', *(rng.choice([-1, 0]) for _ in range(3)))
        put(obj+0x348, 'i', rng.randrange(2))
        put(obj+0xa54, 'i', rng.choice([1, 7]))
        put(obj+0xad0, 'i', rng.choice([1, 10]))
        put(obj+0xc34, 'ff', 10., rng.choice([0., 20.]))
        put(obj+0xc74, 'f', rng.choice([0., 200.]))
        put(obj+0xd58, 'Q', rng.getrandbits(32))
    if actors:
        # Exercise sentinel misses, list hits and both verified tail calls.
        put(BASE+0x4338+8, 'B', seed % 3 == 1)
        for off, data_offset, count_offset, id_offset in (
            (0x4338, 0xb0, 0xbc, 0x34),
            (0x2ad0, 0x30, 0x3c, 0x18),
            (0x21a0, 0x30, 0x3c, 0),
            (0x4548, 0x108, 0x114, None),
        ):
            entries = BASE + 0x40000 + off
            put(BASE+off+data_offset, 'Q', entries)
            put(BASE+off+count_offset, 'i', seed % 3)
            for k in range(2):
                rec = entries + 0x40 + k*128
                if id_offset is not None:
                    put(entries+k*8, 'Q', rec)
                    put(rec+id_offset, 'ii', 91+k, k)
                else:
                    put(entries+k*8, 'ii', 91+k, k)
        put(BASE+0x1cf0, 'Q', NEED_TOTALS)
        put(BASE+0x4829, 'B', seed % 5 != 0)
        for k in range(8):
            put(NEED_DEF+112*k+0x64, 'B', 4 if (seed+k) % 3 else 0)
        put(BASE+0x60, 'ii', 2, 2)
        put(BASE+0x4b18, 'Q', BASE+0x3c000)
        for slot, target in enumerate((PRISONER, GUARD), 1):
            table = VTABLE + slot*512
            put(table+0x20, 'Q', target)
            put(table+0xc8, 'Q', VEHICLE)
            for offset in (0x60, 0xb0, 0x188, 0x1f8):
                put(table+offset, 'Q', OTHER)
        put(VTABLE+0x608, 'Q', ON_UPDATE)
        put(VTABLE+0x640, 'Q', ACTION)
        for j in range(count):
            obj = OBJS+j*8192
            put(obj+0x38, 'ii', 91+j, j)
            put(obj+0x3dc, 'f', rng.choice([0., .25, 1.5]))
            put(obj+0xb70, 'f', rng.choice([0., 3.]))
            put(obj+0x3e0+0x620, 'Q', rng.choice([0, 1<<19, 1<<20]))
            put(obj+0x218, 'Q', 0 if j % 2 else NEED_DEF)
            put(obj+0x3e0+6*56, 'f', rng.choice([0., 1.5, 3.]))
            put(obj+0x98, 'ii', 91 if seed % 3 else -1, 0)
            put(obj+0xa8, 'i', int((seed+j) % 5 == 1))
            actor = (j+seed) % 3
            if not actor:
                continue
            put(obj, 'Q', VTABLE+actor*512)
            put(obj+0x40, 'i', 109 if actor == 1 else 105)
            # The vtable, not the material index, selects a guarded actor.
            if seed % 16 == 15 and j == 0:
                put(ACTIVE, 'B', 1)
                put(obj+0x40, 'i', 0x239)
                put(obj+0x3dc, 'f', 0.)
                put(obj+0x68, 'f', 1.)
            put(obj+0x48, 'ff', rng.choice([-.5, 1., 3.]), .5)
            put(obj+0xbf8, 'q', -1)
            if actor == 1:
                put(obj+0xa34, 'f', rng.choice([0., .001, 1.]))
            put(obj+0xb64, 'B', rng.randrange(2))
            put(obj+0x338, 'i', -1)
            put(obj+0xa54, 'i', rng.choice([1, 7]) if actor == 1 else 0)
            needs = obj + (0xdc0 if actor == 1 else 0xa18)
            put(needs, 'Q', VTABLE+0x600)
            put(needs+0x20, 'Q', obj)
            put(needs+0x28, 'Q', obj+0x1400)
            put(needs+0x34, 'i', rng.randrange(8))
            put(needs+0x3c, 'fi', rng.choice([-.1, .15]), rng.randrange(2))
            for k in range(1, 8):
                item = obj+0x1500+k*128
                put(obj+0x1400+k*8, 'Q', 0 if k == 2 else item)
                put(item+0x20, 'i', k)
                put(item+0x30, 'ff', rng.choice([0., .1, 20.]), rng.choice([0., 5., 25.]))
    regs = [rng.getrandbits(64) for _ in GP]
    regs[4], regs[7] = STACK, BASE
    return bytes(buf), pack('<16Qf', *regs, rng.choice([0., .01, .05, .1])) + bytes(124)


class Machine:
    def __init__(self, guest, native, targets):
        self.arm = native is not None
        m = self.m = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM) if self.arm else uc.Uc(uc.UC_ARCH_X86, uc.UC_MODE_64)
        m.mem_map(0x400000, 0x1200000)
        m.mem_map(BASE, 0x73000)
        m.mem_map(CPU, 0x100000)
        for path in (guest, native):
            if not path:
                continue
            with path.open('rb') as f:
                elf = ELFFile(f)
                self.entry = elf['e_entry']
                for seg in elf.iter_segments():
                    if seg['p_type'] != 'PT_LOAD':
                        continue
                    va = seg['p_vaddr']
                    if path == native:
                        lo = va & ~4095
                        m.mem_map(lo, (va-lo+seg['p_memsz']+4095)&~4095)
                    m.mem_write(va, seg.data())
        m.mem_write(0x14c9fc0, q(APP))
        m.mem_write(0x157dac8, q(BASE))
        m.mem_write(0x1563250, q(TABLE))
        m.mem_write(0x1555fec, pack('<I', 8))
        m.mem_write(0x1556000, q(NEED_DEF))
        for k in range(28):
            m.mem_write(0x1576168+k*48, pack('<f', 2.))
        if self.arm:
            m.mem_write(BRIDGE, bytes.fromhex('c0035fd6'))  # ret
            m.hook_add(uc.UC_HOOK_CODE, self.callback, begin=BRIDGE, end=BRIDGE)
        else:
            self.entry = WORLD
            m.reg_write(x.UC_X86_REG_FS_BASE, TLS)
            self.coverage = set()
            def block(_, address, size, user):
                self.coverage.add(address)
            m.hook_add(uc.UC_HOOK_BLOCK, block)
            for addr in targets | {UPDATE, VEHICLE, OTHER, ON_UPDATE, ACTION}:
                m.mem_write(addr, b'\xc3')
                m.hook_add(uc.UC_HOOK_CODE, self.callback, begin=addr, end=addr)

    def state(self):
        if self.arm:
            return bytes(self.m.mem_read(CPU, 256))
        return (pack('<16Q', *self.m.reg_read_batch(GP)) +
                b''.join(i.to_bytes(16, 'little') for i in self.m.reg_read_batch(XMM)))

    def callback(self, m, pc, size, _):
        if self.arm and m.reg_read(a.UC_ARM64_REG_X0) != CPU:
            raise RuntimeError("Unexpected register file at dispatch")
        target = m.reg_read(a.UC_ARM64_REG_X1) if self.arm else pc
        state = self.state()
        rsp = unpack('<Q', state[32:40])[0]
        ret = unpack('<Q', m.mem_read(rsp, 8))[0]
        self.events.append((target, ret, state))
        if target == 0x667410:
            raise RuntimeError('stack guard changed')
        # A virtual call may change the object's type or request removal.
        if target in (VEHICLE, UPDATE):
            obj = unpack('<Q', state[56:64])[0]
            if target == VEHICLE:
                m.mem_write(obj+0x40, pack('<i', 109 if self.seed % 3 else 105))
            else:
                m.mem_write(obj+0x6c, bytes([self.seed % 2]))
        result = (self.seed + len(self.events)) % 2
        if PRISONER <= ret < PRISONER+REGIONS[PRISONER] or GUARD <= ret < GUARD+REGIONS[GUARD]:
            result = 0
            if target == 0xce5e30:
                result = NEED_DEF
        if 0xc1de20 <= ret < 0xc1dfcd or 0xc7c9d0 <= ret < 0xc7ca5a:
            result = 0
        if 0xb15990 <= ret < 0xb15adf or 0xc76570 <= ret < 0xc76690 or 0xc70640 <= ret < 0xc706ed:
            result = 0
        if target == ON_UPDATE:
            result = self.seed % 2
        if target == 0xdd8530:
            if self.arm:
                m.mem_write(CPU+128, pack('<dQ', 11.75, 0))
            else:
                m.reg_write(XMM[0], int.from_bytes(pack('<d', 11.75), 'little'))
        if self.arm:
            m.mem_write(CPU, q(result))
            m.mem_write(CPU+32, q(rsp+8))
        else:
            m.reg_write(GP[0], result)

    def run(self, seed, data, regs):
        self.events = []
        self.seed = seed
        m = self.m
        m.mem_write(BASE, data)
        m.mem_write(0x157deec, pack('<i', 400 if seed % 5 else 0))
        m.mem_write(0x1583248, q(APP if seed % 3 else 0))
        m.mem_write(0x157dcc0, q(0))
        m.mem_write(0x157dcb0, q(0))
        if self.arm:
            m.mem_write(CPU, regs + q(TLS))
            for reg, value in [(a.UC_ARM64_REG_X0, CPU), (a.UC_ARM64_REG_X1, BRIDGE),
                               (a.UC_ARM64_REG_LR, RETURN), (a.UC_ARM64_REG_SP, NATIVE_STACK)]:
                m.reg_write(reg, value)
            pc = a.UC_ARM64_REG_PC
        else:
            for reg, v in zip(GP, unpack('<16Q', regs[:128])):
                m.reg_write(reg, v)
            for j, reg in enumerate(XMM):
                m.reg_write(reg, int.from_bytes(regs[128+16*j:144+16*j], 'little'))
            pc = x.UC_X86_REG_RIP
        try:
            m.emu_start(self.entry, RETURN, count=250000)
        except uc.UcError as error:
            raise RuntimeError(f'seed {seed}, ARM={self.arm}, pc={m.reg_read(pc):x}, calls={len(self.events)}') from error
        if m.reg_read(pc) != RETURN:
            raise RuntimeError('instruction budget exhausted')
        return [self.events, self.state(), m.mem_read(BASE, 0x70000),
                m.mem_read(STACK-512, 520), m.mem_read(0x157dca0, 40)]


def verify(guest, output, cases):
    if cases < 1:
        raise ValueError("At least one fixture is required")
    functions = read_functions(guest)
    targets = {i.operands[0].imm for code in functions.values() for i in code.values()
               if i.mnemonic == 'call' and i.operands[0].type == CS_OP_IMM} - functions.keys()
    targets.update(set(TAIL_CALLS.values()) - functions.keys())
    ref = Machine(guest, None, targets)
    test = Machine(guest, output/'world.elf', targets)
    calls = Counter()
    origins = Counter()
    for seed in range(cases):
        # Keep some unrecognized-only runs alongside mixed dispatch.
        case = fixture(seed, seed % 4 != 0)
        left, right = ref.run(seed, *case), test.run(seed, *case)
        for index, (original, actual) in enumerate(zip(left, right)):
            if original == actual:
                continue
            if index == 0:
                for j, (a1, b1) in enumerate(zip(original, actual)):
                    if a1 != b1:
                        diff = [k for k,(u,v) in enumerate(zip(a1[2], b1[2])) if u!=v]
                        raise ValueError(f'{seed}: call {j}: {a1[:2]} vs {b1[:2]} register bytes {diff}')
                raise ValueError(f'{seed}: call counts {len(original)} vs {len(actual)}')
            diff = [k for k,(u,v) in enumerate(zip(original, actual)) if u!=v]
            raise ValueError(f'{seed}: region {index} byte differences {diff[:15]}')
        calls.update(t for t, _, _ in left[0])
        for target, _, state in left[0]:
            if target == ON_UPDATE:
                needs = unpack('<Q', state[56:64])[0]
                origins[(needs-OBJS) % 8192] += 1
    for entry in REGIONS:
        if cases >= 64 and entry not in ref.coverage:
            raise ValueError(f'Missing region {entry:x}')
        print(f'{entry:#x}: {len(ref.coverage.intersection(functions[entry]))} block entries visited')
    if cases >= 64 and not all((calls[UPDATE], calls[VEHICLE], calls[ACTION],
                                origins[0xdc0], origins[0xa18])):
        raise ValueError('Missing fallback or actor paths')
    print('Prisoner needs:', origins[0xdc0], 'Guard needs:', origins[0xa18])
    print(f'PASS cases={cases} callbacks={sum(calls.values())} targets={len(calls)} '
          f'fallback={calls[UPDATE]} vehicles={calls[VEHICLE]} prisoner={calls[0xb30b70]} '
          f'guard={calls[0xd15390]} needs={calls[ON_UPDATE]} actions={calls[ACTION]}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('elf', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--cases', type=int, default=256)
    args = parser.parse_args()
    verify(args.elf, args.output, args.cases)
