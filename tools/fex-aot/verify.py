"""Check PABox counters, simulated time and code generation for the stress fixture."""
import argparse
from pathlib import Path
import re

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("log", type=Path)
text = parser.parse_args().log.read_text(encoding="utf-8")
runs = re.findall(r"^START (\w+) stress\n(.*?)^END (\d+)$", text, re.M | re.S)
if len(runs) < 2 or len(runs) != text.count("START ") or runs[0][0] != "clean":
    raise ValueError("Expected complete stress runs starting with clean")
leaves = {"db853a", "db8553", "bd2278", "db866f", "c89fcf", "c1e041"}
staff = {"db858f", "db85a1", "db85b3", "db85c5", "db85d9", "db85ed", "db8601", "db8615", "db8629", "db863d"}
reference = None
for name, body, code in runs:
    counts = re.findall(r"^ ((?:\d+ ){9}\d+)$", body, re.M)
    rows = re.findall(r"^WORLD mode=(\d) ns=\d+ counts=(\d+) time=(\w+)$", body, re.M)
    if code != "0" or len(counts) != 256 or [r[0] for r in rows] != list("0"*128 + "1"*128):
        raise ValueError(f"Incomplete data for {name}")
    if reference is None:
        reference = counts, rows
    if (counts, rows) != reference:
        raise ValueError(f"Unexpected counter or time for {name}")
    mask = [0, 1, 2, 3, 4, 5, 9, 13, 8, 10][int(name[-1])] if name.startswith("ir") else 0
    expected = (leaves if mask & 1 else set()) | (staff if mask & 6 else set())
    if mask & 8:
        expected.add("db8680")
    actual = set(re.findall(r"PA-IR inline ([0-9a-f]+)", body))
    if actual != expected:
        raise ValueError(f"Unexpected emission for {name}: {actual ^ expected}")
    print(f"{name} matched all 256 cases with {len(actual)} inline sites")
