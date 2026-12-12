#!/usr/bin/env python3
"""Prepare an optional, SHA-256 pinned Linux depot for the Gradle game bundle."""
import argparse
import hashlib
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import subprocess
import sys
import tarfile
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

MAX_BYTES = 8 * 1024**3
MAX_FILES = 10000
REQUIRED = ("PrisonArchitect.x86_64", "main.dat", "sounds.dat", "collectables.dat", "prisons.dat")


def member_path(name):
    path = PurePosixPath(name)
    if (not name or path.is_absolute() or ".." in path.parts or "\\" in name or
            ":" in name or any(ord(c) < 32 for c in name)):
        raise ValueError("Unsafe path in game archive")
    return path


class HttpsRedirects(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        previous = urllib.parse.urlsplit(req.full_url) if req is not None else None
        following = urllib.parse.urlsplit(newurl)
        if following.scheme != "https":
            raise ValueError("Game download redirected outside HTTPS")
        redirected = super().redirect_request(req, fp, code, msg, headers, newurl)
        if redirected is not None and previous is not None and (
            previous.hostname, previous.port or 443
        ) != (following.hostname, following.port or 443):
            redirected.remove_header("Authorization")
            redirected.remove_header("Cookie")
        return redirected


def download_https(url, target):
    parsed = urllib.parse.urlsplit(url)
    if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password:
        raise ValueError("GAME_BUNDLE_URL must be an HTTPS URL without embedded credentials")
    opener = urllib.request.build_opener(HttpsRedirects())
    headers = {"User-Agent": "PABox-CI", "Accept-Encoding": "identity"}
    if parsed.hostname == "api.github.com" and parsed.port in (None, 443) and re.fullmatch(
        r"/repos/[^/]+/[^/]+/releases/assets/[0-9]+", parsed.path
    ):
        headers["Accept"] = "application/octet-stream"
        if token := os.environ.get("GH_TOKEN"):
            headers["Authorization"] = f"Bearer {token}"
    for attempt in range(3):
        try:
            request = urllib.request.Request(url, headers=headers)
            total = 0
            started = time.monotonic()
            with opener.open(request, timeout=60) as response, target.open("wb") as output:
                while chunk := response.read(1024 * 1024):
                    total += len(chunk)
                    if total > MAX_BYTES or time.monotonic() - started > 900:
                        raise ValueError("Game download exceeded its size or time limit")
                    output.write(chunk)
            return
        except (OSError, urllib.error.URLError):
            target.unlink(missing_ok=True)
            if attempt == 2:
                # Never print signed URLs or response headers in Actions logs.
                raise RuntimeError("Game download failed after three attempts") from None
            time.sleep(attempt + 1)


def obtain_archive(directory, local=None):
    archive = directory / "game.archive"
    if local:
        shutil.copyfile(local, archive)
        return archive
    url = os.environ.get("GAME_BUNDLE_URL", "")
    if url:
        download_https(url, archive)
        return archive
    repository = os.environ.get("GAME_BUNDLE_REPOSITORY", "")
    tag = os.environ.get("GAME_BUNDLE_TAG", "")
    asset = os.environ.get("GAME_BUNDLE_ASSET", "") or "prison-architect-linux.tar.gz"
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
        raise ValueError("Configure GAME_BUNDLE_URL or GAME_BUNDLE_REPOSITORY")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._/-]*", tag):
        raise ValueError("Configure a pinned GAME_BUNDLE_TAG")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", asset):
        raise ValueError("GAME_BUNDLE_ASSET must be one exact filename")
    if not os.environ.get("GH_TOKEN"):
        raise ValueError("Configure GAME_BUNDLE_TOKEN for the private release")
    parts_text = os.environ.get("GAME_BUNDLE_PARTS", "") or "0"
    if not re.fullmatch(r"[0-9]{1,2}", parts_text) or int(parts_text) > 64:
        raise ValueError("GAME_BUNDLE_PARTS must be between 0 and 64")
    count = int(parts_text)
    names = [f"{asset}.part{i:03d}" for i in range(count)] if count else [asset]
    command = ["gh", "release", "download", tag, "--repo", repository, "--dir", str(directory)]
    for name in names:
        command += ["--pattern", name]
    result = subprocess.run(
        command,
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
        env={**os.environ, "GH_PROMPT_DISABLED": "1", "GH_NO_UPDATE_NOTIFIER": "1"},
        timeout=900,
    )
    if result.returncode:
        raise RuntimeError("Private game release download failed; check repository, tag and token access")
    downloaded = [directory / name for name in names]
    if any(not file.is_file() for file in downloaded) or sum(file.stat().st_size for file in downloaded) > MAX_BYTES:
        raise ValueError("Private game release has missing or oversized files")
    if count:
        with archive.open("xb") as output:
            for file in downloaded:
                with file.open("rb") as source:
                    shutil.copyfileobj(source, output, 1024 * 1024)
                file.unlink()
    else:
        downloaded[0].rename(archive)
    return archive


def verify_hash(archive, expected):
    if not re.fullmatch(r"[0-9a-fA-F]{64}", expected):
        raise ValueError("GAME_BUNDLE_SHA256 must contain 64 hexadecimal characters")
    with archive.open("rb") as source:
        digest = hashlib.file_digest(source, "sha256").hexdigest()
    if digest != expected.lower():
        raise ValueError("Game archive SHA-256 mismatch")


def extract_archive(archive, destination):
    destination.mkdir()
    seen = set()
    total = 0

    def entry(name, size):
        nonlocal total
        path = member_path(name)
        normalized = str(path)
        if normalized in seen or len(seen) >= MAX_FILES or size < 0:
            raise ValueError("Invalid or duplicate game archive entry")
        seen.add(normalized)
        total += size
        if total > MAX_BYTES:
            raise ValueError("Unpacked game exceeds its size limit")
        return destination.joinpath(*path.parts)

    if zipfile.is_zipfile(archive):
        with zipfile.ZipFile(archive) as source:
            for info in source.infolist():
                target = entry(info.filename, info.file_size)
                if stat.S_ISLNK(info.external_attr >> 16):
                    raise ValueError("Game archive must contain regular files, not symbolic links")
                if info.is_dir():
                    target.mkdir(parents=True, exist_ok=True)
                    continue
                target.parent.mkdir(parents=True, exist_ok=True)
                with source.open(info) as input_file, target.open("xb") as output:
                    shutil.copyfileobj(input_file, output, 1024 * 1024)
                target.chmod(0o700 if (info.external_attr >> 16) & 0o111 else 0o600)
    else:
        with tarfile.open(archive, "r:*") as source:
            for info in source:
                target = entry(info.name, info.size)
                if info.isdir():
                    target.mkdir(parents=True, exist_ok=True)
                    continue
                if not info.isfile():
                    raise ValueError("Game archive must contain regular files, not links or devices")
                target.parent.mkdir(parents=True, exist_ok=True)
                with source.extractfile(info) as input_file, target.open("xb") as output:
                    shutil.copyfileobj(input_file, output, 1024 * 1024)
                target.chmod(0o700 if info.mode & 0o111 else 0o600)


def find_game_root(directory):
    candidates = [directory] + [p for p in directory.iterdir() if p.is_dir()]
    matches = [p for p in candidates if all((p / name).is_file() and (p / name).stat().st_size for name in REQUIRED)]
    if len(matches) != 1:
        raise ValueError("Archive must contain one Linux game directory, at its root or one directory below")
    game = matches[0]
    with (game / REQUIRED[0]).open("rb") as source:
        header = source.read(20)
    if len(header) != 20 or header[:6] != b"\x7fELF\x02\x01" or header[18:20] != b"\x3e\x00":
        raise ValueError("Game executable is not Linux x86-64 ELF")
    return game


def prepare(work, expected, local=None):
    if not re.fullmatch(r"[0-9a-fA-F]{64}", expected):
        raise ValueError("Configure GAME_BUNDLE_SHA256 before downloading")
    # Refuse existing paths so cleanup can only remove a directory created here.
    work = work.resolve()
    work.mkdir(parents=True, exist_ok=False)
    try:
        archive = obtain_archive(work, local)
        verify_hash(archive, expected)
        extract_archive(archive, work / "extracted")
        game = find_game_root(work / "extracted")
        archive.unlink()
        return game
    except BaseException:
        shutil.rmtree(work)
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work-dir", type=Path, required=True)
    parser.add_argument("--archive", type=Path, help="Local input for offline validation")
    parser.add_argument("--sha256", default=os.environ.get("GAME_BUNDLE_SHA256", ""))
    args = parser.parse_args()
    game = prepare(args.work_dir, args.sha256, args.archive)
    if os.environ.get("GITHUB_ENV"):
        with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as output:
            output.write(f"PABOX_STEAM_GAME_DIR={game}\n")
    print("Prepared and verified Linux game files for Gradle")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"Game bundle preparation failed: {error}", file=sys.stderr)
        sys.exit(1)
