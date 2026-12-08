# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path

from verify_release_hygiene import verify

MANIFEST_TEMPLATE = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:allowBackup="false" android:usesCleartextTraffic="false">
        {extra}
    </application>
</manifest>
"""

PROGUARD = "\n".join(
    [
        "-keep class * extends androidx.room.RoomDatabase { *; }",
        "-keep class net.zetetic.database.** { *; }",
        "-keep class org.bouncycastle.crypto.** { *; }",
        "-keep class org.maplibre.android.maps.** { *; }",
        "# kotlinx.serialization serializers are kept via generated Companions",
    ]
)


def build_fixture(root, pro_extra="", pro_apk=b"clean dex", free_manifest=None, pro_manifest=None):
    subprocess.run(["git", "init", "-q"], cwd=root, check=True, capture_output=True)
    rules = root / "app" / "proguard-rules.pro"
    rules.parent.mkdir(parents=True, exist_ok=True)
    rules.write_text(PROGUARD, encoding="utf-8")
    for edition, custom in (("free", free_manifest), ("pro", pro_manifest)):
        directory = root / "app" / "build" / "intermediates" / "merged_manifests" / f"{edition}Release" / "processReleaseMainManifest"
        directory.mkdir(parents=True, exist_ok=True)
        text = custom if custom is not None else MANIFEST_TEMPLATE.format(extra=pro_extra if edition == "pro" else "")
        (directory / "AndroidManifest.xml").write_text(text, encoding="utf-8")
        apk_dir = root / "app" / "build" / "outputs" / "apk" / edition / "release"
        apk_dir.mkdir(parents=True, exist_ok=True)
        payload = pro_apk if edition == "pro" else b"clean dex"
        with zipfile.ZipFile(apk_dir / f"app-{edition}-release-unsigned.apk", "w") as archive:
            archive.writestr("classes.dex", payload)


class VerifyReleaseHygieneTest(unittest.TestCase):
    def test_clean_release_fixture_passes(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            build_fixture(root)
            self.assertEqual([], verify(root))

    def test_verify_deep_link_in_release_fails(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            extra = '<activity><intent-filter><data android:scheme="huntingdog" android:host="verify" /></intent-filter></activity>'
            build_fixture(root, pro_extra=extra)
            errors = verify(root)
            self.assertTrue(any("deep link leaked" in error for error in errors))

    def test_billing_permission_in_pro_fails(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            extra = '<uses-permission android:name="com.android.vending.BILLING" />'
            manifest = MANIFEST_TEMPLATE.format(extra="").replace(
                "<application", extra + "\n<application"
            )
            build_fixture(root, pro_manifest=manifest)
            errors = verify(root)
            self.assertTrue(any("BILLING permission" in error for error in errors))

    def test_billing_permission_in_free_is_allowed(self):
        # WO-014 (PR #50): Free ships Play Billing by design (7-day trial +
        # Free-to-Pro upgrade), so the BILLING permission is expected in the
        # Free merged manifest. This test pins that policy: do not "fix" the
        # verifier by failing Free on BILLING.
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            extra = '<uses-permission android:name="com.android.vending.BILLING" />'
            manifest = MANIFEST_TEMPLATE.format(extra="").replace(
                "<application", extra + "\n<application"
            )
            build_fixture(root, free_manifest=manifest)
            self.assertEqual([], verify(root))

    def test_unexpected_foreground_service_permission_fails(self):
        # T4-F8: a library-added FOREGROUND_SERVICE* permission outside the
        # declared allowlist must fail in either edition.
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            extra = '<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />'
            manifest = MANIFEST_TEMPLATE.format(extra="").replace(
                "<application", extra + "\n<application"
            )
            build_fixture(root, pro_manifest=manifest)
            errors = verify(root)
            self.assertTrue(any("unexpected foreground-service permission" in error for error in errors))
            self.assertTrue(any("FOREGROUND_SERVICE_DATA_SYNC" in error for error in errors))

    def test_declared_foreground_service_permissions_pass(self):
        # T4-F8: the two declared permissions (TrackRecordingService, location
        # foreground service) pass in both editions.
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            extra = (
                '<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n'
                '<uses-permission android:name="android.permission.FOREGROUND_SERVICE_LOCATION" />'
            )
            manifest = MANIFEST_TEMPLATE.format(extra="").replace(
                "<application", extra + "\n<application"
            )
            build_fixture(root, free_manifest=manifest, pro_manifest=manifest)
            self.assertEqual([], verify(root))

    def test_billing_marker_in_pro_apk_fails(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            build_fixture(root, pro_apk=b"dex com/android/billingclient marker")
            errors = verify(root)
            self.assertTrue(any("billing marker" in error for error in errors))

    def test_missing_git_fails_closed(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            build_fixture(root)
            subprocess.run(["git", "init", "-q"], cwd=root, check=True, capture_output=True)
            renamed = root / ".git"
            renamed.rename(root / "gitdir-hidden")
            try:
                errors = verify(root)
            finally:
                (root / "gitdir-hidden").rename(renamed)
            self.assertTrue(any("fail closed" in error for error in errors))

    def test_tracked_keystore_fails(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            build_fixture(root)
            keystore = root / "release.jks"
            keystore.write_bytes(b"not a real keystore")
            subprocess.run(["git", "add", "release.jks"], cwd=root, check=True, capture_output=True)
            errors = verify(root)
            self.assertTrue(any("tracked release keystore" in error for error in errors))

    def test_missing_release_artifacts_fail(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            errors = verify(root)
            self.assertTrue(any("no merged freeRelease manifest" in error for error in errors))
            self.assertTrue(any("proguard-rules.pro" in error for error in errors))


if __name__ == "__main__":
    unittest.main()
