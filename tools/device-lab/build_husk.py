"""Build a local PABox Lab APK. Only use operator-supplied, trusted binaries."""
import argparse
import json
import posixpath
import re
import subprocess
import tarfile
from collections import deque
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile

from elftools.elf.elffile import ELFFile
import build_probe as lab

LIBDIRS = ["", "x11-test/lib/", "ui-libs/lib/", "media-libs/lib/", "software-gl/lib/",
           "shell-tools/lib/", "desktop-utils/lib/"]


def libraries(apk):
    names = sorted(n for n in apk.namelist() if re.fullmatch(r"assets/steam-runtime-base/runtime-\d+\.tar\.zst\.part", n))
    links = json.loads(apk.read("assets/steam-runtime-1.json"))["links"]
    data = {}
    with tarfile.open(fileobj=BytesIO(b"".join(apk.read(n) for n in names)), mode="r|zst") as archive:
        for item in archive:
            if item.issym():
                links[item.name] = item.linkname
            elif item.isfile() and (item.name.startswith((".pabox-library-data/", "native-compat/", "x11-test/usr/", "shell-tools/usr/bin/"))
                                    or posixpath.dirname(item.name) in {d.rstrip("/") for d in LIBDIRS}):
                data[item.name] = archive.extractfile(item).read()

    def resolve(path):
        for _ in range(10):
            if path in data:
                return data[path]
            if path not in links:
                return None
            path = posixpath.normpath(posixpath.join(posixpath.dirname(path), links[path]))
        raise ValueError("Library symlink loop")

    files = {"bin/" + n: data["x11-test/usr/bin/" + n] for n in ("Xvfb", "xkbcomp")}
    files["bin/sh"] = data["shell-tools/usr/bin/bash"]
    files["usr/bin/xkbcomp"] = files["bin/xkbcomp"]
    for key in data.keys() | links.keys():
        if key.startswith(("x11-test/usr/share/X11/", "x11-test/usr/share/fonts/")):
            content = resolve(key)
            if content is not None:
                files[key.removeprefix("x11-test/")] = content
    for directory in LIBDIRS:
        for name in sorted(data.keys() | links.keys()):
            if posixpath.dirname(name) == directory.rstrip("/") and ".so" in name:
                body = resolve(name)
                if body and body.startswith(b"\x7fELF"):
                    files.setdefault("lib/" + posixpath.basename(name), body)
    for name, data_bytes in data.items():
        if name.startswith("native-compat/") and ".so" in name:
            files["compat/" + posixpath.basename(name)] = data_bytes
    for name in apk.namelist():
        if name.startswith("assets/steam-mobilegl/") and not name.endswith("/"):
            files["steam/" + posixpath.basename(name)] = apk.read(name)
        if name.startswith("assets/steam-worker-v6/") and not name.endswith("/"):
            files["worker/" + posixpath.basename(name)] = apk.read(name)
    for name in ("libpridroid_steam_peer_lsof_direct.so", "libpabox_husk_steam.so"):
        files["compat/" + name] = apk.read(lab.NATIVE + name)
    files["bin/box64"] = apk.read(lab.NATIVE + "libpabox_box64.so")
    return files


def version_names(elf, section):
    table = elf.get_section_by_name(section)
    if table:
        for _, names in table.iter_versions():
            for ver in names:
                if ver.name.startswith("GLIBC_"):
                    yield ver.name


def select(files, out):
    """Check ELF machine/DT_NEEDED and version requirements, not just filenames."""
    cache = {}
    def info(path):
        if path not in cache:
            data = files[path]
            elf = ELFFile(BytesIO(data))
            cache[path] = lab.dependencies(data), set(version_names(elf, ".gnu.version_r"))
        return cache[path]

    used = {p for p in files if not p.startswith("lib/")}
    report = {}
    roots = ["bin/sh", "bin/Xvfb", "bin/xkbcomp", "bin/box64", "steam/steam", "steam/steamclient.so",
             "steam/steamwebhelper", "steam/libMobileGL.so", "worker/libpridroid_worker_egl.so"]
    for entry in roots:
        search = ["husk", "noble"] + (["steam"] if entry.startswith("steam/") else []) + ["lib"]
        todo = deque([entry])
        seen, missing, extra = set(), set(), {}
        while todo:
            path = todo.popleft()
            if path in seen:
                continue
            seen.add(path)
            deps, versions = info(path)
            newer = sorted(v for v in versions if re.fullmatch(r"GLIBC_\d+\.\d+", v)
                           and tuple(map(int, v[6:].split("."))) > (2, 39))
            if newer:
                extra[path] = newer
            for dep in deps:
                ref = next((folder + "/" + dep for folder in search if folder + "/" + dep in files), None)
                if not ref:
                    missing.add(dep)
                else:
                    todo.append(ref)
        used.update(seen)
        report[entry] = dict(objects=len(seen), missing=sorted(missing), newer=extra)
        print(entry, report[entry], flush=True)
    # Keep the unmodified Debian set for comparison even when Noble takes precedence.
    used.update("lib/" + p.split("/")[-1] for p in files if p.startswith("noble/") and "lib/" + p.split("/")[-1] in files)
    used.update("lib/" + n for n in ["libc.so.6", "libz.so.1", "libuuid.so.1", "libasound.so.2",
                                    "libgcc_s.so.1", "libstdc++.so.6", "libresolv.so.2", "ld-linux-aarch64.so.1"])
    out.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    return {p: files[p] for p in sorted(used)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--sysroot", type=Path, required=True)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--steam", type=Path, required=True)
    args = parser.parse_args()
    assets = args.assets.resolve()
    lab.WORK = lab.OUT / "work/husk"
    (lab.WORK / "classes").mkdir(parents=True, exist_ok=True)
    with ZipFile(args.apk) as apk:
        files = libraries(apk)
        with tarfile.open(assets / "husk-arm64.tar.gz") as tgz:
            loader = tgz.extractfile("libld.so").read()
            files["husk/libc.so.6"] = tgz.extractfile("libc.so.6").read()
        with tarfile.open(assets / "husk-loader-0.0.41-aarch64.tar.gz") as tgz:
            if loader != tgz.extractfile("husk-0.0.41-loader-aarch64/libld.so").read():
                raise ValueError("Husk release loaders differ")
        files["husk/ld-linux-aarch64.so.1"] = loader
        compressed = subprocess.check_output(["tar", "-xOf", assets / "libc6_2.39-0ubuntu8.12_arm64.deb", "data.tar.zst"])
        with tarfile.open(fileobj=BytesIO(compressed), mode="r|zst") as archive:
            for item in archive:
                key = posixpath.basename(item.name)
                if item.isfile() and key in ("libm.so.6", "libresolv.so.2", "libutil.so.1", "libpthread.so.0",
                                             "libdl.so.2", "librt.so.1"):
                    files["noble/" + key] = archive.extractfile(item).read()
        for filename in [args.steam, assets / "sdl3.zip", assets / "webkit.zip"]:
            with ZipFile(filename) as z:
                for n in z.namelist():
                    if re.fullmatch(r"steamrtarm64/(steam|steamclient.so|steamwebhelper|libtier0_s.so|libvstdlib_s.so|libSDL3.so.0|libcef.so)", n):
                        files["steam/" + posixpath.basename(n)] = z.read(n)
        files = select(files, lab.WORK / "dependencies.json")
        native = {"liblabgameipc.so": apk.read(lab.NATIVE + "libpabox_game_ipc.so"),
                  "liblabpabox.so": apk.read(lab.NATIVE + "libpabox_husk.so"),
                  "liblabhusk.so": loader, "liblabcompat.so": files["compat/ld-linux-aarch64.so.1"],
                  "liblabworker.so": files["worker/ld-linux-aarch64.so.1"]}
        sysroot = args.sysroot.resolve()
        cc = [lab.LLVM / "clang.exe", "--target=aarch64-linux-gnu", f"--sysroot={sysroot}",
                f"--gcc-toolchain={sysroot / 'usr'}", "-isystem", sysroot / "usr/include/aarch64-linux-gnu",
                "-fuse-ld=lld", "-Wall", "-Wextra", "-Werror", "-O2", "-static-libgcc", "-pthread",
                lab.SRC / "husk-test.c"]
        lab.run(*cc, "-o", "husk-test")
        # Model WebHelper startup with real DT_NEEDED entries. No Chromium process is started.
        imports = lab.WORK / "web-imports"
        imports.mkdir(exist_ok=True)
        needed = lab.dependencies(files["steam/steamwebhelper"])
        for dep in needed:
            if "/" in dep:
                raise ValueError(dep)
            body = next(files[f"{d}/{dep}"] for d in ("husk", "noble", "steam", "lib", "compat")
                        if f"{d}/{dep}" in files)
            (imports / dep).write_bytes(body)
        lab.run(*cc, "-DWEBHELPER_TLS", "-Wl,--no-as-needed,--allow-shlib-undefined",
                "-L", imports, *["-l:" + dep for dep in needed if dep != "ld-linux-aarch64.so.1"], "-o", "web-test")
        files["bin/web-test"] = (lab.WORK / "web-test").read_bytes()
        if lab.dependencies(files["bin/web-test"]) != [n for n in needed if n != "ld-linux-aarch64.so.1"]:
            raise RuntimeError("Unexpected WebHelper probe dependency order")
        files.update(lab.synthetic(futex=True))
        lab.run(lab.LLVM / "clang.exe", "--target=x86_64-linux-gnu", "-fuse-ld=lld", "-nostdlib",
                "-fno-stack-protector", "-ffreestanding", "-fPIE", "-pie", lab.SRC / "husk-futex.c",
                "-Wl,--no-as-needed", "libc.so.6", "-o", "futex.x86_64")
        files["guest/futex.x86_64"] = (lab.WORK / "futex.x86_64").read_bytes()
        files["bin/husk-test"] = (lab.WORK / "husk-test").read_bytes()
        files["etc/lab-marker"] = b"PABox"
        files["probe.sh"] = (lab.SRC / "husk.sh").read_text(encoding="utf-8").encode()
        lab.run(lab.JAVA / "javac.exe", "-encoding", "UTF-8", "--release", "11", "-classpath", lab.JAR,
                "-d", "classes", lab.SRC / "BootProbe.java", lab.SRC / "ProbeActivity.java")
        lab.run(lab.TOOLS / "d8.bat", "--min-api", "30", "--lib", lab.JAR, "--output", lab.WORK,
                *sorted((lab.WORK / "classes/com/youfeng/pabox/lab").glob("*.class")))
        lab.package(apk, "Husk", files, [], extra_native=native)


if __name__ == "__main__":
    main()
