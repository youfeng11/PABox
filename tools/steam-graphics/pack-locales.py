"""Pack Debian's ARM64 glibc locale data for the Steam runtime."""
import argparse
import hashlib
import io
import lzma
import posixpath
import re
import tarfile
import tempfile
from pathlib import Path
import shutil

DEB_SHA256 = "a81f042bfbd74f9afc5b67354347b2719130265b1e90635328c87e5160be9a8c"
CATEGORIES = (
    "LC_ADDRESS", "LC_COLLATE", "LC_CTYPE", "LC_IDENTIFICATION",
    "LC_MEASUREMENT", "LC_MESSAGES/SYS_LC_MESSAGES", "LC_MONETARY",
    "LC_NAME", "LC_NUMERIC", "LC_PAPER", "LC_TELEPHONE", "LC_TIME",
)


def deb_data(package):
    if hashlib.sha256(package.read_bytes()).hexdigest() != DEB_SHA256:
        raise ValueError("Expected Debian locales-all 2.41-12+deb13u5 arm64")
    with package.open("rb") as source:
        if source.read(8) != b"!<arch>\n":
            raise ValueError("Invalid Debian package")
        while header := source.read(60):
            name = header[:16].strip().rstrip(b"/")
            size = int(header[48:58])
            if name == b"data.tar.xz":
                return source.read(size)
            source.seek(size + size % 2, 1)
    raise ValueError("Missing data.tar.xz")


def add_file(output, name, data):
    item = tarfile.TarInfo(name)
    item.size = len(data)
    item.mode = 0o644
    output.addfile(item, io.BytesIO(data))


def pack(source, output, copyright_file):
    members = {item.name.removeprefix("./"): item for item in source}
    prefix = "usr/lib/locale/"
    profiles = {}
    blobs = {}

    def read_file(name):
        member = members[name]
        while member.issym():
            name = posixpath.normpath(posixpath.join(posixpath.dirname(name), member.linkname))
            member = members[name]
        with source.extractfile(member) as content:
            return content.read()

    for path in sorted(members):
        match = re.fullmatch(prefix + r"([a-z]{2,3}_[A-Z]{2})(?:\.utf8)?/LC_CTYPE", path)
        if not match or b"UTF-8\0" not in read_file(path):
            continue
        folder = posixpath.dirname(path)
        keys = []
        for category in CATEGORIES:
            data = read_file(f"{folder}/{category}")
            digest = hashlib.sha256(data).hexdigest()
            keys.append(digest)
            blobs.setdefault(digest, (category, folder, data))
        profiles[match[1]] = keys

    with tarfile.open(output, "w:xz", preset=6) as archive:
        index = "".join(f"{name}={' '.join(keys)}\n" for name, keys in sorted(profiles.items()))
        add_file(archive, "index", index.encode("ascii"))
        early_profiles = (
            "zh_CN", "zh_TW", "zh_HK", "zh_SG", "ja_JP", "ko_KR", "en_GB",
            "en_US", "fr_FR", "de_DE", "es_ES", "es_MX", "pt_BR", "ru_RU",
        )
        early = dict.fromkeys(key for name in early_profiles for key in profiles.get(name, ()))
        for digest in early:
            add_file(archive, digest, blobs[digest][2])
        for digest, (_, _, data) in sorted(blobs.items(), key=lambda item: item[1][:2]):
            if digest not in early:
                add_file(archive, digest, data)
    copyright_file.write_bytes(read_file("usr/share/doc/locales-all/copyright"))
    print(f"Packed {len(profiles)} UTF-8 locales into {output.stat().st_size:,} bytes")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("package", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("copyright", type=Path)
    args = parser.parse_args()
    with tempfile.TemporaryFile() as temp:
        with lzma.open(io.BytesIO(deb_data(args.package))) as data:
            shutil.copyfileobj(data, temp)
        temp.seek(0)
        with tarfile.open(fileobj=temp) as source:
            pack(source, args.output, args.copyright)


if __name__ == "__main__":
    main()
