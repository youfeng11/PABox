"""Build the APK's Linux runtime bundle from the SHA-256-pinned package manifest.

Requires Python 3.14, or an older Python with the zstandard package installed.
Only manifest-selected files are included. Steam client packages are left online.
The archive is written as zstd, which the app decodes with its bundled zstd-jni.
"""
import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
import hashlib
import io
import json
import posixpath
import re
import shutil
import tarfile
from pathlib import Path
import urllib.parse
import urllib.request

# GCC runtime packages reference the common copyright shipped in gcc-14-base.
GCC_COPYRIGHT = {
    "format": "deb", "files": [], "size": 49444,
    "url": "https://deb.debian.org/debian/pool/main/g/gcc-14/gcc-14-base_14.2.0-19_arm64.deb",
    "sha256": "34ee90679b018c0e64234747a4c4c0ae6b7f63541115037465a8627c2dfbc594",
}
GCC_COPYRIGHT_FILE = "gcc-14-base_14.2.0-19_arm64.txt"
PART_SIZE = 64 * 1024 * 1024
LIBRARY = re.compile(r"lib[A-Za-z0-9_+.-]+\.so(?:\.[A-Za-z0-9_+.-]+)?")


def sha(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def ar_members(path):
    with path.open("rb") as source:
        if source.read(8) != b"!<arch>\n":
            raise ValueError(f"Invalid Debian package: {path}")
        while header := source.read(60):
            if len(header) != 60 or header[58:] != b"`\n":
                raise ValueError("Invalid AR header")
            name = header[:16].strip().rstrip(b"/").decode("ascii")
            size = int(header[48:58])
            data = source.read(size)
            if size % 2:
                source.read(1)
            yield name, data


def tar_stream(name, data):
    source = io.BytesIO(data)
    if name.endswith((".zst", ".zstd")):
        try:
            from compression import zstd
            source = zstd.ZstdFile(source)
        except ImportError:
            import zstandard
            source = zstandard.ZstdDecompressor().stream_reader(source)
    return tarfile.open(fileobj=source, mode="r|*")


def package_archive(entry, cached, work):
    name = urllib.parse.unquote((entry.get("publicUrl") or entry["url"]).rsplit("/", 1)[-1])
    for candidate in [*cached.get(name, []), work / entry["sha256"]]:
        if candidate.is_file() and candidate.stat().st_size == entry["size"] and sha(candidate) == entry["sha256"]:
            return candidate
    origin = entry.get("publicUrl") or entry["url"]
    urls = [origin]
    if origin.startswith("https://deb.debian.org/"):
        urls.insert(0, origin.replace("https://deb.debian.org/", "https://mirrors.ustc.edu.cn/", 1))
    if origin.startswith("https://github.com/"):
        urls.insert(0, "https://gh-proxy.com/" + origin)
    output = work / entry["sha256"]
    partial = output.with_suffix(".part")
    failure = None
    for url in urls:
        try:
            with urllib.request.urlopen(url, timeout=30) as source, partial.open("wb") as target:
                shutil.copyfileobj(source, target)
            if partial.stat().st_size != entry["size"] or sha(partial) != entry["sha256"]:
                raise ValueError(f"Package checksum mismatch: {name}")
            partial.replace(output)
            return output
        except Exception as error:
            failure = error
    raise RuntimeError(f"Cannot retrieve {name}") from failure


def package_files(entry, path, blobs, licenses):
    wanted = defaultdict(list)
    for source, destination, mode in entry["files"]:
        wanted[source.removeprefix("./")].append((destination, mode))
    members = ar_members(path) if entry["format"] == "deb" else [("data.tar.zst", path.read_bytes())]
    selected = []
    copyrights = []
    control = ""
    for name, data in members:
        if not name.startswith(("control.tar", "data.tar")):
            continue
        with tar_stream(name, data) as archive:
            for member in archive:
                name = member.name.removeprefix("./")
                if name == "control" and member.isfile():
                    control = archive.extractfile(member).read().decode("utf-8", errors="replace")
                if name.endswith("/copyright") and member.isfile():
                    copyrights.append((name, archive.extractfile(member).read()))
                outputs = wanted.pop(name, None)
                if outputs is None:
                    continue
                if not member.isfile():
                    raise ValueError(f"Expected a regular file: {name}")
                content = archive.extractfile(member).read()
                digest = hashlib.sha256(content).hexdigest()
                blob = blobs / digest
                if not blob.exists():
                    blob.write_bytes(content)
                selected.extend((destination, mode, digest, len(content)) for destination, mode in outputs)
    if wanted:
        raise ValueError(f"Missing package files: {list(wanted)}")
    package = urllib.parse.unquote((entry.get("publicUrl") or entry["url"]).rsplit("/", 1)[-1])
    license_name = package.removesuffix(".deb") + ".txt"
    if copyrights:
        content = b"\n\n".join(name.encode() + b"\n" + text for name, text in sorted(copyrights))
        (licenses / license_name).write_bytes(content)
    elif "Source: gcc-14" in control:
        license_name = GCC_COPYRIGHT_FILE
    elif entry["format"] == "tar-zstd":
        license_name = "../steam-linux-runtime/NOTICE.txt"
    else:
        raise ValueError(f"Missing package copyright: {package}")
    return selected, {"archive": package, "url": entry.get("publicUrl") or entry["url"],
                      "sha256": entry["sha256"], "copyright": license_name, "control": control}


def add_file(archive, name, size, source=None, mode=0o644, target=None):
    item = tarfile.TarInfo(name)
    item.mode = mode
    if target is not None:
        item.type = tarfile.SYMTYPE
        item.linkname = target
        archive.addfile(item)
    else:
        item.size = size
        with source.open("rb") as content:
            archive.addfile(item, content)


def write_zstd(path, level, produce):
    """Write a zstd frame at `path`; `produce` receives the compressed stream."""
    try:
        from compression import zstd
    except ImportError:  # Python < 3.14
        import zstandard
        with path.open("wb") as raw, zstandard.ZstdCompressor(level=level).stream_writer(raw) as compressed:
            produce(compressed)
    else:
        with zstd.ZstdFile(path, "wb", level=level) as compressed:
            produce(compressed)


def pack(args):
    manifest_bytes = args.manifest.read_bytes()
    packages = [p for p in json.loads(manifest_bytes)["packages"] if p["format"] != "valve-zip"]
    for path in [args.work, args.output, args.licenses]:
        path.mkdir(parents=True, exist_ok=True)
    cached = defaultdict(list)
    for folder in args.cache:
        for pattern in ["*.deb", "*.zst"]:
            for path in folder.rglob(pattern):
                cached[path.name].append(path)
    with ThreadPoolExecutor(max_workers=6) as pool:
        archives = list(pool.map(lambda p: package_archive(p, cached, args.work), packages))
    print(f"Verified {len(archives)} source packages", flush=True)
    blobs = args.work / "blobs"
    blobs.mkdir(exist_ok=True)
    groups = defaultdict(list)
    gcc_archive = package_archive(GCC_COPYRIGHT, cached, args.work)
    _, gcc_source = package_files(GCC_COPYRIGHT, gcc_archive, blobs, args.licenses)
    sources = [gcc_source]
    for index, (entry, path) in enumerate(zip(packages, archives), 1):
        files, source = package_files(entry, path, blobs, args.licenses)
        sources.append(source)
        for destination, mode, digest, size in files:
            groups[(digest, mode, size)].append(destination)
        if index % 40 == 0:
            print(f"Extracted {index}/{len(packages)} packages", flush=True)
    regular, links = [], []
    for (digest, mode, size), names in groups.items():
        names.sort()
        if len(names) > 1 and all(LIBRARY.fullmatch(posixpath.basename(n)) for n in names):
            canonical = f".pabox-library-data/{digest}-{mode}/{posixpath.basename(names[0])}"
            regular.append((canonical, mode, digest, size))
            links.extend((n, posixpath.relpath(canonical, posixpath.dirname(n))) for n in names)
        else:
            regular.extend((n, mode, digest, size) for n in names)
    archive_path = args.work / "runtime.tar.zst"
    print(f"Compressing {len(regular)} files and {len(links)} shared-library links", flush=True)

    def write_archive(compressed):
        with tarfile.open(fileobj=compressed, mode="w|", format=tarfile.PAX_FORMAT) as archive:
            for name, mode, digest, size in sorted(regular):
                add_file(archive, name, size, blobs / digest, mode)
            for name, target in sorted(links):
                add_file(archive, name, 0, target=target)

    write_zstd(archive_path, args.level, write_archive)
    part_count = 0
    with archive_path.open("rb") as source:
        while content := source.read(PART_SIZE):
            (args.output / f"runtime-{part_count:03d}.tar.zst.part").write_bytes(content)
            part_count += 1
    for old in args.output.glob("runtime-*.part"):
        if not old.name.endswith(".tar.zst.part") or int(old.name.split("-")[1].split(".")[0]) >= part_count:
            old.unlink()
    manifest_key = hashlib.sha256(manifest_bytes).hexdigest()
    properties = (f"manifest={manifest_key}\ncompression=zstd\nlevel={args.level}\n"
                  f"parts={part_count}\nfiles={len(regular)}\nlinks={len(links)}\n"
                  f"archiveSize={archive_path.stat().st_size}\narchiveSha256={sha(archive_path)}\n"
                  "packages=" + " ".join(p["sha256"] for p in packages) + "\n")
    (args.output / "index.properties").write_text(properties, encoding="ascii", newline="\n")
    (args.licenses / "packages.json").write_text(json.dumps(sources, indent=2) + "\n", encoding="utf-8")
    print(f"Packed {archive_path.stat().st_size / 1048576:.2f} MiB in {part_count} parts; "
          f"replaces {sum(p['size'] for p in packages) / 1048576:.2f} MiB of downloads", flush=True)


def main():
    root = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, default=root / "app/src/main/assets/steam-runtime-1.json")
    parser.add_argument("--cache", type=Path, action="append", default=[])
    parser.add_argument("--level", type=int, default=19, help="zstd compression level (default: 19)")
    parser.add_argument("--work", type=Path, default=root / "build/runtime-bundle")
    parser.add_argument("--output", type=Path, default=root / "app/src/main/assets/steam-runtime-base")
    parser.add_argument("--licenses", type=Path, default=root / "app/src/main/assets/licenses/debian-runtime")
    pack(parser.parse_args())


if __name__ == "__main__":
    main()
