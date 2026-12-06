# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import tempfile
import unittest
from pathlib import Path

from smoke_release_apks import EDITIONS, TABS, find_crash_markers, find_desc_tap_point, find_tap_point, has_heading, has_text, release_apk_path

UI_FIXTURE = """<?xml version="1.0" encoding="UTF-8"?>
<hierarchy>
  <node text="Hunting Dog • Vault" bounds="[40,120][400,180]" />
  <node text="Vault" bounds="[300,900][420,960]" />
  <node text="Map" bounds="[40,900][160,960]" />
  <node content-desc="Open Settings" bounds="[620,60][680,120]" />
  <node text="Hound Mind &amp; Soul" bounds="[100,400][300,440]" />
</hierarchy>
"""


class SmokeReleaseApksTest(unittest.TestCase):
    def test_crash_markers_are_detected(self):
        lines = [
            "12-05 10:00:00.000  1234  1234 E AndroidRuntime: FATAL EXCEPTION: main",
            "12-05 10:00:01.000  1234  1234 E AndroidRuntime: java.lang.UnsatisfiedLinkError: dlopen failed",
            "12-05 10:00:02.000  1234  1234 D HuntingDog: ordinary log line",
        ]
        found = find_crash_markers(lines)
        self.assertEqual(2, len(found))
        self.assertEqual([], find_crash_markers(["clean logcat line"]))

    def test_edition_packages_are_stable(self):
        self.assertEqual("com.huntingdog", EDITIONS["free"])
        self.assertEqual("com.huntingdog.pro", EDITIONS["pro"])

    def test_release_apk_path_requires_signed_file(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            with self.assertRaises(RuntimeError):
                release_apk_path(root, "free")
            apk = root / "free-release-signed.apk"
            apk.write_bytes(b"release")
            self.assertEqual(apk, release_apk_path(root, "free"))

    def test_tap_point_and_heading_parsing(self):
        self.assertEqual((360, 930), find_tap_point(UI_FIXTURE, "Vault"))
        self.assertEqual((100, 930), find_tap_point(UI_FIXTURE, "Map"))
        self.assertIsNone(find_tap_point(UI_FIXTURE, "Settings"))
        self.assertTrue(has_heading(UI_FIXTURE, "Vault"))
        self.assertFalse(has_heading(UI_FIXTURE, "Map"))

    def test_four_tabs_and_settings_drawer_points(self):
        self.assertEqual(("Map", "Atlas", "Survival", "Vault"), TABS)
        self.assertEqual((650, 90), find_desc_tap_point(UI_FIXTURE, "Open Settings"))
        self.assertTrue(has_text(UI_FIXTURE, "Hound Mind & Soul"))
        self.assertFalse(has_text(UI_FIXTURE, "Dark theme"))


if __name__ == "__main__":
    unittest.main()
