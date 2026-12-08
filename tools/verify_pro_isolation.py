# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Deterministic Pro billing-isolation gate.

Asserts that the Pro edition carries zero Play Billing surface:
1. The merged Pro manifest declares no
   ``com.android.vending.BILLING`` permission.
2. No ``com/android/billingclient`` class path appears in any Pro APK dex.

Also asserts the positive control that the Free release APK does contain
billing client classes (proving the free-flavor dependency is wired), when
the Free APK is present/buildable in the same output tree.
"""

import argparse
import sys
import zipfile
from pathlib import Path
import xml.etree.ElementTree as ET

BILLING_PERMISSION = "com.android.vending.BILLING"
BILLING_CLASSPATH_MARKER = b"com/android/billingclient/"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

REPO_ROOT = Path(__file__).resolve().parent.parent


def manifest_has_billing_permission(manifest_path):
    tree = ET.parse(manifest_path)
    for element in tree.getroot().iter("uses-permission"):
        name = element.get(f"{ANDROID_NS}name")
        if name == BILLING_PERMISSION:
            return True
    return False


def apk_contains_billingclient(apk_path):
    with zipfile.ZipFile(apk_path) as archive:
        for name in archive.namelist():
            if name.startswith("classes") and name.endswith(".dex"):
                if BILLING_CLASSPATH_MARKER in archive.read(name):
                    return True
    return False


def find_merged_manifest(root, edition_variant_prefix):
    candidates = sorted(
        (root / "app" / "build" / "intermediates" / "merged_manifests").glob(
            f"{edition_variant_prefix}*/**/AndroidManifest.xml"
        )
    )
    return candidates[0] if candidates else None


def find_apk(root, edition):
    folder = root / "app" / "build" / "outputs" / "apk" / edition / "release"
    for pattern in ("app-*-release-unsigned.apk", "app-*-release.apk"):
        matches = sorted(folder.glob(pattern))
        if matches:
            return matches[0]
    return None


def verify(root, pro_apk=None, free_apk=None, pro_manifest=None):
    errors = []
    manifest = pro_manifest or find_merged_manifest(root, "proRelease")
    if manifest is None:
        errors.append("Pro merged manifest not found; build the Pro release variant first.")
    elif manifest_has_billing_permission(manifest):
        errors.append("Pro merged manifest declares com.android.vending.BILLING permission.")

    pro_path = pro_apk or find_apk(root, "pro")
    if pro_path is None:
        errors.append("Pro release APK not found; build the Pro release variant first.")
    elif apk_contains_billingclient(pro_path):
        errors.append("Pro release APK dex contains com.android.billingclient classes.")

    free_path = free_apk or find_apk(root, "free")
    if free_path is not None and not apk_contains_billingclient(free_path):
        errors.append("Free release APK is missing billing client classes (positive control failed).")
    return errors


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path, default=REPO_ROOT)
    parser.add_argument("--pro-apk", type=Path, default=None)
    parser.add_argument("--free-apk", type=Path, default=None)
    parser.add_argument("--pro-manifest", type=Path, default=None)
    args = parser.parse_args(argv)
    errors = verify(args.root, args.pro_apk, args.free_apk, args.pro_manifest)
    if errors:
        print("Pro billing isolation verification FAILED:")
        for error in errors:
            print(f"- {error}")
        return 1
    print("Pro billing isolation verification passed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
