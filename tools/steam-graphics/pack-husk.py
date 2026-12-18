"""Prepare the small, offline Husk runtime from trusted upstream release files (Python 3.14)."""
import argparse
import io
import subprocess
import tarfile
from pathlib import Path

from check_husk import COMPANIONS, check as check_elf

MAIN = Path(__file__).resolve().parents[2] / "app/src/main"
LICENSES = MAIN / "assets/licenses/steam-linux-runtime"
VERSION = "0.0.41"
UBUNTU = b"Ubuntu GLIBC 2.39-0ubuntu8.12"


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("directory", type=Path, help="Verified Husk 0.0.41 archives and Ubuntu libc6 package")
    args = p.parse_args()
    src = args.directory.resolve()
    with tarfile.open(src / "husk-arm64.tar.gz") as archive:
        loader = archive.extractfile("libld.so").read()
        runtime = {"libc.so.6": archive.extractfile("libc.so.6").read()}
    with tarfile.open(src / f"husk-loader-{VERSION}-aarch64.tar.gz") as archive:
        if loader != archive.extractfile(f"husk-{VERSION}-loader-aarch64/libld.so").read():
            raise ValueError("Different Husk releases")
    check_elf("libld.so", loader)
    data = subprocess.check_output(["tar", "-xOf", src / "libc6_2.39-0ubuntu8.12_arm64.deb", "data.tar.zst"])
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:zst") as deb:
        for name in COMPANIONS:
            runtime[name] = deb.extractfile("./usr/lib/aarch64-linux-gnu/" + name).read()
        if UBUNTU not in deb.extractfile("./usr/lib/aarch64-linux-gnu/libc.so.6").read() or UBUNTU not in runtime["libc.so.6"]:
            raise ValueError("Unexpected Ubuntu glibc baseline")
        copyright_text = deb.extractfile("./usr/share/doc/libc6/copyright").read()
    for name, data in runtime.items():
        check_elf(name, data)
    target = MAIN / f"assets/husk-{VERSION}.tar.xz"
    with tarfile.open(target, "w:xz", preset=6) as archive:
        for name, data in sorted(runtime.items()):
            item = tarfile.TarInfo(name)
            item.size = len(data)
            item.mode = 0o644
            archive.addfile(item, io.BytesIO(data))
    (LICENSES / "husk-ubuntu-copyright").write_bytes(copyright_text)
    print(f"Husk {VERSION}: {target.stat().st_size} bytes runtime")


if __name__ == "__main__":
    main()
