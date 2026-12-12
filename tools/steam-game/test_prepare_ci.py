import hashlib
import importlib.util
import io
import os
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile
import unittest
from unittest.mock import patch
import zipfile
import urllib.request

spec = importlib.util.spec_from_file_location("prepare_ci", Path(__file__).with_name("prepare-ci.py"))
ci = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ci)


class GameSourceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.work = self.root / "work"
        elf = bytearray(20)
        elf[:6] = b"\x7fELF\x02\x01"
        elf[18] = 62
        self.files = {name: bytes(elf) if name.endswith("x86_64") else b"game data" for name in ci.REQUIRED}

    def tearDown(self):
        self.temp.cleanup()

    def archive(self, extra=None):
        target = self.root / "input.tar.gz"
        with tarfile.open(target, "w:gz") as output:
            for name, value in {**self.files, **(extra or {})}.items():
                info = tarfile.TarInfo(name)
                info.size = len(value)
                output.addfile(info, io.BytesIO(value))
        return target

    def digest(self, file):
        with file.open("rb") as source:
            return hashlib.file_digest(source, "sha256").hexdigest()

    def test_flat_tar_and_pinned_hash(self):
        source = self.archive()
        game = ci.prepare(self.work, self.digest(source), source)
        self.assertEqual((game / "main.dat").read_bytes(), b"game data")
        self.assertFalse((self.work / "game.archive").exists())

    def test_wrapped_zip(self):
        source = self.root / "game.zip"
        with zipfile.ZipFile(source, "w") as output:
            for name, value in self.files.items():
                output.writestr("Prison Architect/" + name, value)
        game = ci.prepare(self.work, self.digest(source), source)
        self.assertEqual(game.name, "Prison Architect")

    def test_wrong_hash_removes_only_owned_work(self):
        source = self.archive()
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            ci.prepare(self.work, "0" * 64, source)
        self.assertFalse(self.work.exists())
        self.assertTrue(source.exists())

    def test_traversal_does_not_escape(self):
        source = self.archive({"../outside": b"bad"})
        with self.assertRaisesRegex(ValueError, "Unsafe path"):
            ci.prepare(self.work, self.digest(source), source)
        self.assertFalse((self.root / "outside").exists())
        self.assertFalse(self.work.exists())

    def test_existing_work_is_preserved(self):
        source = self.archive()
        self.work.mkdir()
        (self.work / "sentinel").write_text("keep")
        with self.assertRaises(FileExistsError):
            ci.prepare(self.work, self.digest(source), source)
        self.assertEqual((self.work / "sentinel").read_text(), "keep")

    def test_symlinks_are_rejected(self):
        source = self.archive()
        with tarfile.open(source, "w:gz") as output:
            info = tarfile.TarInfo("outside")
            info.type = tarfile.SYMTYPE
            info.linkname = "../../outside"
            output.addfile(info)
        with self.assertRaisesRegex(ValueError, "not links"):
            ci.prepare(self.work, self.digest(source), source)

    def test_windows_executable_is_rejected(self):
        self.files["PrisonArchitect.x86_64"] = b"MZ" + bytes(30)
        source = self.archive()
        with self.assertRaisesRegex(ValueError, "not Linux x86-64"):
            ci.prepare(self.work, self.digest(source), source)

    def test_http_is_not_downloaded(self):
        with patch.object(ci.urllib.request, "build_opener") as opener:
            with self.assertRaisesRegex(ValueError, "HTTPS"):
                ci.download_https("http://example.com/game.tar.gz", self.root / "archive")
            opener.assert_not_called()

    def test_https_download_streams_without_using_url_as_filename(self):
        target = self.root / "archive"
        with patch.object(ci.urllib.request, "build_opener") as factory:
            factory.return_value.open.return_value = io.BytesIO(b"downloaded data")
            ci.download_https("https://example.invalid/game?signature=private", target)
        self.assertEqual(target.read_bytes(), b"downloaded data")

    def test_redirect_cannot_downgrade_to_http(self):
        with self.assertRaisesRegex(ValueError, "outside HTTPS"):
            ci.HttpsRedirects().redirect_request(None, None, 302, "", {}, "http://example.invalid/game")

    def test_github_asset_direct_link_uses_read_only_token(self):
        with patch.dict(os.environ, {"GH_TOKEN": "test-token"}, clear=True), patch.object(ci.urllib.request, "build_opener") as factory:
            factory.return_value.open.return_value = io.BytesIO(b"asset bytes")
            ci.download_https("https://api.github.com/repos/owner/game/releases/assets/123", self.root / "archive")
        request = factory.return_value.open.call_args.args[0]
        self.assertEqual(request.get_header("Authorization"), "Bearer test-token")
        self.assertEqual(request.get_header("Accept"), "application/octet-stream")

    def test_other_download_hosts_never_receive_github_token(self):
        with patch.dict(os.environ, {"GH_TOKEN": "test-token"}, clear=True), patch.object(ci.urllib.request, "build_opener") as factory:
            factory.return_value.open.return_value = io.BytesIO(b"asset bytes")
            ci.download_https("https://api.github.com.example.invalid/game", self.root / "archive")
        self.assertIsNone(factory.return_value.open.call_args.args[0].get_header("Authorization"))

    def test_github_token_is_not_sent_to_unrelated_api_paths(self):
        with patch.dict(os.environ, {"GH_TOKEN": "test-token"}, clear=True), patch.object(ci.urllib.request, "build_opener") as factory:
            factory.return_value.open.return_value = io.BytesIO(b"asset bytes")
            ci.download_https("https://api.github.com/user", self.root / "archive")
        self.assertIsNone(factory.return_value.open.call_args.args[0].get_header("Authorization"))

    def test_cross_host_redirect_drops_credentials(self):
        request = urllib.request.Request("https://api.github.com/repos/owner/game/releases/assets/123", headers={"Authorization": "Bearer test-token", "Cookie": "private-cookie"})
        redirected = ci.HttpsRedirects().redirect_request(request, None, 302, "", {}, "https://release-assets.githubusercontent.com/game?signature=temporary")
        self.assertIsNone(redirected.get_header("Authorization"))
        self.assertIsNone(redirected.get_header("Cookie"))

    def test_same_origin_redirect_keeps_github_authentication(self):
        request = urllib.request.Request("https://api.github.com/repos/owner/game/releases/assets/123", headers={"Authorization": "Bearer test-token"})
        redirected = ci.HttpsRedirects().redirect_request(request, None, 302, "", {}, "https://api.github.com/repos/owner/game/releases/assets/456")
        self.assertEqual(redirected.get_header("Authorization"), "Bearer test-token")

    def test_private_release_uses_token_only_in_environment(self):
        source = self.archive()
        self.work.mkdir()
        settings = {"GAME_BUNDLE_REPOSITORY": "owner/private-game", "GAME_BUNDLE_TAG": "game-v1", "GH_TOKEN": "test-token"}
        def run(command, **options):
            self.assertNotIn("test-token", command)
            self.assertEqual(options["env"]["GH_TOKEN"], "test-token")
            shutil.copyfile(source, self.work / "prison-architect-linux.tar.gz")
            return subprocess.CompletedProcess(command, 0)
        with patch.dict(os.environ, settings, clear=True), patch.object(ci.subprocess, "run", side_effect=run):
            self.assertTrue(ci.obtain_archive(self.work).is_file())

    def test_private_release_parts_are_joined_in_order(self):
        source = self.archive()
        raw = source.read_bytes()
        self.work.mkdir()
        settings = {"GAME_BUNDLE_REPOSITORY": "owner/private-game", "GAME_BUNDLE_TAG": "game-v1", "GH_TOKEN": "test-token", "GAME_BUNDLE_PARTS": "2"}
        def run(command, **options):
            self.assertIn("prison-architect-linux.tar.gz.part000", command)
            self.assertIn("prison-architect-linux.tar.gz.part001", command)
            cut = len(raw) // 2
            (self.work / "prison-architect-linux.tar.gz.part000").write_bytes(raw[:cut])
            (self.work / "prison-architect-linux.tar.gz.part001").write_bytes(raw[cut:])
            return subprocess.CompletedProcess(command, 0)
        with patch.dict(os.environ, settings, clear=True), patch.object(ci.subprocess, "run", side_effect=run):
            result = ci.obtain_archive(self.work)
        self.assertEqual(result.read_bytes(), raw)
        self.assertFalse(list(self.work.glob("*.part*")))


if __name__ == "__main__":
    unittest.main()
