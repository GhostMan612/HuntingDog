# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import tempfile
import unittest
import zipfile
from pathlib import Path

from verify_pro_isolation import (
    apk_contains_billingclient,
    manifest_has_billing_permission,
    verify,
)

MANIFEST_WITH_BILLING = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.huntingdog.pro">
    <uses-permission android:name="com.android.vending.BILLING" />
</manifest>
"""

MANIFEST_CLEAN = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.huntingdog.pro">
    <uses-permission android:name="android.permission.INTERNET" />
</manifest>
"""


def write_apk(path, dex_bytes):
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("classes.dex", dex_bytes)
        archive.writestr("AndroidManifest.xml", b"binary")


class ProIsolationTest(unittest.TestCase):
    def test_manifest_billing_permission_detected(self):
        with tempfile.TemporaryDirectory() as temporary:
            dirty = Path(temporary) / "dirty.xml"
            clean = Path(temporary) / "clean.xml"
            dirty.write_text(MANIFEST_WITH_BILLING, encoding="utf-8")
            clean.write_text(MANIFEST_CLEAN, encoding="utf-8")
            self.assertTrue(manifest_has_billing_permission(dirty))
            self.assertFalse(manifest_has_billing_permission(clean))

    def test_apk_billingclient_marker_detected(self):
        with tempfile.TemporaryDirectory() as temporary:
            dirty = Path(temporary) / "dirty.apk"
            clean = Path(temporary) / "clean.apk"
            write_apk(dirty, b"prefix com/android/billingclient/api/BillingClient suffix")
            write_apk(clean, b"prefix com/huntingdog/MainActivity suffix")
            self.assertTrue(apk_contains_billingclient(dirty))
            self.assertFalse(apk_contains_billingclient(clean))

    def test_verify_passes_for_clean_pro_and_billing_free(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            manifest = root / "AndroidManifest.xml"
            manifest.write_text(MANIFEST_CLEAN, encoding="utf-8")
            pro_apk = root / "pro.apk"
            free_apk = root / "free.apk"
            write_apk(pro_apk, b"com/huntingdog/MainActivity")
            write_apk(free_apk, b"com/android/billingclient/api/BillingClient")
            self.assertEqual([], verify(root, pro_apk, free_apk, manifest))

    def test_verify_flags_dirty_pro(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            manifest = root / "AndroidManifest.xml"
            manifest.write_text(MANIFEST_WITH_BILLING, encoding="utf-8")
            pro_apk = root / "pro.apk"
            free_apk = root / "free.apk"
            write_apk(pro_apk, b"com/android/billingclient/api/BillingClient")
            write_apk(free_apk, b"com/android/billingclient/api/BillingClient")
            errors = verify(root, pro_apk, free_apk, manifest)
            self.assertTrue(any("BILLING" in error for error in errors))
            self.assertTrue(any("billingclient" in error for error in errors))


if __name__ == "__main__":
    unittest.main()
