"""Validate PABox world logs and compare timings within each rotated group."""
import argparse
import csv
from pathlib import Path
import re
from statistics import median


def analyze(log, output, target):
    raw = log.read_text(encoding="utf-8")
    runs = re.findall(r"^START (\w+) guest\n(.*?)^END (\d+)$", raw, re.M | re.S)
    if not runs or len(runs) != raw.count("START "):
        raise ValueError("Incomplete run or unexpected test program")
    names = sorted({name for name, _, _ in runs})
    width = len(names)
    if target not in names or width < 2 or len(runs) % width:
        raise ValueError("Missing target, missing reference or partial comparison group")
    groups, table = [], []
    reference = None
    for i, (name, body, rc) in enumerate(runs):
        rows = re.findall(r"WORLD mode=(\d) ns=(\d+) counts=(\d+) time=(\w+)", body)
        if rc != "0" or [m for m, *_ in rows] != list("0000011111"):
            raise ValueError(f"Bad exit or timing samples at run {i+1}")
        state = [(m, c, t) for m, _, c, t in rows]
        if reference is None:
            reference = state
        if state != reference:
            raise ValueError(f"Simulation output mismatch at run {i+1}")
        if "PA-IR inline" in body:
            raise ValueError("Keep emission tracing out of timed runs")
        if i % width == 0:
            groups.append({})
        if name in groups[-1]:
            raise ValueError("Repeated engine within one group")
        hz = [int(v) for v in re.findall(r"^HZ (\d+) \d+", body, re.M)]
        values = []
        for mode in range(2):
            times = [int(ns) for m, ns, _, _ in rows if int(m) == mode]
            values.append(median(times))
            table.append([i+1, len(groups), name, mode, *times, values[-1], median(hz) if hz else ""])
        groups[-1][name] = values
    if output:
        with output.open("w", newline="", encoding="utf-8") as f:
            writer = csv.writer(f)
            writer.writerow(["run", "group", "engine", "profile", "t1_ns", "t2_ns", "t3_ns",
                             "t4_ns", "t5_ns", "median_ns", "median_cpu_khz"])
            writer.writerows(table)
    print(f"{len(groups)} complete groups, {len(runs)*10} samples")
    for engine in names:
        for mode in range(2):
            ns = median(g[engine][mode] for g in groups)
            changes = [(g[target][mode] / g[engine][mode] - 1)*100 for g in groups]
            print(f"{engine} profile={mode} {ns/1e6:.4f} ms, {target} relative time "
                  f"{median(changes):+.2f}%, wins {sum(v < 0 for v in changes)}/{len(groups)}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--csv", type=Path)
    parser.add_argument("--target", default="ir7")
    args = parser.parse_args()
    analyze(args.log, args.csv, args.target)
