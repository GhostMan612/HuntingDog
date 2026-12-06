# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Fail loudly when the committed Minnesota seed asset drifts from its pinned record.

Plan E seed gate, option (b): gate on a version-independent artefact. The
committed asset is hashed WITHOUT rebuilding it — the old
`etl/build_mn_seed.py --verify-reproducible` step rebuilds the asset in place
before hashing anything, so it only ever proved "build == build", never
"build == committed". This gate hashes the logical content of the committed
bytes (`sqlite3 .dump` text) and compares it with the pinned hash in
`etl/seed_gate.json`, which records the writer SQLite version alongside the
hash. A manifest edit without a rebuilt asset fails here; a rebuild with a
newer SQLite that only changes the file-header version stamp still passes.

Uses only the Python standard library (no `sqlite3` CLI needed on the
runner). Run in CI before the rebuild step, against the pristine checkout.

After a deliberate seed-content change, rebuild the asset and re-pin in the
same PR with: python3 tools/verify_seed_gate.py --repin
"""

import argparse
import hashlib
import json
import sqlite3
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
GATE_PATH = REPO_ROOT / "etl" / "seed_gate.json"
DB_PATH = REPO_ROOT / "app" / "src" / "main" / "assets" / "db" / "atlas_ref_seed.db"
SEED_MANIFEST_PATH = REPO_ROOT / "manifests" / "mn_dnr_seed_manifest.json"


def dump_hash(db_path):
    """SHA-256 of the canonical .dump text of a SQLite file, read-only.

    One statement per line, LF-terminated, in iterdump order. The SQLite
    file-header version stamp is not part of the dump, so this hash is
    stable across benign SQLite version drift.
    """
    path = Path(db_path)
    if not path.is_file():
        raise FileNotFoundError(f"seed asset is missing: {path}")
    conn = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
    try:
        digest = hashlib.sha256()
        for line in conn.iterdump():
            digest.update((line + "\n").encode("utf-8"))
        return digest.hexdigest()
    finally:
        conn.close()


def load_gate():
    try:
        return json.loads(GATE_PATH.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as failure:
        raise ValueError(f"unreadable seed gate record {GATE_PATH}: {failure}") from failure


def check_seed_manifest_licence():
    """A-P3-33: the seed manifest must record its licence/terms (fail closed)."""
    try:
        manifest = json.loads(SEED_MANIFEST_PATH.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as failure:
        return [f"unreadable seed manifest {SEED_MANIFEST_PATH}: {failure}"]
    errors = []
    for field in ("license", "terms_url"):
        value = manifest.get(field)
        if not isinstance(value, str) or not value.strip():
            errors.append(f"seed manifest is missing required licence field: {field}")
    return errors


def verify(db_path=DB_PATH):
    """Return a list of gate failures (empty means the gate passes)."""
    errors = check_seed_manifest_licence()
    try:
        gate = load_gate()
    except ValueError as failure:
        return errors + [str(failure)]
    expected = gate.get("dump_sha256")
    if not isinstance(expected, str) or len(expected) != 64:
        return errors + [f"seed gate record has no valid dump_sha256: {GATE_PATH}"]
    try:
        actual = dump_hash(db_path)
    except (OSError, sqlite3.Error) as failure:
        return errors + [f"could not dump committed seed asset {db_path}: {failure}"]
    if actual != expected:
        errors.append(
            "committed seed asset drifted from its pinned record: "
            f".dump SHA-256 is {actual}, expected {expected} "
            f"(pinned with SQLite {gate.get('pinned_with_sqlite_version')}, "
            f"this run uses SQLite {sqlite3.sqlite_version}). "
            "If the seed content changed deliberately, rebuild the asset and "
            "re-pin in the same PR with: python3 tools/verify_seed_gate.py --repin"
        )
    return errors


def repin(db_path=DB_PATH):
    """Re-pin the gate record from the current committed asset. Use only after
    a deliberate seed-content change, in the same PR as the rebuild."""
    gate = load_gate()
    gate["dump_sha256"] = dump_hash(db_path)
    gate["pinned_with_sqlite_version"] = sqlite3.sqlite_version
    gate["committed_bytes_sha256"] = hashlib.sha256(Path(db_path).read_bytes()).hexdigest()
    GATE_PATH.write_text(json.dumps(gate, indent=2) + "\n", encoding="utf-8")
    print(f"Re-pinned seed gate: .dump SHA-256 {gate['dump_sha256']} (SQLite {sqlite3.sqlite_version})")
    return 0


def main(argv=None):
    args = list(sys.argv[1:] if argv is None else argv)
    parser = argparse.ArgumentParser(description="Verify the committed seed asset against its pinned .dump hash.")
    parser.add_argument("--db-path", default=str(DB_PATH), help="Seed asset to check (default: committed asset).")
    parser.add_argument("--repin", action="store_true", help="Re-pin etl/seed_gate.json from the current asset.")
    parsed = parser.parse_args(args)
    if parsed.repin:
        return repin(parsed.db_path)
    errors = verify(parsed.db_path)
    if errors:
        print("Seed gate verification FAILED:")
        for error in errors:
            print(f"- {error}")
        return 1
    gate = load_gate()
    print(
        f"Seed gate passed: committed asset .dump SHA-256 matches {gate['dump_sha256']} "
        f"(pinned with SQLite {gate.get('pinned_with_sqlite_version')}, "
        f"this run uses SQLite {sqlite3.sqlite_version})"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
