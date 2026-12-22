"""Link only the local 1.02 paths exercised by the two batch tests."""
from regions import BASE


def extend(data, code):
    # Preserve the caller loops, conditional branches and real slow append.
    for pc, size in ((0xda9030, 475), (0x77c740, 410), (0xc15f0e, 152),
                     (0xc16020, 27), (0xc14500, 1431), (0xd9bcf0, 21),
                     (0xdc9da0, 21), (0xdc2b10, 65), (0xdca270, 16),
                     (0xbf78d0, 48), (0x1020150, 4)):
        code[pc] = data[pc-BASE:pc-BASE+size]
    code[0xc15eb0] = """
        .global navigate
        navigate:
        push %rbx
        push %rbp
        sub $648,%rsp
        mov %edi,%ebx
        mov %esi,%ebp
        jmp fnc15f0e
    """
    code[0xc15fa6] = """
        mov %esi,%eax
        add $648,%rsp
        pop %rbp
        pop %rbx
        ret
    """
    # Deterministic allocator and stubs for unrelated cell data.
    code[0x668840] = 'jmp allocate'
    code[0x668e20] = 'ret'
    code[0xc2b510] = 'movq $-1,(%rdi); ret'
    for addr in (0xaf8100, 0xce5e30):
        code[addr] = 'lea empty(%rip),%rax; ret'
    for addr in (0xd9bc90, 0xbf9c60, 0xd9d7c0, 0xaf8df0, 0xce8630, 0xd9e9f0,
                 0xdc81a0):
        code[addr] = 'xor %eax,%eax; ret'
