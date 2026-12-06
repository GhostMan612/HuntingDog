# WO-011 (WO-006B) — DJI Recon Mission Planner Moto G (2025) QA Receipt

**Verdict: PASS for planning, encrypted persistence, and WPML export on physical hardware. Physical DJI aircraft flight/takeoff/RTH telemetry is NOT flight-tested — no DJI aircraft or DJI App Key was attached during this run, and the app never fabricates a connection, flight, or photo filename.**

- Tested app source: `e833b26c547d26f4123506618bd79f15353ba9ed` (embedded `SOURCE_COMMIT` verified in instrumentation output for both editions). Later documentation-only commits are not claimed as installed.
- Device: Moto G (2025), serial `ZT4222BMWN`, API 36, arm64-v8a.
- App version: `0.1.0-alpha` (unchanged by WO-011).

## Evidence

| Gate | Result |
| --- | --- |
| Seed reproducibility | PASS — `62afeb579ae9714503db0efa578ebef79afc1189a4f2ad0334d6801452e749ae` |
| Python suites | **26 passed** |
| Asset verifier | PASS — zero dead assets, **zero deferred** (`bg_drone_recon.jpg` and `ic_pin_drone.png` promoted to active and referenced: sheet header backdrop and canvas drone markers) |
| JVM | **Free 268 / Pro 267**, zero failures/errors/skips (incl. `ReconComplianceAndWpmlTest`: FAA/DNR bounds, interlock, battery, WPML round-trip, XML escaping, XXE/ZIP-bomb rejection, entitlement gating) |
| Builds | Debug, R8 release, and instrumentation APKs for both editions — **BUILD SUCCESSFUL**; Room schema `4.json` exported |
| Release hygiene | PASS (Free merged manifest measurably BILLING/ProxyBilling/foreground-service free) |
| Moto Android gate | **45 tests/edition PASS** + distinct-PID restarts (Free `22201 → 22250`, Pro `23494 → 23545`), incl. `versionThreeToFourMigrationPreservesPinsJournalLedgerAndSecretGuards`, `droneMissionPersistsAcrossReopen`, `reconSheetReachableAndFreeIsReadOnly`, `djiBridgeFailsHonestlyWhenUnconfigured` |
| Minified release smoke (Moto) | PASS both editions (launch + all five tabs + pid-scoped logcat clean; Free pid `23763`, Pro pid `24219`) |

Unsigned release APK SHA-256 at tested source: Free `8518148a68ec0135600346ee7bfbbd31b3bd89553a6fcfb28b278613cba75daf`, Pro `16214901b514a801c3298d65f657f9a563d0814a411a86c45397c7398753493d`. Locally signed copies used only for the on-device smoke: Free `17a7a000…333e`, Pro `007e0ea6…cddd`.

## What was verified on device

- Non-destructive Room v3 → v4 SQLCipher migration: pins, journal, and mesh ledger preserved; `SECRET_FISHING_SPOT` triggers reinstalled and firing; `drone_missions` table created and usable.
- Encrypted mission persistence across vault reopen (full plan equality incl. waypoint JSON round-trip; `captured_media_json` always `[]` — no fabricated photo filenames).
- `ReconMissionSheet` reachable from Map tools; Free edition shows the read-only Pro/trial capability summary, Pro shows the builder.
- `DjiMobileSdkBridge` with no local `DJI_APP_KEY`: `sdkConfigured=false`, `connect()`/`uploadAndStartWpml()`/`abortAndReturnToHome()` fail honestly, telemetry never reports a connection.

## Explicitly NOT tested

- **No physical DJI aircraft flight, takeoff, waypoint execution, photo capture, or return-to-home telemetry was tested or is claimed.** No DJI aircraft was attached and no DJI Developer App Key was configured (`BuildConfig.DJI_APP_KEY` empty; a real key may only be supplied via gitignored `local.properties`).
- WPML `.kmz` export is verified by JVM round-trip/unit tests against the pinned codec in this repo; import into DJI Pilot 2 / RC and real-aircraft execution must be validated by the operator with their own aircraft before any flight.
- The compliance gate (VLOS + lawful-non-hunting interlocks, <30 % battery rejection, active-season MN DNR warning) is a software interlock, not legal advice or clearance.

## Map tiles clarification

There are no live/remote map tiles by design — this remains an offline-first app with zero remote map fetches. The map opens centered on Minnesota (46.0, −94.5) with bundled vector styling and local markers only; real terrain/bathymetry appears only after importing a local PMTiles/MBTiles pack via Map tools → Import offline pack.
