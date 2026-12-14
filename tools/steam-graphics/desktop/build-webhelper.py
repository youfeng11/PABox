"""Build the WebHelper subprocess launcher and its GNU GLX-to-GLES adapter."""
import argparse
from pathlib import Path
import runpy
import shutil

HERE = Path(__file__).resolve().parent
WORKER = HERE.parent / "glibc-worker"
sdk = runpy.run_path(str(WORKER / "build-worker.py"))
run = sdk["command"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", required=True, type=Path)
    parser.add_argument("--sysroot", required=True, type=Path)
    parser.add_argument("--build", type=Path, default=Path("build/webhelper-gles"))
    parser.add_argument("--bundle", action="store_true")
    args = parser.parse_args()
    build = args.build.resolve()
    build.mkdir(parents=True, exist_ok=True)
    cache = build.parent / "glibc-worker-sdk"
    cache.mkdir(exist_ok=True)
    sdk["prepare_sdk"](sdk["sdk_archive"](cache), build)
    llvm = next(p for p in (args.ndk / "toolchains/llvm/prebuilt").iterdir() if (p / "sysroot").is_dir())
    clang = llvm / "bin/clang"
    if not clang.exists():
        clang = clang.with_suffix(".exe")
    headers = llvm / "sysroot/usr/include"
    runpy.run_path(str(WORKER / "generate-dispatch.py"))["generate"](headers, build)
    common = ["-O2", "-Wall", "-Wextra", "-Werror", "-I", WORKER, "-I", build,
              "-fuse-ld=lld", "-Wl,-z,max-page-size=16384", "-Wl,-z,defs", "-s"]
    host = build / "libpabox_web_host.so"
    guest = build / "libpabox_web_gl.so"
    run([clang, "--target=aarch64-linux-android30", "-DPABOX_WEBHELPER", *common, HERE / "webhelper-host.c",
         build / "graphics-android.c", WORKER / "gpu-buffer.c", WORKER / "gpu-buffer-wire.c",
         build / "libglibc_worker_domains.a", build / "libglibc_worker_core.a",
         "-lEGL", "-lGLESv3", "-landroid", "-ldl", "-o", host])
    include = build / "gnu-headers"
    for name in ("EGL", "GLES2", "GLES3", "KHR"):
        shutil.copytree(headers / name, include / name, dirs_exist_ok=True)
    libs = args.sysroot / "usr/lib/aarch64-linux-gnu"
    run([clang, "--target=aarch64-linux-gnu", f"--sysroot={args.sysroot}", *common,
         "-isystem", args.sysroot / "usr/include/aarch64-linux-gnu", "-isystem", include,
         "-idirafter", headers / "aarch64-linux-android", "-DANDROID", "-DPABOX_WEBHELPER",
         "-ffixed-x18", "-fPIC", "-shared", "-nostdlib", "-Wl,-Bsymbolic-functions,-soname,libGL.so.1",
         build / "graphics-guest.c", WORKER / "mobileglues-glx.c", next(libs.glob("libX11.so.6.*")),
         libs / "libc.so.6", libs / "libc_nonshared.a", libs / "ld-linux-aarch64.so.1", "-o", guest])
    launch = build / "libpabox_web_launch.so"
    run([clang, "--target=aarch64-linux-gnu", f"--sysroot={args.sysroot}", *common,
         "-isystem", args.sysroot / "usr/include/aarch64-linux-gnu",
         "-idirafter", headers / "aarch64-linux-android", "-ffixed-x18", "-fPIC", "-shared",
         "-nostdlib", "-Wl,-soname,libpabox_web_launch.so",
         HERE / "webhelper-launch.c", libs / "libc.so.6", "-o", launch])
    if args.bundle:
        for file in (host, guest, launch):
            shutil.copyfile(file, HERE.parents[2] / "app/src/main/jniLibs/arm64-v8a" / file.name)


if __name__ == "__main__":
    main()
