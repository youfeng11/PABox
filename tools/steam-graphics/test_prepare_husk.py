"""Offline checks for build provenance, verified downloads and portable sysroot extraction."""
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest
from unittest.mock import patch

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("prepare_husk", HERE / "prepare-husk.py")
husk = importlib.util.module_from_spec(spec)
spec.loader.exec_module(husk)


class Provenance(unittest.TestCase):
    def setUp(self):
        self.work = tempfile.TemporaryDirectory()
        self.addCleanup(self.work.cleanup)
        self.root = Path(self.work.name)

    def test_source_or_binary_change_is_rejected(self):
        expected = {"source.rs": "pinned"}
        for name in husk.NAMES:
            (self.root / name).write_bytes(name.encode())
        receipt = dict(schema=1, inputs=expected, outputs={n: husk.digest(self.root / n) for n in husk.NAMES})
        (self.root / husk.RECEIPT).write_text(json.dumps(receipt))
        with patch.object(husk, "inputs", return_value=expected):
            husk.verify(self.root)
            (self.root / husk.NAMES[0]).write_bytes(b"changed")
            with self.assertRaisesRegex(ValueError, "binary differs"):
                husk.verify(self.root)
        with patch.object(husk, "inputs", return_value={"source.rs": "updated"}):
            with self.assertRaisesRegex(ValueError, "sources changed"):
                husk.verify(self.root)

    def test_verified_download_is_cached_and_corruption_is_rejected(self):
        body = b"pinned upstream"
        item = dict(file="upstream.tar", url="https://github.com/owner/repo/asset",
                    size=len(body), sha256=hashlib.sha256(body).hexdigest())
        with patch.object(husk.urllib.request, "urlopen", return_value=io.BytesIO(body)) as request:
            path = husk.download(item, self.root)
            self.assertEqual(path.read_bytes(), body)
            husk.download(item, self.root)
            request.assert_called_once()
        path.write_bytes(b"broken")
        with patch.object(husk.urllib.request, "urlopen", side_effect=lambda *a, **k: io.BytesIO(b"untrusted")):
            with self.assertRaises(RuntimeError):
                husk.download(item, self.root)
        self.assertFalse((self.root / "upstream.tar.part").exists())

    def deb(self, entries):
        out = io.BytesIO()
        with tarfile.open(fileobj=out, mode="w:xz") as archive:
            for name, value, link in entries:
                member = tarfile.TarInfo(name)
                if link:
                    member.type = tarfile.SYMTYPE
                    member.linkname = value
                    archive.addfile(member)
                else:
                    member.size = len(value)
                    archive.addfile(member, io.BytesIO(value))
        body = out.getvalue()
        header = f"{'data.tar.xz/':<16}{0:<12}{0:<6}{0:<6}{'100644':<8}{len(body):<10}".encode() + b"`\n"
        p = self.root / "headers.deb"
        p.write_bytes(b"!<arch>\n" + header + body + (b"\n" if len(body) % 2 else b""))
        return p

    def test_linux_header_links_become_regular_files(self):
        package = self.deb([("./usr/lib/linux/asm.h", b"header", False),
                            ("./usr/include/asm.h", "../lib/linux/asm.h", True)])
        root = self.root / "sysroot"
        husk.sysroot([package], root)
        self.assertEqual((root / "usr/include/asm.h").read_bytes(), b"header")
        self.assertFalse((root / "usr/include/asm.h").is_symlink())

    def test_archive_cannot_escape_sysroot(self):
        for entries in [[("../escape", b"no", False)],
                        [("usr/include/asm.h", "../../../escape", True)]]:
            with self.subTest(entries=entries):
                with self.assertRaisesRegex(ValueError, "Unsafe"):
                    husk.sysroot([self.deb(entries)], self.root / "sysroot")
        self.assertFalse((self.root / "escape").exists())


if __name__ == "__main__":
    unittest.main()
