-- As Above, So Below. As Within, So Without.
-- The Future Dictates the Past and the Past is Always Present.
--
-- Layer catalog: the map layer system as a versioned, shippable SQLite
-- stylesheet database (REA pass 2, pattern 8B — onX Hunt, ideas-only).
-- One queryable file holds the stylesheet, its tile sources, its layers
-- (draw order, zoom bands, layout/paint JSON), the basemap presets, and
-- the filter/subscription tags. The catalog is shipped as a seed asset and
-- updated later by versioned increments (see LayerCatalogSync), never by
-- editing hardcoded layer lists in code.
--
-- Tier tags are DATA ONLY. Nothing in this schema, and no code in this
-- repo, reads `tier` to gate access: HuntingDog does not copy onX's
-- subscription paywall. `tier` records which catalog rows originated as
-- premium-tier rows in the reference design so a future, separately
-- decided entitlement rule has honest metadata to read.

PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS catalog_meta (
    stylesheet_name TEXT PRIMARY KEY,
    version INTEGER NOT NULL CHECK(version >= 1),
    built_at_utc TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS catalog_source (
    source_id TEXT PRIMARY KEY,
    kind TEXT NOT NULL CHECK(kind IN ('vector', 'raster', 'raster-dem', 'geojson')),
    -- Tile URL template in {z}/{x}/{y} form. NULL means the source is
    -- served from an offline pack or has no tile endpoint wired yet;
    -- a NULL template is not an error, it is an unwired source.
    url_template TEXT,
    tile_size INTEGER,
    min_zoom INTEGER NOT NULL CHECK(min_zoom BETWEEN 0 AND 22),
    max_zoom INTEGER NOT NULL CHECK(max_zoom BETWEEN 0 AND 22),
    attribution TEXT NOT NULL DEFAULT '',
    CHECK(min_zoom <= max_zoom)
);

CREATE TABLE IF NOT EXISTS catalog_layer (
    layer_id TEXT PRIMARY KEY,
    source_id TEXT NOT NULL REFERENCES catalog_source(source_id),
    -- basemap: one of the layers that composes a basemap preset.
    -- data: a toggleable overlay layer. The split is the basemap-vs-data
    -- layer rule: basemaps render underneath, data layers toggle above.
    kind TEXT NOT NULL CHECK(kind IN ('basemap', 'data')),
    type TEXT NOT NULL CHECK(type IN ('fill', 'line', 'circle', 'raster', 'hillshade', 'symbol')),
    name TEXT NOT NULL,
    draw_order INTEGER NOT NULL CHECK(draw_order >= 0),
    -- Per-layer zoom band: the visibility rule. A layer renders only
    -- while min_zoom <= zoom <= max_zoom.
    min_zoom INTEGER NOT NULL CHECK(min_zoom BETWEEN 0 AND 22),
    max_zoom INTEGER NOT NULL CHECK(max_zoom BETWEEN 0 AND 22),
    layout_json TEXT NOT NULL DEFAULT '{}',
    paint_json TEXT NOT NULL DEFAULT '{}',
    default_visible INTEGER NOT NULL DEFAULT 1 CHECK(default_visible IN (0, 1)),
    -- Data only; see the header note. No access enforcement reads this.
    tier TEXT NOT NULL DEFAULT 'free' CHECK(tier IN ('free', 'pro')),
    CHECK(min_zoom <= max_zoom)
);

CREATE TABLE IF NOT EXISTS catalog_tag (
    layer_id TEXT NOT NULL REFERENCES catalog_layer(layer_id),
    tag TEXT NOT NULL,
    PRIMARY KEY(layer_id, tag)
);

CREATE TABLE IF NOT EXISTS catalog_basemap (
    basemap_id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS basemap_layer (
    basemap_id TEXT NOT NULL REFERENCES catalog_basemap(basemap_id),
    layer_id TEXT NOT NULL REFERENCES catalog_layer(layer_id),
    position INTEGER NOT NULL CHECK(position >= 0),
    PRIMARY KEY(basemap_id, layer_id)
);

-- Journal of applied stylesheet increments. The shipped seed is version 1
-- and has no journal row; every later increment appends one row here and
-- bumps catalog_meta.version by exactly one.
CREATE TABLE IF NOT EXISTS catalog_increment (
    version INTEGER PRIMARY KEY,
    applied_at_utc TEXT NOT NULL,
    change_count INTEGER NOT NULL CHECK(change_count >= 0)
);

CREATE INDEX IF NOT EXISTS idx_layer_draw_order ON catalog_layer(draw_order);
CREATE INDEX IF NOT EXISTS idx_layer_zoom ON catalog_layer(min_zoom, max_zoom);
CREATE INDEX IF NOT EXISTS idx_layer_source ON catalog_layer(source_id);
CREATE INDEX IF NOT EXISTS idx_basemap_layer_position ON basemap_layer(basemap_id, position);
