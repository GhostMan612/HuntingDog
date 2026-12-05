# Hunting Dog — Master Work Orders (WO-001 through WO-008)

## WO-001: Phase 0 Dual-Edition Scaffold & Toolchain Gate
- **Scope**: Initialize Gradle wrapper, dual-edition `free`/`pro` flavors (`com.huntingdog` / `com.huntingdog.pro`), Compose Material 3 `1.5.0`, Navigation 3 `1.2.0`, `HuntingDogTheme` (day/dark/red-light), and narrow core interfaces.
- **Do-Not Boundaries**: Do not add billing UI to `src/pro`. Do not hardcode mock data into ViewModels.
- **Exit Criteria**: `./gradlew testFreeDebugUnitTest testProDebugUnitTest assembleFreeDebug assembleProDebug` exits 0 locally **and in GitHub Actions on the pushed commit**. SDK setup alone, a queued workflow, or local success does not close this gate. Retain JVM results and both APKs as CI artifacts.

## WO-002: Phase 1 Offline Reference Atlas, Encrypted Vault & Four-Tab UI
- **Prerequisite**: WO-001's GitHub Android build gate is green. Do not begin the implementation while SDK setup or either edition's build is failing.
- **Reference atlas**:
  - Keep lowercase application IDs (`com.huntingdog`, `com.huntingdog.pro`) and the Minnesota-first pack.
  - Replace the ETL wall-clock timestamp with fixed, versioned pack metadata. Build twice from identical inputs with the same pinned SQLite toolchain and require byte-identical SHA-256 hashes in CI.
  - Preserve the 4 hunting seasons, 3 fishing records, 2 public lands, and 4 survival guides; exercise multiple FTS5 queries.
  - Each regulation must carry an official source URL, explicit effective date/range, verification status, and applicable geographic scope. A pack build date is not a regulation's effective date or evidence that it was verified.
  - Show the source and effective date in the UI. Unverified, stale, ambiguous, geographically unresolved, or in-season-variable rules must say **"Verify with MN DNR"**, never infer **"Open"** from a broad date range. Link lake-specific checks to official MN DNR LakeFinder/regulations, without treating LakeFinder as clearance to harvest.
- **Encrypted vault**:
  - Implement Room/SQLCipher repositories for `field_vault.db`, isolated from the read-only `atlas_ref.db`. Keep user data out of the reference pack.
  - Generate a random vault key and protect it with Android Keystore; never hardcode it, store it in plaintext, or silently recreate the vault/key on an authentication failure. Disable backup of vault data and key material.
  - Enforce secret-spot privacy at the repository/export boundary: `SECRET_FISHING_SPOT` must never enter mesh exports, including when a caller supplies `TRUSTED_MESH` or `EXPORTABLE`. Test the bypass attempt rather than relying on a UI default.
  - Use a real Android SQLCipher/Keystore instrumentation gate: persist a sentinel, terminate the app process, reopen in a fresh process, and verify the sentinel. A wrong key must fail to read the existing database without destroying it; the correct key must still reopen it afterward.
  - Plain SQLite/JVM schema tests are useful but are **not** proof of Android encryption, Keystore operation, or process-restart persistence.
- **UI**: Four offline tabs covering reference regulations/public lands, survival search, private vault/journal, and settings. Provide loading, empty, error, and verification-required states; no map-rendering or autonomous-aircraft work in this order.
- **Entitlement/store boundaries**:
  - Do not expose or market the current in-memory, wall-clock trial as a real entitlement. Trial activation remains unavailable until durable-state tests cover restart, expiry, forward/backward clock changes, and one-time eligibility.
  - Keep Play Billing out of Pro. Galaxy Store billing is a separate Free integration; Amazon is a Fire-device target, not a general Android-store fallback. Store integrations are not WO-002 deliverables.
  - Plan explicit, user-initiated **encrypted Free-to-Pro vault transfer** with authenticated encryption, a separately conveyed transfer secret, integrity/version validation, wrong-secret rejection, and non-destructive import. Neither app can assume access to the other's sandbox or Keystore key. Implementation must have its own acceptance tests before being exposed.
- **Excluded**: DJI, MAVLink, autonomous hunting/recovery recon, aircraft adapters and their tests, mesh transport implementation, billing checkout, and offline map rendering. A season warning, VLOS checkbox, or acknowledgment is not legal clearance; MN DNR's drone-assisted taking prohibition includes recovery of dead or wounded game.
- **Exit Criteria**:
  1. CI proves two identical seed builds, expected row counts, schema integrity, and FTS5 queries.
  2. At least 25 meaningful JVM repository/query/privacy tests pass, with reports retained.
  3. Both editions' JVM tests and APK builds pass on the pushed commit.
  4. Android instrumentation passes the SQLCipher wrong-key and **actual process-restart** tests in both editions, with device/API/ABI and results recorded. A close/reopen inside one process is not a substitute.
  5. Sources/effective dates and fail-closed regulation labels are visible in the four-tab UI; trial activation and drone workflows are not exposed.
  6. No WO-002 completion claim until the Android gate passes. If no device/emulator is available, mark it **blocked**, not verified.

## WO-003: Phase 1 Offline MapLibre Core & Tactical Pin Taxonomy
- **Prerequisite**: Hold until both editions build, WO-002's Android vault gate passes, **and the user audits and explicitly accepts those results**. Green tests alone do not authorize starting WO-003.
- **Authorization**: User accepted WO-002 at `6d7f342` / CI `47246500628` and explicitly unlocked WO-003. PR #1 merged into `main` at `72b3bcf`.
- **Scope**: Integrate MapLibre Native Android with offline `PMTiles`/`MBTiles`, tactical pin CRUD (trail cams, stands/blinds, traps with 24h check timers, blood trails, secret fishing spots), live wind/scent-cone overlay, and GPX/GeoJSON import/export.
- **Exit Criteria**: Offline tile render test + pin round-trip encryption test green.
- **Implementation boundary**: Five-tab UI; direct local MapLibre PMTiles/MBTiles sources; no bundled terrain or external glyph/sprite URLs. Manual wind only. Standard spatial exports exclude all private/secret locations; a one-export plaintext confirmation is separate from unconditional mesh privacy. Imports are new private records, committed atomically with entitlement caps. Room v2 migration must preserve v1 vault data and secret guards.
- **Gate**: Both editions' JVM/build, offline raster pixel-render tests for both archive formats, spatial encryption/migration tests, five-tab UI, and every WO-002 Android/restart test must pass in the draft PR. Physical Moto G (2025)/StrongBox validation remains WO-004, not an emulator claim.

## WO-004: Phase 2 Physical Hardware Compile & Field Sensor Gate
- **Authorization**: User accepted WO-003 at `35d583e` / CI `47256013636` and explicitly unlocked WO-004. PR #2 merged into `main` at `2184489`; target is the explicitly selected physical Moto G (2025), not an inferred ADB default.
- **Scope**: Install both debug editions on the explicitly selected Moto G (2025). Verify raw GNSS, barometer readings/trend availability, magnetometer compass/declination, key security and red-light mode through debug-only deep links. BLU B160V remains a separate secondary-hardware check, not a claimed result of the Moto gate.
- **Exit Criteria**: Both editions' physical instrumented suites and fresh GNSS/sensor probes pass; zero target-app fatal/native-link errors and zero unexpected normal-UI SQL errors. Retain screenshots locally and commit their verified summary/hashes rather than large PNG files.
- **Evidence format**: Keep raw PNG/XML/logs gitignored; commit `docs/DEVICE_QA_MOTO_G_2025.md` with real metadata, tested source/APK hashes, exact wrapping-key security level, a separate StrongBox probe, fresh GNSS/live-sensor evidence, actual PID transitions, twenty tab/night checks and log results.
- **Safety**: Read-only atlas, preserving SQLCipher factory/Keystore envelope, secret guards, Pro billing isolation and offline map allowlist remain mandatory. No mocked/cached GNSS proof or invented sensor values. Register raw GNSS/sensors only with a foreground subscriber, and tear down on lifecycle stop/unsubscribe. Pressure warm-up/missing hardware is not a forecast. Astronomical ±30-minute estimates do not establish legal harvest clearance.
- **Gate**: Both editions' JVM tests and complete Android vault/spatial/restart/sensor suites must pass in CI and on the Moto. Hardware probes must report `KeyInfo.getSecurityLevel()` without assuming StrongBox. Deep links are debug-only navigation/night hooks, not privileged mutations. WO-005 remains on hold until audit.
- **Accepted physical result**: User explicitly accepted report `1b5edba` (tested source `ecea3bf`) and unlocked WO-005. PR #3 merged into `main` at `fbb701e`. Both editions passed 24 general device tests, distinct-PID sentinel restart proofs, fresh non-mocked GNSS/live sensor probes, teardown and 20 tab/night captures on the Moto. Actual vault-key level is TEE (`TRUSTED_ENVIRONMENT`, raw 1); StrongBox is not advertised. See [the generated evidence report](DEVICE_QA_MOTO_G_2025.md).

## WO-005: Phase 3 LexiForge On-Device GGUF AI & Hound Voice Orb
- **Prerequisite**: Hold until WO-004's real physical-device evidence and CI pass, and the user audits and explicitly accepts the results.
- **Authorization**: WO-004 was accepted explicitly; branch `wo-005-hound-ai-voice-orb` starts at merged `main` `fbb701e`.
- **Scope**: Narrow `LlamaRuntimeBridge` with static-prefix refresh, RAM/storage tiering, verified atomic GGUF imports/HTTPS downloads, `noBackupFilesDir/persona/` Markdown stack, buffered Settings Apply, offline-only STT/TTS Hound Voice Orb, and deterministic tools (`drop_pin`, `check_dnr`, `wind_check`, `survival_lookup`, `log_journal`, `remember_preference`).
- **Permitted native boundary**: Deterministic offline rules/FTS and fake-runtime tests may ship without a bundled native adapter or large weights. No fake timing may satisfy the native benchmark. See [AI boundary and benchmark status](AI_BENCHMARK_MOTO_G_2025.md).
- **Exit Criteria**: Both editions' JVM/build, new AI Android tests and all prior vault/spatial/restart/sensor gates must pass locally and in a Draft PR. Buffered Apply must not reload on keystrokes or reload the model when refreshing its prefix. If real GGUF inference is exercised, report actual cold/warm prefill and memory on Moto, with warm follow-up target <=500 ms; otherwise explicitly retain this native/performance boundary as unverified.
- **Result (pending audit)**: Source `0962543` passed Free 215 / Pro 214 JVM cases and both editions' debug/instrumentation APK builds. Each edition passed all 30 general Android cases, including six new AI tests, and distinct-PID vault restart proofs on Moto `ZT4222BMWN` / API 36 / arm64. Source CI `47431150490` passed both jobs and retained all three artifacts; Draft PR #4 remains open. Native GGUF inference and the <=500 ms target are **unverified**, not replaced by fixture timings. See the [verified evidence receipt](AI_BENCHMARK_MOTO_G_2025.md#validation-record).
- **Hold**: WO-006 remains unauthorized until the user audits and accepts WO-005. No BLE/Wi-Fi Direct transport or live DJI wiring is included.

## WO-006: Phase 3 Sovereign Mantle Mesh (Aircraft Work Deferred)
- **Authorization**: User accepted PR #4 at `a7d7c71` after the Moto/CI evidence receipt and explicitly unlocked WO-006. PR #4 merged into `main` at `631fa79`. Following reconciliation, the canonical checkout is `C:\HuntingDog` on branch `wo-006-sovereign-mantle-mesh`; the D: checkout remains a pre-reconciliation backup until separately retired.
- **Scope**: Implement Ed25519/X25519 canonical-CBOR signed/encrypted pin/message sharing over QR packs, BLE GATT/advertising, and Wi-Fi Direct discovery/transfer, with SQLCipher `mesh_peers`/`mesh_ledger`, non-destructive Room v2→v3 migration, replay rejection, and Vault-tab UI. Free may pair and receive/verify; sending requires `SOVEREIGN_MANTLE_MESH_SYNC` through Pro or an active eligible trial.
- **Privacy boundary**: Outbound `PIN_SHARE` must reject, not merely filter, any `SECRET_FISHING_SPOT` or `PRIVATE_VAULT` pin. Received mesh pins remain subject to vault caps and policy. No remote relay, cloud push, billing SDK in Pro, or remote map fetch is added.
- **Radio boundary**: BLE and Wi-Fi Direct are foreground-only with lifecycle cleanup. A one-device Moto run may verify discovery start/cleanup and capability reporting; it does not establish two-device range or interoperability unless separately tested between two physical devices.
- **Excluded**: Live DJI Mobile SDK control/telemetry and autonomous hunting/recovery recon remain deferred to WO-006B or a separate reviewed work order. Existing aircraft scaffold types are not a shipping capability or legal clearance.
- **Exit Criteria**: Authenticated mesh round-trip and tamper/replay rejection tests green; secret spots excluded even under caller-controlled visibility; Room v2→v3 migration preserves encrypted vault data; both editions' JVM/Android suites and Draft PR CI pass; physical Moto verification is recorded honestly. WO-007 remains held pending audit.
- **Result (accepted)**: Tested source `61ee76f` passed Free 231 / Pro 230 JVM cases, both editions' debug/instrumentation APK builds, PR CI `47492077511` (both jobs, all artifacts retained), and 34 Android cases per edition plus distinct-PID restart proofs on Moto `ZT4222BMWN` / API 36 / arm64. User accepted PR #5 at `4606e67`; it merged into `main` at `55344b3`. Two-device BLE/Wi-Fi Direct range and interoperability were **not** verified. See the [verified evidence receipt](MESH_DEVICE_QA_MOTO_G_2025.md).

## WO-007: Phase 4 UX Restraint & Manifest Asset Pass
- **Authorization**: User accepted PR #5 (`4606e67`) and explicitly unlocked WO-007, including three non-blocking cleanups from the WO-006 audit. PR #5 merged into `main` at `55344b3`; branch `wo-007-ux-restraint-assets` starts there in the canonical `C:\HuntingDog` checkout.
- **Scope**: Wire every bundled `drawable-nodpi/` backdrop and tactical-pin image into the UI/Map glyphs, move secondary Map controls (pack import/export, wind entry, pin list) into a Map tools bottom sheet, add `tools/verify_assets_manifest.py` with CI enforcement, add subtle haptics, and fold in the BLE advertised-key hex fix, mesh-identity AAD v2 migration, and GNSS unregister `runCatching` cleanup.
- **Asset boundary**: `bg_drone_recon.jpg` and `ic_pin_drone.png` are explicitly marked `deferred_wo006b` in the manifest until aircraft work; every other bundled drawable/mipmap must be actively referenced. Raw screenshots stay gitignored; only the verified summary is committed.
- **Exit Criteria**: `verify_assets_manifest.py` exits 0 with zero dead assets; all prior JVM/Android tests plus new asset/catalog/BLE-key tests pass in CI; physical Moto day + red-light night screenshot inspection and restart proofs pass on both editions. WO-008 remains held pending audit.
- **Result (pending audit)**: Tested source `17ef8d6` passed asset verification (zero dead assets), Free 237 / Pro 236 JVM cases, PR CI `47498503807` (both jobs on final attempt), 35 Android cases per edition plus distinct-PID restart proofs on Moto `ZT4222BMWN` / API 36 / arm64, and 20 day/night screenshot captures were inspected. Draft PR #6 remains open. See the [verified UX receipt](UX_POLISH_MOTO_G_2025.md).

## WO-008: Phase 5 Hostile Read-Only Audit & Store Release Prep
- **Scope**: Independent read-only audit of SQLCipher key management, `allowBackup="false"`, EXIF stripping, TLS-only endpoints, per-read download timeouts, atomic file swaps, and `free`/`pro` entitlement isolation.
- **Exit Criteria**: All audit findings remediated; GitHub Actions CI green on both `free` and `pro` release builds.
