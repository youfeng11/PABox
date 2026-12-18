"""Build or verify PABox's pinned Husk binaries. Python 3.14+, Git, Rust and NDK r29."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import posixpath
import shutil
import subprocess
import sys
import runpy
import tempfile
import urllib.request

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
CONFIG = HERE / "husk/build.json"
RECEIPT = "husk-build.json"
NAMES = ("libpabox_husk.so", "libpabox_husk_steam.so", "libpabox_game_ipc.so")
DEFAULT_OUTPUT = ROOT / "app/src/main/jniLibs/arm64-v8a"


def digest(path):
    with Path(path).open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def inputs():
    paths = [CONFIG, Path(__file__), HERE / "build-husk-loader.py", HERE / "pack-runtime.py", HERE / "game-ipc.rs",
             HERE / "pabox-husk.rs", HERE / "desktop/husk-steam.c",
             HERE.parent / "box64-aot/steam_futex.h", *sorted((HERE / "husk").glob("*.patch"))]
    return {p.relative_to(ROOT).as_posix(): digest(p) for p in paths}


def verify(output):
    record = json.loads((output / RECEIPT).read_text(encoding="utf-8"))
    if record.get("schema") != 1 or record.get("inputs") != inputs():
        raise ValueError("Husk sources changed. Run prepare-husk.py --build before packaging.")
    if set(record.get("outputs", {})) != set(NAMES):
        raise ValueError("Incomplete Husk build record")
    for name in NAMES:
        if digest(output / name) != record["outputs"][name]:
            raise ValueError(f"Husk binary differs from its build record: {name}")
    print("Husk source and binary build record verified")


def download(item, cache, local=None):
    target = cache / item["file"]
    for candidate in (local, target):
        if candidate and candidate.is_file() and candidate.stat().st_size == item["size"] and digest(candidate) == item["sha256"]:
            return candidate
    urls = [item["url"]]
    if item["url"].startswith("https://github.com/"):
        urls.insert(0, "https://gh-proxy.com/" + item["url"])
    errors = []
    temp = target.with_suffix(target.suffix + ".part")
    for url in urls:
        try:
            with urllib.request.urlopen(url, timeout=60) as src, temp.open("wb") as dst:
                shutil.copyfileobj(src, dst)
            if temp.stat().st_size != item["size"] or digest(temp) != item["sha256"]:
                raise ValueError("Downloaded file does not match the pinned input")
            temp.replace(target)
            return target
        except (OSError, ValueError) as e:
            errors.append(type(e).__name__)
            temp.unlink(missing_ok=True)
    raise RuntimeError(f"Could not fetch {item['file']}: {', '.join(errors)}")


def sysroot(packages, destination):
    # No package scripts or archive links are executed. Only development files are needed.
    links = {}
    archive_tools = runpy.run_path(str(HERE / "pack-runtime.py"))
    for package in packages:
        member, data = next((name, data) for name, data in archive_tools["ar_members"](package)
                            if name.startswith("data.tar."))
        with archive_tools["tar_stream"](member, data) as archive:
            for entry in archive:
                name = Path(entry.name)
                if entry.issym() and entry.name.removeprefix("./").startswith("usr/include/"):
                    alias = posixpath.normpath(posixpath.join(posixpath.dirname(entry.name), entry.linkname))
                    if alias.startswith("/") or ".." in Path(alias).parts:
                        raise ValueError("Unsafe development header link")
                    links[destination / name] = destination / alias
                if entry.isfile():
                    if name.is_absolute() or ".." in name.parts:
                        raise ValueError("Unsafe sysroot path")
                    target = destination / name
                    target.parent.mkdir(parents=True, exist_ok=True)
                    with archive.extractfile(entry) as src, target.open("wb") as dst:
                        shutil.copyfileobj(src, dst)

    # Debian ships Linux UAPI headers through relative links. Copy their verified
    # target contents so the same development tree works on Windows and Linux.
    while links:
        resolved = [p for p, source in links.items() if source.is_file()]
        if not resolved:
            raise ValueError("Unresolved development header link")
        for path in resolved:
            path.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(links.pop(path), path)


def build(args):
    config = json.loads(CONFIG.read_text(encoding="utf-8"))
    expected = inputs()
    key = hashlib.sha256(json.dumps(expected, sort_keys=True).encode()).hexdigest()
    cache = args.cache.resolve()
    cache.mkdir(parents=True, exist_ok=True)
    product = cache / f"{platform.system()}-{platform.machine()}-{key}"
    args.output.mkdir(parents=True, exist_ok=True)
    try:
        if args.force:
            raise ValueError("Forced rebuild")
        verify(product)
    except (OSError, ValueError):
        rust = subprocess.check_output(["rustc", "--version"], text=True).strip()
        if rust.split()[1] != config["rust"]:
            raise ValueError(f"Use Rust {config['rust']}, found {rust}")
        llvm = args.llvm
        if llvm is None:
            ndk = os.environ.get("ANDROID_NDK_HOME") or os.environ.get("NDK_HOME")
            if not ndk:
                raise ValueError("Supply --llvm or ANDROID_NDK_HOME")
            llvm = next((Path(ndk) / "toolchains/llvm/prebuilt").glob("*/bin"))
        llvm = llvm.resolve()
        revision = llvm.parents[4] / "source.properties"
        if not revision.is_file() or config["ndk"] not in revision.read_text():
            raise ValueError("Unexpected Android NDK revision")
        archive = download(config["source"], cache, args.source)
        packages = [download(p, cache, args.packages / p["file"] if args.packages else None)
                    for p in config["sysroot"]]
        with tempfile.TemporaryDirectory(prefix="build-", dir=cache) as tmp:
            work = Path(tmp)
            gnu = work / "sysroot"
            sysroot(packages, gnu)
            out = work / "native"
            out.mkdir()
            subprocess.run([sys.executable, HERE / "build-husk-loader.py", "--source", archive,
                            "--llvm", llvm, "--sysroot", gnu, "--output", out / NAMES[0]], check=True)
            if inputs() != expected:
                raise ValueError("Sources changed while building Husk")
            record = dict(schema=1, inputs=expected, outputs={n: digest(out / n) for n in NAMES},
                          rust=rust, ndk=config["ndk"])
            (out / RECEIPT).write_text(json.dumps(record, indent=2) + "\n", encoding="utf-8", newline="\n")
            product.mkdir(exist_ok=True)
            for name in (*NAMES, RECEIPT):
                shutil.copyfile(out / name, product / name)
    verify(product)
    # Publish the record last. An interrupted copy fails verification on the next build.
    for name in (*NAMES, RECEIPT):
        source = product / name
        target = args.output / name
        if not target.is_file() or source.read_bytes() != target.read_bytes():
            shutil.copyfile(source, target)
    verify(args.output)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    mode = p.add_mutually_exclusive_group(required=True)
    mode.add_argument("--build", action="store_true")
    mode.add_argument("--check", action="store_true")
    p.add_argument("--cache", type=Path, default=ROOT / "build/husk")
    p.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    p.add_argument("--llvm", type=Path)
    p.add_argument("--source", type=Path, help="Optional local pinned source archive")
    p.add_argument("--packages", type=Path, help="Optional local directory of pinned Debian packages")
    p.add_argument("--force", action="store_true")
    args = p.parse_args()
    if args.check:
        verify(args.output)
    else:
        build(args)


if __name__ == "__main__":
    main()
