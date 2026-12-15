import hashlib
import importlib.util
import io
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import urllib.request

spec = importlib.util.spec_from_file_location("prepare_ci", Path(__file__).with_name("prepare-ci.py"))
ci = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ci)


class GameSourceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.work = self.root / "work"
    def tearDown(self):
        self.temp.cleanup()

    def archive(self):
        target = self.root / "input.tar.zst"
        # Opaque payload ensures preparation never tries to decode the frame.
        target.write_bytes(b"\x28\xb5\x2f\xfdopaque")
        return target

    def digest(self, file):
        with file.open("rb") as source:
            return hashlib.file_digest(source, "sha256").hexdigest()

    def test_archive_passes_through_unchanged(self):
        source = self.archive()
        assets = ci.prepare(self.work, self.digest(source), source)
        game = assets / "steam-game"
        self.assertEqual((game / "game.tar.zst.part").read_bytes(), source.read_bytes())
        self.assertEqual((game / "index.properties").read_text(), "version=3\ncompression=zstd\n")
        self.assertEqual(list(self.work.resolve().iterdir()), [assets])

    def test_wrong_hash_removes_only_owned_work(self):
        source = self.archive()
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            ci.prepare(self.work, "0" * 64, source)
        self.assertFalse(self.work.exists())
        self.assertTrue(source.exists())

    def test_existing_work_is_preserved(self):
        source = self.archive()
        self.work.mkdir()
        (self.work / "sentinel").write_text("keep")
        with self.assertRaises(FileExistsError):
            ci.prepare(self.work, self.digest(source), source)
        self.assertEqual((self.work / "sentinel").read_text(), "keep")

    def test_http_is_not_downloaded(self):
        with patch.object(ci.urllib.request, "build_opener") as opener:
            with self.assertRaisesRegex(ValueError, "HTTPS"):
                ci.download_https("http://example.com/game.tar.zst", self.root / "archive")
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

    def test_missing_private_source_is_rejected(self):
        self.work.mkdir()
        with patch.dict(os.environ, {}, clear=True):
            with self.assertRaisesRegex(ValueError, "GAME_BUNDLE_URL"):
                ci.obtain_archive(self.work)

    def test_invalid_checksum_does_not_download(self):
        with patch.object(ci, "obtain_archive") as download:
            with self.assertRaisesRegex(ValueError, "GAME_BUNDLE_SHA256"):
                ci.prepare(self.work, "invalid")
        download.assert_not_called()
        self.assertFalse(self.work.exists())

    def test_legacy_gzip_is_rejected(self):
        source = self.root / "old.tar.gz"
        source.write_bytes(b"\x1f\x8b")
        with self.assertRaisesRegex(ValueError, "Zstandard"):
            ci.prepare(self.work, self.digest(source), source)
        self.assertFalse(self.work.exists())


if __name__ == "__main__":
    unittest.main()
