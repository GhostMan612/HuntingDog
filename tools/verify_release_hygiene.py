# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Verify unsigned dual-edition release artifacts keep the store/privacy invariants."""

import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
REQUIRED_PROGUARD_TOKENS = (
    "androidx.room",
    "net.zetetic",
    "kotlinx.serialization",
    "org.bouncycastle",
    "org.maplibre",
)
BILLING_NEEDLES = (b"com/android/billingclient", b"com.android.vending.BILLING")
KEYSTORE_SUFFIXES = {".jks", ".keystore", ".p12", ".pem", ".key"}
# Foreground-service permissions declared in app/src/main/AndroidManifest.xml
# for TrackRecordingService (a location foreground service). Any OTHER
# android.permission.FOREGROUND_SERVICE* permission in a merged release
# manifest — e.g. one pulled in by a library — fails (T4-F8). The allowlist
# is the declared set; extending it is a deliberate change, not a drive-by.
ALLOWED_FOREGROUND_SERVICE_PERMISSIONS = frozenset({
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
})
# NOTE (T4-F8, Free half — superseded, not an oversight): Free SHIPS Play
# Billing by design since WO-014 (PR #50, 7-day trial + Free-to-Pro
# upgrade): billing-ktx is a freeImplementation dependency, so the BILLING
# permission and billing byte markers are EXPECTED in Free and must NOT be
# failed there. Pro is the paid-up-front edition and must stay billing-free;
# the BILLING checks below are Pro-only for that reason. The 5 Dec audit's
# "Free merged release manifest measurably BILLING-free" claim (§9) is stale
# since WO-014 and is corrected in docs/RELEASE_AUDIT_v0_1_0.md.


def edition_manifests(root, edition):
    pattern = f"app/build/intermediates/merged_manifests/{edition}Release/**/AndroidManifest.xml"
    return sorted(root.glob(pattern))


def check_merged_manifest(path, edition):
    errors = []
    text = path.read_text(encoding="utf-8", errors="ignore")
    try:
        tree = ET.parse(path)
    except ET.ParseError as failure:
        return [f"{edition}: merged manifest is not parseable XML: {failure}"]
    application = tree.getroot().find("application")
    if application is None:
        return [f"{edition}: merged manifest has no application element"]
    if application.get(f"{ANDROID_NS}allowBackup") != "false":
        errors.append(f"{edition}: allowBackup is not false")
    if application.get(f"{ANDROID_NS}usesCleartextTraffic") != "false":
        errors.append(f"{edition}: usesCleartextTraffic is not false")
    if "huntingdog://verify" in text or 'android:scheme="huntingdog"' in text:
        errors.append(f"{edition}: debug verification deep link leaked into release manifest")
    for permission in tree.getroot().iter("uses-permission"):
        name = permission.get(f"{ANDROID_NS}name") or ""
        if edition == "pro" and name == "com.android.vending.BILLING":
            errors.append("pro: BILLING permission present in merged release manifest")
        if name.startswith("android.permission.FOREGROUND_SERVICE") and name not in ALLOWED_FOREGROUND_SERVICE_PERMISSIONS:
            errors.append(
                f"{edition}: unexpected foreground-service permission in merged release manifest: {name}"
            )
    return errors


def find_release_apk(root, edition):
    candidates = sorted((root / "app" / "build" / "outputs" / "apk").glob(f"{edition}/release/*.apk"))
    return candidates[0] if candidates else None


def apk_contains_bytes(path, needle):
    with zipfile.ZipFile(path) as archive:
        for name in archive.namelist():
            if name.endswith((".dex", ".arsc")) or name == "AndroidManifest.xml":
                if needle in archive.read(name):
                    return True
    return False


def check_proguard(root):
    rules = root / "app" / "proguard-rules.pro"
    if not rules.is_file():
        return ["missing app/proguard-rules.pro"]
    text = rules.read_text(encoding="utf-8", errors="ignore")
    return [f"proguard-rules.pro is missing keep token: {token}" for token in REQUIRED_PROGUARD_TOKENS if token not in text]


def check_tracked_keystores(root):
    if not (root / ".git").exists():
        return ["could not verify tracked keystores: .git not found (fail closed)"]
    result = subprocess.run(
        ["git", "ls-files"], cwd=root, capture_output=True, text=True, timeout=60, check=False
    )
    if result.returncode != 0:
        detail = (result.stderr or result.stdout or "git ls-files failed").strip().splitlines()[-1]
        return [f"could not verify tracked keystores: {detail} (fail closed)"]
    return [
        f"tracked release keystore must never be committed: {line.strip()}"
        for line in result.stdout.splitlines()
        if Path(line.strip()).suffix.lower() in KEYSTORE_SUFFIXES
        or Path(line.strip()).name == "key.properties"
    ]


def verify(root):
    root = Path(root)
    errors = []
    errors.extend(check_proguard(root))
    errors.extend(check_tracked_keystores(root))
    for edition in ("free", "pro"):
        manifests = edition_manifests(root, edition)
        if not manifests:
            errors.append(f"{edition}: no merged {edition}Release manifest found; build release first")
        for manifest in manifests:
            errors.extend(check_merged_manifest(manifest, edition))
        apk = find_release_apk(root, edition)
        if apk is None:
            errors.append(f"{edition}: no release APK found under app/build/outputs/apk/{edition}/release")
        elif edition == "pro":
            for needle in BILLING_NEEDLES:
                if apk_contains_bytes(apk, needle):
                    errors.append(f"pro: release APK contains billing marker {needle.decode()}")
    return errors


def main(argv=None):
    args = list(sys.argv[1:] if argv is None else argv)
    root = Path(args[0]).resolve() if args else Path(__file__).resolve().parent.parent
    errors = verify(root)
    if errors:
        print("Release hygiene verification FAILED:")
        for error in errors:
            print(f"- {error}")
        return 1
    print(f"Release hygiene verification passed for {root}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
