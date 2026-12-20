import copy
import io
from pathlib import Path
import stat
import tempfile
import unittest
from zipfile import ZipFile, ZipInfo

from PIL import Image

import prepare_onboarding_artwork as artwork


def record(ident, category):
    filename = f"{ident}-{category}.webp"
    _, width, height = artwork.CATEGORIES[category]
    return dict(id=ident, title=ident, category=category, filename=filename,
                width=width, height=height, sizeBytes=400,
                remoteUrl=artwork.PLACEHOLDER if category == "poster" else None,
                localPath=None if category == "poster" else "onboarding/" + filename)


class ManifestTests(unittest.TestCase):
    def setUp(self):
        ids = sorted(artwork.OFFLINE_IDS)
        self.manifest = dict(version=1, assets=[
            *(record(ident, "poster") for ident in ids + [f"extra-{i}" for i in range(14)]),
            *(record(ident, "preview") for ident in ids),
        ])

    def test_composite_keys_keep_both_versions(self):
        rows = artwork.validate_manifest(self.manifest)
        self.assertEqual(len(rows), 28)
        self.assertIn(("arcane", "poster"), rows)
        self.assertIn(("arcane", "preview"), rows)

    def test_duplicate_composite_key_rejected(self):
        self.manifest["assets"].append(copy.deepcopy(self.manifest["assets"][0]))
        with self.assertRaisesRegex(ValueError, "Duplicate asset key"):
            artwork.validate_manifest(self.manifest)

    def test_unsafe_manifest_path_rejected(self):
        self.manifest["assets"][-1]["localPath"] = "onboarding/../../asset.webp"
        with self.assertRaisesRegex(ValueError, "Invalid preview location"):
            artwork.validate_manifest(self.manifest)

    def test_remote_acceptance_is_exact_and_placeholder_is_not_a_url(self):
        host = "my-app.ufs.sh"
        self.assertTrue(artwork.accepted_url(f"https://{host}/f/AZb_012-9", host))
        for url in [
            artwork.PLACEHOLDER, f"http://{host}/f/key", f"https://{host}:443/f/key",
            f"https://{host}.other.test/f/key", f"https://user@{host}/f/key",
            f"https://{host}/f/key?token=one", f"https://{host}/f/key#ref",
            f"https://{host}/f/../key", f"https://{host}/f/%2e%2e",
            f"https://{host}/f/key\n", "https://other-app.ufs.sh/f/key",
        ]:
            with self.subTest(url=url):
                self.assertFalse(artwork.accepted_url(url, host))

    def test_mapping_applies_exact_filename_and_is_atomic(self):
        rows = artwork.validate_manifest(self.manifest)
        host = "my-app.ufs.sh"
        valid = f"https://{host}/f/demo"
        with self.assertRaisesRegex(ValueError, "Invalid URL"):
            artwork.apply_mapping(rows, {
                "arcane-poster.webp": valid, "interstellar-poster.webp": artwork.PLACEHOLDER,
            }, host)
        self.assertEqual(rows["arcane", "poster"]["remoteUrl"], artwork.PLACEHOLDER)
        with self.assertRaisesRegex(ValueError, "unknown poster filename"):
            artwork.apply_mapping(rows, {"arcane-preview.webp": valid}, host)
        artwork.apply_mapping(rows, {"arcane-poster.webp": valid}, host)
        self.assertEqual(rows["arcane", "poster"]["remoteUrl"], valid)
        self.assertIsNone(rows["arcane", "preview"]["remoteUrl"])


class ArchiveTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.zip = Path(self.temp.name) / "source.zip"
        self.row = record("arcane", "preview")
        self.name = self.row["filename"]
        self.rows = {("arcane", "preview"): self.row}

    def webp(self, dimensions):
        buf = io.BytesIO()
        Image.new("RGB", dimensions, "#ff3300").save(buf, format="WEBP")
        data = buf.getvalue()
        self.row["sizeBytes"] = len(data)
        return data

    def test_flat_and_wrapped_archives_both_decode(self):
        data = self.webp((256, 384))
        for prefix in ["", artwork.ZIP_PREFIX["preview"]]:
            with self.subTest(prefix=prefix), ZipFile(self.zip, "w") as z:
                if prefix:
                    z.writestr(prefix, "")
                z.writestr(prefix + self.name, data)
            self.assertEqual(artwork.validate_zip(self.zip, self.rows, "preview"), {self.name: data})

    def test_archive_traversal_rejected(self):
        with ZipFile(self.zip, "w") as z:
            z.writestr("../" + self.name, self.webp((256, 384)))
        with self.assertRaisesRegex(ValueError, "inventory differs"):
            artwork.validate_zip(self.zip, self.rows, "preview")

    def test_archive_symlink_rejected(self):
        link = ZipInfo(self.name)
        link.create_system = 3
        link.external_attr = ((stat.S_IFLNK | 0o777) << 16)
        with ZipFile(self.zip, "w") as z:
            z.writestr(link, self.webp((256, 384)))
        with self.assertRaisesRegex(ValueError, "Invalid ZIP entry"):
            artwork.validate_zip(self.zip, self.rows, "preview")

    def test_actual_webp_dimensions_are_checked(self):
        with ZipFile(self.zip, "w") as z:
            z.writestr(self.name, self.webp((384, 256)))
        with self.assertRaisesRegex(ValueError, "Unexpected image dimensions"):
            artwork.validate_zip(self.zip, self.rows, "preview")


if __name__ == "__main__":
    unittest.main()
