"""Package PABox's GNU/Linux FEX payload. Run with Python 3.14+."""
import argparse
from compression import zstd
from pathlib import Path
import io
import shutil
import struct
import subprocess
import tarfile
import tempfile

ROOT = Path(__file__).resolve().parents[2]
ARCHIVE = "fex-runtime-v1"
COMPONENTS = {
    "usr/local/bin/FEXServer": "FEXServer",
    "usr/local/share/fex-emu/GuestThunks/libGL-guest.so": "x64/libGL.so.1",
    "usr/local/lib/fex-emu/HostThunks/libGL-host.so": "thunks/libGL-host.so",
}


def pack(args):
    libs = {name: (args.gnu / name).read_bytes() for name in
            ("libc.so.6", "libm.so.6", "libdl.so.2", "libpthread.so.0", "libresolv.so.2", "librt.so.1")}
    data = {"gnu/" + n: value for n, value in libs.items()}
    data["FEX"] = args.fex.read_bytes()
    for n in ("libstdc++.so.6", "libgcc_s.so.1", "libxxhash.so.0"):
        data["host/" + n] = (args.host / n).read_bytes()
    for n in ("libGLU.so.1", "libuuid.so.1"):
        data["x64/" + n] = (args.guest / n).read_bytes()
    with tarfile.open(args.components, mode="r|zst") as tar:
        for entry in tar:
            name = COMPONENTS.get(entry.name.removeprefix("./"))
            if name and entry.isfile():
                data[name] = tar.extractfile(entry).read()
    if not set(COMPONENTS.values()) <= data.keys():
        raise ValueError("Incomplete DroidDeck components")
    with tempfile.TemporaryDirectory() as folder:
        tmp = Path(folder)
        # The x86 guest uses the generic fcntl ABI, not the ARM64 flag definitions.
        source = (ROOT / "app/src/main/cpp/steam_posix_shm.c").read_text(encoding="utf-8")
        (tmp/"posix.c").write_text(source.replace("<asm/fcntl.h>", "<asm-generic/fcntl.h>"))
        inc = args.sysroot / "usr/include"
        subprocess.run([args.clang, "--target=x86_64-linux-gnu", "-O2", "-fPIC", "-fuse-ld=lld",
                        "-nostdlib", "-shared", "-isystem", inc, "-isystem", inc/"aarch64-linux-gnu",
                        tmp/"posix.c", "-o", tmp/"posix.so"], check=True)
        data["x64/pa-posix.so"] = (tmp/"posix.so").read_bytes()
    output = args.output
    output.mkdir(exist_ok=True, parents=True)
    with zstd.ZstdFile(output/(ARCHIVE+".tar.zst"), "wb", level=15) as compressed, \
            tarfile.open(fileobj=compressed, mode="w|", format=tarfile.USTAR_FORMAT) as archive:
        for name, blob in sorted(data.items()):
            expected = 62 if name.startswith("x64/") else 183
            if blob[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", blob, 18)[0] != expected:
                raise ValueError(f"Unexpected ELF: {name}")
            item = tarfile.TarInfo(name)
            item.mode = 0o755 if name in ("FEX", "FEXServer") else 0o644
            item.size = len(blob)
            archive.addfile(item, io.BytesIO(blob))
    (output/(ARCHIVE+".properties")).write_text(
        "".join(f"{name}={len(blob)}\n" for name, blob in sorted(data.items())), encoding="ascii", newline="\n")
    args.native.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(args.gnu/"ld-linux-aarch64.so.1", args.native/"libpabox_fexld.so")


if __name__ == "__main__":
    a = argparse.ArgumentParser(description=__doc__)
    for name in ("components", "fex", "gnu", "host", "guest", "clang", "sysroot"):
        a.add_argument("--"+name, type=Path, required=True)
    a.add_argument("--output", type=Path, default=ROOT/"app/src/main/assets")
    a.add_argument("--native", type=Path, default=ROOT/"app/src/main/jniLibs/arm64-v8a")
    pack(a.parse_args())
