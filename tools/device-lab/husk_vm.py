"""Run the PABox Lab payload offline on a disposable ARM64 Linux VM, not an Android emulator."""
import argparse
import re
import struct
import subprocess
import tarfile
import tempfile
import zlib
from io import BytesIO
from pathlib import Path, PurePosixPath
from zipfile import ZipFile

INIT = b"""#!/bin/busybox sh
/bin/busybox --install -s /system/bin
export PATH=/system/bin:/bin
mount -t proc proc /proc
mount -t sysfs sysfs /sys
mount -t devtmpfs devtmpfs /dev
mkdir -p /dev/shm
chmod 1777 /tmp /dev/shm
chown -R 10000:10000 /lab
echo START-VM
uname -a
ulimit -c 0
su -s /system/bin/sh lab -c 'id && test "$(id -u)" = 10000 && cd /lab && sh /lab/probe.sh husk /lab /native @MODE@'
echo STOP-VM
poweroff -f
"""


def make_ramdisk(dest, package, busybox, mode):
    # The only VM filesystem is the in-memory newc archive.
    seen = set()

    def add(name, data=b"", mode=0o100755, device=(0, 0)):
        if name in seen or name == ".":
            return
        path = PurePosixPath(name)
        if path.is_absolute() or ".." in path.parts or path.as_posix() != name:
            raise ValueError(name)
        add(str(path.parent), mode=0o40755)
        seen.add(name)
        label = name.encode() + b"\0"
        fields = (len(seen), mode, 0, 0, 1, 0, len(data), 0, 0, *device, len(label), 0)
        dest.write(b"070701" + b"".join(b"%08x" % x for x in fields) + label)
        dest.write(bytes(-dest.tell() % 4))
        dest.write(data)
        dest.write(bytes(-dest.tell() % 4))

    for name in ("proc", "sys", "tmp", "dev", "system/bin", "lab"):
        add(name, mode=0o40755)
    add("dev/console", mode=0o20600, device=(5, 1))
    add("dev/null", mode=0o20666, device=(1, 3))
    add("etc/passwd", b"root:x:0:0:root:/:/system/bin/sh\nlab:x:10000:10000:lab:/lab:/system/bin/sh\n", 0o100644)
    add("etc/group", b"root:x:0:\nlab:x:10000:\n", 0o100644)
    add("init", INIT.replace(b"@MODE@", mode.encode("ascii")))
    with tarfile.open(busybox, mode="r:gz", ignore_zeros=True) as archive:
        add("bin/busybox", archive.extractfile("bin/busybox.static").read())
    with ZipFile(package) as apk:
        for name in apk.namelist():
            if name.startswith("lib/arm64-v8a/") and not name.endswith("/"):
                add("native/" + name.split("/")[-1], apk.read(name))
        with ZipFile(BytesIO(apk.read("assets/lab.zip"))) as payload:
            for name in payload.namelist():
                add("lab/" + name, payload.read(name))
    add("TRAILER!!!", mode=0)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("apk", "kernel", "busybox", "qemu", "log"):
        p.add_argument("--" + name, required=True, type=Path)
    p.add_argument("--mode", choices=("husk", "husk-mixed"), default="husk")
    args = p.parse_args()
    kernel = args.kernel.read_bytes()
    if kernel[4:8] == b"zimg" and kernel[24:28] == b"gzip":
        offset, size = struct.unpack_from("<II", kernel, 8)
        kernel = zlib.decompress(kernel[offset:offset + size], 31)
    if kernel[56:60] != b"ARM\x64":
        p.error("Expected ARM64 Image or gzip EFI zboot kernel")
    with tempfile.TemporaryDirectory(dir=args.log.resolve().parent) as folder:
        work = Path(folder)
        (work / "Image").write_bytes(kernel)
        with (work / "lab.cpio").open("wb") as disk:
            make_ramdisk(disk, args.apk, args.busybox, args.mode)
        with args.log.open("wb") as out:
            subprocess.run([args.qemu.resolve(), "-machine", "virt", "-accel", "tcg", "-cpu", "max",
                            "-smp", "2", "-m", "1792", "-nodefaults", "-display", "none",
                            "-monitor", "none", "-serial", "stdio", "-nic", "none", "-kernel", "Image",
                            "-initrd", "lab.cpio", "-append", "console=ttyAMA0 loglevel=3 panic=1", "-no-reboot"],
                           cwd=work, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,
                           timeout=210, check=True)
    text = args.log.read_text(encoding="utf-8", errors="replace")
    if "END matrix" not in text or "STOP-VM" not in text:
        raise SystemExit("Incomplete VM run. See " + str(args.log))
    rows = re.findall(r"^END (\S+) (\d+)", text, re.M)
    print(f"{len(rows)} cases; nonzero exits: {[(k, v) for k, v in rows if v != '0']}")
    for line in text.splitlines():
        if line.startswith("CHECK ") and "=fail" in line:
            print(line)
    required = {("pabox-semaphore-pid", "0"), ("game-semaphore-pid", "0"),
                ("cross-desktop-game", "0"), ("cross-game-desktop", "0")}
    complete = (required <= set(rows) and text.count("CHECK semaphore_pid=ok") >= 2
                and text.count("CHECK cross_semaphore=ok") >= 2)
    if not complete:
        raise SystemExit("Missing or failed PABox IPC checks. Rebuild the lab APK and see " + str(args.log))


if __name__ == "__main__":
    main()
