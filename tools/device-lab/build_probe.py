"""Make the small, game-free Android preflight from a PABox APK. Python 3.14+, pyelftools."""
import argparse
from collections import deque
from io import BytesIO
import json
import os
from pathlib import Path, PurePosixPath
import posixpath
import re
import subprocess
import tarfile
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile

from elftools.elf.elffile import ELFFile

SRC = Path(__file__).resolve().parent
ROOT = SRC.parents[1]
OUT = ROOT / "_device-lab"
WORK = OUT / "work/probe"
SDK = Path(os.environ["ANDROID_HOME"])
JAVA = Path(os.environ["JAVA_HOME"]) / "bin"
TOOLS = SDK / "build-tools/36.0.0"
JAR = SDK / "platforms/android-37.2/android.jar"
LLVM = SDK / "ndk/29.0.13113456/toolchains/llvm/prebuilt/windows-x86_64/bin"
NATIVE = "lib/arm64-v8a/"
HUSK = ["libpabox_husk.so"]
WORKER = ["libpridroid_worker_egl_host.so",
          "libpridroid_steam_posix_shm.so", "libmobileglues.so",
          "libSimpleFPEWrapper.so", "libpabox_fexld.so"]


def run(*cmd):
    subprocess.run([str(c) for c in cmd], check=True, cwd=WORK)


def shell(apk):
    original = apk.read("assets/steam-desktop.sh").decode()
    script = (SRC / "probe.sh").read_text("utf-8")

    def section(start, end):
        i = original.index(start)
        return original[i:original.index(end, i)].rstrip()

    script = script.replace("# @HUSK@", section('husk_libs=', "steam_libs="))
    script = script.replace("# @X11@", section("# Xvfb allocates", '\nif [ "$backend" = steam ]; then'))
    script = script.replace("# @FEX@", section("stop_fex_server() {", "# Steam itself"))
    if "Xvfb" not in script or "husk_env()" not in script or "stage=x11-ready" not in script:
        raise ValueError("Review launcher changes")
    return script.encode()


def synthetic():
    # No game libraries. The linker-only import stubs never enter the APK.
    clang = LLVM / "clang.exe"
    linker = LLVM / "ld.lld.exe"
    start = [clang, "--target=x86_64-linux-gnu", "-nostdlib", "-fno-stack-protector",
             "-fno-builtin", "-ffreestanding", "-O1", "-fPIC", "-c"]
    base = [linker, "-m", "elf_x86_64", "--no-as-needed", "--build-id=none"]
    stubs = {
        "libz.so.1": [], "libresolv.so.2": [], "libuuid.so.1": ["uuid_unparse_lower"],
        "libc.so.6": ["_exit", "write"], "ld-linux-x86-64.so.2": ["__tls_get_addr"],
        "libasound.so.2": ["snd_asoundlib_version"], "libm.so.6": [], "libGL.so.1": [],
    }
    for name, functions in stubs.items():
        (WORK / "imports.c").write_text("".join("void " + f + "(void){}\n" for f in functions))
        run(*start, "imports.c", "-o", "imports.o")
        run(*base, "-shared", "-soname", name, "imports.o", "-o", name)
    for flag, name, deps in [
        ("CHECK_TLS", "liblab-tls.so", ["libz.so.1", "libresolv.so.2", "libuuid.so.1",
                                       "libm.so.6", "libc.so.6", "ld-linux-x86-64.so.2"]),
        ("CHECK_AUDIO", "liblab-audio.so", ["libasound.so.2", "libc.so.6"]),
    ]:
        run(*start, "-D" + flag, SRC / "guest.c", "-o", "guest.o")
        run(*base, "-shared", "-z", "defs", "-soname", name, "guest.o", *deps, "-o", name)
    run(*start, SRC / "guest.c", "-o", "entry.o")
    run(*base, "-e", "_start", "--dynamic-linker=/lib64/ld-linux-x86-64.so.2", "entry.o",
        "libGL.so.1", "liblab-audio.so", "liblab-tls.so", "libc.so.6", "-o", "diagnosis.x86_64")
    return {f"guest/{f}": (WORK / f).read_bytes()
            for f in ("liblab-tls.so", "liblab-audio.so", "diagnosis.x86_64")}


def dependencies(body):
    elf = ELFFile(BytesIO(body))
    if elf["e_machine"] != "EM_AARCH64":
        raise ValueError("Unexpected runtime ABI")
    dyn = elf.get_section_by_name(".dynamic")
    return [t.needed for t in dyn.iter_tags("DT_NEEDED")] if dyn else []


def runtime(apk):
    # Match the search order of steam-desktop.sh, and dereference only links in that archive.
    dirs = ["", "x11-test/lib/", "ui-libs/lib/", "media-libs/lib/", "software-gl/lib/",
            "shell-tools/lib/", "desktop-utils/lib/"]
    names = sorted(n for n in apk.namelist() if re.fullmatch(r"assets/steam-runtime-base/runtime-\d+\.tar\.zst\.part", n))
    data, links = {}, json.loads(apk.read("assets/steam-runtime-1.json"))["links"]
    contents = BytesIO(b"".join(apk.read(n) for n in names))
    with tarfile.open(fileobj=contents, mode="r|zst") as archive:
        for entry in archive:
            name = entry.name
            if entry.issym():
                links[name] = entry.linkname
            elif entry.isfile() and (name.startswith(("guest-libs/lib/", "x11-test/", "shell-tools/usr/bin/bash", ".pabox-library-data/"))
                    or str(PurePosixPath(name).parent) in {d[:-1] or "." for d in dirs}):
                if entry.size < 40 * 1024 * 1024:
                    data[name] = archive.extractfile(entry).read()

    def get(name):
        for _ in range(10):
            if name in data:
                return data[name]
            if name not in links:
                return None
            name = posixpath.normpath(posixpath.join(posixpath.dirname(name), links[name]))
        raise ValueError("Link loop")

    output = {"runtime/bin/sh": data["shell-tools/usr/bin/bash"]}
    with tarfile.open(fileobj=BytesIO(apk.read("assets/husk-0.0.46.tar.xz")), mode="r:xz") as bundle:
        for entry in bundle:
            if not entry.isfile() or "/" in entry.name:
                raise ValueError("Invalid Husk asset")
            output["runtime/husk-0.0.46/" + entry.name] = bundle.extractfile(entry).read()
    queue = deque(["ld-linux-aarch64.so.1", "libz.so.1", "libuuid.so.1", "libasound.so.2",
                   "libresolv.so.2", "libm.so.6", "libpthread.so.0", "libdl.so.2", "libbsd.so.0",
                   "librt.so.1", "libgcc_s.so.1", "libstdc++.so.6", "libutil.so.1"])
    queue.extend(dependencies(output["runtime/bin/sh"]))
    for name in ("x11-test/usr/bin/Xvfb", "x11-test/usr/bin/xkbcomp"):
        output["runtime/" + name] = data[name]
        queue.extend(dependencies(data[name]))
    for name in ("ld-linux-aarch64.so.1", "libc.so.6", "libpridroid_worker_egl.so"):
        body = apk.read("assets/steam-worker-v6/" + name)
        output["worker/" + name] = body
        queue.extend(dependencies(body))
    for name in sorted(set(data) | set(links)):
        if name.startswith("x11-test/usr/share/"):
            blob = get(name)
            if blob is not None:
                output["runtime/" + name] = blob
    while queue:
        name = queue.popleft()
        key = "runtime/" + name
        if key in output:
            continue
        if "/" in name:
            raise ValueError(name)
        for folder in dirs:
            body = get(folder + name)
            if body is not None:
                break
        if not body:
            raise FileNotFoundError("Missing ARM dependency " + name)
        output[key] = body
        queue.extend(dependencies(body))
    with tarfile.open(fileobj=BytesIO(apk.read("assets/fex-runtime-v1.tar.zst")), mode="r|zst") as bundle:
        for entry in bundle:
            if entry.isfile():
                output["fex/" + entry.name] = bundle.extractfile(entry).read()
    # Resolve the x86 dependencies separately from the ARM64 host libraries.
    for name in data.keys() | links.keys():
        if name.startswith("guest-libs/lib/") and ".so" in name:
            blob = get(name)
            if blob:
                output["guest/" + PurePosixPath(name).name] = blob
    return output


def guest_closure(files):
    selected = {k: v for k, v in files.items() if not k.startswith("guest/") or
                k in ("guest/liblab-tls.so", "guest/liblab-audio.so", "guest/diagnosis.x86_64",
                      "guest/ld-linux-x86-64.so.2")}
    todo = deque(k for k in selected if k.startswith(("game/", "guest/", "fex/x64/")))
    seen = set()
    while todo:
        key = todo.popleft()
        if key in seen:
            continue
        seen.add(key)
        elf = ELFFile(BytesIO(selected[key]))
        if elf["e_machine"] != "EM_X86_64":
            raise ValueError("Unexpected guest ABI: " + key)
        for tag in elf.get_section_by_name(".dynamic").iter_tags("DT_NEEDED"):
            # FexRuntime and probe.sh symlink both GL names to the same thunk.
            name = "libGL.so.1" if tag.needed == "libOpenGL.so.0" else tag.needed
            dep = next((d + name for d in ("fex/x64/", "game/lib64/", "guest/", "compat/")
                        if d + name in files), None)
            if not dep:
                raise ValueError("Missing x86 dependency " + name)
            selected[dep] = files[dep]
            todo.append(dep)
    return selected


def package(apk, tag, payload, libraries, *, extra_native=None):
    # Use only the Android development key. Never touch the PABox release keystore.
    development_key = Path.home() / ".android/debug.keystore"
    if not development_key.exists():
        raise FileNotFoundError("Build an Android debug package once before running this script")
    run(TOOLS / "aapt2.exe", "link", "-I", JAR, "--manifest", SRC / "AndroidManifest.xml",
        "-o", "empty.apk")
    with ZipFile(WORK / "lab.zip", "w", ZIP_DEFLATED, compresslevel=6) as inner:
        for name, data in payload.items():
            if ".." in PurePosixPath(name).parts or name.startswith("/"):
                raise ValueError("Invalid file in lab payload")
            inner.writestr(name, data)
    with ZipFile(WORK / "empty.apk", "a") as z:
        z.write(WORK / "classes.dex", "classes.dex", ZIP_STORED)
        z.write(WORK / "lab.zip", "assets/lab.zip", ZIP_STORED)
        for entry in libraries:
            z.writestr(NATIVE + entry, apk.read(NATIVE + entry), ZIP_DEFLATED)
        for name, data in (extra_native or {}).items():
            if not re.fullmatch(r"lib[\w-]+\.so", name):
                raise ValueError("Invalid test library name")
            z.writestr(NATIVE + name, data, ZIP_DEFLATED)
        for entry in apk.namelist():
            if not entry.startswith("assets/licenses/") or entry.endswith("/"):
                continue
            if tag != "HuskStart" or any(part in entry for part in ("husk-", "glibc-", "bash-", "ncurses-")):
                z.writestr(entry, apk.read(entry), ZIP_DEFLATED)
    run(TOOLS / "zipalign.exe", "-f", "-P", "16", "4", "empty.apk", "aligned.apk")
    out = OUT / ("PABox-" + tag + ".apk")
    run(TOOLS / "apksigner.bat", "sign", "--ks", development_key,
        "--ks-key-alias", "androiddebugkey", "--ks-pass", "pass:android",
        "--key-pass", "pass:android", "--out", out, "aligned.apk")
    run(TOOLS / "apksigner.bat", "verify", out)
    print(f"Ready: {out.name} ({out.stat().st_size:,} bytes)")


def private_files(apk):
    # Explicit opt-in. Extract solely the packaged ELF and its own four dependencies.
    wanted = {"PrisonArchitect.x86_64", "lib64/libpops_api.so", "lib64/libSDL2-2.0.so.0",
              "lib64/libsndio.so.6.1", "lib64/libsteam_api.so"}
    files = {}
    with apk.open("assets/steam-game/game.tar.zst.part") as stream:
        with tarfile.open(fileobj=stream, mode="r|zst") as tar:
            for item in tar:
                name = item.name.removeprefix("./")
                if name in wanted and item.isfile():
                    files["game/" + name] = tar.extractfile(item).read()
    if len(files) != len(wanted):
        raise ValueError("Incomplete private ELF fixture")
    files["game/game-touch-state.so"] = apk.read("assets/game-touch-state-x86_64.so")
    with tarfile.open(fileobj=BytesIO(apk.read("assets/bundles/libs.tar.xz")), mode="r:xz") as tar:
        for entry in tar:
            if entry.isfile() and entry.name.startswith("linux-x86_64/"):
                files["compat/" + PurePosixPath(entry.name).name] = tar.extractfile(entry).read()
    return files


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--apk", type=Path, default=ROOT / "app/build/outputs/apk/release/PABox-release.apk")
    p.add_argument("--private-loader", action="store_true", help="Also prepare the private pre-entry package")
    args = p.parse_args()
    WORK.mkdir(parents=True, exist_ok=True)
    (WORK / "classes").mkdir(exist_ok=True)
    run(JAVA / "javac.exe", "-encoding", "UTF-8", "--release", "11", "-classpath", JAR,
        "-d", "classes", SRC / "BootProbe.java", SRC / "ProbeActivity.java")
    run(TOOLS / "d8.bat", "--min-api", "30", "--lib", JAR, "--output", WORK,
        *sorted((WORK / "classes/com/youfeng/pabox/lab").glob("*.class")))
    with ZipFile(args.apk) as apk:
        files = {"probe.sh": shell(apk)}
        bundle = runtime(apk)
        files.update({k: v for k, v in bundle.items() if k.startswith(("runtime/husk-", "runtime/bin/sh", "runtime/libtinfo."))})
        package(apk, "HuskStart", files, HUSK)
        files.update(synthetic())
        files.update(bundle)
        package(apk, "Probe", guest_closure(files), HUSK + WORKER)
        if args.private_loader:
            files.update(private_files(apk))
            package(apk, "Loader", guest_closure(files), HUSK + WORKER)


if __name__ == "__main__":
    main()
