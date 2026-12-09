PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS tactical_pins (
    pin_id TEXT PRIMARY KEY,
    pin_type TEXT NOT NULL CHECK(pin_type IN (
        'TRAIL_CAM', 'STAND_BLIND', 'TRAP', 'SECRET_FISHING_SPOT',
        'BLOOD_TRAIL', 'TRAIL_MARKER', 'CAMP', 'WATER_SOURCE', 'HAZARD'
    )),
    title TEXT NOT NULL,
    lat REAL NOT NULL,
    lon REAL NOT NULL,
    altitude_m REAL,
    facing_bearing_deg REAL,
    visibility TEXT NOT NULL DEFAULT 'PRIVATE_VAULT' CHECK(visibility IN (
        'PRIVATE_VAULT', 'TRUSTED_MESH', 'EXPORTABLE'
    )),
    trap_check_interval_hours INTEGER,
    last_checked_utc INTEGER,
    notes TEXT NOT NULL DEFAULT '',
    created_at_utc INTEGER NOT NULL,
    updated_at_utc INTEGER NOT NULL,
    -- Plan D, A-P2-15 (vault v5): local tombstone. Delete keeps the row with
    -- deleted = 1 instead of a hard DELETE; see VaultDao.deletePin.
    deleted INTEGER NOT NULL DEFAULT 0,
    deleted_at_utc INTEGER
);

CREATE TABLE IF NOT EXISTS field_journal_entries (
    entry_id TEXT PRIMARY KEY,
    pin_id TEXT REFERENCES tactical_pins(pin_id) ON DELETE SET NULL,
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    voice_transcript TEXT,
    lat REAL,
    lon REAL,
    barometer_hpa REAL,
    wind_dir_deg REAL,
    wind_speed_mps REAL,
    temp_c REAL,
    moon_phase TEXT,
    media_rel_path TEXT,
    exif_stripped INTEGER NOT NULL DEFAULT 0,
    created_at_utc INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS breadcrumb_tracks (
    track_id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    points_json TEXT NOT NULL,
    started_at_utc INTEGER NOT NULL,
    ended_at_utc INTEGER,
    visibility TEXT NOT NULL DEFAULT 'PRIVATE_VAULT'
);

CREATE TABLE IF NOT EXISTS drone_missions (
    mission_id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    adapter_type TEXT NOT NULL,
    home_lat REAL NOT NULL,
    home_lon REAL NOT NULL,
    waypoints_json TEXT NOT NULL,
    rth_altitude_m REAL NOT NULL,
    vlos_confirmed INTEGER NOT NULL DEFAULT 0,
    dnr_compliance_ack INTEGER NOT NULL DEFAULT 0,
    status TEXT NOT NULL,
    captured_media_json TEXT NOT NULL DEFAULT '[]',
    created_at_utc INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS mesh_peers (
    peer_id TEXT PRIMARY KEY,
    display_name TEXT NOT NULL,
    ed25519_pubkey_hex TEXT NOT NULL,
    x25519_pubkey_hex TEXT NOT NULL,
    last_seen_utc INTEGER,
    trust_level TEXT NOT NULL DEFAULT 'VERIFIED'
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_mesh_peers_ed25519 ON mesh_peers(ed25519_pubkey_hex);

CREATE TABLE IF NOT EXISTS mesh_ledger (
    packet_id TEXT PRIMARY KEY,
    sender_peer_id TEXT NOT NULL,
    packet_type TEXT NOT NULL CHECK(packet_type IN ('PIN_SHARE', 'TEXT_MSG', 'SOS_BEACON', 'STAND_STATUS')),
    cbor_payload BLOB NOT NULL,
    signature_hex TEXT NOT NULL,
    received_at_utc INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_pins_type_vis ON tactical_pins(pin_type, visibility);
CREATE INDEX IF NOT EXISTS idx_journal_created ON field_journal_entries(created_at_utc DESC);
CREATE INDEX IF NOT EXISTS idx_mesh_received ON mesh_ledger(received_at_utc DESC);

-- REA auto-copy C9 (QField delta journal, ideas-only): one row per journaled
-- delta, with the full entry JSON as the source of truth. Mirrors the
-- Migration(4, 5) SQL in VaultDatabase.kt.
CREATE TABLE IF NOT EXISTS delta_journal (
    delta_uuid TEXT PRIMARY KEY,
    journal_id TEXT NOT NULL,
    project_id TEXT NOT NULL,
    method TEXT NOT NULL CHECK(method IN ('create', 'patch', 'delete')),
    local_layer_id TEXT NOT NULL,
    source_layer_id TEXT NOT NULL,
    local_pk TEXT NOT NULL,
    source_pk TEXT NOT NULL,
    delta_json TEXT NOT NULL,
    sequence INTEGER NOT NULL,
    created_at_utc INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_delta_journal_id ON delta_journal(journal_id, sequence);
CREATE INDEX IF NOT EXISTS idx_delta_journal_feature ON delta_journal(local_layer_id, local_pk);

-- REA wave 4, Gaia 7F (ideas-only): map presets as Room entities (vault
-- v7). Mirrors the Migration(6, 7) SQL in VaultDatabase.kt. A preset is a
-- saved, named, reorderable layer stack; MapPresetLayer carries the
-- per-layer opacity (seeded from the catalog source's default_opacity)
-- and the stack order; MapOverlay is the saved per-source opacity state.
CREATE TABLE IF NOT EXISTS map_presets (
    preset_id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    version INTEGER NOT NULL,
    created_at_utc INTEGER NOT NULL,
    updated_at_utc INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS map_preset_layers (
    layer_id TEXT PRIMARY KEY,
    preset_id TEXT NOT NULL REFERENCES map_presets(preset_id) ON DELETE CASCADE,
    source_id TEXT NOT NULL,
    opacity REAL NOT NULL,
    layer_order INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS map_overlays (
    overlay_id TEXT PRIMARY KEY,
    opacity REAL NOT NULL,
    created_at_utc INTEGER NOT NULL,
    updated_at_utc INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_preset_layer_preset ON map_preset_layers(preset_id);
CREATE UNIQUE INDEX IF NOT EXISTS idx_preset_layer_order ON map_preset_layers(preset_id, layer_order);

-- Defense in depth: direct SQL cannot make a secret spot mesh-shareable.
CREATE TRIGGER IF NOT EXISTS secret_spot_insert_guard
BEFORE INSERT ON tactical_pins
WHEN NEW.pin_type = 'SECRET_FISHING_SPOT' AND NEW.visibility != 'PRIVATE_VAULT'
BEGIN
    SELECT RAISE(ABORT, 'Secret fishing spots must remain private');
END;

CREATE TRIGGER IF NOT EXISTS secret_spot_update_guard
BEFORE UPDATE ON tactical_pins
WHEN NEW.pin_type = 'SECRET_FISHING_SPOT' AND NEW.visibility != 'PRIVATE_VAULT'
BEGIN
    SELECT RAISE(ABORT, 'Secret fishing spots must remain private');
END;

-- A combined type+visibility UPDATE must not launder a secret into a shareable pin.
CREATE TRIGGER IF NOT EXISTS secret_spot_retype_guard
BEFORE UPDATE OF pin_type ON tactical_pins
WHEN OLD.pin_type = 'SECRET_FISHING_SPOT' AND NEW.pin_type != 'SECRET_FISHING_SPOT'
BEGIN
    SELECT RAISE(ABORT, 'Secret fishing spots cannot be reclassified');
END;
