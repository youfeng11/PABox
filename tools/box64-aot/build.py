"""Build the game-only Box64 executable from a clean, pinned upstream archive."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

REVISION = "e2345d735af36f7915ab861a55b489d69f2350c7"
HERE = Path(__file__).resolve().parent
OUTPUT = HERE.parents[1] / "gamepatch/src/main/jniLibs/arm64-v8a/libpabox_box64.so"


def prepare(upstream, work):
    archive = work / "box64.zip"
    subprocess.run(["git", "-C", upstream, "archive", "--format=zip", "-o", archive, REVISION],
                   check=True)
    return prepare_archive(archive, work)


def prepare_archive(archive, work):
    source = work / "source"
    with zipfile.ZipFile(archive) as checkout:
        checkout.extractall(source)
    # A parent PABox checkout must not affect which tree git apply writes to.
    subprocess.run(["git", "apply", HERE / "box64.patch"], cwd=source, check=True,
                   env=dict(os.environ, GIT_CEILING_DIRECTORIES=str(work)))
    for name in ("CMakeLists.txt", "src/main.c", "src/core.c", "src/dynarec/arm64/dynarec_arm64_00.c",
                 "src/dynarec/dynarec_native_pass.c", "src/mallochook.c", "src/librarian/library.c", "src/emu/x64syscall.c",
                 "src/wrapped/wrappedlibc.c", "src/wrapped/wrappedlibc_private.h"):
        path = source / name
        path.write_bytes(path.read_bytes().replace(b"\r\n", b"\n"))
    destination = source / "src/pabox"
    destination.mkdir()
    for name in ("activate.c", "entry.S", "pabox_aot.h", "regions.c", "loader_path.h", "steam_futex.h",
                 "android_compat.h", "android_compat.c"):
        shutil.copyfile(HERE / name, destination / name)
    (source / "src/git_head.h").write_text(f'#define GITREV "{REVISION[:7]}-pabox"\n')
    return source


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--box64", type=Path, required=True, help="Local upstream Git checkout")
    parser.add_argument("--llvm", type=Path, required=True, help="NDK host toolchain bin directory")
    parser.add_argument("--sysroot", type=Path, required=True, help="ARM64 Linux glibc sysroot")
    parser.add_argument("--output", type=Path, default=OUTPUT)
    parser.add_argument("--symbols", type=Path, help="Keep the matching unstripped Box64 ELF for llvm-addr2line")
    parser.add_argument("--jobs", type=int, default=6)
    args = parser.parse_args()
    if args.symbols and args.symbols.resolve() == args.output.resolve():
        parser.error("--symbols must not overwrite the packaged executable")
    # Keep Box64 build_info.c stable across rebuilds of this revision.
    os.environ.setdefault("SOURCE_DATE_EPOCH", "1797183080")
    os.environ["PYTHONUTF8"] = "1"
    llvm = args.llvm.resolve()
    root = args.sysroot.resolve()
    clang = llvm / ("clang.exe" if os.name == "nt" else "clang")
    if not clang.is_file() or not (root / "usr/include/aarch64-linux-gnu").is_dir():
        parser.error("Expected NDK clang and an ARM64 GNU/Linux sysroot")
    with tempfile.TemporaryDirectory(prefix="pa-") as folder:
        work = Path(folder)
        source = prepare(args.box64, work)
        build = work / "build"
        config = (HERE / "toolchain.cmake.in").read_text()
        toolchain = work / "toolchain.cmake"
        toolchain.write_text(config.replace("@CLANG@", clang.as_posix())
                             .replace("@SYSROOT@", root.as_posix()))
        subprocess.run([
            "cmake", "-S", source, "-B", build, "-G", "Ninja",
            f"-DCMAKE_TOOLCHAIN_FILE={toolchain.as_posix()}", "-DCMAKE_BUILD_TYPE=Release",
            "-DARM64=ON", "-DARM_DYNAREC=ON", "-DBOX32=OFF", "-DBOX32_BINFMT=OFF",
            "-DHAVE_TRACE=OFF", "-DNOGIT=ON", "-DBOX64_KDE_PROFILE_PLUGIN=OFF",
        ], check=True)
        subprocess.run(["cmake", "--build", build, "--target", "box64",
                        "--parallel", str(args.jobs)], check=True)
        binary = work / "libpabox_box64.so"
        subprocess.run([llvm / ("llvm-strip.exe" if os.name == "nt" else "llvm-strip"), "--strip-unneeded", "-o", binary, build / "box64"],
                       check=True)
        if b"PABox AOT active" not in binary.read_bytes():
            raise RuntimeError("Missing PABox game backend")
        args.output.parent.mkdir(parents=True, exist_ok=True)
        if args.symbols:
            args.symbols.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(build / "box64", args.symbols)
        shutil.copyfile(binary, args.output)


if __name__ == "__main__":
    main()
