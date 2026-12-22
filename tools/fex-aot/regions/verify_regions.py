"""Verify all catalogue targets and compare complete paired trials."""
import argparse
from pathlib import Path
import re
from statistics import median

from regions import catalogue

ENGINES = {'clean', 'ir0', 'ir7'}


def runs(log):
    data = log.read_text(encoding='utf-8')
    groups = re.findall(r'^START (\w+) region-check\n(.*?)^END (\d+)$', data, re.M | re.S)
    if not groups or len(groups) != data.count('START ') or len(groups) % 3:
        raise ValueError(f'Incomplete groups in {log}')
    for i in range(0, len(groups), 3):
        measurements = {}
        for name, output, status in groups[i:i+3]:
            times = [int(v) for v in re.findall(r'^(\d+)$', output, re.M)]
            if status != '0' or len(times) != 6 or min(times) <= 0:
                raise ValueError(f'{name} failed or did not finish')
            measurements[name] = output, median(times[1:]) / 1e6
        if measurements.keys() != ENGINES:
            raise ValueError('Each group needs clean, ir0 and ir7')
        yield measurements


def verify(game, trace, timing):
    expected = set(catalogue(game))
    for group in runs(trace):
        for name, (output, _) in group.items():
            targets = {int(pc, 16) for pc in re.findall(r'PA-IR inline [0-9a-f]+ -> ([0-9a-f]+)', output)}
            if targets != (expected if name == 'ir7' else set()):
                raise ValueError(f'{name} emitted unexpected targets')
    print(f'Passed all {len(expected)} targets')
    results = list(runs(timing))
    if any('PA-IR inline' in body for group in results for body, _ in group.values()):
        raise ValueError('Tracing must be off during timing')
    for engine in sorted(ENGINES):
        samples = [group[engine][1] for group in results]
        print(engine, f'{median(samples):.4f} ms')
    for engine in ('clean', 'ir0'):
        ratios = [g['ir7'][1] / g[engine][1] for g in results]
        print(f'ir7 vs {engine} {median(ratios)*100-100:+.2f}% time, wins {sum(r<1 for r in ratios)}/{len(ratios)}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ['game', 'trace', 'timing']:
        parser.add_argument(key, type=Path)
    args = parser.parse_args()
    verify(args.game, args.trace, args.timing)

