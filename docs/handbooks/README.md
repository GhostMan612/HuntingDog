# Geo/MapLibre Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `geo_maplibre_mbtiles_complete_masterbook_v1_2.pdf` — Geo/MapLibre Complete 10-Pack Masterbook, all 10 packs, 21 pp. Packs 1–3 reproduced verbatim (same tables, code blocks, Saint Paul example, "no spaces after commas" rule; footers still read "Pack n of 4"). Packs 4–9 NEW: 4 Android & Compose Lifecycle; 5 Offline Packs, Tile Storage & Local Tile Servers; 6 Terrain-RGB, Contours & 3D; 7 R*Tree, Geofencing & Math; 8 Clusters, Sprites & Providers (OSM, CARTO, Esri); 9 Field GPS, Compass, Provider ETL & GIS CI Gates. Pack 10 revised gallery: 4 production architectures, 24-row strict-superset decoder (all 13 original rows preserved + 11 new, verified row-by-row — no Graphics-book-style regression); Top 8 Golden Rules revised — rules 1–5 kept, 6–8 replaced (Overzoom/Haversine/Airplane Mode out; new: never lossy-compress DEMs, respect provider licenses, gate offline URLs in CI).

Fit here — first Geo placement in this repo. Pack 4 is the already-implemented reference: HuntingDog's NativeMapCanvas.kt (180 lines, main 631fa79) already does textureMode(true) + LifecycleEventObserver + ComponentCallbacks.onLowMemory() + addOnDidFailLoadingMapListener (the Atlas C1/C6 fix shape — the book never mentions the failure listener) + a FileSource resource transform that rewrites non-local URLs to asset://map/blocked-resource (runtime enforcement of Golden Rule 8). It also improves on the book's snippet, which double-calls onDestroy() (ON_DESTROY branch AND onDispose) — copy this repo's file, not the book's snippet. Packs 6/7/8 are new-ground tracks (Terrain-RGB, R*Tree, clusters/sprites).

Corrections: Pack 5 adds a THIRD pack directory — HuntingDog already uses noBackupFilesDir/map_packs (FieldViewModel.kt:75); Atlas still has two (B2 live) and Pack 5 prescribes noBackupFilesDir/tiles — the G2 decision is now three-way, with new backup evidence pointing at noBackupFilesDir. Version split (verified live): HuntingDog pins MapLibre 11.8.0 (OpenGL ES), Atlas pins 13.3.1 (Vulkan by default since 13.0.0), latest stable is 13.8.0. Pack 4's textureMode advice is proven on 11.8.0/OpenGL — verify on Atlas's 13.3.1/Vulkan before adopting there. Pack 4's .padding(0.0, 0.0, 0.0, …) is unverified as printed (zero CameraPosition.Builder().padding(...) uses in either repo; the SDK exposes padding(double[]) — flagged as unverified, not wrong). Pack 8 closes C17 + A13 for Atlas (spreet is real — flother/spreet 0.14.0, --sdf/--retina verified live). Still unmentioned anywhere: Meshtastic licensing (Atlas #16).

Decisions for Glenn: MapLibre version split (bump Atlas/HuntingDog or test shared guidance on both backends); Pack 5 loopback + atomic-install + cap enforcement; Pack 6 contours/fill-extrusion scope; Pack 7 adoption order (IndiOSINT parcels cleanest, Atlas 100k-vertex most urgent); Pack 8 clustering only after the tap-id contract settles; Pack 9 canopy filter + CI-gate extension.

Working notes (tuned to this repo): `~/workspace/research_notes/geo-maplibre-master-handbook-notes.md` (750 → 2,029 lines) on Phoenix's side.

## v1.1 (5 Dec 2026) — Patched

Wave 4 revision: same 21 pages, +7,750 bytes. Exactly two change sites, both fixes for matrix gaps that were open at batch C.

1. **Pack 4 §4.4 — heading-up camera (closes Atlas C15, matrix gap #6):** low-pass smoothing + ≥3° deadband; throttle `easeCamera()` ≤5 Hz (200 ms). Caveats: the numbers differ from the Atlas audit's suggested ~0.5–1° / ~10 Hz — the book is more aggressive on both axes (decision D11, Glenn's call); "60 Hz compass tick" is imprecise (`SENSOR_DELAY_UI` is ~16 Hz max); the book names `easeCamera()`, Atlas calls `moveCamera()` (`MapStyleSync.kt:125`). C15 is still live in code here and in Atlas — the book now prescribes the fix, the code has not adopted it.
2. **Pack 8 §2 — offline glyph pipeline named (closes matrix gap #7):** `fontnik` / `build-glyphs`, `glyphs/{fontstack}/{range}.pbf`, 256-codepoint blocks, TTF/OTF in `assets/` (verified real: mapbox/node-fontnik 0.7.7). Caveats: no command line printed, no version pinned, Pack 9 §4 CI gate still doesn't assert `asset://` glyph paths exist (correction 23 stands); Atlas's `assets/glyphs/` + `sprites/` still contain only `.keep` files. The v1 note's "font-maker" name is superseded — the correct tool is fontnik.

Still wrong in v1.1 (re-verified by grep on the v1.1 text): **Meshtastic — zero hits** (correction 2; Atlas #16 still unmentioned anywhere in the book); double `onDestroy()` still printed verbatim in Pack 4 §1 (correction 19 — copy this repo's `NativeMapCanvas.kt`, not the book's snippet); unverified `padding(0.0, 0.0, 0.0, …)` still printed (correction 18); KML "no spaces after commas" still printed (correction 3; the shipped parser stays more lenient, correctly). V5 filename error: 0 hits — not reintroduced.

Decisions for Glenn (v1.1): D11 throttle numbers (book's 3°/5 Hz vs audit's 0.5–1°/10 Hz); D12 glyph-pipeline adoption; D13 delta track (not a full re-audit) for this revision.

## v1.2 (6 Dec 2026) — Patched (Heading-Up & PBF Glyph CLI)

Wave 5 revision: same 21 pages, +1,005 bytes over v1.1. Exactly ONE change site.

1. **Pack 8 §2 — glyph CLI command line now printed:** `npx build-glyphs Font.ttf assets/glyphs/Font/`, emitting `0-255.pbf` … `65280-65535.pbf`; CI assertion prescribed: `style.json` glyphs must resolve to real `.pbf` files, not empty `.keep` stubs. This closes the v1.1 caveat (no command line printed) — the glyph pipeline is now buildable from the book alone. Caveats: C32 (new minor) — bare `npx`, no version pinned, so pin before it lands in CI; C33 (new minor) — the word `fontnik` appears zero times in v1.2, so the tool name is no longer stated in-book (the v1.1 note's fontnik identification still stands from the prior ingest). Pack 9 §4 gate code UNCHANGED — still no glyph assertion in the printed gate; the gate extension is a build item (D14), not in the book.

Still wrong in v1.2 (re-verified): **Meshtastic — zero hits** (correction 2; Atlas #16 still unmentioned anywhere in the book); double `onDestroy()` still printed verbatim in Pack 4 §1 (correction 19 — copy this repo's `NativeMapCanvas.kt`, not the book's snippet); unverified `padding(0.0, 0.0, 0.0, …)` still printed (correction 18); KML "no spaces after commas" still printed (correction 3; the shipped parser stays more lenient, correctly). V5 filename error: 0 hits — not reintroduced.

Decisions for Glenn (v1.2): D14 glyph CLI adoption — pin version first, ranges, fontstack, job location; write the Pack 9 §4 gate extension; D15 delta track (not a full re-audit) for this revision.
