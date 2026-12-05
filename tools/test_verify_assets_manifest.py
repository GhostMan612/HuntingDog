# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import json
import tempfile
import unittest
from pathlib import Path

from verify_assets_manifest import verify


def write_manifest(root, drawable_entries):
    manifest = {
        "schema_version": "1.1.0",
        "project": "HuntingDog",
        "screens_and_orbs": drawable_entries,
        "tactical_pins": [],
    }
    path = root / "manifests" / "assets_manifest.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(manifest), encoding="utf-8")


def write_asset(root, relative, referenced=True):
    path = root / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"asset")
    if referenced:
        source = root / "app" / "src" / "main" / "java" / "Example.kt"
        source.parent.mkdir(parents=True, exist_ok=True)
        name = Path(relative).stem
        source.write_text(f"val asset = R.drawable.{name}\n", encoding="utf-8")


class VerifyAssetsManifestTest(unittest.TestCase):
    def test_referenced_asset_passes(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            relative = "app/src/main/res/drawable-nodpi/bg_used.jpg"
            write_asset(root, relative)
            write_manifest(root, [relative])
            self.assertEqual([], verify(root))

    def test_dead_asset_fails(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            relative = "app/src/main/res/drawable-nodpi/bg_dead.jpg"
            write_asset(root, relative, referenced=False)
            write_manifest(root, [relative])
            errors = verify(root)
            self.assertTrue(any("dead bundled asset" in error for error in errors))

    def test_missing_manifest_entry_fails(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            write_manifest(root, ["app/src/main/res/drawable-nodpi/bg_missing.jpg"])
            errors = verify(root)
            self.assertTrue(any("missing on disk" in error for error in errors))

    def test_deferred_asset_is_not_dead(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            relative = "app/src/main/res/drawable-nodpi/bg_drone_recon.jpg"
            write_asset(root, relative, referenced=False)
            write_manifest(root, [{"path": relative, "status": "deferred_wo006b"}])
            self.assertEqual([], verify(root))

    def test_mipmap_glob_and_xml_reference_pass(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            relative = "app/src/free/res/mipmap-mdpi/ic_launcher.png"
            write_asset(root, relative, referenced=False)
            manifest = root / "app" / "src" / "main" / "AndroidManifest.xml"
            manifest.parent.mkdir(parents=True, exist_ok=True)
            manifest.write_text('<application android:icon="@mipmap/ic_launcher" />', encoding="utf-8")
            write_manifest(root, [])
            data = json.loads((root / "manifests" / "assets_manifest.json").read_text(encoding="utf-8"))
            data["launcher_icons"] = {"free": "app/src/free/res/mipmap-*/ic_launcher.png"}
            (root / "manifests" / "assets_manifest.json").write_text(json.dumps(data), encoding="utf-8")
            self.assertEqual([], verify(root))


if __name__ == "__main__":
    unittest.main()
