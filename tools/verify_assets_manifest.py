# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Fail if the asset manifest references missing files or bundled media is unreferenced."""

import json
import re
import sys
from pathlib import Path

IMAGE_SUFFIXES = {".png", ".jpg", ".jpeg", ".webp"}
REFERENCE_PATTERN = re.compile(r"(?:R\.(?:drawable|mipmap)\.|@(?:drawable|mipmap)/)([A-Za-z0-9_]+)")
SOURCE_SUFFIXES = {".kt", ".xml"}


def entry_path(entry):
    return entry if isinstance(entry, str) else entry["path"]


def entry_status(entry):
    return None if isinstance(entry, str) else entry.get("status")


def manifest_entries(data):
    entries = []

    def collect(value):
        if isinstance(value, dict):
            for item in value.values():
                collect(item)
        elif isinstance(value, list):
            for item in value:
                if isinstance(item, (str, dict)) and ("path" in item if isinstance(item, dict) else True):
                    if isinstance(item, str) or "path" in item:
                        entries.append((entry_path(item), entry_status(item)))
        elif isinstance(value, str):
            entries.append((value, None))

    # Plan E (A-P3-32): "provenance" is licence metadata, not a file path —
    # it must not be walked as one. "schema_version" and "project" are
    # metadata for the same reason.
    sections = {key: value for key, value in data.items() if key not in ("schema_version", "project", "provenance")}
    collect(sections)
    return entries


def collect_referenced_names(root):
    names = set()
    source_root = root / "app" / "src"
    if not source_root.is_dir():
        return names
    for path in source_root.rglob("*"):
        if path.is_file() and path.suffix in SOURCE_SUFFIXES:
            text = path.read_text(encoding="utf-8", errors="ignore")
            names.update(REFERENCE_PATTERN.findall(text))
    return names


def bundled_media(root):
    media = []
    drawable_dir = root / "app" / "src" / "main" / "res" / "drawable-nodpi"
    if drawable_dir.is_dir():
        media.extend(path for path in drawable_dir.iterdir() if path.is_file())
    src_root = root / "app" / "src"
    if src_root.is_dir():
        for directory in src_root.glob("*/res/mipmap-*"):
            media.extend(path for path in directory.iterdir() if path.is_file())
    return sorted({path.resolve() for path in media if path.suffix.lower() in IMAGE_SUFFIXES})


def verify(root):
    root = Path(root)
    errors = []
    manifest_path = root / "manifests" / "assets_manifest.json"
    if not manifest_path.is_file():
        return [f"missing asset manifest: {manifest_path}"]
    try:
        data = json.loads(manifest_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as failure:
        return [f"unreadable asset manifest: {failure}"]

    entries = manifest_entries(data)
    deferred_stems = {
        Path(path).stem for path, status in entries if status == "deferred_wo006b"
    }

    for path_text, _status in entries:
        if "*" in path_text:
            if not sorted(root.glob(path_text)):
                errors.append(f"manifest pattern matches no files: {path_text}")
        elif not (root / path_text).is_file():
            errors.append(f"manifest entry is missing on disk: {path_text}")

    referenced = collect_referenced_names(root)
    for asset in bundled_media(root):
        if asset.stem not in referenced and asset.stem not in deferred_stems:
            errors.append(f"dead bundled asset is not referenced in code/manifest: {asset.relative_to(root)}")

    for path_text, status in entries:
        stem = Path(path_text).stem
        if "*" in path_text or status == "deferred_wo006b":
            continue
        if "/res/drawable-nodpi/" in path_text and stem not in referenced:
            errors.append(f"manifest drawable is not referenced in code: {path_text}")
    return errors


def main(argv=None):
    args = list(sys.argv[1:] if argv is None else argv)
    root = Path(args[0]).resolve() if args else Path(__file__).resolve().parent.parent
    errors = verify(root)
    if errors:
        print("Asset manifest verification FAILED:")
        for error in errors:
            print(f"- {error}")
        return 1
    print(f"Asset manifest verification passed for {root}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
