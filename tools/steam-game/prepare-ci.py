#!/usr/bin/env python3
"""Prepare an optional, SHA-256 pinned Linux depot for the Gradle game bundle."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

MAX_BYTES = 8 * 1024**3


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
    raise ValueError("Configure GAME_BUNDLE_URL before downloading")



def verify_hash(archive, expected):
    if not re.fullmatch(r"[0-9a-fA-F]{64}", expected):
        raise ValueError("GAME_BUNDLE_SHA256 must contain 64 hexadecimal characters")
    with archive.open("rb") as source:
        digest = hashlib.file_digest(source, "sha256").hexdigest()
    if digest != expected.lower():
        raise ValueError("Game archive SHA-256 mismatch")


def prepare(work, expected, local=None):
    if not re.fullmatch(r"[0-9a-fA-F]{64}", expected):
        raise ValueError("Configure GAME_BUNDLE_SHA256 before downloading")
    # Refuse existing paths so cleanup can only remove a directory created here.
    work = work.resolve()
    work.mkdir(parents=True, exist_ok=False)
    try:
        archive = obtain_archive(work, local)
        verify_hash(archive, expected)
        with archive.open("rb") as source:
            if source.read(4) != b"\x28\xb5\x2f\xfd":
                raise ValueError("Expected a Zstandard game bundle")
        assets = work / "assets"
        game = assets / "steam-game"
        game.mkdir(parents=True)
        archive.rename(game / "game.tar.zst.part")
        (game / "index.properties").write_text("version=3\ncompression=zstd\n", encoding="ascii")
        return assets
    except BaseException:
        shutil.rmtree(work)
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work-dir", type=Path, required=True)
    parser.add_argument("--archive", type=Path, help="Local input for offline validation")
    parser.add_argument("--sha256", default=os.environ.get("GAME_BUNDLE_SHA256", ""))
    args = parser.parse_args()
    assets = prepare(args.work_dir, args.sha256, args.archive)
    if os.environ.get("GITHUB_ENV"):
        with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as output:
            output.write(f"PABOX_STEAM_GAME_ASSETS={assets}\n")
    print("Verified prebuilt game archive for Gradle")


if __name__ == "__main__":
    try:
        main()
    except Exception:
        print("Game bundle preparation failed; verify the private source configuration and archive", file=sys.stderr)
        sys.exit(1)
