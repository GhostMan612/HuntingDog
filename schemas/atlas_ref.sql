PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS meta_pack (
    pack_id TEXT PRIMARY KEY,
    state_code TEXT NOT NULL,
    version TEXT NOT NULL,
    effective_year INTEGER NOT NULL,
    source_url TEXT NOT NULL,
    built_at_utc TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS dnr_hunting_seasons (
    season_id TEXT PRIMARY KEY,
    state_code TEXT NOT NULL,
    species TEXT NOT NULL,
    weapon_type TEXT NOT NULL,
    zone_code TEXT NOT NULL,
    start_date TEXT NOT NULL,
    end_date TEXT NOT NULL,
    bag_limit TEXT NOT NULL,
    shooting_hours_rule TEXT NOT NULL,
    drone_restriction_note TEXT NOT NULL,
    source_url TEXT NOT NULL,
    effective_from TEXT NOT NULL,
    effective_to TEXT NOT NULL,
    verification_status TEXT NOT NULL CHECK(verification_status IN ('UNVERIFIED', 'VERIFIED'))
);

CREATE TABLE IF NOT EXISTS dnr_fishing_regs (
    reg_id TEXT PRIMARY KEY,
    state_code TEXT NOT NULL,
    waterbody_id TEXT NOT NULL,
    waterbody_name TEXT NOT NULL,
    county TEXT NOT NULL,
    species TEXT NOT NULL,
    open_date TEXT NOT NULL,
    close_date TEXT NOT NULL,
    possession_limit TEXT NOT NULL,
    slot_limit TEXT NOT NULL,
    special_notes TEXT NOT NULL,
    source_url TEXT NOT NULL,
    effective_from TEXT NOT NULL,
    effective_to TEXT NOT NULL,
    verification_status TEXT NOT NULL CHECK(verification_status IN ('UNVERIFIED', 'VERIFIED'))
);

CREATE TABLE IF NOT EXISTS public_lands (
    land_id TEXT PRIMARY KEY,
    state_code TEXT NOT NULL,
    name TEXT NOT NULL,
    agency TEXT NOT NULL,
    land_type TEXT NOT NULL,
    center_lat REAL NOT NULL,
    center_lon REAL NOT NULL,
    acres REAL NOT NULL,
    access_notes TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS survival_guides (
    guide_id TEXT PRIMARY KEY,
    category TEXT NOT NULL,
    title TEXT NOT NULL,
    priority_level INTEGER NOT NULL,
    steps_markdown TEXT NOT NULL,
    warnings TEXT NOT NULL
);

CREATE VIRTUAL TABLE IF NOT EXISTS survival_guides_fts USING fts5(
    guide_id UNINDEXED,
    category,
    title,
    steps_markdown,
    warnings,
    content='survival_guides',
    content_rowid='rowid'
);

CREATE TRIGGER IF NOT EXISTS survival_guides_ai AFTER INSERT ON survival_guides BEGIN
    INSERT INTO survival_guides_fts(rowid, guide_id, category, title, steps_markdown, warnings)
    VALUES (new.rowid, new.guide_id, new.category, new.title, new.steps_markdown, new.warnings);
END;

CREATE INDEX IF NOT EXISTS idx_hunting_state_species ON dnr_hunting_seasons(state_code, species, start_date, end_date);
CREATE INDEX IF NOT EXISTS idx_fishing_waterbody ON dnr_fishing_regs(state_code, waterbody_name, species);
CREATE INDEX IF NOT EXISTS idx_public_lands_geo ON public_lands(state_code, land_type, center_lat, center_lon);
