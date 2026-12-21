"""Build the PABox ARM64 GLX and Android graphics bridge."""
import argparse
import hashlib
import runpy
from pathlib import Path
import shutil
import subprocess
import tarfile
import urllib.request

VERSION = "v0.1.4"
SDK_FILE = "glibc-worker-android-arm64-v8a.tar.gz"
SDK_SHA256 = "6ba94b73f9ddcdd39f11bfec5af20e4f809eed736bebf2957cd24a11c56e2f13"
SDK_URL = f"https://github.com/Eurya0x13/glibc-worker/releases/download/{VERSION}/{SDK_FILE}"
SOURCE = Path(__file__).resolve().parent


def command(args, **kwargs):
    return subprocess.run([str(arg) for arg in args], timeout=180, check=True, **kwargs)


def checksum(path):
    with path.open("rb") as handle:
        return hashlib.file_digest(handle, "sha256").hexdigest()


def sdk_archive(cache):
    package = cache / SDK_FILE
    if not package.is_file() or checksum(package) != SDK_SHA256:
        partial = cache / f"{SDK_FILE}.partial"
        request = urllib.request.Request(SDK_URL, headers={"User-Agent": "PABox-build"})
        with urllib.request.urlopen(request, timeout=40) as response, partial.open("wb") as out:
            while chunk := response.read(1024 * 1024):
                out.write(chunk)
        if checksum(partial) != SDK_SHA256:
            partial.unlink()
            raise ValueError(f"Unexpected SHA-256 for {SDK_FILE}")
        partial.replace(package)
    return package


def prepare_sdk(package, build):
    prefix = "prefixes/core/"
    files = {
        "borrowed/libguest_loader.so": "ld-linux-aarch64.so.1",
        "borrowed/libguest_libc.so": "libc.so.6",
        prefix + "lib/libglibc_worker_core.a": "libglibc_worker_core.a",
        prefix + "lib/libglibc_worker_domains.a": "libglibc_worker_domains.a",
        prefix + "include/glibc-worker/core/domain_context.h": "domain_context.h",
        prefix + "include/glibc-worker/core/loader_image.h": "loader_image.h",
    }
    with tarfile.open(package) as archive:
        for source, target in files.items():
            with archive.extractfile(source) as data:
                (build / target).write_bytes(data.read())


def compile_bridge(ndk, sysroot, build, desktop_headers, sfpew):
    llvm = ndk / "toolchains/llvm/prebuilt"
    llvm = next(directory for directory in llvm.iterdir() if (directory / "sysroot").is_dir())
    bin_dir = llvm / "bin"
    clang = bin_dir / ("clang.exe" if (bin_dir / "clang.exe").is_file() else "clang")
    ndk_headers = llvm / "sysroot/usr/include"
    runpy.run_path(str(SOURCE / "generate-dispatch.py"))["generate"](ndk_headers, build, desktop_headers)

    common = ["-O2", "-Wall", "-Wextra", "-Werror", "-I", SOURCE, "-I", build]
    link = ["-fuse-ld=lld", "-Wl,-z,max-page-size=16384"]
    common += ["-I", desktop_headers]
    # SFPEW uses initial-exec TLS, which Bionic requires at executable startup.
    host_libraries = ["-Wl,-rpath,$ORIGIN", "-Wl,--no-as-needed", sfpew, "-Wl,--as-needed"]
    command([clang, "--target=aarch64-linux-android30", *common, *link,
             SOURCE / "worker-host.c", SOURCE / "vulkan-window.c", SOURCE / "gpu-buffer.c", SOURCE / "gpu-buffer-wire.c",
             build / "graphics-android.c",
             build / "libglibc_worker_domains.a", build / "libglibc_worker_core.a",
             "-lEGL", "-lGLESv3", "-landroid", "-lmediandk", "-ldl", *host_libraries, "-o", build / "worker-host"])
    include = build / "gnu-headers"
    include.mkdir(exist_ok=True)
    # Copy graphics headers only. GNU sources must still see GNU libc headers.
    for module in ("EGL", "GLES2", "GLES3", "KHR"):
        shutil.copytree(ndk_headers / module, include / module, dirs_exist_ok=True)
    gnu = [clang, "--target=aarch64-linux-gnu", f"--sysroot={sysroot}",
           "-isystem", sysroot / "usr/include/aarch64-linux-gnu",
           "-isystem", include, "-DANDROID", "-ffixed-x18", *common]
    if not (sysroot / "usr/include/aarch64-linux-gnu/asm/errno.h").is_file():
        gnu += ["-idirafter", ndk_headers / "aarch64-linux-android"]
    gnu_libs = sysroot / "usr/lib/aarch64-linux-gnu"
    glibc = [gnu_libs / "libc.so.6", gnu_libs / "libc_nonshared.a",
             gnu_libs / "ld-linux-aarch64.so.1"]
    x11 = next(gnu_libs.glob("libX11.so.6.*"))
    command([*gnu, *link, "-fPIC", "-shared", "-nostdlib", "-Wl,--no-undefined",
             "-Wl,-soname,libpridroid_worker_egl.so", build / "graphics-guest.c",
             SOURCE / "mobileglues-glx.c", x11, *glibc, "-o", build / "libpridroid_worker_egl.so"])


def package_worker(build, native_backends):
    repo = SOURCE.parents[2]
    android_libraries = repo / "app/src/main/jniLibs/arm64-v8a"
    assets = repo / "app/src/main/assets/steam-worker-v6"

    android_libraries.mkdir(parents=True, exist_ok=True)
    assets.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(build / "worker-host", android_libraries / "libpridroid_worker_egl_host.so")
    for name in ("ld-linux-aarch64.so.1", "libc.so.6", "libpridroid_worker_egl.so"):
        shutil.copyfile(build / name, assets / name)
    for library in native_backends:
        target = android_libraries / library.name
        if library.resolve() != target.resolve():
            shutil.copyfile(library, target)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", required=True, type=Path, help="Android NDK directory")
    parser.add_argument("--sysroot", required=True, type=Path, help="Debian ARM64 development sysroot")
    parser.add_argument("--desktop-gl-headers", required=True, type=Path,
                        help="SimpleFPEWrapper include directory")
    parser.add_argument("--mobileglues", required=True, type=Path, help="Android ARM64 libmobileglues.so")
    parser.add_argument("--sfpew", required=True, type=Path, help="Android ARM64 libSimpleFPEWrapper.so")
    parser.add_argument("--build", type=Path, default=Path("build/glibc-worker-sdk"))
    parser.add_argument("--bundle", action="store_true",
                        help="Refresh the APK graphics assets and Android libraries")
    args = parser.parse_args()

    build = args.build.resolve()
    build.mkdir(parents=True, exist_ok=True)
    prepare_sdk(sdk_archive(build), build)
    compile_bridge(args.ndk.resolve(), args.sysroot.resolve(), build,
                   args.desktop_gl_headers.resolve(), args.sfpew.resolve())
    if args.bundle:
        package_worker(build, (args.mobileglues.resolve(), args.sfpew.resolve()))


if __name__ == "__main__":
    main()
