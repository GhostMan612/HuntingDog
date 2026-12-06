# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Generate a CycloneDX SBOM from the pinned licence inventory, and check that
the inventory covers every dependency the build declares.

Plan E (A-P2-17). Hermetic by design: the SBOM is generated from the
committed inventory in `manifests/third_party_dependencies.json` — pinned
versions, no network, no dynamic version resolution. The output is
deterministic (components sorted, no timestamp) so CI can regenerate it on
every run.

`--check` fails the build when a dependency declared in
`build.gradle.kts` / `app/build.gradle.kts` (a `group:artifact:version`
coordinate, or a Gradle plugin `id("...") version "..."`) or the llama.cpp
`GIT_TAG` in `app/src/main/cpp/CMakeLists.txt` has no matching licence
record in the inventory. Add the record first, then the dependency.

Usage:
    python3 tools/generate_sbom.py --check
    python3 tools/generate_sbom.py --out artifacts/sbom.cyclonedx.json
"""

import argparse
import json
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
INVENTORY_PATH = REPO_ROOT / "manifests" / "third_party_dependencies.json"
ROOT_GRADLE = REPO_ROOT / "build.gradle.kts"
APP_GRADLE = REPO_ROOT / "app" / "build.gradle.kts"
CMAKE_PATH = REPO_ROOT / "app" / "src" / "main" / "cpp" / "CMakeLists.txt"

COORDINATE_PATTERN = re.compile(r'"([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+)"')
PLUGIN_PATTERN = re.compile(r'id\("([A-Za-z0-9_.\-]+)"\)\s+version\s+"([A-Za-z0-9_.\-]+)"')
LLAMA_TAG_PATTERN = re.compile(r'GIT_TAG\s+(\S+)')


def load_inventory():
    try:
        data = json.loads(INVENTORY_PATH.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as failure:
        raise ValueError(f"unreadable licence inventory {INVENTORY_PATH}: {failure}") from failure
    components = data.get("components")
    if not isinstance(components, list) or not components:
        raise ValueError(f"licence inventory has no components: {INVENTORY_PATH}")
    for component in components:
        for field in ("group", "name", "version", "license", "spdx"):
            value = component.get(field)
            if not isinstance(value, str) or not value.strip():
                raise ValueError(f"inventory component is missing {field}: {component}")
    return data


def declared_coordinates():
    """(group, artifact, version) triples declared with pinned versions in
    either Gradle file. BOM-managed coordinates without a version
    (e.g. `implementation("androidx.compose.ui:ui")`) are covered by the
    Compose BOM entry and intentionally do not appear here."""
    declared = set()
    for path in (ROOT_GRADLE, APP_GRADLE):
        text = path.read_text(encoding="utf-8")
        declared.update(COORDINATE_PATTERN.findall(text))
    return declared


def declared_plugins():
    """(plugin_id, version) pairs declared in the root Gradle file."""
    text = ROOT_GRADLE.read_text(encoding="utf-8")
    return set(PLUGIN_PATTERN.findall(text))


def declared_llama_tag():
    text = CMAKE_PATH.read_text(encoding="utf-8")
    match = LLAMA_TAG_PATTERN.search(text)
    return match.group(1) if match else None


def check(inventory):
    """Return a list of coverage failures (empty means the check passes)."""
    components = inventory["components"]
    by_coordinate = {(c["group"], c["name"], c["version"]) for c in components}
    by_plugin = {(c.get("plugin_id"), c["version"]) for c in components if c.get("plugin_id")}
    errors = []
    for group, artifact, version in sorted(declared_coordinates()):
        if (group, artifact, version) not in by_coordinate:
            errors.append(
                f"Gradle dependency {group}:{artifact}:{version} has no licence record in "
                f"{INVENTORY_PATH} — add it (with its licence) before the dependency."
            )
    for plugin_id, version in sorted(declared_plugins()):
        if (plugin_id, version) not in by_plugin:
            errors.append(
                f"Gradle plugin {plugin_id} version {version} has no licence record in "
                f"{INVENTORY_PATH} — add it (with its licence) before the plugin."
            )
    tag = declared_llama_tag()
    if tag is None:
        errors.append(f"no llama.cpp GIT_TAG found in {CMAKE_PATH}")
    elif not any(c["group"] == "ggml-org" and c["name"] == "llama.cpp" and c["version"] == tag
                 for c in components):
        errors.append(
            f"llama.cpp tag {tag} in {CMAKE_PATH} has no matching licence record in "
            f"{INVENTORY_PATH} — add it (with its licence) before bumping the tag."
        )
    return errors


def build_sbom(inventory):
    """CycloneDX 1.6 SBOM, deterministic: sorted components, no timestamp."""
    components = []
    for component in sorted(inventory["components"], key=lambda c: (c["group"], c["name"])):
        group, name, version = component["group"], component["name"], component["version"]
        if component.get("type") == "native":
            purl = f"pkg:github/{group}/{name}@{version}"
            bom_ref = f"{group}/{name}@{version}"
        else:
            purl = f"pkg:maven/{group}/{name}@{version}"
            bom_ref = f"{group}:{name}@{version}"
        entry = {
            "bom-ref": bom_ref,
            "group": group,
            "licenses": [{"license": {"id": component["spdx"], "name": component["license"]}}],
            "name": name,
            "purl": purl,
            "type": "library",
            "version": version,
        }
        if component.get("notes"):
            entry["description"] = component["notes"]
        components.append(entry)
    return {
        "bomFormat": "CycloneDX",
        "specVersion": "1.6",
        "version": 1,
        "metadata": {
            "component": {
                "type": "application",
                "name": "HuntingDog",
                "version": "0.1.0-alpha",
            },
        },
        "components": components,
    }


def main(argv=None):
    args = list(sys.argv[1:] if argv is None else argv)
    parser = argparse.ArgumentParser(description="Generate a CycloneDX SBOM from the pinned licence inventory.")
    parser.add_argument("--check", action="store_true", help="Fail unless the inventory covers every declared dependency.")
    parser.add_argument("--out", default=None, help="Write the SBOM JSON to this path.")
    parsed = parser.parse_args(args)
    try:
        inventory = load_inventory()
    except ValueError as failure:
        print(f"SBOM generation FAILED: {failure}")
        return 1
    errors = check(inventory)
    if errors:
        print("Licence-inventory check FAILED:")
        for error in errors:
            print(f"- {error}")
        return 1
    if parsed.check:
        print(f"Licence-inventory check passed: {len(inventory['components'])} components cover every declared dependency.")
    if parsed.out:
        out_path = Path(parsed.out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(build_sbom(inventory), indent=2) + "\n", encoding="utf-8")
        print(f"Wrote CycloneDX SBOM ({len(inventory['components'])} components) to {out_path}")
    elif not parsed.check:
        print(json.dumps(build_sbom(inventory), indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
