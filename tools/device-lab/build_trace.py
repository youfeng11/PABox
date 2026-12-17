"""Relink the exact PABox Box64 objects for a lab-only diagnostic pass (no upstream writes)."""
import argparse
import os
from pathlib import Path
import re
import subprocess
from elftools.elf.elffile import ELFFile

SRC = Path(__file__).resolve().parent
ROOT = SRC.parents[1]
OUT = ROOT / "_device-lab"
DIR = OUT / "work/trace"
LLVM = Path(os.environ["ANDROID_HOME"]) / "ndk/27.0.12077973/toolchains/llvm/prebuilt/windows-x86_64/bin"
WRAP = ["sigaction", "NewLibrary", "LoadNeededLibs", "RelocateElf", "RelocateElfPlt",
        "RunElfInit", "RunDeferredElfInit", "RefreshElfTLS"]


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--engine", type=Path, required=True, help="Existing CMake/Ninja Box64 build")
    p.add_argument("--sysroot", type=Path, required=True, help="GNU Linux arm64 sysroot")
    p.add_argument("--source", type=Path, required=True, help="Corresponding Box64 source")
    a = p.parse_args()
    DIR.mkdir(parents=True, exist_ok=True)
    sym = OUT / "symbols"
    sym.mkdir(exist_ok=True)
    root = a.sysroot.resolve().as_posix()
    cmd = [LLVM / "clang.exe", "--target=aarch64-linux-gnu", "--sysroot=" + root,
           "--gcc-toolchain=" + root + "/usr", "-isystem", root + "/usr/include/aarch64-linux-gnu",
           "-mno-outline-atomics", "-O3", "-DNDEBUG"]
    base = a.engine.resolve()
    line = next(l for l in (base / "build.ninja").read_text().splitlines() if l.startswith("build box64: "))
    objects = line.split(" | ", 1)[0].split()[3:]
    if len(objects) < 100 or not all(re.fullmatch(r"CMakeFiles/[\w./+-]+\.o", s) and ".." not in s
                                     and (base / s).is_file() for s in objects):
        raise ValueError("Requires a complete matching build of PABox's pinned Box64")
    args = DIR / "objects.rsp"
    args.write_text("\n".join(objects) + "\n", encoding="utf-8")
    link = cmd + ["-fuse-ld=lld", "--rtlib=libgcc", "-static-libgcc", "-no-pie",
                  "-Wl,--export-dynamic", "-rdynamic", "-Wl,--no-as-needed",
                  "-lc", "-lm", "-ldl", "-lrt", "-lpthread", "-lresolv", "-lutil",
                  "-Wl,--as-needed", "-pthread", "-Xlinker", "--image-base=0x34800000",
                  "@" + args.as_posix(), "-lc", "-lm", "-ldl", "-lpthread", "-lresolv",
                  "-lutil", "-lc", "libdynarec.a", "-lm", "-ldl", "-lpthread", "-lresolv", "-lutil"]

    def execute(c):
        subprocess.run([str(s) for s in c], cwd=base, check=True)

    plain = sym / "libpabox_box64.so"
    execute(link + ["-o", plain])
    check = DIR / "baseline.so"
    strip = [LLVM / "llvm-strip.exe", "--strip-unneeded"]
    execute(strip + ["-o", check, plain])
    packaged = ROOT / "gamepatch/src/main/jniLibs/arm64-v8a/libpabox_box64.so"
    if check.read_bytes() != packaged.read_bytes():
        raise ValueError("Relinked ELF differs from PABox. Do not use these symbols.")
    print("Matched the entire stripped baseline ELF.")
    diag = sym / "libpabox_box64_lab.so"
    obj = DIR / "lab-trace.o"
    execute(cmd + ["-I", a.source.resolve() / "src/include", "-c", SRC / "trace.c", "-o", obj])
    execute(link + [obj, *["-Wl,--wrap=" + name for name in WRAP], "-o", diag])
    with diag.open("rb") as fd:
        elf = ELFFile(fd)
        table = elf.get_section_by_name(".symtab")
        for name in WRAP:
            if not table.get_symbol_by_name("__wrap_" + name):
                raise ValueError("Missing lab symbol: " + name)
    target = DIR / "arm64-v8a/libpabox_box64_lab.so"
    target.parent.mkdir(exist_ok=True)
    execute(strip + ["-o", target, diag])
    entry = DIR / "loader.o"
    execute(cmd + ["-I", a.source.resolve() / "src/include", "-c", SRC / "loader.c", "-o", entry])
    loader = sym / "libpabox_box64_loader.so"
    detail = DIR / "trace-detail.o"
    execute(cmd + ["-I", a.source.resolve() / "src/include", "-DLAB_DETAIL", "-c", SRC / "trace.c", "-o", detail])
    functions = WRAP + ["emulate", "FileIsX64ELF", "FileExist", "box_realpath", "LoadAndCheckElfHeader",
                        "CalcLoadAddr", "AllocLoadElfMemory", "isElfHasNeededVer", "AddElfHeader",
                        "loadProtectionFromMap", "find47bitBlockElf", "InternalMmap", "setProtection_elf",
                        "ElfAttachLib"]
    execute(link + [detail, entry, *["-Wl,--wrap=" + name for name in functions], "-o", loader])
    verify = subprocess.check_output([LLVM / "llvm-objdump.exe", "--disassemble-symbols=main",
                                     loader], text=True)
    if "<__wrap_emulate>" not in verify or "<emulate>" in verify:
        raise RuntimeError("Unsafe loader probe: the entry point was not redirected")
    execute(strip + ["-o", target.with_name(loader.name), loader])
    print("Prepared trace and pre-entry variants and matching symbols")


if __name__ == "__main__":
    main()
