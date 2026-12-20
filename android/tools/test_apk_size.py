import tempfile
import unittest
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

from apk_size import describe


class ApkSizeTest(unittest.TestCase):
    def test_apk_and_components_use_real_byte_counts(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "example.apk"
            with ZipFile(apk, "w", compression=ZIP_DEFLATED) as output:
                output.writestr("classes.dex", b"Kotlin" * 100)
                output.writestr("classes2.dex", b"Compose" * 100)
                output.writestr("res/drawable/logo.xml", b"<vector/>")
            with ZipFile(apk) as data:
                dex_bytes = sum(item.compress_size for item in data.infolist() if item.filename.endswith(".dex"))
            report = describe(apk)
            self.assertEqual(apk.stat().st_size, report["apk_bytes"])
            self.assertEqual(dex_bytes, report["compressed_entry_bytes"]["dex"])

    def test_private_manifest_is_not_eligible_for_public_ci(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "private.apk"
            with ZipFile(apk, "w") as output:
                output.writestr("assets/artwork.json", "{}")
            with self.assertRaisesRegex(ValueError, "private artwork"):
                describe(apk)


if __name__ == "__main__":
    unittest.main()
