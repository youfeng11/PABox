"""Check the delivered APK, including the GNU program headers and guest host adapters."""
import io
import struct
import sys
import tarfile
import zipfile
from pathlib import Path

COMPANIONS = {"libm.so.6", "libdl.so.2", "libpthread.so.0", "libresolv.so.2", "librt.so.1",
             "libutil.so.1", "libnss_files.so.2", "libnss_dns.so.2", "libanl.so.1"}


def check(name, data):
    if data[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", data, 18)[0] != 183:
        raise ValueError(f"{name}: expected little-endian AArch64 ELF64")
    offset = struct.unpack_from("<Q", data, 32)[0]
    size, count = struct.unpack_from("<HH", data, 54)
    if size < 56 or not count or offset + size * count > len(data):
        raise ValueError(f"{name}: invalid program headers")
    loadable = False
    for i in range(count):
        kind, _, pos, vaddr, _, filesz, memsz, align = struct.unpack_from("<IIQQQQQQ", data, offset + i * size)
        if kind != 1:
            continue
        loadable = True
        if filesz > memsz or pos + filesz > len(data):
            raise ValueError(f"{name}: invalid load segment")
        if align < 16384 or (vaddr - pos) % 16384:
            raise ValueError(f"{name}: incompatible with 16 KiB pages")
    if not loadable:
        raise ValueError(f"{name}: no loadable segments")


def verify(path):
    with zipfile.ZipFile(path) as apk:
        for name in apk.namelist():
            if name.startswith("lib/") and any(key in name for key in
                    ("_proot", "talloc", "libandroid-shmem", "_web_launch", "_xvfb_ids", "_test_worker", "_steam_ipc.so")):
                raise ValueError(f"{path}: obsolete native component {name}")
        for name in ["libpabox_husk.so", "libpabox_husk_steam.so", "libpabox_game_ipc.so", "libpabox_web_host.so"]:
            data = apk.read("lib/arm64-v8a/" + name)
            check(name, data)
            if name == "libpabox_game_ipc.so":
                for symbol in [b"semget", b"semop", b"semctl", b"semtimedop"]:
                    if symbol + b"\0" not in data:
                        raise ValueError(f"{name}: missing {symbol!r}")
            if "husk" in name:
                for symbol in [b"pabox_steam_thread_locks", b"pabox_android_host"]:
                    if symbol not in data:
                        raise ValueError(f"{name}: missing {symbol!r}")
        script = apk.read("assets/steam-desktop.sh")
        manifest = apk.read("assets/steam-runtime-1.json")
        touchpad = "libpabox_touchpad.so"
        module = apk.read("lib/arm64-v8a/" + touchpad)
        check(touchpad, module)
        if touchpad.encode() not in script or b"SetScrollValuator\0" not in module:
            raise ValueError(f"{path.name}: missing Xvfb touchpad support")
        for legacy in (b"libtgcompat-", b"native-compat/steam-", b"$compat/steam-",
                       b"libpridroid_steam_ipc.so", b"TGCOMPAT_SOCKET"):
            if legacy in script or legacy in manifest:
                raise ValueError(f"Unexpected legacy Steam adapter {legacy!r}")
        if b"libpabox_game_ipc.so" not in script or b'PABOX_STEAM_ROOT="$runtime"' not in script:
            raise ValueError("Missing Steam SDK semaphore adapter")
        if b"proot" in script.lower() or b"NR_ROOTFS=" not in script or b"game-backend" not in script:
            raise ValueError("Unexpected Steam launch script")
        if b"qemu-x86_64" in manifest or b"box64" in script.lower() or b"box64" in manifest.lower() or any(
                "box64" in name.lower() for name in apk.namelist()):
            raise ValueError("Obsolete translator packaged")
        check("FEX loader", apk.read("lib/arm64-v8a/libpabox_fexld.so"))
        prefix = "assets/fex-runtime-v1"
        sizes = dict(line.split("=", 1) for line in apk.read(prefix + ".properties").decode().splitlines())
        expected = {"FEX", "FEXServer", "host/libxxhash.so.0", "host/libgcc_s.so.1", "host/libstdc++.so.6",
                    "thunks/libGL-host.so", "x64/libGL.so.1", "x64/libGLU.so.1", "x64/libuuid.so.1",
                    "x64/pa-posix.so", "gnu/libc.so.6", "gnu/libm.so.6", "gnu/libdl.so.2",
                    "gnu/libpthread.so.0", "gnu/libresolv.so.2", "gnu/librt.so.1"}
        if set(sizes) != expected:
            raise ValueError("Incomplete FEX index")
        with apk.open(prefix + ".tar.zst") as source, tarfile.open(fileobj=source, mode="r|zst") as archive:
            for entry in archive:
                if not entry.isfile() or entry.size != int(sizes.pop(entry.name, -1)):
                    raise ValueError(f"Unexpected FEX component: {entry.name}")
                data = archive.extractfile(entry).read()
                if entry.name.startswith("x64/"):
                    if data[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", data, 18)[0] != 62:
                        raise ValueError(f"Invalid x86-64 guest component: {entry.name}")
                else:
                    check(entry.name, data)
                if entry.name == "FEX":
                    # glibc may translate even flags=0 to faccessat2, fatal on some Android builds.
                    if b"\0faccessat\0" in data or b"\0openat2\0" in data:
                        raise ValueError("Unsafe Android file access import in FEX")
                    if b'PABOX_STEAM_FUTEX="$launch_mode"' not in script or b"PABOX_STEAM_FUTEX" not in data:
                        raise ValueError("Missing FEX Steam thread lock adapter")
                    for component, content in (("FEX", data), ("steam-desktop.sh", script)):
                        for marker in (b"PABOX_LAB_IR", b"PABOX_LAB_REPORT", b"PABOX_QUERY_ONLY", b"PABOX_ISOLATED_GAME"):
                            if marker in content:
                                raise ValueError(f"{path.name}: experimental IR switch {marker.decode()} in {component}")
                if entry.name in ("FEX", "FEXServer") and not entry.mode & 0o100:
                    raise ValueError(f"Non-executable: {entry.name}")
        if sizes:
            raise ValueError(f"Missing FEX components: {sorted(sizes)}")
        libraries = set()
        with tarfile.open(fileobj=io.BytesIO(apk.read("assets/husk-0.0.46.tar.xz")), mode="r:xz") as archive:
            for entry in archive:
                if not entry.isfile() or "/" in entry.name or entry.name in libraries:
                    raise ValueError(entry.name)
                check(entry.name, archive.extractfile(entry).read())
                libraries.add(entry.name)
        if libraries != COMPANIONS | {"libc.so.6"}:
            raise ValueError("Unexpected libraries in Husk bundle")
        print(f"{path.name}: Husk, {len(libraries)} ARM64 libraries and launch adapters verified")


if __name__ == "__main__":
    if not sys.argv[1:]:
        sys.exit("Supply at least one APK")
    for filename in sys.argv[1:]:
        verify(Path(filename))
