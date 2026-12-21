"""Attribute mapped samples along direct and guarded native call paths."""
import argparse
from collections import Counter
import json
from pathlib import Path

from lift import TAIL_CALLS, WORLD, OBJECT_CALL, ACTORS, read_functions, CS_OP_IMM


def report(functions, path):
    # Guest return samples may point inside a variable-length CALL (e.g. RET-2).
    instruction = {}
    returns = {}
    edges = {}
    for owner, code in functions.items():
        for pc, i in code.items():
            for byte in range(pc, pc+i.size):
                instruction[byte] = pc
            if i.mnemonic == 'call':
                returns[pc+i.size] = pc
                if i.operands[0].type == CS_OP_IMM:
                    edges[pc] = (owner, i.operands[0].imm)

    # A tail jump leaves no new guest return address in the sample.
    tails = {owner: TAIL_CALLS[pc] for owner, code in functions.items()
             for pc in code if pc in TAIL_CALLS and TAIL_CALLS[pc] in functions}

    def normalize(frame):
        pc = frame.get('guest_pc')
        if frame.get('kind') == 'guest_return' and pc in returns:
            return returns[pc]
        return instruction.get(pc, pc)

    rows = json.loads(path.read_text(encoding='utf8'))
    total = sum(row['weight'] for row in rows)
    subtree = 0
    inside = Counter()
    outside = Counter()
    for row in rows:
        stack = [row, *row['frames']]
        positions = [normalize(frame) for frame in stack]
        for depth, pc in enumerate(positions):
            if pc not in functions[WORLD]:
                continue
            subtree += row['weight']
            owner = WORLD
            for idx in reversed(range(depth)):
                caller = positions[idx+1]
                edge = edges.get(caller)
                if caller == OBJECT_CALL and owner == WORLD:
                    # A tail call may hide the real target. Never infer a native
                    # hit from the name of a deeper callee alone.
                    hit = next((a for a in ACTORS if positions[idx] in functions[a]), None)
                    if hit is not None:
                        edge = (WORLD, hit)
                if edge and edge[1] in tails and positions[idx] in functions[tails[edge[1]]]:
                    edge = (edge[0], tails[edge[1]])
                if (edge is None or edge[0] != owner or edge[1] not in functions
                        or positions[idx] not in functions[edge[1]]):
                    outside[caller] += row['weight']
                    break
                owner = edge[1]
            else:
                if positions[0] in functions[owner]:
                    inside[owner] += row['weight']
            break
    print(f'{path.name} samples={len(rows)} driver={inside[WORLD]/total:.2%} '
          f'with_native={sum(inside.values())/total:.2%} '
          f'observed_subtree={subtree/total:.2%}')
    for pc, weight in outside.most_common(5):
        print(f'  {pc:#x}: {weight/total:.2%} outside region')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('elf', type=Path)
    parser.add_argument('profiles', type=Path, nargs='+')
    args = parser.parse_args()
    functions = read_functions(args.elf)
    for path in args.profiles:
        report(functions, path)
