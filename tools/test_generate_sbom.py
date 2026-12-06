# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Tests for tools/generate_sbom.py (Plan E licence inventory / SBOM).

Covers determinism (same inventory, byte-identical output), the SBOM shape
(CycloneDX 1.6, one component per inventory entry, purl present), and the
coverage check (a declared coordinate or plugin without an inventory record
fails, a complete inventory passes). Runs against throwaway copies so the
committed inventory is never modified.
"""

import copy
import json
import tempfile
import unittest
from pathlib import Path

import generate_sbom

MINIMAL_INVENTORY = {
    "components": [
        {"group": "androidx.core", "license": "Apache License 2.0", "name": "core-ktx",
         "spdx": "Apache-2.0", "type": "library", "version": "1.15.0"},
        {"group": "com.android.application", "license": "Apache License 2.0",
         "name": "Android Gradle Plugin", "plugin_id": "com.android.application",
         "spdx": "Apache-2.0", "type": "toolchain", "version": "9.1.1"},
        {"group": "ggml-org", "license": "MIT License", "name": "llama.cpp",
         "spdx": "MIT", "type": "native", "version": "b8999"},
    ]
}


class GenerateSbomTest(unittest.TestCase):
    def test_sbom_is_deterministic_and_complete(self):
        first = generate_sbom.build_sbom(MINIMAL_INVENTORY)
        second = generate_sbom.build_sbom(copy.deepcopy(MINIMAL_INVENTORY))
        self.assertEqual(json.dumps(first, indent=2), json.dumps(second, indent=2))
        self.assertEqual(first["bomFormat"], "CycloneDX")
        self.assertEqual(first["specVersion"], "1.6")
        self.assertEqual(len(first["components"]), 3)
        by_name = {c["name"]: c for c in first["components"]}
        self.assertEqual(by_name["core-ktx"]["purl"], "pkg:maven/androidx.core/core-ktx@1.15.0")
        self.assertEqual(by_name["core-ktx"]["licenses"][0]["license"]["id"], "Apache-2.0")
        self.assertEqual(by_name["llama.cpp"]["purl"], "pkg:github/ggml-org/llama.cpp@b8999")

    def _patch_declarations(self, coordinates, plugins, tag):
        originals = (
            generate_sbom.declared_coordinates,
            generate_sbom.declared_plugins,
            generate_sbom.declared_llama_tag,
        )
        generate_sbom.declared_coordinates = lambda: coordinates
        generate_sbom.declared_plugins = lambda: plugins
        generate_sbom.declared_llama_tag = lambda: tag
        self.addCleanup(setattr, generate_sbom, "declared_coordinates", originals[0])
        self.addCleanup(setattr, generate_sbom, "declared_plugins", originals[1])
        self.addCleanup(setattr, generate_sbom, "declared_llama_tag", originals[2])

    def test_check_passes_for_a_complete_inventory(self):
        inventory = copy.deepcopy(MINIMAL_INVENTORY)
        self._patch_declarations(
            {("androidx.core", "core-ktx", "1.15.0")},
            {("com.android.application", "9.1.1")},
            "b8999",
        )
        self.assertEqual([], generate_sbom.check(inventory))

    def test_check_fails_on_an_unrecorded_dependency(self):
        inventory = copy.deepcopy(MINIMAL_INVENTORY)
        self._patch_declarations(
            {("androidx.core", "core-ktx", "1.15.0"), ("com.example", "unrecorded-lib", "9.9.9")},
            {("com.android.application", "9.1.1")},
            "b8999",
        )
        errors = generate_sbom.check(inventory)
        self.assertEqual(1, len(errors))
        self.assertIn("com.example:unrecorded-lib:9.9.9", errors[0])

    def test_check_fails_on_an_unrecorded_plugin_and_tag(self):
        inventory = copy.deepcopy(MINIMAL_INVENTORY)
        self._patch_declarations(
            {("androidx.core", "core-ktx", "1.15.0")},
            {("com.android.application", "9.1.1"), ("com.example.plugin", "1.0.0")},
            "deadbeef",
        )
        errors = generate_sbom.check(inventory)
        self.assertEqual(2, len(errors))
        self.assertTrue(any("com.example.plugin" in e for e in errors))
        self.assertTrue(any("deadbeef" in e for e in errors))

    def test_inventory_component_without_a_licence_is_rejected(self):
        inventory = {"components": [
            {"group": "androidx.core", "name": "core-ktx", "version": "1.15.0", "spdx": "Apache-2.0"}
        ]}
        real_path = generate_sbom.INVENTORY_PATH
        with tempfile.TemporaryDirectory(prefix="huntingdog-sbom-test") as directory:
            path = Path(directory) / "inventory.json"
            path.write_text(json.dumps(inventory), encoding="utf-8")
            generate_sbom.INVENTORY_PATH = path
            try:
                with self.assertRaises(ValueError):
                    generate_sbom.load_inventory()
            finally:
                generate_sbom.INVENTORY_PATH = real_path


if __name__ == "__main__":
    unittest.main()
