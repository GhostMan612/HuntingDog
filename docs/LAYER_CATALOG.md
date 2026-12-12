# Layer Catalog — shipped SQLite stylesheet database

REA pass 2, pattern 8B (onX Hunt 26.44.0, package `onxmaps.hunt`,
ideas-only fresh reimplementation — proprietary, no source copied).
Spec: `~/workspace/huntingdog/rea/rea-pass-2-2026-12-07.md` §8,
`~/workspace/huntingdog/rea/pass2-workers/onx-hunt-decomp.md` §8B.

## The pattern

The whole layer system ships as one versioned, queryable SQLite file
instead of hardcoded layer lists in code:

- `catalog_meta` — stylesheet name (`huntingdog`), version, build time.
- `catalog_source` — tile sources: vector, raster, raster-DEM, GeoJSON.
  Tile URLs are `{z}/{x}/{y}` templates; `NULL` means the source is
  served from an offline pack or has no endpoint wired yet.
- `catalog_layer` — layers: source ref, basemap/data kind, render type,
  `draw_order`, min/max zoom, layout/paint JSON, default visibility, tier.
- `catalog_tag` — filter tags per layer.
- `catalog_basemap` + `basemap_layer` — named basemap presets (topo /
  aerial / hybrid) as ordered layer lists.
- `catalog_increment` — journal of applied stylesheet increments.

## Rules

- **Basemap-vs-data split.** A layer is `basemap` or `data`, never both.
  Basemaps render underneath; data layers toggle above them.
- **Elevation is a separate DEM source.** `elevation-dem` /
  `elevation-hill` are `raster-dem` sources, not rendered layers.
  The `hillshade` layer reads `elevation-dem`. There is no elevation
  layer to toggle.
- **Per-layer zoom bands are the visibility rule.** A layer renders only
  while `min_zoom <= zoom <= max_zoom` (`visibleLayers(zoom)`).
- **Tier is data only.** `tier` (`free` / `pro`) records which rows
  originated as premium-tier rows in the reference design. Nothing in
  this repo reads it to gate access — HuntingDog does not copy the
  reference app's subscription paywall. Any future entitlement rule is
  a separate decision, not part of this catalog.

## Files

| File | Role |
|---|---|
| `schemas/layer_catalog.sql` | Schema (source of truth for tables) |
| `manifests/layer_catalog_seed_manifest.json` | Seed catalog (source of truth for rows) |
| `etl/build_layer_catalog_seed.py` | Validates the manifest, builds the seed DB |
| `app/src/main/assets/db/layer_catalog_seed.db` | Shipped seed (v1: 12 layers, 10 sources, 3 basemaps) |
| `app/src/main/java/com/huntingdog/data/atlas/LayerCatalog.kt` | Models, `LayerCatalogRepository`, `LayerCatalogSync` |
| `app/src/main/java/com/huntingdog/data/atlas/AndroidLayerCatalog.kt` | Install (AtomicFile + SHA-256 stamp, mirrors `AndroidAtlas`) + read/write open |
| `app/src/test/java/com/huntingdog/data/LayerCatalogTest.kt` | Seed + sync tests over the real DB |

Rebuild the seed after editing the manifest:

```
python3 etl/build_layer_catalog_seed.py
```

The builder fails on bad identifiers, inverted/out-of-range zoom bands,
duplicate draw orders, unknown source/layer references, non-object
layout/paint JSON, and malformed tile templates. Sources with no layer
yet (currently `elevation-hill`, reserved for follow-up terrain work)
are reported, not failed.

## Sync

`LayerCatalogSync.applyIncrement(writer, currentVersion, increment)`
applies one increment transactionally. Increments are strictly
sequential — version N applies only on top of N − 1; a gap or a replay
is rejected before anything is written. Each applied increment appends
one `catalog_increment` row and bumps `catalog_meta.version`. The
service that fetches increments is follow-up work; this is the apply
side it will call, with `AndroidLayerCatalog.openWriter()` as the
writable handle.

## What is NOT in this PR (follow-up)

- **Tile endpoints.** Every `url_template` in the seed is `NULL`.
  Sources are served from offline packs (`OfflineMapPackManager`) or
  unwired. No URL was invented.
- **The full catalog.** The seed is 12 layers; the reference design
  holds thousands. Growing the catalog is a data task, not a code task.
- **The sync service.** No fetching, no scheduling, no conflict UI —
  only the versioned apply side and the journal.
- **Map wiring.** Nothing here touches `LocalMapStyle`,
  `MapScreen`, or `OfflineMapPackManager` yet. The catalog is a data
  model + loader; rendering layers from it is the next step.
- **Tier enforcement.** Deliberately out of scope (see above).
