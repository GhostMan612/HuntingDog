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

Errata (8 Dec 2026 — staleness pass; the placed v1.2 PDF is NOT rebuilt, this note governs until a Drive rebuild lands):

- **Meshtastic licensing — not in the book.** The Geo book never mentions Meshtastic (0 hits in the full extracted text; its only licensing wording is provider attribution — Pack 8 Golden Rule 7 / line 142 "Respect Provider Licenses: Attribute OSM/CARTO"). The rule, as already carried in the Mesh/CRDT book (lines 151–153): Meshtastic is **GPLv3 — wire-protocol bridge only; never link a GPLv3 SDK in closed apps**. HuntingDog links no Meshtastic SDK (hand-written BLE/Wi-Fi Direct + canonical CBOR), so this is a design constraint, not a license clearance — it does NOT resolve Atlas issue #16.
- **Glyph builder — bare `npx` superseded by Geo D14.** The book's Pack 8 §2 line 737 prints `npx build-glyphs Font.ttf` with no version pinned and never mentions `package.json` (0 hits). Per Geo D14, pin the glyph builder to an **exact version in `package.json` — never bare `npx`** (use an exact-version `npx --package=<exact>` / npm-script form). The D14 CI check extension IS present in the book (fail on `.keep`-only stubs); only the pin is missing. The emitted range (0-255 … 65280-65535) is broader than D14's compact fontstack (Latin + extended 0-255 through 768-1023) — noted, not a violation on its own.

Decisions for Glenn (v1.2): D14 glyph CLI adoption — pin version first, ranges, fontstack, job location; write the Pack 9 §4 gate extension; D15 delta track (not a full re-audit) for this revision.

# Play Billing & Store Release Engineering Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `play_billing_release_complete_masterbook_v1_1.pdf` — Play Billing & Store Release Engineering Complete 10-Pack Masterbook, all 10 packs + Pack 11 Addendum, 15 pp (Pack 10 sits first in the PDF file order, then Packs 1–9; Pack 11 Addendum is the new final page set). Packs: 1 PBL 9.1 Core & Products; 2 Ack, Pending & Restore; 3 Offline Entitlements & Flavors; 4 Subscriptions & RTDN; 5 Play Integrity API; 6 App Signing & AAB Hygiene; 7 R8, Symbols & 16 KB / API 36; 8 Tracks, Vitals & Auto Backup; 9 Billing QA & Release CI; 10 Gallery, Decoder & Index (4 blueprints, 22-row decoder, 3 prompt templates, Top 8 Golden Rules); 11 Addendum — Play All-Files-Access (MANAGE_EXTERNAL_STORAGE) & Declaration Form (D5 policy material: permitted core-functionality categories vs automatic rejections, Declaration Form + pre-submission checklist, walkthrough-video link, track/flavor hygiene, SAF-fallback runtime flow).

Fit here — strongest fit. Corrections, verified in code: C1 — HuntingDog ships billing-ktx:7.1.1 as a DEAD dependency (app/build.gradle.kts:87, freeImplementation). Zero BillingClient construction anywhere — the only "billing" hit in all of app/src/main is a Settings string (HuntingDogApp.kt:223): "trial activation and checkout unavailable". PBL 7's Play deadline passed Aug 31, 2026 (extension Nov 1, 2026, also passed). When checkout is built it must target 9.1.0. C9 — Pack 3's EntitlementRepository is HALF-BUILT. The contract exists (EntitlementContract.kt:37: EntitlementTier FREE/PRO_TRIAL/PRO_UNLOCKED/LIFETIME_PRO, 7-value ProFeature enum, EntitlementSnapshot.hasAccess(), the interface) and HoundToolRouter.kt:25,31 gates on it — but no class implements the interface, no Keystore HMAC cache exists, no refreshFromPlayIfOnline. The book's Pack 3 is the completion spec, not a description. C8 — HuntingDog has NO signingConfig and NO buildTypes block at all (grep -c signingConfig = 0). Release builds are debug-signed by default. C10 — versionCode is 1. C19 — the API 36 gate is ALREADY live, not upcoming (Aug 31, 2026 has passed) — HuntingDog is already at targetSdk 36 (compileSdk 37). C2 — Pack 1's SkuDetails sentence is imprecise (PBL 8.0.0 removed the methods; PBL 9.0.0, 2026-05-19, deleted the types); the pin itself (billing-ktx:9.1.0, 2026-06-18) is verified real and current. C3 — the book never states the billing-ktx Kotlin floor (2.2+); HuntingDog 2.2.10 meets it. C4 — Pack 9's CI gate is broken three ways, do not copy verbatim (fragment with no on:/jobs:/runs-on:; the Python assertion is a substring check on the whole readelf -l output — a correct gate parses every PT_LOAD's p_align; ./gradlew :app:bundleProRelease only exists in HuntingDog, the only pro flavor). C5 — Feb 1, 2027 16 KB date VERIFIED against Google's official page-size guide — but Google has moved this date before (May 2025 said Nov 1, 2025), so re-check Play Console before release. C11 — no release.yml in any repo's own workflows; no bundleRelease in any CI. C13 — Pack 4 (RTDN) and Pack 5 (Integrity server-decode) have no backend to run on; both backend halves are unimplementable until one exists. C12 — allowBackup="false" here (AndroidManifest.xml:25 + fullBackupContent="false" :26) — Pack 8's exclusion advice is moot here.

Decisions for Glenn: D1 HuntingDog billing — delete the dead 7.1.1 dep or build checkout on 9.1.0 (one-time lifetime vs subscription?); D2 signing route (upload key + CI secret vs Azure Trusted Signing ~$10/mo vs SignPath free for OSS — still open from Windows D1 / Gradle D6 / Git D2; no keystore exists anywhere); D3 release.yml adoption order (Atlas #10 first, or LexiForge K2, or HuntingDog — token-blocked, draft-from-here, Glenn applies); D4 versionCode scheme before any first Play upload; D7 EntitlementRepository completion.

Working notes (tuned to this repo): `~/workspace/research_notes/play-billing-release-master-handbook-notes.md` (338 lines) on Phoenix's side.

## v1.1 (7 Dec 2026) — Pack 11 Addendum (D5)

PDF swapped to `play_billing_release_complete_masterbook_v1_1.pdf` (1,527,431 bytes, +139,563 vs v1.0; 15 pp; md5 `d34794bd22b5b9a924aee0bee58b8e4a`; Drive source modified 7 Dec 2026 20:03 CST). Supersedes the v1.0 placed by PR #9 (14 pp, md5 `f6927f7e90c0e2d3b94dc91541832a7f`, removed in this commit). Text diff vs v1.0: additions only, 55 added lines, 0 removed — a new Pack 11 Addendum, "Play All-Files-Access (MANAGE_EXTERNAL_STORAGE) & Declaration Form" (D5 policy material): permitted core-functionality categories vs automatic rejections (file managers/backup permitted with Declaration Form; media taggers/readers/games rejected), Declaration Form + pre-submission checklist, walkthrough-video link, track/flavor hygiene, SAF-fallback runtime flow (`Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`, `Environment.isExternalStorageManager()`), manifest snippet scoping the permission to flavors/tracks submitting the form. Packs 1–10 are text-identical to v1.0. The D5 material is directly relevant here (offline map-file management) as well as to file-manager-style apps.

Watch item (NOT fixed by v1.1 — PDF left as printed, do not edit): Pack 1 line 157 still reads "minSdk 23, target SDK 35+" while the rest of the book pins 36 (`targetSdk = 36`, Pack 7 "R8, Symbols & 16 KB / API 36"). Read 36 as the target; `35+` is a floor that includes 36, not a separate target.

# Offline Mesh / CRDT Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `offline_mesh_crdt_complete_masterbook_2_gc7k.pdf` — Offline Mesh / CRDT Complete 10-Pack Masterbook, all 10 packs, 12 pp (Pack 10 is 3 pp, first in file order; Packs 1–9 are 1 dense page each). Packs: 1 Transports & Permissions (BLE/Nearby/Wi-Fi Direct/Wi-Fi Aware/LoRa, neverForLocation); 2 BLE GATT, Queue & MTU (sequential Mutex queue, MTU 517, GATT 133, gatt.close()); 3 Nearby & Wi-Fi Direct (P2P_CLUSTER/STAR, BYTES vs FILE, authDigits, AOSP fallback); 4 CRDTs & HLC Clocks (HLC, per-field LWW, OR-Set, tombstones); 5 Merkle-DAG & Delta Sync (SHA-256 content addressing, HELLO/WANT/BATCH, CBOR); 6 Local-First SQLite Sync (append-only sync_ops, peer cursors, WAL, UUID keys); 7 Mesh E2EE & QR Pairing (Ed25519, X25519 ECDH, AEAD, replay nonces, SAS); 8 Gossip, TTL & DTN (store-and-forward, ttlHops cap, seenCache LRU, jitter); 9 Chaos Simulator & CI (seeded drop/skew/partition, Strong Eventual Consistency); 10 Gallery (4 blueprints, 22-row decoder, 3 templates, Top 8 rules).

Fit here — strongest fit. Corrections, verified in code: C1 — Packs 1–3 + 7 are largely ALREADY BUILT in WO-006 (merged 55344b3). The MeshTransport interface (MantleMeshTransport.kt: BLE / WIFI_DIRECT / MESHTASTIC_LORA / QR_OFFLINE bearers, SignedMeshPacket, Flow<SignedMeshPacket>), the Ed25519-sign + X25519-ECDH + AES-GCM envelope (MantlePacketCodec.kt:114–151, 12-byte nonce, 64-byte signature, canonical CBOR with exact keys), and hand-rolled canonical CBOR (CanonicalCbor.kt, 65,536-byte cap) are all built. Zero HLC/CRDT/sync_ops/tombstone/Merkle/gossip/TTL/DTN hits anywhere — the only packet type is PinSharePayload ("pin_share"). Packs 4–9 are WO-007-shaped, and WO-007 is held pending audit. C2 — HuntingDog skipped Nearby Connections entirely; the book's "AOSP fallback" IS the shipped transport. Pack 3 is a migration alternative that would ADD a Play Services dependency the app deliberately avoids — any finding proposing Nearby must name that trade-off. C3 — MTU: the book's 517 is the Android max, not what HuntingDog uses (247, AndroidMeshTransport.kt:539, fallback 23, rationale unverified). Do not "fix" it to 517 on the book's say-so. C4 — Pack 2's GATT discipline is half-built here (state guarded by synchronized blocks, closes on teardown, chunked writeNext() — but zero Mutex/withLock hits and no op timeout; whether concurrent writes are serialized was not verified — verify before claiming Pack 2 satisfied). C5 — Pack 7's forward secrecy is NOT what HuntingDog built. Key agreement is static-static ECDH between identity keys (:126, :149); zero hits for rekey/rotate/ephemeral/forward-secrecy in the mesh package. A compromised identity key decrypts past traffic. Read-only audit finding (Mantle boundary), not a drive-by fix. Counter-note: HuntingDog signs every envelope with Ed25519 (:129, :145) — stronger than the book's frame, which carries no per-frame signature. C6 — Replay protection is a hook with a permissive default (isReplay: (String) -> Boolean = { false } (:138); zero call sites outside the codec supply it). The book's decoder row 18 (monotonic nonce + seen_msg_ids) is not live. C7 — neverForLocation is MOOT for HuntingDog (field app needs GPS; book says so itself).

BOUNDARY: Sovereign Mantle is off-limits for direct work (Claude Code/Opus 5.5 only) — flag-only, never investigate/fix/touch. This book is a reference set and the audit lens is read-only tracks with draft PR plans only; no fixes, no touching Mantle internals, Glenn sole merge authority.

Decisions for Glenn: D1 Pack 4/5/6 as WO-007 scope vs keep WO-006 as one-shot pin shares (audit decides); D2 forward-secrecy gap + wire isReplay on by default (audit track, Mantle boundary); D3 MTU 247 vs 517 (document the rationale; don't change on the book's say-so); D4 Nearby vs shipped raw BLE + Wi-Fi Direct (Play Services trade-off).

Working notes (tuned to this repo): `~/workspace/research_notes/offline-mesh-crdt-master-handbook-notes.md` (477 lines) on Phoenix's side.

## v1.1 (5 Dec 2026) — Patched

- `offline_mesh_p2p_sync_crdts_complete_masterbook_v1_1_2_zxva.pdf` — 1,323,312 bytes (+1,334 vs v1), 12 pp, same pack order and file order. First mesh book with real metadata: Title "Offline Mesh, P2P Sync, BLE / Wi-Fi Direct & CRDTs — Complete 10-Pack Masterbook (v1.1 Patched)", Subject "Meshtastic GPLv3 Licensing Boundary, Ephemeral X25519 Forward Secrecy & Default-ON Replay Protection", Author "Sovereign Engineering Masterbook Series". The version lives only in the metadata Title — no "v1.1" string in the body text. The whitespace-insensitive diff shows exactly 5 content change sites; everything else is byte-identical in content.

What changed: decoder row 3 → "LoRa / Meshtastic (GPLv3: wire bridge only)"; decoder row 18 → "**Default-ON** monotonic nonce + `seen_msg_ids`"; Pack 1 transport table LoRa row → "GPLv3 warning: wire-protocol bridge only; never link GPLv3 SDK in closed apps"; Pack 7 §9.1 comments → "NEVER static-static ECDH: breaks forward secrecy!" and "replay guard MUST default ON (fail-closed: drop nonce <= high_water)"; Pack 7 §9.2 threat table → static-static ECDH as the Packet Sniffing never-do, Default-ON replay as the control, "Defaulting replay protection OFF" as the never-do.

**C8 FIXED (in the book)** — first handbook in the program to name the Meshtastic license at all (GPLv3, wire-protocol bridge only, never link a GPLv3 SDK in closed apps). It does NOT resolve Atlas issue #16: the book's rule is a design constraint, not a license clearance. **C5/C6 SHARPENED in the book, code gap unchanged** — v1.1 now names HuntingDog's exact shipped shape: static-static ECDH (`MantlePacketCodec.kt:126,149`, re-verified 5 Dec) and `isReplay` defaulting to `{ false }` (`:138`, zero call sites supply it). The findings are sharper, not closed. **N3 (Atlas .proto vendoring) is N/A here** — HuntingDog links no Meshtastic SDK; its mesh is hand-written BLE/Wi-Fi Direct + canonical CBOR. Everything else unchanged: decoder still 22 rows, Packs 1–6, 8, 9 unchanged, no version pins added, unsourced ranges unchanged.

Working notes updated in place: `~/workspace/research_notes/offline-mesh-crdt-master-handbook-notes.md` (v1.1 §0–§12, re-verification log 5 Dec 2026).

# Transit, GTFS / GTFS-RT & Offline Multimodal Routing Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `transit_gtfs_multimodal_routing_complete_masterbook_8_pg2x.pdf` — Transit, GTFS / GTFS-RT & Offline Multimodal Routing Complete 10-Pack Masterbook, all 10 packs, 12 pp (Pack 10 is 3 pp, first in file order; Packs 1–9 are 1 pp each). Real metadata this time (Title/Subject/Keywords, Author "Sovereign Engineering Masterbook Series", Producer pypdf, no date/version). Packs: 1 GTFS Core & Time Math (> 24:00:00 integer seconds, noon-minus-12h DST anchor, 7 core files); 2 Offline SQLite & Shapes (WITHOUT ROWID, (stop_idx, dep_sec), Polyline6, atomic swap); 3 GTFS Realtime Protobuf (FeedMessage, TripUpdate, VehiclePosition, Alert, 180 s TTL); 4 Static + RT ETA Fusion (downstream delay propagation, trip_id drift, live/sched badges); 5 RAPTOR & CSA Routing (round-based Pareto, transfer buffers, footpath tables); 6 Multimodal Street Engines (Valhalla vs OTP vs OSRM, first/last-mile barriers); 7 Fares v2, Headways & A11y (integer-cent fares, frequencies.txt, wheelchair_boarding, pathways); 8 Live Maps & Stop Alerts (repeatOnLifecycle polling, MapLibre GeoJSON, location FGS alert); 9 Validation & Routing CI (gtfs-validator, 25:15 overnight & DST fixtures, Pareto CI); 10 Gallery (4 blueprints, 22-row decoder — count verified, 4 agent prompts, Top 10 Golden Rules; rule 10 is printed as "0." — a typesetting glitch).

Fit here — Pack 8 only. Zero real GTFS/transit surface in HuntingDog (the only "transit" hit is `docs/WORK_ORDERS.md:48`, device-QA prose, not transit). MBTiles is live and is the in-house reference: `OfflineMapPackManager.kt` (extension allowlist `pmtiles`/`mbtiles`, SHA-256 id, path-traversal guards — the `../../safe.mbtiles` test), `NativeMapCanvas.kt` (`mbtiles://` + `pmtiles://file://` URLs, `textureMode(true)`), `LocalMapStyle.kt`, `OfflineTileRenderTest.kt` (renders real raster pixels from an MBTiles without network). Packs live in `noBackupFilesDir/map_packs` — already the directory the Geo book's Pack 5 prescribes. The book's atomic-swap + validation + backup-exclusion rules are the audit lens on this store. The book itself is written for Metro IntelliTrip (a live Metro Transit trip planner with a hand-built GTFS parser, GTFS-RT protobuf decoder, custom STIDX binary timetable index, and OTP hybrid router) — its sharpest findings there (C1 `stop_sequence` never decoded in the GTFS-RT path, so loop-route joins are wrong; C4 no SQLite timetable at all — STIDX instead; C5 RAPTOR-lite planned as MP-05, not built; C12 PR #24 MBTiles is the book's Pack 8 already written) do not apply to HuntingDog's code, which has no transit path to get wrong.

Decisions for Glenn: D1–D10 are Metro IntelliTrip decisions (STIDX vs Pack 2 SQLite, stop_sequence decode, delay propagation, 180 s RT TTL + ETag, RAPTOR-lite MP-05, GTFS-Fares v2, PR #24 merge, synthetic mini_gtfs.zip CI, Polyline6/Douglas-Peucker, MnDOT traffic). For HuntingDog the audit question is the Pack 8 lens on the map-pack store only.

Working notes (tuned to this repo): `~/workspace/research_notes/transit-gtfs-multimodal-routing-master-handbook-notes.md` on Phoenix's side.

# OSS Licensing / Compliance / SBOM Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `oss_licensing_compliance_sbom_complete_masterbook_v1_1.pdf` — Open-Source Licensing, Commercial Compliance & SBOM Governance Complete 10-Pack Masterbook, all 10 packs, 12 pp A4 (Pack 10 is 3 pp, first in file order; Packs 1–9 are 1 pp each). Real metadata (Title, Subject "SPDX, CycloneDX 1.7, AI Model Weights, Copyleft Boundaries, and Commercial Compliance CI", Author Gemini, Producer pypdf, no date/version). Packs: 1 License Taxonomy (permissive → weak/strong copyleft → non-commercial, no-license trap); 2 Copyleft & Linking (static vs dynamic, LGPLv3 §4, IPC/wire boundaries, clean-room); 3 AI Model & Weight Terms (code vs weight license, research-only traps, GGUF inheritance); 4 Media, Fonts & Maps (SIL OFL 1.1, OSM ODbL, CC0/CC-BY/NC, game IWADs); 5 Android Attribution (AboutLibraries 15.3.0 strict mode, native .so overrides, stores); 6 Polyglot Auditing (pip-licenses, reuse, FFmpeg GPL flag, JUCE/Godot/Docker); 7 SBOM Standards 2026 (CycloneDX 1.7, SPDX 3.0, CISA 2026 elements, PURL, ML-BOM); 8 Dual-License & NOTICE (Apache NOTICE, Free/Pro flavors, CLAs, trademark separation); 9 CI License & SBOM Gates (fail-closed Trivy/Syft workflow, waivers, PR dependency review); 10 Gallery (4 blueprints, 22-row decoder — count verified, 4 agent prompts, 10 Golden Rules).

Fit here — medium. HuntingDog's own LICENSE is MIT. The dead `billing-ktx:7.1.1` dependency (`app/build.gradle.kts:87`, `freeImplementation`) is a Pack 5 / Rule-10 prune: an unused library inflating the SBOM, APK size, and compliance surface for zero value. MobileCLIP and DJI are prospective only: zero `mobileclip` hits anywhere except the CV handbook README, and no DJI SDK dependency in `app/build.gradle.kts` (the DJI adapter is a stub + sim) — no DJI SDK-terms exposure and no MobileCLIP exposure today; both decisions (CV D6 rule-in-or-out, DJI SDK terms when the real SDK lands) are prospective. Corrections, verified in code or live: C2 — Pack 9's CI workflow as printed violates Glenn's SHA-pin decision (`anchore/sbom-action@v0` + `aquasecurity/trivy-action@master`) AND is a fragment (starts at `jobs:`, no `on:`/name/checkout) — do not copy verbatim; re-pin to SHAs first. C3 — Pack 9's `scanners: "license"` + `severity: "HIGH,CRITICAL"` combination is suspect (license findings carry no severity); verify before copying. C4 — AboutLibraries 15.3.0 verified current (13 Oct 2026) but the book never states its toolchain floor (AGP 9 / Kotlin 2.4 / compileSdk 37); HuntingDog (Kotlin 2.2.10, compileSdk 37) is the closest repo in the program to it. C13 — zero license/SBOM CI gates in ANY repo (no trivy/syft/pip-licenses/reuse/sbom hits in any repo's workflows); Pack 9 is greenfield everywhere. C17 — Pack 8's "Free + Pro Flavors" row is muddled wording: if the core is shared and Pro links it, GPL applies to the combined work in BOTH flavors — the flavor boundary contains nothing, and that matters for HuntingDog's free/pro dual editions. C1 — Pack 6 mislabels JUCE/Tracktion as AGPLv3; both are GPLv3/commercial dual (AGPL would trigger on network use; GPLv3 does not).

Decisions for Glenn: D6 HuntingDog MobileCLIP rule-in-or-out (carried from CV book D6) + DJI SDK terms when the real SDK lands; D3 Pack 9 gate adoption order + SHA re-pinning (token-blocked — draft-from-here, Glenn applies); D8 AboutLibraries 15.3.0 adoption order + toolchain bumps; D10 SBOM-per-release (CycloneDX 1.7 + SHA256SUMS.txt) — Atlas #10 release job is the natural first.

Working notes (tuned to this repo): `~/workspace/research_notes/oss-licensing-compliance-sbom-master-handbook-notes.md` on Phoenix's side.

## v1.1 (5 Dec 2026) — Patched

PDF updated to `oss_licensing_compliance_sbom_complete_masterbook_v1_1.pdf` (Title metadata "…Masterbook (v1.1 Patched)", Author now "Sovereign Engineering Masterbook Series"). Exactly 4 change sites, all in Packs 6 and 9; Packs 1–5, 7, 8, 10 are text-identical (all 22 decoder rows, 4 prompts, 10 Golden Rules unchanged). No new content beyond the corrections.

- **C1 FIXED** — Pack 6 table + dual-license callout now read GPLv3 (not AGPLv3) for JUCE/Tracktion, with "no SaaS network-use trigger" noted.
- **C2 PARTIALLY FIXED** — Pack 9 workflow now has `on: [pull_request, push]` and all three actions as `@<40-char-commit-sha>` placeholders with "(never @v4/@v0/@master!)" warnings. Still a fragment (no `name:`, `permissions:`, step names) and a placeholder is not a pin — resolve real SHAs before copying verbatim.
- **C5 PARTIALLY FIXED** — hard-block tier now reads "Fails PR (exempt own GPL-3.0 on GPLv3-by-design repos)" with an allowlist comment, but only as a parenthetical, no worked policy; Pack 10's decoder row and Golden Rule 9 still read as unconditional "block GPL-*".
- **C3 STILL WRONG** — `severity: "HIGH,CRITICAL"` retained verbatim next to `scanners: "license"`.

New decisions D11 (lens must resolve real 40-char SHAs + add `permissions:`/`name:` before the Pack 9 gate lands; never paste the placeholders) and D12 (Tagger carve-out mechanism must be designed and reconciled with Pack 10's unconditional rows). Lens: delta track, not a full re-audit.

# Multimedia / MediaStore / FFmpeg / Whisper Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `multimedia_mediastore_ffmpeg_whisper_complete_masterbook_6_g07d.pdf` — Multimedia Tagging, Android MediaStore, FFmpeg & On-Device Speech / Whisper Complete 10-Pack Masterbook, all 10 packs, 12 pp A4 (Pack 10 is 3 pp, first in file order; Packs 1–9 are 1 pp each). Real metadata (Title, Subject "ID3v2.3/MP4/FLAC Tagging, ExifInterface 1.4.2, Scoped Storage MediaStore, FFmpeg LGPL, and whisper.cpp Android JNI", Author Gemini, Producer pypdf, no date/version). Packs: 1 Audio Tag Formats (ID3v2.3 vs v2.4, MP4 atoms, FLAC Vorbis, DJ-frame preservation — GEOB/PRIV); 2 EXIF, XMP & Privacy (ExifInterface 1.4.2, ACCESS_MEDIA_LOCATION, GPS strip); 3 Scoped Storage & MediaStore (createWriteRequest(), IS_PENDING, API 33–36 permissions); 4 Thumbnail Resilience (guarded loadThumbnail(), MediaMetadataRetriever fallback, OOM); 5 FFmpeg & ffprobe LGPL (JSON probe, -c copy, +faststart, 16 kHz WAV, LGPL check); 6 On-Device Whisper & VAD (VOICE_RECOGNITION, 16 kHz PCM, Q5_1 sizing, 16 KB ELF align); 7 Cancellation & Delivery (abort_callback atomic JNI, single-flight Mutex, .tmp SHA-256); 8 Art, LUFS & Batch Safety (6-step atomic commit, 1000 px cover cap, ReplayGain, LRC); 9 Golden Fixtures & CI (synthetic FFmpeg tones, PCM MD5 invariance, abort latency test); 10 Gallery (4 blueprints, 22-row decoder — counted, 4 agent prompts, 10 Golden Rules — rule 10 is mis-numbered "0." in the book).

Fit here — MediaStore/EXIF/thumbnail rules apply to the field-vault photo path; no Whisper surface yet, but the capture + VAD shape is relevant to the voice orb. Corrections, verified in code or live: Pack 4 is the pre-written Tagger B2 work order (guarded three-tier loader + rotation + `(uri, dateModified, size)` cache keys + CI lint rule) — Vision's `PhotoThumbs` + `ThumbStore` is the in-house reference implementation; the Tagger's two raw `loadThumbnail` sites (`StorageBridge.kt:356`, `:512`) with the fallback split across them are the exact gap. Pack 6 gets **n_threads right where the audio book got it wrong — 2, not 4**, for the Dimensity 6300 (2P+6E) — the same principle as LexiForge LA-M1. Pack 5's LGPL rule does NOT indict the Tagger (GPLv3 by design, FFmpegKit `full+gpl` deliberate) but DOES bite every other repo: if HuntingDog ever bundles FFmpegKit, it must be the LGPL build + MediaCodec for H.264, or the app inherits GPLv3. Pack 7's Range resume + StatFs 2x disk check are delivery rules no repo implements today (Local AI Pack 8 says 1.5x — the books disagree; Glenn's call). Book-internal errors: E2 NDK floor r28+ here vs r27+ in the audio book (cite the `-Wl,-z,max-page-size=16384` flag, not the version); E4 `detectPerformanceCoreCount()` is not a real Android API (pseudo-code — read `/sys/devices/system/cpu/cpu*/topology` or hardcode 2 for the Dimensity 6300); E6 the book's Q5_1 ~60 MB model pick is unverified against the FFmpegKit `whisper` filter. What this book does NOT cover: yt-dlp/cookies/bot-wall (absent), Oboe (zero hits), Media3/ExoPlayer (not named).

Decisions for Glenn: D6 FFmpegKit build policy per repo — Tagger = GPL build, all other apps = LGPL build (recommend recording as a standing rule); D5 disk-space rule 2x vs 1.5x; D1–D4, D7–D10 are Tagger/MemoirForge decisions (B2 ThumbnailRepository, ExifInterface 1.4.2 migration, createWriteRequest batch consent, whisper.cpp JNI migration, Q5_1 verification, loudnorm tag-vs-normalize).

Working notes (tuned to this repo): `~/workspace/research_notes/multimedia-mediastore-ffmpeg-whisper-master-handbook-notes.md` on Phoenix's side.

# Android Background Work, Foreground Services, Sensors & Thermal Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `android_background_sensors_thermal_complete_masterbook_1_gji9.pdf` — Android Background Work, Foreground Services, Sensors & Thermal / Core Affinity Complete 10-Pack Masterbook, all 10 packs, 12 pp A4 (Pack 10 is 3 pp, first in file order; Packs 1–9 are 1 pp each). Real Title/Subject metadata (Subject "API 35-36 FGS Timeouts, WorkManager 2.12.0, GNSS/Sensors, big.LITTLE Core Affinity, and Thermal Headroom", Author Gemini, Producer pypdf, no date/version). Packs: 1 Background Decision Tree API 35–36 (Coroutines vs WorkManager vs UDT vs FGS vs AlarmManager, BOOT_COMPLETED FGS restrictions); 2 FGS Types & 6-Hr Timeout (dataSync/mediaProcessing 6 hrs/24 hrs, onTimeout(startId, fgsType), Play declaration); 3 WorkManager 2.12.0 (enqueueUniqueWork + Policy.KEEP, constraints, backoff, 10-min window, 10 KB Data cap); 4 Location & Raw GNSS (5 m distance filter, accuracy ≤ 25 m, elapsedRealtimeNanos, GnssStatus lock UI); 5 Hardware Sensors (TYPE_ROTATION_VECTOR, GeomagneticField declination, barometer, batching, remapCoordinateSystem); 6 big.LITTLE Core Affinity (dynamic P-core count via cpuinfo_max_freq 85% threshold, ADPF PerformanceHintManager, never hardcode n_threads = 4); 7 Thermal Headroom API 36 (getThermalHeadroom(10), ≤ 1 Hz / NaN rule, OnThermalHeadroomChangedListener, shedding ladder); 8 Doze, Buckets & WakeLocks (bounded acquire(timeoutMs) + finally release(), Standby Buckets, Vitals thresholds); 9 ADB Profiling & QA (force-idle, thermalservice override-status 3, Perfetto, WorkManagerTestInitHelper, merged-manifest FGS audit); 10 Gallery (4 blueprints, 22-row decoder, 4 agent prompts, 10 Golden Rules — rule 10 printed as "0.").

Fit here — strongest fit. Packs 4/5 plumbing is BUILT: `FieldSensorRepository.kt` (240 lines) — callbackFlow + awaitClose (unregisters listeners/location/GnssStatus), GnssStatus satellites-used count, `elapsedRealtimeNanos` age math (120 s freshness), `remapCoordinateSystem`, declination, pressure 300–1100 hPa guard, rotation vector with accel/mag fallback, lifecycle gating (`HuntingDogApp.kt:82` — `sensors.setForeground` only when lifecycle STARTED and tab is Map or Settings). But the filter gap is live (C6): the location listener accepts any non-mock fix with finite in-range coords — accuracy is displayed but never used to reject — and the request is `GPS_PROVIDER, 1000L, 0f` (1 s / 0 m, no distance filter). Pack 4's ≤ 25 m + 5 m filter is the one missing piece. The book standardizes on ≤ 25 m everywhere, resolving set #28's 25-vs-20 inconsistency in favor of 25. C7 — FGS permissions declared, NO `<service>` declared: the manifest declares `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_LOCATION` but no `<service>` at all — permissions with nothing to use them; if a location FGS is ever added, the service declaration must land with it. Packs 3/6/7 are new ground: zero WorkManager / WakeLock / thermal / `PerformanceHintManager` / `n_threads` hits in the repo. Pack 6 is the LexiForge LA-M1 fix shape printed in a book (runtime P-core detector via `cpuinfo_max_freq`, 85% threshold — a tuning constant, not a measurement; trap: the snippet's fallback `(cores/2)` IS the LA-M1 shape — the fallback must be 2, never `(cores/2)`). Pack 7 thermal headroom is entirely new capability (zero thermal API hits in all seven repos swept). Book-internal: C12 the BOOT_COMPLETED blocklist is incomplete (omits `dataSync`, `phoneCall`, `mediaProjection` — use Google's list); C13 thermal poll rate is inconsistent (≤ 0.2 Hz in §7.1 vs ≤ 1 Hz in the decoder — safe rule: poll every 5–10 s with a NaN guard).

Decisions for Glenn: D5 HuntingDog — add the Pack 4 filter (≤ 25 m accuracy + 5 m distance filter on `FieldSensorRepository`), and declare a location FGS service or drop the orphaned FGS permissions; D7 WorkManager adoption — who goes first (LexiForge GGUF downloads, HuntingDog offline sync/indexing, IndiOSINT ledger checkpoints, or defer); D8 thermal shedding ladder — adopt for HuntingDog field sessions + LexiForge GGUF inference, or reference-only (the ADB drill `thermalservice override-status 3` makes it testable on Glenn's Moto G without a heat gun); D1 LA-M1 detector vs fixed 2 (LexiForge).

Working notes (tuned to this repo): `~/workspace/research_notes/android-background-sensors-thermal-master-handbook-notes.md` on Phoenix's side.

## v1.1 (5 Dec 2026) — Patched

- **LA-M1 fallback FIXED in-book (v1 §12 C15).** Pack 6 §6.1 P-core detector fallback now reads `return 2 // Safe fallback: NEVER cores/2 (returns 4 on 2P+6E SoCs!)`, and Pack 10 Prompt 1 now reads "(fallback = 2, never cores/2; counting cores ≥ 85% max clock, clamped 1..4)". Prompt 1 is now the complete LA-M1 work order. The book changed in exactly two sites (the fallback snippet and Prompt 1); everything else is content-identical to v1.
- Repo side still live: `DEFAULT_N_THREADS = 4` (`LocalGgufLlmProvider.kt:129`) and `safeThreadsFor=(cores/2).coerceIn(2,4)` (`DeviceSpecInspector.kt:56`) are still where they were, test-locked. The fix the book now prints is the shape LA-P1 should take — fixed 2, or the v1.1 detector exactly as printed. Either way the test lock has to change.
- Still wrong in v1.1: C12 (BOOT_COMPLETED blocklist still omits dataSync/phoneCall/mediaProjection), C13 (thermal poll rate still inconsistent), C14 (API 36 headroom-listener level unconfirmed), C17 (85% threshold still a tuning constant), C20 (Golden Rule 10 still printed as "0."). Repo findings C1–C11 stand unchanged.
- Lens: delta track, not a full re-audit.

# Handbooks

Reference masterbooks placed here as read-only documentation. They are not
part of the app build. Each entry below links the PDF in this directory and
summarises the findings that matter to this repo. Glenn is the sole merge
authority for any work derived from them.

## Offline Backup, Restore, Encrypted Portability & Schema Migration — Complete 10-Pack Masterbook

- PDF: `offline_backup_restore_encrypted_portability_complete_masterbook.pdf` (1,299,748 bytes, 12 pp A4)
- Set #59 (Wave 4). Closes matrix gap #8: backup, restore & data portability (LexiForge X-M1).
- Notes: `~/workspace/research_notes/offline-backup-restore-portability-master-handbook-notes.md`

### Fit for HuntingDog: MEDIUM-STRONG

- **C6 — vault key is device-bound; track export exists, vault backup doesn't.**
  `VaultDatabase.kt`: Room + SQLCipher 4.21.0, version 3, with real
  `Migration(1, 2)` and `Migration(2, 3)` — Pack 6 discipline partially
  present (a migration chain exists; no golden fixtures, no exportSchema
  note). `VaultKeyStore.kt`: envelope encryption — random 32-byte SQLCipher
  password, AES-wrapped by a Keystore key, wrapped blob persisted,
  `password.fill(0)` after use. Same device-bound shape as IndiOSINT: a raw
  vault copy would be unreadable on a new phone. Pack 3's portable-passphrase
  shape is the missing piece for the vault. No vault backup/export exists.
  What exists: SAF `CreateDocument("application/gpx+xml")` /
  `("application/geo+json")` track export in `MapScreen.kt` with a good
  plaintext warning ("Including private locations writes an UNENCRYPTED file
  to your chosen destination, including secret spots and tracks"), and an
  `OpenDocument` import path (`importPack`, `importSpatial`). Pack 4's SAF
  shape is proven in-app; Packs 1/2/3/5 for the vault are not.
- **C2 — the allowBackup="false" D2D finding.** HuntingDog (targetSdk 36):
  `allowBackup="false"`, **no** `data_extraction_rules`. Google's own docs:
  `data_extraction_rules` arrived in API 31; for apps targeting API 31+,
  `allowBackup="false"` still turns off cloud backup but **no longer turns
  off device-to-device transfer** — that needs `data_extraction_rules`.
  The book's Pack 8 never states this. MemoirForge has the most complete
  opt-out in the program (exclude-everything rules) and is the model.
- **C9 — Pack 9's "zero emulator needed" JVM suite does not cover SQLCipher
  apps as printed.** HuntingDog's vault is SQLCipher, so the bit-flip /
  round-trip / golden-restore gates need a device leg (or a SQLCipher-capable
  JVM harness).
- **C10 — the book never names an Argon2id implementation for Android.**
  Argon2id is not in the Android SDK (PBKDF2WithHmacSHA256 600k iterations is
  the zero-dependency choice); Bouncy Castle's `Argon2BytesGenerator` is the
  usual JVM path. Book params (64 MiB, t=3) are stronger than OWASP minimum
  (m=19 MiB, t=2), so the params are defensible; the implementation and the
  measurement on the 4 GB Moto G are missing.
- **C1 — the book's size numbers are template values, not Glenn's repos.**
  "137 MB lexicons, 141 MB Whisper weights, 140 MB models" describe no repo
  here. Do not quote them in a PR body. The direction of the advice
  (rebuildable assets in `noBackupFilesDir`, never in backups) is right.

### Decisions for Glenn

- **D5 — HuntingDog vault portability: passphrase .sbk export, or vault stays
  non-portable?** The vault key is device-bound by design; a portable export
  needs a passphrase-derived key (Prompt 2) and a decision about what it
  covers (vault DB only, or + media/attachments per Pack 7). Interacts with
  the mesh identity story — the mesh keys are device-bound too; decide
  whether backup portability extends to them or explicitly excludes them.
- **D3 — D2D gap: add `data_extraction_rules.xml`?** Decide the posture
  (exclude-everything like MemoirForge, or include-with-exclusions like
  Atlas). Prompt 3 is the work order.
- **D8 — Golden CI (Pack 9): adopt the 6-gate suite?** SQLCipher apps need a
  device leg or a SQLCipher-capable JVM harness (C9). Fixtures < 50 KB,
  committed per schema version.
- **D10 — One key-management rule across apps: portable = passphrase-derived,
  never Keystore-wrapped.** Any export whose key is Keystore-wrapped must be
  labeled same-device-only in UI and docs; any export offered as portable
  must use a passphrase KDF (Argon2id per the book, or PBKDF2 ≥ 600k as the
  zero-dependency floor).

### Verified correct in the book (no correction)

VACUUM INTO added SQLite 3.27.0, cannot run inside a transaction, takes only
a read lock on the source; Auto Backup 25 MB/app cap; ZipEntry.STORED for
already-compressed media; SAF CreateDocument/OpenDocument with zero storage
permissions and magic-byte validation, never `File(uri.path)`; Room
`Migration(n, n+1)` chain, `fallbackToDestructiveMigration()` destroys
restores; PRAGMA quick_check / user_version; `data_extraction_rules` API 31+;
"Keystore keys die with the phone" — correct, and live in HuntingDog today.

# Jetpack Compose Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 4 Dec 2026 (Drive) and placed here 7 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `jetpack_compose_complete_masterbook.pdf` — Jetpack Compose Complete 10-Pack Masterbook, all 10 packs, 63 pp. Packs: 1 UI & Screen Architecture; 2 Canvas HUDs, Maps & Audio EQ; 3 Motion, Gestures & AGSL Shaders; 4 Architecture, StateFlow & Offline Data; 5 Testing, ADB QA & Release Hardening; 6 Material 3 Theming & Adaptive Layouts; 7 AI, Voice & Hardware Visual Quick-Peek; 8 Visual UI Wireframe Gallery; 9 Full-Screen App Archetypes Gallery; 10 Master Call-It-By-Name Index & Prompt-Builder.

Fit here — strongest gap, ranked #1 in the Drive masterbook gap audit (6 Dec 2026). The entire UI is Compose: `kotlin.plugin.compose`, `compose-bom:2026.11.01`, Material 3, 11 Kotlin files with `androidx.compose` imports (`HuntingDogApp`, `MapScreen`, orb, sheets/drawers). The book's pack map is HuntingDog-shaped: Pack 2 Canvas HUDs/Maps, Pack 4 Room/FTS5/SQLCipher vaults, Pack 5 Compose UI tests + 16 KB + R8 + Free/Pro flavors, Pack 7 GGUF LLM / PTT voice / sensors / CameraX / BLE mesh / Keystore.

Source — Google Drive folder "Jetpack Compose Cheat Sheets (10-Pack)", file "00 - Master Handbook (All 10 Packs Combined).pdf", 2,200,787 bytes, modified 2026-12-04. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `39370a1989c082279add8c6cd347b2d8b941beff1acf461808ae248917284c62`).

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.

# On-Device AI & Local LLMs Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026 (Drive) and placed here 7 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `on_device_ai_local_llms_complete_masterbook.pdf` — On-Device AI & Local LLMs Complete 10-Pack Masterbook, all 10 packs, 24 pp. Packs: 1 GGUF, Quantization, KV Cache & Decoding; 2 Runtimes, Ollama, Android & Local RAG; 3 Agents, MCP, Context & Pitfalls; 4 KV-Prefix Caching, Prompt Templates & Sessions; 5 Android NDK llama.cpp, Threads, Thermal & OOM; 6 Structured Output, GBNF & Speculative Decoding; 7 Local Embeddings, VLMs & Cross-Encoder Rerankers; 8 Offline Model Delivery, SHA-256 & Storage Hygiene; 9 Benchmarking, Peak RSS & CI Model Gates; 10 Master Index, Superset Decoder & AI Gallery.

Fit here — ranked #2 in the Drive masterbook gap audit (6 Dec 2026). llama.cpp GGUF via JNI is a headline feature: `app/src/main/cpp/hound_llama_jni.cpp` + `CMakeLists.txt`, `SharedGgufLoader` / `SharedGgufStore` / `SharedGgufMigration`, LFM3-1.7B model, shared `.Sovereign_GGUFs` store. Book Pack 5 is Android NDK llama.cpp (JNI, threads, thermals, OOM defense); Pack 2 covers Android NDK/JNI + mmap.

Source — Google Drive folder "On-Device AI & Local LLMs Cheat Sheets (4-Pack)", subfolder "10-Pack Masterbook (Complete Box Set)", file "00 - On-Device AI & Local LLMs Complete 10-Pack Masterbook (24 Pages).pdf", 1,721,385 bytes, modified 2026-12-05. The 10-pack supersedes the 4-pack in the same folder; the 4-pack combined file was NOT placed. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `01dbaed97445afcf648ed6819037373121840b4e431f8f4fe7f019848b7c0d0b`).

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.

# CV / OCR / Drone Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `cv_ocr_drone_complete_masterbook_6_w2tp.pdf` — CV / OCR / Drone Complete 10-Pack Masterbook, all 10 packs, 12 pp (Pack 10 is 3 pp, Packs 1–9 are 1 pp each, cheat-sheet depth throughout). Packs: 1 On-Device Vision Runtimes (LiteRT, ONNX Runtime XNNPACK, MediaPipe, 16 KB ELF); 2 CameraX & Tensor Hygiene (KEEP_ONLY_LATEST, close() in finally, letterbox, rotation); 3 YOLO / RT-DETR, NMS & Track (IoU NMS 0.45, inverse letterbox, ByteTrack IDs); 4 Offline OCR & Dewarping (bundled ML Kit, Tesseract LSTM, 4-pt warp, whitelists); 5 pHash/dHash & Forensics (64-bit dHash, Hamming, MobileCLIP, EXIF privacy/SHA); 6 Low-Latency RTSP & Media3 (150 ms buffer, RTP-over-TCP, hardware Surface, reconnect); 7 MAVLink & Tactical HUD (GLOBAL_POSITION_INT, ATTITUDE, stale >2 s alarm, FOV); 8 Motion, Trail-Cam & Thermal (sub-ms motion gate, CLAHE dusk, Ironbow LUT, FGS watch); 9 Golden CI & Latency Budgets (fixed fixture IoU/CER tests, 33 ms budget, .tlog replay); 10 Gallery (4 blueprints, 22-row decoder, 3 prompt templates, Top 8 Golden Rules).

Fit here — strongest fit (Packs 6, 7, 8, 9). Corrections, verified in code or live: C6 — HuntingDog's drone surface is a stub + sim, not a live aircraft link. DjiDroneAdapter.connect() always fails ("DJI aircraft bridge requires physical SDK registration"); executePhotoReconAndReturn() returns emptyList() even on success; only SimulatedDroneAdapter works (fake sim_<id>_wp<idx>.jpg filenames). DroneTelemetry has 5 fields — no attitude, heading, link age, or GPS fix quality — so Pack 7's DroneHudState is a schema to grow into, not a mapping. Zero MAVLink/RTSP/Media3/CameraX/ONNX in HuntingDog. DJI MSDK v5 verified live: App Key registration required (internet on first launch unless offline license/LDM), highest supported API level 35, arm64-only, no emulator; Pilot 2 opened to third-party plugins Nov 30, 2026. The FAA VLOS + DNR compliance interlock is real safety gating — a different control from the book's stale-link alarm; both belong in the HUD. DJI_DRONE_RECON is a gated entitlement (EntitlementContract.kt:21). C7 — Zero RTSP in any repo. Every "rtsp" hit is a substring false positive. No Media3/ExoPlayer dependency exists anywhere. Pack 6 is greenfield everywhere. RtspMediaSource is @UnstableApi. C8 — MobileCLIP 512-d verified, but the LICENSE is the story. MobileCLIP ships under Apple's AMLR license: research purposes only, excludes commercial exploitation/product development/use in any commercial product. Same family as the Atlas Meshtastic blocker (#16). Licensed-clean alternatives: SigLIP (Apache 2.0) or the hub's EmbeddingGemma spine. C1 — the book pins NO versions for anything; filled in live: CameraX 1.7.0 (Nov 18, 2026); Media3 1.11.1 stable; ONNX Runtime 1.32.0 (Nov 13, 2026); LiteRT 2.4.0; ML Kit bundled text-recognition 16.0.1; Tesseract Android 4.9.0 (Tesseract 5.5.1). Pack 4's snippet prints a literal <pinned-bundled-version> placeholder — do not paste it; use 16.0.1. C15/C16/C18/C19 — template values, not measurements: "4-pt warp + CLAHE boosts accuracy 2×", all Pack 6 RTSP latencies, Pack 8's "80% battery"/"0.5 ms", Pack 9's IoU ≥ 0.75 / CER ≤ 5% are unsourced. The .tlog replay idea is the strongest in the pack for HuntingDog but needs a real flight first.

Decisions for Glenn: D3 HuntingDog drone — real DJI MSDK v5 vs stay sim-only (App Key + internet-on-first-launch vs offline-first); D4 Grow DroneTelemetry toward Pack 7's DroneHudState (attitude/heading/linkAgeMs); D5 RTSP/Media3 1.11.1 adoption for the drone feed; D6 MobileCLIP licensing — rule in or out (SigLIP/EmbeddingGemma instead).

Working notes (tuned to this repo): `~/workspace/research_notes/cv-ocr-drone-master-handbook-notes.md` (625 lines) on Phoenix's side.

## v1.1 (5 Dec 2026) — Patched

- `cv_ocr_drone_complete_masterbook_v1_1_4_hh6b.pdf` — 1,365,687 bytes (+402 vs v1), 12 pp, same pack order and file order. Metadata now present: Title "On-Device Computer Vision, OCR & Drone / RTSP Telemetry — Complete 10-Pack Masterbook (v1.1 Patched)", Author "Sovereign Engineering Masterbook Series", Subject names the "MobileCLIP License Gate". Single-issue patch, verified by full-text diff (26 diff lines, all accounted for): the MobileCLIP license gate (C8) is now printed in the book itself. Pack 5 toolkit MobileCLIP row → "License warning: research-only weights — use Apache/MIT SigLIP/OpenCLIP for commercial apps" (the "red truck at gate" example query is dropped); Pack 10 decoder row → "MobileCLIP (research-only; use Apache SigLIP for prod) + sqlite-vec".

**C8 FIXED (in the book)** — the book now prints the research-only warning itself, in both Pack 5 and the decoder, and recommends SigLIP/OpenCLIP for commercial apps — exactly the v1 correction (Apple AMLR research-only; SigLIP Apache 2.0 / EmbeddingGemma as licensed-clean alternatives). D6 is effectively answered by the book's own recommendation; Glenn's explicit licensing call still stands formally, but there is no longer a book-vs-code conflict to resolve.

Nothing else changed: C1 still NO version pins anywhere (Pack 4's snippet STILL prints the literal `<pinned-bundled-version>` placeholder — use the live pins: CameraX 1.7.0, Media3 1.11.1, ONNX Runtime 1.32.0, LiteRT 2.4.0, ML Kit bundled 16.0.1, Tesseract Android 4.9.0); C15 "4-pt warp + CLAHE boosts accuracy 2x" STILL printed (unsourced multiplier); C16 Pack 6 RTSP latencies UNCHANGED (template values); C18 "80% battery" STILL printed; C19 Pack 9 thresholds UNCHANGED (IoU ≥ 0.75 / CER ≤ 5% template, Python snippet still assumes a `vision_pipeline` module that exists nowhere); C20 decoder rollup inconsistency UNCHANGED (Hamming ≤ 8 vs Pack 5's ≤ 5 / 6–10 tiers). C2–C7, C9, C11–C14, C17 HOLD, re-verified against current mains. One v1 ingest gap corrected in the notes: C10 amended — Vision Engine DOES have a live on-device TFLite surface (bundled `selfie_segmenter.tflite` via `tflite_flutter: 0.12.1`), missed by the v1 grep.

Working notes updated in place: `~/workspace/research_notes/cv-ocr-drone-master-handbook-notes.md` (v1.1 §0, re-verification 5 Dec 2026).

# Android Security Hardening Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026 (Drive) and placed here 7 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `android_security_hardening_complete_masterbook.pdf` — Android Security Hardening Complete 10-Pack Masterbook, all 10 packs, 21 pp. Packs: 1 Secrets, Android Keystore & Cryptography; 2 Network Security, TLS, OkHttp & WebView; 3 Manifest, IPC, Storage & Release Hardening; 4 BiometricPrompt, CryptoObject, StrongBox & Attestation; 5 SQLCipher, Scoped Storage, FileProvider & Screen Privacy; 6 Deep Links, Intent Redirection, Tapjacking & Providers; 7 NDK Memory Safety, JNI Hardening & 16 KB ELF Flags; 8 OAuth2 PKCE, Passkeys & Single-Flight Sessions; 9 Security Testing, APK Self-Audit, R8 & SHA-Pinned CI; 10 Threat-Surface Gallery, Superset Decoder & 10-Pack Index.

Fit here — ranked #3 in the Drive masterbook gap audit (6 Dec 2026). SQLCipher vault (`sqlcipher-android:4.21.0`, `VaultDatabase`, `VaultKeyStore`), AndroidKeyStore (`MeshIdentityStore`, `KeySecurityProbe`), BouncyCastle 1.81, Ed25519/X25519 E2EE mesh. Book Pack 5 is SQLCipher + Keystore + zeroize + `FLAG_SECURE` — the exact pattern; Packs 1–3 cover Keystore/crypto/network.

Source — Google Drive folder "Android Security Hardening Cheat Sheets (4-Pack)", subfolder "10-Pack Masterbook (Complete Box Set)", file "00 - Android Security Hardening Complete 10-Pack Masterbook (21 Pages).pdf", 1,598,953 bytes, modified 2026-12-05. The 10-pack supersedes the 4-pack in the same folder; the 4-pack combined file was NOT placed. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `4f18ef7b8bc73bc1539d21c2fd3bd6ae8f8ac4d5a580f953162501e462a7350e`).

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.

# Kotlin & Android Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026 (Drive) and placed here 7 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `kotlin_android_complete_masterbook.pdf` — Kotlin & Android Complete 10-Pack Masterbook, all 10 packs, 25 pp. Packs: 1 Core Kotlin, Null Safety, Coroutines & Flow; 2 Architecture, Room SQLite, Hilt DI & WorkManager; 3 Gradle KTS, Flavors, NDK, 16 KB & ADB QA; 4 Networking, OkHttp, Retrofit & Offline-First Sync; 5 Lifecycle, Process Death, SavedState & Navigation; 6 Foreground Services (API 34-36), Notifications & Doze; 7 Scoped Storage, MediaStore, SAF & DataStore; 8 Performance, Memory, StrictMode & Baseline Profiles; 9 Kotlin Testing, Turbine, Migrations & Compose UI QA; 10 Visual Gallery, 15-Row Decoder, Muse Prompts & 10-Pack Index.

Fit here — ranked #4 in the Drive masterbook gap audit (6 Dec 2026). Base stack for everything: Kotlin 2.x, `kotlinx-coroutines-android:1.10.1`, `kotlinx-serialization-json:1.8.0`, Room 2.7.2, lifecycle/ViewModel, KSP. The 10-pack supersedes the 4-pack; era anchors Kotlin 2.1.0 / Room 2.7.0 / NDK r28+ / API 34–36.

Source — Google Drive folder "Kotlin & Android Cheat Sheets (4-Pack)", subfolder "10-Pack Masterbook (Complete Box Set)", file "00 - Kotlin & Android Complete 10-Pack Masterbook (All 10 Packs Combined).pdf", 1,934,456 bytes, modified 2026-12-05. The 10-pack supersedes the 4-pack in the same folder; the 4-pack combined file was NOT placed. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `56731780ea22d05fcab8d7a5afff9899ba7ba9d7fb043c088ba4231330b96bea`).

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.

# Android Gradle KTS, NDK & 16 KB Compliance Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026 (Drive) and placed here 7 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `android_gradle_kts_ndk_16kb_complete_masterbook.pdf` — Android Gradle KTS, NDK & 16 KB Compliance Complete 10-Pack Masterbook, all 10 packs, 21 pp. Packs: 1 Gradle KTS Architecture, Version Catalogs & Lifecycle; 2 Build Types, Product Flavors & Dual-Edition Apps; 3 Dependencies, BOMs, KSP & Multi-Module Convention Plugins; 4 R8 Shrinking, ProGuard Rules, Resource Shrinking & Retrace; 5 Android NDK, CMake Integration, ABIs & Native Packaging; 6 Google Play 16 KB Page-Size Compliance; 7 APK vs AAB Signing, Play App Signing & Bundletool; 8 Gradle Build Performance, Config Cache & Disk Isolation; 9 GitHub Actions Android CI-CD, 16 KB Gates & Play Tracks; 10 Master Index & Visual Gallery.

Fit here — ranked #5 in the Drive masterbook gap audit (6 Dec 2026). `ndkVersion 27.2.12479018`, native `.so` via CMake, AGP 8.7.3, R8 release builds. The 16 KB ELF Play deadline (A-P3-30, 1 Feb 2027, per the local-model spec) is a live repo item. Book Pack 6 is the 16 KB gate; Packs 3–5 cover Gradle/KTS, R8, NDK/CMake/ABIs.

Source — Google Drive folder "Android Gradle KTS, NDK & 16 KB Compliance Cheat Sheets (10-Pack)", file "00 - Android Gradle KTS, NDK & 16 KB Compliance Complete 10-Pack Masterbook (21 Pages).pdf", 1,857,423 bytes, modified 2026-12-05. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `c1f957284d9a60ac96032929097a56fe60b107f86d34926f1a1888fb5de4dc94`).

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.

# SQL & SQLite Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026 (Drive) and placed here 7 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `sql_sqlite_complete_masterbook.pdf` — SQL & SQLite Complete 10-Pack Masterbook, all 10 packs, 24 pp. Packs: 1 Core Queries, Joins, Grouping & CTEs; 2 FTS5, JSONB, sqlite-vec & Graph CTEs; 3 Indexing, WAL PRAGMAs, Migrations & Pitfalls; 4 Window Functions, Keyset Pagination & Analytical SQL; 5 Transactions, WAL Checkpointing & Lock Elimination; 6 Schema Craft STRICT Tables, WITHOUT ROWID & Triggers; 7 Covering Indexes, Expression Indexes & EXPLAIN PLAN; 8 Safe Migrations, Live Backups, Integrity & Recovery; 9 SQLite in Python, Android Room, Node & CI Gates; 10 Schema Gallery, Superset Decoder, Engine Chooser & Index.

Fit here — ranked #6 in the Drive masterbook gap audit (6 Dec 2026). Room 2.7.2 + SQLCipher vault, `app/schemas/` Room schema exports (v5 migration), `VaultDatabase`. Note: no FTS in HuntingDog — zero `FTS` hits in `AtlasRepository.kt`; the book's FTS content is not the fit, Room/SQLite/migrations are.

Source — Google Drive folder "SQL & SQLite Cheat Sheets (4-Pack)", subfolder "10-Pack Masterbook (Complete Box Set)", file "00 - SQL & SQLite Complete 10-Pack Masterbook (24 Pages).pdf", 1,844,512 bytes, modified 2026-12-05. The 10-pack supersedes the 4-pack in the same folder; the 4-pack combined file was NOT placed. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `c599d23c75c89bb3a0962ea926a6c40a8cbeb391b5bfaf91f2a635a83e10d3cc`).

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.
# Android Sensors, GNSS & CameraX Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026 (Drive) and placed here 7 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `android_sensors_gnss_camerax_complete_masterbook.pdf` — Android Sensors, GNSS & CameraX Complete 10-Pack Masterbook, all 10 packs, 21 pp. Packs: 1 Android Location & GNSS — LocationManager, Fused & Satellites; 2 GPS Track Recording, Drift Filtering, GPX Export & Battery; 3 Compass, Magnetometer, Barometer & Sensor Fusion; 4 CameraX Architecture — Preview, ImageCapture & ImageAnalysis; 5 EXIF Metadata, GPS Geotagging, Privacy Scrubbing & Thumbnails; 6 Offline Field Math — Haversine, Bearing, MGRS-UTM & Solar-Lunar; 7 Field Connectivity — BLE Sensors, Wi-Fi Direct & USB OTG; 8 Android 14-16 Permissions, Scoped Storage & Background Survival; 9 Field-Companion Testing — Mock GPS, Sensor Replay & Device QA; 10 Master Index & Visual Gallery.

Fit here — ranked #7 in the Drive masterbook gap audit (6 Dec 2026). CameraX 1.3.4 (`camera-core`/`camera2`/`lifecycle`/`view`, `QrScanner.kt`, zxing-core 3.5.3), `ACCESS_FINE_LOCATION`, sensors package (`FieldSensorRepository`, `HardwareSensorDeviceTest`), GNSS field use.

Source — Google Drive folder "Android Sensors, GNSS & CameraX Cheat Sheets (10-Pack)", file "00 - Android Sensors, GNSS & CameraX Complete 10-Pack Masterbook (21 Pages).pdf", 1,875,327 bytes, modified 2026-12-05. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `299f605b4f0059c36b1983b69e944584f7e45176106a34b9f9af5e7042faeb0f`).

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.
# Testing & QA Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026 (Drive) and placed here 8 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `testing_qa_complete_masterbook.pdf` — Testing & QA Complete 10-Pack Masterbook, all 10 packs, 21 pp. Packs: 1 Test Pyramid, Unit Testing & Test Doubles; 2 Integration, Contract, Database & Flow Testing; 3 E2E, Device Smoke & CI Quality Gates; 4 Property-Based Testing, Fuzzing & Mutation Testing; 5 Snapshot, Visual Regression & Golden-File Testing; 6 Async, Concurrency, Race-Condition & Stress Testing; 7 AI, RAG & Agent Evaluation Golden Sets & Recall-K; 8 Performance, Load & Soak Testing k6, Benchmarks & Leaks; 9 Flaky-Test Triage, Coverage Strategy & Quality CI; 10 QA Strategy Gallery, Superset Decoder & 10-Pack Index.

Fit here — QA D15 applies to this repo (one JSON file per run at docs/qa/runs/<date>_<sha>.json, status pass | fail | flaky | quarantined); the repo runs JVM unit tests plus CI gates on PRs, and Pack 3 (E2E / device smoke / CI quality gates) and Pack 9 (flaky-test triage, coverage strategy) map directly onto the standing merge rule (CI green on the PR head AND MERGEABLE/CLEAN).

Source — Google Drive folder "Testing & QA Master Cheat Sheets (4-Pack)", subfolder "10-Pack Masterbook (Complete Box Set)", file "00 - Testing & QA Master Complete 10-Pack Masterbook (21 Pages).pdf", 1,597,983 bytes, modified 2026-12-05. The 10-pack supersedes the 4-pack in the same folder; the 4-pack combined file was NOT placed. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `e0ddd213e6d9f0ddfa40787c27a716e55a2db17e99f0066b3569f98152a24102`). Note: a newer 10-pack file, "00_Testing_QA_Master_Complete_10_Pack_Masterbook_v1.2.pdf" (1,601,566 bytes, modified 2026-12-06), sits at the root of the same Drive folder; the placed file is the 10-pack 00 from the "10-Pack Masterbook (Complete Box Set)" subfolder per the placement order, and the v1.2 delta was not re-verified here.

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.

# Android Graphics Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026 (Drive) and placed here 8 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `android_graphics_complete_masterbook.pdf` — Android Graphics, Filament, Lottie & JankStats Complete 10-Pack Masterbook, all 10 packs, 21 pp. Packs: 1 Google Filament & .filamat PBR Materials; 2 Lottie & dotLottie in Jetpack Compose; 3 Compose Canvas, Path & AGSL RuntimeShader; 4 In-App Frame Measurement — Jetpack JankStats & FrameMetrics; 5 Compose Graphics Performance — graphicsLayer, drawWithCache & Blur; 6 Filament Advanced — glTF 2.0, IBL Lighting & Touch Picking; 7 Compose Motion, Shared Element Transitions & Spring Physics; 8 Android Hardware Surfaces — SurfaceView, TextureView & Vulkan; 9 GPU Profiling, Overdraw Audits & Screenshot QA; 10 Master Index & Visual Gallery.

Fit here — the entire UI is Compose (MapScreen, orb, sheets/drawers) with Canvas HUDs and maps; Pack 3 (Compose Canvas, Path & AGSL), Pack 4 (JankStats & FrameMetrics) and Pack 5 (graphicsLayer, drawWithCache & Blur) map directly onto the map UI and HUD rendering paths, and Pack 2 (Lottie) covers the splash/animation layer used across the Sovereign fleet.

Source — Google Drive folder "Android Graphics - Filament, Lottie & Compose Canvas Cheat Sheets (4-Pack)", subfolder "10-Pack Masterbook (Complete Box Set)", file "00 - Android Graphics, Filament, Lottie & JankStats Complete 10-Pack Masterbook (21 Pages).pdf", 1,875,047 bytes, modified 2026-12-05. The 10-pack supersedes the 4-pack in the same folder; the 4-pack combined file was NOT placed. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `c92e4beb09540e170aa472131135a7b3690691d483b08ebf7a7c61c9eed157d5`).

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.
# Git & GitHub Actions CI-CD Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026 (Drive) and placed here 8 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `git_github_actions_complete_masterbook.pdf` — Git & GitHub Actions CI-CD Complete 10-Pack Masterbook, all 10 packs, 20 pp. Packs: 1 Git Mastery, Branching, Rescue & gh CLI; 2 GitHub Actions Workflows, Matrix & Caching; 3 Security, OIDC, Releases & Reusable Workflows; 4 Git Worktrees, Bisect, Interactive Rebase & Clean Branches; 5 Supply-Chain Hardening 40-Char SHA Pinning & zizmor; 6 Release Engineering release.yml, Checksums & Attestations; 7 Runner Portability, Shell Safety & Composite Actions; 8 Rulesets, Merge Queues, CODEOWNERS & PR Hygiene; 9 .gitattributes, Pre-Commit Hooks & Secret Purge Recovery; 10 CI-CD Gallery, Superset Decoder & 10-Pack Master Index.

Fit here — the repo runs on GitHub Actions CI (the standing merge rule is CI green on the PR head AND MERGEABLE/CLEAN, squash-merge, prune after confirming), work is done through `gh` CLI and the Git Data API, and Pack 5 (SHA pinning & zizmor) and Pack 8 (rulesets, merge queues, CODEOWNERS) map directly onto how PRs are placed, verified and merged here.

Source — Google Drive folder "Git & GitHub Actions CI-CD Cheat Sheets (4-Pack)", subfolder "10-Pack Masterbook (Complete Box Set)", file "00 - Git & GitHub Actions CI-CD Complete 10-Pack Masterbook (20 Pages).pdf", 1,604,153 bytes, modified 2026-12-05. The 10-pack supersedes the 4-pack in the same folder; the 4-pack combined file was NOT placed. Downloaded and hash-verified against the Drive source (MD5 match, SHA-256 `55150905c264ad2ad01a3fa24c091937b838a9af96970122d8f45e07f590536f`). Note: a newer 10-pack file, "00 - Master Git & GitHub Actions CI-CD Handbook (10-Pack Complete Edition v1.1).pdf" (1,608,836 bytes, modified 2026-12-07), sits at the root of the same Drive folder; the placed file is the 10-pack 00 from the "10-Pack Masterbook (Complete Box Set)" subfolder per the placement order, and the v1.1 delta was not re-verified here.

Draft placement. `docs/handbooks/` does not exist on main yet, so this PR creates it; README add/add conflicts with the sibling handbook draft PRs are expected — only the first merges cleanly, the rest need rebase + a cumulative index between merges.
