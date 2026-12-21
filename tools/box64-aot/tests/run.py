"""Cross-compile the region tests and run them on a selected arm64 Android device."""

import argparse
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent.parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--llvm", type=Path, required=True)
    parser.add_argument("--serial", required=True)
    args = parser.parse_args()
    adb = ["adb", "-s", args.serial]
    cc = [args.llvm / "clang", "--target=aarch64-linux-android29", "-O3", "-fno-strict-aliasing"]
    with tempfile.TemporaryDirectory() as folder:
        obj = Path(folder) / "regions.o"
        # Keep SIMD out of game regions. The independent reference uses real float comparisons.
        subprocess.run(cc + ["-mgeneral-regs-only", "-fno-stack-protector", "-c",
                             ROOT / "regions.c", "-o", obj], check=True)
        for name in ("cell", "nav", "slot", "worker-signals"):
            binary = Path(folder) / name
            if name == "worker-signals":
                sources = [ROOT / "android_compat.c", ROOT / "tests/worker-signals.c"]
            else:
                sources = [obj, ROOT / "entry.S", ROOT / "tests" / f"{name}-test.c",
                           ROOT / "tests" / f"{name}-test.S"]
            subprocess.run(cc + ["-fuse-ld=lld", *sources, "-o", binary], check=True)
            remote = subprocess.check_output(
                adb + ["shell", "mktemp /data/local/tmp/pabox-aot.XXXXXXXX"], text=True
            ).strip()
            if not re.fullmatch(r"/data/local/tmp/pabox-aot\.[a-zA-Z0-9]+", remote):
                raise RuntimeError("Unexpected temporary filename")
            try:
                subprocess.run(adb + ["push", binary, remote], check=True)
                subprocess.run(adb + ["shell", f"chmod 700 {remote} && {remote}"], check=True)
            finally:
                subprocess.run(adb + ["shell", "unlink", remote], check=True)


if __name__ == "__main__":
    main()
