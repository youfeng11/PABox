"""Build the PABox desktop loader from the upstream Husk 0.0.46 source release.

Uses the upstream ARM64 linker and nr-tools. All changes are made to an
isolated build tree. No checkout, Steam executable or worker SDK is modified.
"""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile

HERE = Path(__file__).resolve().parent
CRATES = ("path-shim", "runtime-core", "drm-shim", "v4l2-shim", "fd-identity", "rootcache-parse")
TARGET = "aarch64-unknown-linux-gnu"


def build_game_ipc(lib, dest):
    """Reuse only the file-backed SysV semaphore ABI in the separate game process."""
    source = lib.parent / "game-ipc.rs"
    source.write_text((HERE / "game-ipc.rs").read_text(encoding="utf-8"),
                      encoding="utf-8", newline="\n")
    subprocess.run(["rustc", "--edition", "2021", "--crate-type=cdylib", "--target", TARGET,
                    "-C", "linker=rust-lld", "-C", "panic=abort", "-C", "opt-level=s", "-C", "strip=symbols",
                    "-C", "link-arg=-z", "-C", "link-arg=max-page-size=65536",
                    "-C", "link-arg=-soname=libpabox_game_ipc.so", source.name,
                    "-o", dest.with_name("libpabox_game_ipc.so")], cwd=source.parent, check=True)


def build(src, llvm, dest):
    tree = src / "runtime"
    shim = tree / "crates/path-shim/src"
    # The path shim has no registry dependencies. Exclude unrelated desktop
    # programs, including nr-tools commands that require a Unix build host.
    meta = (tree / "Cargo.toml").read_text(encoding="utf-8").split("[workspace.package]", 1)[1]
    members = ", ".join(f'"crates/{c}"' for c in CRATES)
    (tree / "Cargo.toml").write_text(f'[workspace]\nresolver = "2"\nmembers = [{members}]\n[workspace.package]\n{meta}')
    tools = tree / "crates/nr-tools/src/main.rs"
    code = tools.read_text(encoding="utf-8")
    code = code[:code.index("mod libc_patch;")] + code[code.index("use std::fs;"):]
    code = code[:code.index('        "provision" =>')] + code[code.index('        "embed" =>'):]
    tools.write_text(code, encoding="utf-8", newline="\n")
    shutil.copyfile(HERE / "pabox-husk.rs", shim / "pabox.rs")
    # Apply the generic SysV fix to both runtimes. Android launch callbacks
    # and font access belong only to the desktop loader.
    def apply_patch(name):
        subprocess.run(["git", "apply", HERE / "husk" / name], cwd=tree, check=True,
                       env=dict(os.environ, GIT_CEILING_DIRECTORIES=str(src.resolve())))

    apply_patch("semaphore-pid.patch")
    apply_patch("ipc-module.patch")
    build_game_ipc(shim / "lib.rs", dest)
    apply_patch("desktop.patch")
    exe = ".exe" if os.name == "nt" else ""
    tool = tree / ("nr-tools" + exe)
    subprocess.run(["rustc", "--edition", "2021", "-O", tools, "-o", tool], cwd=tree, check=True)
    env = dict(os.environ, RUSTFLAGS="-C link-arg=-z -C link-arg=max-page-size=0x10000 "
               "-C link-arg=-z -C link-arg=separate-loadable-segments",
               CARGO_PROFILE_RELEASE_OPT_LEVEL="z", CARGO_PROFILE_RELEASE_LTO="fat",
               CARGO_PROFILE_RELEASE_CODEGEN_UNITS="1", CARGO_PROFILE_RELEASE_STRIP="symbols")
    subprocess.run(["cargo", "build", "--offline", "--release", "-p", "path-shim", "--target", TARGET],
                   cwd=tree, env=env, check=True)
    loader = src / "tools/loader"
    def run(*cmd):
        subprocess.run(cmd, cwd=loader, check=True)
    run(llvm / ("clang" + exe), "--target=aarch64-linux-gnu", "-c", "init-hook.S", "-o", "init-hook.o")
    run(llvm / ("llvm-objcopy" + exe), "-O", "binary", "init-hook.o", "init-hook.bin")
    run(tool, "scan-syscalls", "patch", "ld-noble2404-ld.so", "stage1.so", "--version", "2.35",
        "--expect", "set_robust_list=1", "--expect", "rseq=1")
    run(tool, "embed", tree / "target" / TARGET / "release/libpath_shim.so", "stage1.so", "init-hook.bin", dest)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--source", type=Path, required=True)
    p.add_argument("--llvm", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    p.add_argument("--sysroot", type=Path, required=True, help="PABox ARM64 glibc development sysroot")
    args = p.parse_args()
    dest = args.output.resolve()
    dest.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="pabox-husk-") as tmp:
        with tarfile.open(args.source) as archive:
            members = [m for m in archive if m.isfile() and m.name.startswith(
                ("Husk-0.0.46/runtime/", "Husk-0.0.46/tools/loader/")) and "/target/" not in m.name]
            archive.extractall(tmp, members=members, filter="data")
        build(Path(tmp) / "Husk-0.0.46", args.llvm.resolve(), dest)
    gnu = args.sysroot.resolve()
    clang = args.llvm.resolve() / ("clang.exe" if os.name == "nt" else "clang")
    subprocess.run([clang, "--target=aarch64-linux-gnu", f"--sysroot={gnu}", f"--gcc-toolchain={gnu / 'usr'}",
                    "-isystem", gnu / "usr/include/aarch64-linux-gnu", "-O2", "-fuse-ld=lld", "-Wall", "-Wextra",
                    "-Werror", "-mno-outline-atomics", "-ffixed-x18", "-fPIC", "-shared", "-nostdlib",
                    "-Wl,-z,defs,-z,max-page-size=65536,-soname,libpabox_husk_steam.so",
                    HERE / "desktop/husk-steam.c", gnu / "usr/lib/aarch64-linux-gnu/libc.so.6",
                    "-o", dest.with_name("libpabox_husk_steam.so")], check=True)


if __name__ == "__main__":
    main()
