# Hunting Dog

**Your personal outdoors companion** (`GhostMan612/HuntingDog`)

Hunting Dog is an offline-first native Kotlin Android outdoors reference and encrypted field-journal app. WO-003 adds a MapLibre map, local PMTiles/MBTiles, tactical pins, manual-wind scent estimates, trap timers, and GPX/GeoJSON exchange to the Minnesota atlas and private vault. WO-005 adds the Hound voice orb with deterministic offline tools (WO-010 later bundled a native llama.cpp GGUF bridge with measured Moto G inference — see docs/AI_BENCHMARK_MOTO_G_2025.md), WO-006 adds Sovereign Mantle signed/encrypted mesh packets over QR/BLE/Wi-Fi Direct (WO-012 later verified two-device Moto ↔ BLU BLE/Wi-Fi Direct exchange at bench range — see docs/MESH_INTEROP_QA_MOTO_BLU.md; range characterization remains unclaimed), and WO-007 wires all bundled manifest assets with a restrained Map. Autonomous hunting/recovery recon is excluded.

## Dual-Edition Commercial Flavors

| Edition | Application ID | Model |
| :--- | :--- | :--- |
| `free` | `com.huntingdog` | Core safety/mapping, one offline pack and 25 pins; trial activation and checkout unavailable |
| `pro` | `com.huntingdog.pro` | Full upfront paid edition (`BuildConfig.IS_PRO_EDITION = true`), zero billing SDKs or upsell UI |

## Quick Verification

Prerequisites: Python 3.12+, JDK 17, and an Android SDK with
`platforms;android-37.0` and `build-tools;36.0.0`. Set `JAVA_HOME` to your JDK
and `ANDROID_HOME` to your SDK (or set `sdk.dir` in an untracked
`local.properties` file). The checked-in Gradle 9.3.1 wrapper downloads its
checksum-verified distribution; no global Gradle installation is needed.

```bash
python3 etl/build_mn_seed.py --verify-reproducible
python3 tools/verify_assets_manifest.py
./gradlew testFreeDebugUnitTest testProDebugUnitTest
./gradlew assembleFreeDebug assembleProDebug assembleFreeRelease assembleProRelease
python3 tools/verify_release_hygiene.py
```

In PowerShell:

```powershell
. .\tools\enter_build_shell.ps1
python etl/build_mn_seed.py --verify-reproducible
.\gradlew.bat testFreeDebugUnitTest testProDebugUnitTest assembleFreeDebug assembleProDebug
```

The optional shell helper keeps Gradle/Android user caches, native/JVM temp
files, and Kotlin daemon state in ignored directories under this checkout;
on this canonical `C:\HuntingDog` checkout they stay on C: (the D: checkout is
a pre-reconciliation backup). It changes only the current shell.

CI runs two identical seed builds, JVM reference/query/privacy/entitlement tests,
both app and instrumentation builds, a Pro billing dependency check, and a
separate Android emulator gate. Test reports, APKs, and device-gate results are
retained as Actions artifacts.

## Android Vault Gate

Use a dedicated Android test device/emulator; supply its serial explicitly.
The driver installs debug/test APKs but never clears app data or uninstalls
the app. Its records live in separately named test databases.

```powershell
.\gradlew.bat assembleFreeDebug assembleProDebug assembleFreeDebugAndroidTest assembleProDebugAndroidTest
python tools/verify_android_vault.py --serial emulator-5554
```

The gate exercises SQLCipher wrong-key rejection and non-destructive recovery,
Keystore envelope tamper rejection, secret-spot export guards, Android FTS5,
four-tab navigation with the Settings drawer, encrypted spatial round trips, a non-destructive v1→v2 migration,
and actual raster-pixel rendering from generated local PMTiles and MBTiles fixtures
(no downloaded tiles or network required). It then writes an encrypted sentinel, force-stops
the target app, and reads it in a separate instrumentation process, asserting
that the process ID changed. It runs in **both** editions. Results (including
API/ABI/model) go to `artifacts/android-vault-results.json`. A same-process
close/reopen, skipped restart test, JVM success, or plain SQLite schema check
does not satisfy this gate. Emulator results do not establish physical-device
or hardware-backed/StrongBox protection; WO-004 remains separate.

## Data and Release Boundaries

- The pack contains 4 hunting seasons, 3 fishing records, 2 public lands,
  and 4 survival guides. All regulation entries are **unverified seed data**:
  sources and applicability ranges are shown with **"Verify with MN DNR"**.
  A matching season date is never displayed as legal harvest clearance.
- ETL uses fixed pack revision metadata and sorted inputs; the reproducibility
  command compares SHA-256 across two builds and records the SQLite version.
  This proves repeatability within that toolchain, not across arbitrary
  SQLite versions. Pack revision metadata is not a source verification date.
- `atlas_ref.db` is a replaceable, read-only reference copy opened with the
  SQLCipher SQLite engine for Android FTS5 support. It contains no user data.
- `field_vault.db` uses Room/SQLCipher and a random 32-byte key wrapped with
  Android Keystore AES-GCM in no-backup storage. Missing/corrupt keys and failed
  authentication fail closed; there is no automatic database/key reset.
  Backups are disabled. Uninstalling may permanently destroy vault access.
- Secret spots are normalized to private storage, guarded by SQL triggers,
  and unconditionally excluded at mesh query and export-policy boundaries.
  Sovereign Mantle mesh (WO-006) is implemented for QR/BLE/Wi-Fi Direct with
  Ed25519/X25519 CBOR packets; media import/EXIF processing and encrypted
  cross-edition transfer are not implemented or exposed.
- The old Free trial provider remains a scaffold only. No activation or
  checkout is exposed; restart/expiry/clock-change eligibility gates are still
  required before production entitlements. Pro contains no Play Billing.

WO-002 was explicitly accepted and PR #1 merged at `72b3bcf`. WO-003 was then
accepted and PR #2 merged at `2184489`; WO-004 was accepted and PR #3 merged at
`fbb701e`; WO-005 was accepted and PR #4 merged at `631fa79`; WO-006 was accepted
and PR #5 merged at `55344b3`; WO-007 was accepted and PR #6 merged at `485807f`.
WO-008 final audit/release work proceeds from that baseline.

## Field Sensors and Physical QA (WO-004)

- Live telemetry uses Android `LocationManager.GPS_PROVIDER` and `SensorManager`,
  without a GMS location dependency. GNSS is permission-gated; no mock or cached
  position is substituted for a new fix. Heading uses the rotation vector or a
  tilt-compensated accelerometer/magnetometer fallback. True heading adds Android
  geomagnetic declination only with a fresh fix and adequate compass accuracy.
- The Map status strip shows heading, pressure and an astronomical light-window
  estimate. All light labels retain **Verify with MN DNR**; the common ±30-minute
  offset is not species/date/zone-specific legal harvest clearance.
- Solar events use a pure offline NOAA-style calculation for a requested civil
  `epochDay` (1600–2400); UTC results may cross midnight. Moon phase/illumination
  use a mean synodic approximation. `illuminationPct` is a fraction in `0.0..1.0`,
  converted to percent only for display. JVM fixtures compare the Saint Paul
  solstices/equinoxes against USNO within five minutes.
- Pressure uses a rolling three-hour least-squares trend, a 30-minute minimum
  span and ±1 hPa/hour fast thresholds. Missing hardware, warm-up, stale readings
  and backwards clock changes are explicit unavailable states, not fabricated
  weather/feeding predictions. History is in memory only.
- Sensor/GNSS listeners exist only while Map/Settings has a foreground subscriber or the mesh sheet is open (so SOS packs can attach a live fix).
  Both lifecycle stop and unsubscribe teardown are tested; no foreground tracking
  service or background-location permission is added.
- Debug builds alone register `huntingdog://verify/<tab>?night=0|1`. The five tab
  names are allowlisted; hooks change only navigation/night mode, never vault data,
  permissions or entitlement state.

Commit the source and rebuild so both APKs embed the tested Git SHA, then run
against the explicitly selected, unlocked Moto with Location enabled:

```powershell
. .\tools\enter_build_shell.ps1
.\gradlew.bat testFreeDebugUnitTest testProDebugUnitTest assembleFreeDebug assembleProDebug assembleFreeDebugAndroidTest assembleProDebugAndroidTest
python tools/verify_physical_moto.py --serial <MOTO_ADB_SERIAL>
```

The harness refuses an emulator/other model, never uninstalls or clears app data,
temporarily grants foreground location for QA and restores original grants.
It verifies both editions' complete device/restart suite, a separate fresh
non-mocked GNSS/live-sensor probe, actual vault-key `KeyInfo` level, a disposable
StrongBox probe, listener teardown, and all twenty tab/night screenshots.
Logs are scoped to the app UIDs. Expected negative-test SQL errors are counted
separately; normal UI SQL errors and all fatal/native-link errors fail the gate.
Raw PNG/XML/log evidence stays gitignored in `artifacts/device_qa/moto_g_2025/`.
Only the generated summary/provenance report at `docs/DEVICE_QA_MOTO_G_2025.md`
is committed after observing the real device. A report-only commit may follow
the exact source/APK commit named in that report. WO-004 was accepted and
PR #3 merged at `fbb701e`.

Physical result: [Moto G (2025) evidence report](docs/DEVICE_QA_MOTO_G_2025.md),
tested source `ecea3bf`. Both editions passed 24 device tests, real restart and
fresh GNSS/live-sensor probes, and all 20 tab/night captures. The actual wrapping
keys report `TRUSTED_ENVIRONMENT` (TEE, raw level 1); StrongBox is not advertised.
Pressure samples are real; the rolling trend is honestly marked as warming up.

Solar fixture source: [USNO API](https://aa.usno.navy.mil/data/api), location
`44.9537,-93.0900`, civil dates `2026-03-20`, `2026-06-21`, `2026-09-22`
(UTC−5) and `2026-12-21` (UTC−6). Reference rise/set local times are
07:15/19:25, 05:26/21:03, 07:00/19:10 and 07:47/16:34 respectively.

## Offline Map and Spatial Exchange

- Map is the primary tab, followed by Atlas, Survival and Vault; Settings lives in the right-side drawer. The
  bundled styles contain no remote sources, glyphs, or sprites. Without an imported
  tile pack the map shows local markers, **not bundled terrain**.
- Import local `.pmtiles` (v3, uncompressed/GZIP) or `.mbtiles` using the document
  picker. Files are streamed into no-backup `map_packs/`, checked before registration,
  and addressed by SHA-256. Raster PNG/JPEG/WebP and vector packs with declared
  `vector_layers` are supported. Vector layers use generic geometry styling without
  external fonts or sprites; this is not a cartographic label/style importer.
- Free supports one registered pack and 25 stored pins. Remove a pack to replace it;
  this never removes vault data. Pro has unlimited packs/pins. Synthetic active
  trial snapshots obey the domain contract; the 7-day trial is started locally, while Pro checkout requires Play Billing (unavailable on sideloaded builds).
- Long-press or use **Drop pin**; tap a pin/list entry to edit. All nine tactical
  types, bearing, visibility and trap intervals are supported. New pins are private.
  Secret spots cannot be reclassified after storage. All pin/track data stays in
  SQLCipher; Room v1→v2 adds encrypted breadcrumb storage and v2→v3 adds
  Sovereign Mantle peer/ledger tables, both non-destructively.
- Enter wind **from** degrees manually and select a stand for a downwind scent
  estimate (45° spread, 250 m). No live weather or sensor accuracy is implied.
  Trap timestamps are UTC milliseconds: default interval 24 h; due-soon begins at
  the last quarter of the interval, capped at 6 h; missing/future timestamps fail
  closed. These indicators are not a substitute for legal trap-check requirements.
- Red-light settings switch local styles automatically. Raster imagery is dimmed
  and desaturated; vector overlays use red. Failed GL capability checks retain
  coordinate entry/pack controls rather than constructing a map renderer.
- Standard GPX/GeoJSON exports exclude **all secret spots and private locations**,
  including private tracks. A separate explicit confirmation can include private
  locations in a **plaintext local document**; mesh exclusion is never unlocked.
  Imports create new IDs and private visibility, never overwrite existing locations,
  and commit atomically under the pin cap.
- Exchange is deterministic, bounded to 2 MiB / 10,000 combined points/items, and
  rejects nonfinite/out-of-range coordinates, XML entities and excessive nesting.
  GPX 1.1 waypoints/single-segment tracks and GeoJSON Point/LineString features are
  supported. Unsupported geometry and multi-segment GPX tracks are rejected, not
  silently flattened. Metadata round trips use namespaced GPX extensions.

## Target Hardware Baseline

- Primary field target: Motorola Moto G (2025)
- Secondary budget check: BLU B160V
- UI stack: Jetpack Compose 1.13.0 (BOM `2026.11.01`), Material 3 `1.5.0`, manual state-based tab navigation
- Build stack: AGP `9.1.1`, Gradle `9.3.1`, Kotlin `2.2.10` (AGP built-in), JDK 17
- Android: compile SDK 37, target SDK 36, minimum SDK 26
