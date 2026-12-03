# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import datetime
import json
import sqlite3
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCHEMA_PATH = REPO_ROOT / "schemas" / "atlas_ref.sql"
MANIFEST_PATH = REPO_ROOT / "manifests" / "mn_dnr_seed_manifest.json"
OUT_DB = REPO_ROOT / "app" / "src" / "main" / "assets" / "db" / "atlas_ref_seed.db"


def build_seed() -> Path:
    OUT_DB.parent.mkdir(parents=True, exist_ok=True)
    if OUT_DB.exists():
        OUT_DB.unlink()

    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    schema_sql = SCHEMA_PATH.read_text(encoding="utf-8")

    conn = sqlite3.connect(OUT_DB)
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
                datetime.datetime.now(datetime.timezone.utc).isoformat(),
            ),
        )
        for row in manifest["hunting_seasons"]:
            conn.execute(
                "INSERT INTO dnr_hunting_seasons VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    row["season_id"], row["state_code"], row["species"], row["weapon_type"],
                    row["zone_code"], row["start_date"], row["end_date"], row["bag_limit"],
                    row["shooting_hours_rule"], row["drone_restriction_note"], row["source_url"],
                ),
            )
        for row in manifest["fishing_regs"]:
            conn.execute(
                "INSERT INTO dnr_fishing_regs VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    row["reg_id"], row["state_code"], row["waterbody_id"], row["waterbody_name"],
                    row["county"], row["species"], row["open_date"], row["close_date"],
                    row["possession_limit"], row["slot_limit"], row["special_notes"], row["source_url"],
                ),
            )
        for row in manifest["public_lands"]:
            conn.execute(
                "INSERT INTO public_lands VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    row["land_id"], row["state_code"], row["name"], row["agency"],
                    row["land_type"], row["center_lat"], row["center_lon"],
                    row["acres"], row["access_notes"],
                ),
            )
        for row in manifest["survival_guides"]:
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
    finally:
        conn.close()
    print(f"Built & verified {OUT_DB} (seasons=4, fishing=3, lands=2, fts5_ok=1)")
    return OUT_DB


if __name__ == "__main__":
    build_seed()
