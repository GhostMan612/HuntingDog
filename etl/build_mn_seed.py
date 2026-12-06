# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import argparse
import datetime
import hashlib
import json
import sqlite3
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCHEMA_PATH = REPO_ROOT / "schemas" / "atlas_ref.sql"
MANIFEST_PATH = REPO_ROOT / "manifests" / "mn_dnr_seed_manifest.json"
OUT_DB = REPO_ROOT / "app" / "src" / "main" / "assets" / "db" / "atlas_ref_seed.db"


def build_seed(output: Path = OUT_DB) -> Path:
    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    # Plan E (A-P3-33): the seed manifest must record its licence/terms.
    # Fail closed when either field is missing rather than building an
    # asset whose licence record is absent.
    for field in ("license", "terms_url"):
        if not isinstance(manifest.get(field), str) or not manifest[field].strip():
            raise ValueError(f"Seed manifest is missing required licence field: {field}")
    schema_sql = SCHEMA_PATH.read_text(encoding="utf-8")
    # This is fixed pack revision metadata, NOT a regulation verification date.
    datetime.datetime.fromisoformat(manifest["built_at_utc"].replace("Z", "+00:00"))
    for group in ("hunting_seasons", "fishing_regs"):
        for row in manifest[group]:
            start = datetime.date.fromisoformat(row["effective_from"])
            end = datetime.date.fromisoformat(row["effective_to"])
            if start > end or row["verification_status"] not in ("UNVERIFIED", "VERIFIED"):
                raise ValueError("Invalid regulation applicability metadata")
            if not row["source_url"].startswith("https://www.dnr.state.mn.us/"):
                raise ValueError("Regulations require an official HTTPS MN DNR source")

    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        output.unlink()

    conn = sqlite3.connect(output)
    try:
        conn.executescript(schema_sql)
        conn.execute(
            "INSERT INTO meta_pack VALUES (?, ?, ?, ?, ?, ?)",
            (
                manifest["pack_id"],
                manifest["state_code"],
                manifest["version"],
                manifest["effective_year"],
                manifest["source_url"],
                manifest["built_at_utc"],
            ),
        )
        for row in sorted(manifest["hunting_seasons"], key=lambda r: r["season_id"]):
            conn.execute(
                "INSERT INTO dnr_hunting_seasons VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    row["season_id"], row["state_code"], row["species"], row["weapon_type"],
                    row["zone_code"], row["start_date"], row["end_date"], row["bag_limit"],
                    row["shooting_hours_rule"], row["drone_restriction_note"], row["source_url"],
                    row["effective_from"], row["effective_to"], row["verification_status"],
                ),
            )
        for row in sorted(manifest["fishing_regs"], key=lambda r: r["reg_id"]):
            conn.execute(
                "INSERT INTO dnr_fishing_regs VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    row["reg_id"], row["state_code"], row["waterbody_id"], row["waterbody_name"],
                    row["county"], row["species"], row["open_date"], row["close_date"],
                    row["possession_limit"], row["slot_limit"], row["special_notes"], row["source_url"],
                    row["effective_from"], row["effective_to"], row["verification_status"],
                ),
            )
        for row in sorted(manifest["public_lands"], key=lambda r: r["land_id"]):
            conn.execute(
                "INSERT INTO public_lands VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    row["land_id"], row["state_code"], row["name"], row["agency"],
                    row["land_type"], row["center_lat"], row["center_lon"],
                    row["acres"], row["access_notes"],
                ),
            )
        for row in sorted(manifest["survival_guides"], key=lambda r: r["guide_id"]):
            conn.execute(
                "INSERT INTO survival_guides VALUES (?, ?, ?, ?, ?, ?)",
                (
                    row["guide_id"], row["category"], row["title"],
                    row["priority_level"], row["steps_markdown"], row["warnings"],
                ),
            )
        conn.commit()

        seasons_n = conn.execute("SELECT COUNT(*) FROM dnr_hunting_seasons").fetchone()[0]
        fishing_n = conn.execute("SELECT COUNT(*) FROM dnr_fishing_regs").fetchone()[0]
        lands_n = conn.execute("SELECT COUNT(*) FROM public_lands").fetchone()[0]
        fts_hits = conn.execute(
            "SELECT COUNT(*) FROM survival_guides_fts WHERE survival_guides_fts MATCH 'tourniquet'"
        ).fetchone()[0]
        assert seasons_n == 4, f"Expected 4 hunting seasons, got {seasons_n}"
        assert fishing_n == 3, f"Expected 3 fishing regs, got {fishing_n}"
        assert lands_n == 2, f"Expected 2 public lands, got {lands_n}"
        assert fts_hits == 1, f"Expected 1 FTS5 hit for tourniquet, got {fts_hits}"
        assert conn.execute("SELECT COUNT(*) FROM survival_guides").fetchone()[0] == 14
        for term in ("hypothermia", "purification"):
            assert conn.execute(
                "SELECT COUNT(*) FROM survival_guides_fts WHERE survival_guides_fts MATCH ?", (term,)
            ).fetchone()[0] > 0, term
        assert conn.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
    finally:
        conn.close()
    print(f"Built & verified {output} (seasons=4, fishing=3, lands=2, survival=14, fts5_queries=3)")
    return output


def verify_reproducible() -> None:
    first = hashlib.sha256(build_seed().read_bytes()).hexdigest()
    with tempfile.TemporaryDirectory(prefix="huntingdog-seed-") as directory:
        second = hashlib.sha256(build_seed(Path(directory) / "seed.db").read_bytes()).hexdigest()
    if first != second:
        raise AssertionError(f"Non-reproducible seed: {first} != {second}")
    print(f"Reproducible SHA-256: {first} (SQLite {sqlite3.sqlite_version})")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--verify-reproducible", action="store_true")
    args = parser.parse_args()
    if args.verify_reproducible:
        verify_reproducible()
    else:
        build_seed()
