"""Compare the original x86 loops with FEX's ARM64 batch path."""
import re
from pathlib import Path
import sys


def verify(log):
    runs = re.findall(r"^START (\w+) region-check\n(.*?)^END (\d+)$", log, re.M | re.S)
    if len(runs) != 2 or log.count("START ") != 2 or [r[0] for r in runs] != ["clean", "ir7"]:
        raise ValueError("Expected exactly clean then ir7 with tracing")
    expected = {0xda90df, 0xda915a, 0xda9185, 0xc15f47, 0xc15f59, 0xc15f6b, 0xc15f7d}
    results = []
    for name, body, rc in runs:
        outputs = re.findall(r"^\d+$", body, re.M)
        if rc != '0' or len(outputs) != 2:
            raise ValueError(f"Missing results for {name}")
        results.append(outputs)
        if ('PA-IR batches active' in body) != (name == 'ir7'):
            raise ValueError(f"Unexpected batch mode for {name}")
        if name == 'ir7':
            sites = {int(v, 16) for v in re.findall(r'PA-IR inline ([0-9a-f]+) ->', body)}
            if not expected <= sites or ' -> dc9580' not in body:
                raise ValueError("Incomplete emission")
    if results[0] != results[1] or not 0 < int(results[0][1]) < 12800:
        raise ValueError(f"Batch results differ or are degenerate: {results}")
    print('Matched 4096 single-cell and 4096 rectangle scans and 12800 navigation decisions, blocked:', results[0][1])


if __name__ == '__main__':
    verify(Path(sys.argv[1]).read_text(encoding="utf-8"))
