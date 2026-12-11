# REA auto-copy: on-device routing pack model from Gaia GPS pattern 7D (ideas-only)

- Source pattern: Gaia GPS **2025.5** (version code 10060), package
  `com.trailbehind.android.gaiagps.pro`, developer Outside, Inc. — pass-2
  decomp report `~/workspace/huntingdog/rea/pass2-workers/gaia-gps-decomp.md`,
  §7 pattern **7D** ("On-device Valhalla routing with offline routing tiles,
  turn-by-turn + voice").
- Source licence: **proprietary — ideas-only, no code copied.** Gaia GPS is a
  closed-source commercial app; nothing decompiled was pasted, no method
  bodies were read, and no Valhalla code or dependency is added here. The
  only borrowed text is one short user-facing sentence (the offline-snapping
  degradation message), recorded below with its provenance.
- Glenn authorized this copy 8 Dec 2026 ("fully authorize complete UNBLOCK
  and auto-copy" + the Gaia/HuntWise decomp-resume go-ahead ~16:40 CST);
  wave-4 dispatch item 04, minimal slice only.
- Target base: HuntingDog main `bd647a38f430ad59d57bb2c0026a65f382450ef9`
  (verified live at dispatch; Plan D #25 merged, Room schema v6 — this slice
  stores no Room rows, so no migration).

## What Gaia does (observed behaviour, from the decomp spec)

Routing is on-device, not a server call. A shipped `assets/valhalla.json`
config carries the whole routing contract — a 1 GB tile cache, snap
tolerances, map-matching parameters, and per-mode service limits. Routing
tiles are downloaded **per area** by a foreground service
(`RoutingTileDownloadService`), as a data type separate from the area's map
tiles. When snapping is requested in an area with no offline routing data,
the UI degrades honestly: "Snapping is unavailable in this area while
offline. Download this area when you have internet access to enable offline
routing." Turn-by-turn runs as its own foreground location service with
voice directions and a maneuver list.

## What was built (minimal slice only)

| Pattern element | Fresh implementation (no Gaia code) |
| --- | --- |
| Routing tiles as a separate per-area download | `core/map/RoutingTilePack.kt` — `RoutingTilePack` model (SHA-256 content id, `areaId`, name, bounds, tile count, size, format version) + `RoutingTilePackManager` registry (`<id>.routing` data file + `<id>.routing-pack.json` registration, atomic staging write, orphan/corrupt listing — the same integrity shape as `OfflineMapPackManager`, no shared code). One pack per area; re-import of identical bytes is idempotent. Own `PackDownloadQueue` instance, so routing downloads ride the same queue/progress/retry/free-space gate as map packs without colliding on ids. |
| Offline-snapping-unavailable degradation message | `SnappingMessages.OFFLINE_UNAVAILABLE` + `offline_snapping_unavailable` in `strings.xml` (same text, kept in sync) + `RoutingAvailability.checkSnapping()` returning `Covered` / `UnavailableOffline` / `UnavailableNoPack`. The offline sentence is adapted from Gaia's observed copy; the online no-pack sentence is HuntingDog's own wording. |
| Shipped routing config as the contract | `app/src/main/assets/routing-config.json` + `core/map/RoutingConfig.kt` — per-mode limits, snap tolerances, map-matching params, isochrone limits, tile-cache size in one JSON, parsed and range-checked at load. `engine` is **null**: no engine is selected or bundled in this slice. `RoutingConfig.DEFAULT` is the shipped contract as code defaults, used when the asset cannot be read. |

Tests: `core/map/RoutingTilePackTest.kt` (registry, idempotency,
orphan/corrupt, traversal safety, queue wiring, all three availability
outcomes) and `core/map/RoutingConfigTest.kt` (shipped-shape parse, empty-JSON
defaults, shipped-asset parse, strict rejection of missing/unknown modes and
out-of-range values, `loadOrDefault` fallback). No Room changes, so no
migration; `THIRD_PARTY_LICENSES.md` untouched (ideas-only, no vendored code).

## Config numbers: observed vs chosen

Exact values taken from the decomp spec (Gaia's shipped `valhalla.json`):
tile cache 1,000,000,000 bytes; node snap tolerance 5; radius 50; search
cutoff 35,000; map-matching sigma_z / gps_accuracy 4.07, beta 3, breakage
distance 2,000, interpolation distance 10, search radius 40 / 100; turn
penalty factors auto 200, pedestrian 100, bicycle 140, multimodal 70;
isochrone max contours 4, max time 120.

Per-mode `serviceLimits` are **HuntingDog defaults chosen inside the ranges
the spec records** (max_distance 500,000–5,000,000 m, max_locations 20–50,
max_alternates 2) — the spec records ranges, not Gaia's exact per-mode
numbers, so no per-mode value here is presented as Gaia's: auto 5,000,000 m /
50 locations, bicycle 1,000,000 / 30, pedestrian 500,000 / 20, multimodal
2,000,000 / 50, truck 5,000,000 / 20, transit 2,000,000 / 50, all with
max_alternates 2. Trace is not a service-limit mode here: it is a
map-matching action, covered by `mapMatching`, not a route mode.

## What is NOT wired in (open work / follow-up)

- **No routing engine.** Nothing routes today: `RoutingConfig.engine` is
  null, `SnappingAvailability.Covered` means only that the area's routing
  data is on-device. Engine evaluation (Valhalla vs alternatives against
  HuntingDog's MapLibre offline stack) is its own decision — the pattern is
  "on-device routing engine + per-area routing-tile packs", not "Valhalla
  specifically". Do not pick Valhalla from this PR.
- **No turn-by-turn service, no voice directions, no maneuver list.** Gaia
  runs turn-by-turn as a separate foreground location service with voice;
  that is a later slice once an engine exists.
- **No download transport.** The queue exists (`RoutingTilePackManager
  .downloadQueue`); no network fetcher fills routing packs yet, and no
  Download Center / Map Tools UI lists them. The fetcher + UI is a later
  slice.
- **No entitlement decision.** Map packs gate free edition to one pack;
  routing packs carry no gate yet — whether free/pro limits apply to them
  is a follow-up decision, not something to guess in this slice.
- **No `areaId` enforcement beyond convention.** `areaId` should be the id
  of the `OfflineMapPack` the routing data covers; the link is by
  convention, not a foreign key, because packs live as files, not Room rows.
- **No routing-data format.** Pack bytes are opaque to this registry; the
  future engine defines and validates the payload format (and its version
  bumps `FORMAT_VERSION`).

## Verified / assumed / untested

- Verified live this run: main head `bd647a38`; Room schema version 6 in
  `VaultDatabase.kt` (line 271) and `app/schemas/.../6.json` (no migration
  needed); `OfflineMapPackManager` / `PackDownloadQueue` storage and queue
  shapes read from main; Kotlin 2.2.10 + kotlinx-serialization-json 1.8.0 +
  JUnit 4.13.2 in the Gradle files (all APIs used here are available).
- Verified standalone (no Android SDK on this VM): `routing-config.json`
  parses as JSON and equals the test's embedded copy; `strings.xml` is
  well-formed XML.
- Assumed: Gradle unit tests run with the module dir as working dir, so the
  shipped-asset test (`File("src/main/assets/routing-config.json")`) resolves;
  it skips via `Assume` rather than failing if the layout differs.
- Untested: **no local Gradle build** (no Android SDK on this VM) — compile
  of the new sources and both test classes is CI-gated. No device run.
