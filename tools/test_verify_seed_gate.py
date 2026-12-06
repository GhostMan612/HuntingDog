# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Tests for tools/verify_seed_gate.py (Plan E seed gate, option b).

Covers the property the gate relies on: two databases built with identical
logical content have identical .dump hashes, different content hashes
differently, and a missing asset fails loudly. Uses only the standard-library
sqlite3 module on throwaway temp files; never touches the committed asset.
"""

import json
import sqlite3
import tempfile
import unittest
from pathlib import Path

import verify_seed_gate

SCHEMA = """
CREATE TABLE meta_pack (pack_id TEXT, version TEXT);
CREATE TABLE dnr_hunting_seasons (season_id TEXT, species TEXT);
"""


def build_db(path, rows):
    # Rebuild from scratch: a second build on the same path (simulating
    # seed drift) must not fail on CREATE TABLE for the existing file.
    path = Path(path)
    if path.exists():
        path.unlink()
    conn = sqlite3.connect(path)
    try:
        conn.executescript(SCHEMA)
        conn.execute("INSERT INTO meta_pack VALUES (?, ?)", ("mn-dnr-seed-2026", "0.2.0-seed"))
        for season_id, species in rows:
            conn.execute("INSERT INTO dnr_hunting_seasons VALUES (?, ?)", (season_id, species))
        conn.commit()
    finally:
        conn.close()


class VerifySeedGateTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix="huntingdog-seed-gate-test")
        self.root = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def test_identical_content_has_identical_dump_hash(self):
        first = self.root / "first.db"
        second = self.root / "second.db"
        rows = [("mn-2026-deer-archery", "White-tailed Deer"), ("mn-2026-pheasant", "Ring-necked Pheasant")]
        build_db(first, rows)
        build_db(second, rows)
        self.assertEqual(verify_seed_gate.dump_hash(first), verify_seed_gate.dump_hash(second))

    def test_different_content_hashes_differently(self):
        first = self.root / "first.db"
        second = self.root / "second.db"
        build_db(first, [("mn-2026-deer-archery", "White-tailed Deer")])
        build_db(second, [("mn-2026-deer-archery", "Mule Deer")])
        self.assertNotEqual(verify_seed_gate.dump_hash(first), verify_seed_gate.dump_hash(second))

    def test_missing_asset_fails_loudly(self):
        with self.assertRaises(FileNotFoundError):
            verify_seed_gate.dump_hash(self.root / "no-such.db")

    def test_verify_passes_when_gate_matches_and_fails_on_drift(self):
        db = self.root / "seed.db"
        build_db(db, [("mn-2026-deer-archery", "White-tailed Deer")])
        gate_path = self.root / "seed_gate.json"
        gate_path.write_text(
            json.dumps(
                {
                    "dump_sha256": verify_seed_gate.dump_hash(db),
                    "pinned_with_sqlite_version": sqlite3.sqlite_version,
                }
            ),
            encoding="utf-8",
        )
        manifest_path = self.root / "mn_dnr_seed_manifest.json"
        manifest_path.write_text(
            json.dumps(
                {"license": "MNDNR General Geographic Data License Agreement",
                 "terms_url": "http://www.dnr.state.mn.us/wmas/gps/license.html"}
            ),
            encoding="utf-8",
        )
        real_gate, real_manifest = verify_seed_gate.GATE_PATH, verify_seed_gate.SEED_MANIFEST_PATH
        verify_seed_gate.GATE_PATH, verify_seed_gate.SEED_MANIFEST_PATH = gate_path, manifest_path
        self.addCleanup(
            lambda: setattr(verify_seed_gate, "GATE_PATH", real_gate)
        )
        self.addCleanup(
            lambda: setattr(verify_seed_gate, "SEED_MANIFEST_PATH", real_manifest)
        )
        self.assertEqual([], verify_seed_gate.verify(db))
        build_db(db, [("mn-2026-deer-archery", "Mule Deer")])
        errors = verify_seed_gate.verify(db)
        self.assertEqual(1, len(errors))
        self.assertIn("drifted", errors[0])

    def test_verify_fails_when_seed_manifest_has_no_licence(self):
        db = self.root / "seed.db"
        build_db(db, [("mn-2026-deer-archery", "White-tailed Deer")])
        gate_path = self.root / "seed_gate.json"
        gate_path.write_text(
            json.dumps(
                {
                    "dump_sha256": verify_seed_gate.dump_hash(db),
                    "pinned_with_sqlite_version": sqlite3.sqlite_version,
                }
            ),
            encoding="utf-8",
        )
        manifest_path = self.root / "mn_dnr_seed_manifest.json"
        manifest_path.write_text("{}", encoding="utf-8")
        real_gate, real_manifest = verify_seed_gate.GATE_PATH, verify_seed_gate.SEED_MANIFEST_PATH
        verify_seed_gate.GATE_PATH, verify_seed_gate.SEED_MANIFEST_PATH = gate_path, manifest_path
        self.addCleanup(
            lambda: setattr(verify_seed_gate, "GATE_PATH", real_gate)
        )
        self.addCleanup(
            lambda: setattr(verify_seed_gate, "SEED_MANIFEST_PATH", real_manifest)
        )
        errors = verify_seed_gate.verify(db)
        self.assertTrue(any("licence field" in error for error in errors))

    def test_dump_hash_is_stable_hex(self):
        db = self.root / "seed.db"
        build_db(db, [("mn-2026-deer-archery", "White-tailed Deer")])
        digest = verify_seed_gate.dump_hash(db)
        self.assertRegex(digest, r"^[a-f0-9]{64}$")


if __name__ == "__main__":
    unittest.main()
