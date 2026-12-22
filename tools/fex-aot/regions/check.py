"""Build a private, freestanding test image from the local 1.02 ELF."""
import argparse
from pathlib import Path
import subprocess
from regions import catalogue, BASE

TESTS = Path(__file__).resolve().parent / 'tests'


def build(game, clang, out, batch=False):
    rows = catalogue(game)
    out.mkdir(exist_ok=True, parents=True)
    image = out/'region-check'
    asm = out/'calls.S'
    code = {pc: body for pc, (_, _, body) in rows.items()}
    code[0xdc9580] = game.read_bytes()[0x9c9580:0x9c9587]
    if batch:
        from batch_fixture import extend
        extend(game.read_bytes(), code)
    defines = []
    with asm.open('w', newline='\n') as f:
        f.write('.section .queries,"ax"\n')
        for pc, body in sorted(code.items()):
            if isinstance(body, str):
                f.write(f'.org {pc-BASE-0x1000}\n{body}\n')
                continue
            f.write(f'.org {pc-BASE-0x1000}\n.global fn{pc:x}\nfn{pc:x}:\n.byte '+','.join(map(str,body))+'\n')
            if pc in rows:
                kind, offset, _ = rows[pc]
                if kind.startswith('Load'):
                    defines.append(f'CHECK_LOAD(fn{pc:x}, {offset}, U{kind[4:]})')
                elif kind == 'Property':
                    defines.append(f'CHECK_PROP(fn{pc:x}, {offset})')
    (out/'checks.inc').write_text('\n'.join(defines))
    subprocess.run([clang, '--target=x86_64-linux-gnu', '-O3', '-nostdlib', '-ffreestanding',
                    '-fno-strict-aliasing', '-fno-stack-protector', '-fno-pie', '-static',
                    '-fuse-ld=lld', '-Wl,--image-base=0x400000,--section-start=.queries=0x401000,'
                    '--section-start=.text=0x1200000,--section-start=.globals=0x1563000,'
                    '--section-start=.application=0x14c9000,--section-start=.bss=0x1800000,-z,max-page-size=4096',
                    '-I', out, asm, TESTS/('batch_check.c' if batch else 'check.c'), '-o', image], check=True)
    data = image.read_bytes()
    for pc, body in code.items():
        if isinstance(body, bytes) and data[pc-BASE:pc-BASE+len(body)] != body:
            raise ValueError(f'Fixture layout mismatch at {pc:x}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ['game', 'clang', 'out']:
        parser.add_argument(arg, type=Path)
    parser.add_argument('--batch', action='store_true')
    args = parser.parse_args()
    build(args.game, args.clang, args.out, args.batch)
