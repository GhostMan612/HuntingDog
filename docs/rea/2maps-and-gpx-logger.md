# REA auto-copy: GPX track writer from 2maps-and (MIT)

- Source: [mikhail-angelov/2maps-and](https://github.com/mikhail-angelov/2maps-and),
  master commit `9359cd29025359c3561d22106586df100e2fe4c8` ("Add MIT license",
  checked live 8 Dec 2026 ~02:15 CST).
- Source licence: MIT, `Copyright (c) 2025-2026 Mikhail Angelov` — read live from
  the source repo `LICENSE`. Target HuntingDog is also MIT
  (`Copyright (c) 2026 Glenn Lee Clark IV (GhostMan612)`); no conflict.
- Glenn approved this copy 8 Dec 2026 (REA candidate 3 of 3).

## What was copied

One file, one narrow slice: the GPX track writer.

| Source file | Target file |
| --- | --- |
| `app/src/main/java/com/bconf/a2maps_and/location/GpxLogger.kt` (4,242 bytes) | `app/src/main/java/com/huntingdog/core/track/GpxLogger.kt` |

`GpxLogger` writes one GPX 1.1 file per session into `filesDir/gpx`
(`<prefix>_yyyyMMdd_HHmmss.gpx`): `startGpxLogging()`,
`appendGpxTrackPoint(location)` per fix (lat/lon, ele, time, hdop, course,
speed), `stopGpxLogging()`. Pure Android SDK + stdlib — no MapLibre, BRouter,
network, or auth dependency, which is why this slice was picked over the
MBTiles style loader and the BRouter wiring (both are larger and overlap
HuntingDog's existing offline-map code).

Adaptations (only these): package renamed to `com.huntingdog.core.track`;
the GPX `creator` string now names HuntingDog and the 2maps-and origin; the
full MIT notice is kept in the file header. No behaviour change.

Attribution is recorded in three places: the MIT header in `GpxLogger.kt`,
a "Vendored source code" section in `THIRD_PARTY_LICENSES.md`, and the MIT
section of `NOTICE`. The machine-readable inventory
(`manifests/third_party_dependencies.json`) is deliberately untouched: its
schema is Gradle package coordinates, and a vendored source file is not a
Gradle dependency, so `tools/generate_sbom.py --check` is unaffected.

## What is NOT wired in (open work)

- No caller exists yet. Intended caller: the track-recording foreground
  service in open draft PR #44 (`core/sensors/TrackRecordingService.kt`) —
  call `startGpxLogging()` on record start, `appendGpxTrackPoint()` per fix,
  `stopGpxLogging()` on stop. PR #44 was verified live to contain no GPX
  writing (no `gpx`/`trkpt`/`FileWriter` matches), so this file complements
  it rather than duplicating it.
- No GPX reader / track list / track display. 2maps-and's `TrackViewModel`
  (list + delete `.gpx` files in the same `gpx` dir, XmlPullParser point
  parsing) and `TrackLayerManager` (MapLibre track line) were read but not
  copied — a later slice can add the reader once recording is wired.
- No unit test is included: the source repo ships no `GpxLogger` test, and
  the class takes `android.location.Location` + `Context`, so a JVM test
  needs Robolectric, which HuntingDog does not currently declare. A
  Robolectric or instrumented test is owed with the wiring PR.

## Verified / assumed / untested

- Verified live this run: source LICENSE text + head SHA; target LICENSE
  text + main SHA `56592c24b115045d52b6643d809bee749ab9f13c`; source file
  contents read line-by-line from the live repo; PR #44 file list + service
  contents (no GPX overlap); `THIRD_PARTY_LICENSES.md` / `NOTICE` live
  contents used as the edit base.
- Assumed: the `filesDir/gpx` directory convention stays shared with any
  future track reader (same convention as 2maps-and's `TrackViewModel`).
- Untested: compile (no Android SDK on this VM — laptop/CI gate), and all
  Android-device runtime (Moto G leg owed). The code is a direct port of a
  file that ships in 2maps-and, but that is not a substitute for a build.

## Ideas-only (left out of this copy)

- MBTiles offline-tile loading path (`MapsLayerManager.loadMapStyleFromFile`):
  reads the MBTiles `metadata.format` row via SQLite and picks a raster
  style (`png`/`jpg` -> `raster_style.json` with an `mbtiles://` URI) or the
  vector `bright.json` style. HuntingDog already has its own offline style
  (`assets/map/huntingdog_offline_style.json`, `LocalMapStyle`,
  `OfflineMapPackManager`, `AndroidMapPackInspector`), so the format-sniffing
  idea is the only transferable bit — consider it when a user-imported
  `.mbtiles` of unknown format needs handling.
- BRouter on-device routing (`EmbeddedBRouter`, `EmbeddedRoutingService`,
  `LocalRoutingClient`, `BRouterResponseParser`, `IRoutingService.aidl`):
  a bound-service wrapper around an embedded BRouter with road-data
  downloads (`RoadDataDownloader`, `RoadDataRegions`). Large surface, needs
  BRouter data packs and a routing UI; spec-only until HuntingDog decides it
  wants turn-by-turn routing at all.
- Placemark handling (`PlacemarkService`, `PlacemarkLayerManager`,
  `PlacemarkFeatureBuilder`, `PlacemarkUtils`): GeoJSON placemark CRUD +
  MapLibre layers. HuntingDog already has tactical pins (`ui/map`,
  `PinIconCatalog`, `QrPinPackCodec`); the transferable idea is the
  placemark-to-GeoJSON-Feature builder shape, not the code.
- Home/track/trip layer managers and the auth module: app-specific, not
  reusable here.

## Sovereign Atlas Engine — ideas-only (no code placed)

Atlas has no repo LICENSE, so no 2maps-and code was copied there. The
transferable ideas, for Atlas's own clean-room implementation if it ever
wants them:

- The MBTiles `metadata.format` sniff + raster-vs-vector style-template
  substitution (`mbtiles://` URI injection into a style JSON template) is
  the smallest idea and fits Atlas's `.mbtiles` acceptance (Atlas decision
  G2 already pins the MBTiles dir to `getExternalFilesDir("mbtiles")`).
- The one-file-per-session GPX writer shape (timestamped filename,
  `<trkseg>` streaming append, UTC `Z` timestamps) is a 100-line pattern
  Atlas could reimplement without copying the source.
- The BRouter bound-service split (AIDL `IRoutingService` + embedded router
  + road-data region downloader) is the architecture to study, not code to
  lift, if Atlas ever adds offline routing.
