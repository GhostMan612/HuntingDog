# Hunting Dog — Master Work Orders (WO-001 through WO-008)

## WO-001: Phase 0 Dual-Edition Scaffold & Toolchain Gate
- **Scope**: Initialize Gradle wrapper, dual-edition `free`/`pro` flavors (`com.huntingdog` / `com.huntingdog.pro`), Compose Material 3 `1.5.0`, Navigation 3 `1.2.0`, `HuntingDogTheme` (day/dark/red-light), and narrow core interfaces.
- **Do-Not Boundaries**: Do not add billing UI to `src/pro`. Do not hardcode mock data into ViewModels.
- **Exit Criteria**: `./gradlew testFreeDebugUnitTest testProDebugUnitTest assembleFreeDebug assembleProDebug` exits 0.

## WO-002: Phase 1 Minnesota DNR & Survival Seed ETL + Encrypted Vault
- **Scope**: Run `etl/build_mn_seed.py` to generate deterministic `atlas_ref_seed.db` bundled in `app/src/main/assets/db/`. Implement Room/SQLCipher repositories for `atlas_ref.db` and `field_vault.db` with JVM schema and FTS5 query tests.
- **Exit Criteria**: `python3 etl/build_mn_seed.py` passes assertions; >= 25 JVM repository/query tests green.

## WO-003: Phase 1 Offline MapLibre Core & Tactical Pin Taxonomy
- **Scope**: Integrate MapLibre Native Android with offline `PMTiles`/`MBTiles`, tactical pin CRUD (trail cams, stands/blinds, traps with 24h check timers, blood trails, secret fishing spots), live wind/scent-cone overlay, and GPX/GeoJSON import/export.
- **Exit Criteria**: Offline tile render test + pin round-trip encryption test green.

## WO-004: Phase 2 Physical Hardware Compile & Field Sensor Gate
- **Scope**: Install `freeDebug` and `proDebug` APKs on Moto G (2025) and BLU B160V via explicit ADB serial. Verify GNSS lock, barometer trend, magnetometer compass, and red-light night mode via deterministic deep links (`huntingdog://verify/<screen>`).
- **Exit Criteria**: Zero fatal exceptions in `logcat`; verified device screenshots committed.

## WO-005: Phase 3 LexiForge On-Device GGUF AI & Hound Voice Orb
- **Scope**: Port LexiForge `llama.cpp` native engine with static KV-prefix caching, RAM/storage tiering, `filesDir/persona/` Markdown stack, offline STT/TTS Hound Voice Orb, and deterministic tool-calling (`drop_pin`, `check_dnr`, `wind_check`, `survival_lookup`, `log_journal`).
- **Exit Criteria**: Warm follow-up prefill <= 500 ms on Moto G (2025); buffered Settings Apply prevents reload-on-keystroke.

## WO-006: Phase 3 Sovereign Mantle Mesh & DJI Drone Recon Controller
- **Scope**: Implement Ed25519/X25519 CBOR pin/message sharing over BLE, Wi-Fi Direct, and QR packs. Wire `DjiDroneAdapter` (DJI Mobile SDK) behind `DroneController` with mandatory pre-flight VLOS checklist, battery RTH guard, and MN DNR active-season legal warning interlock.
- **Exit Criteria**: `SimulatedDroneAdapter` mission-abort-RTH tests green; DJI adapter compiles cleanly in both editions (entitlement-gated in `free`).

## WO-007: Phase 4 UX Restraint & Manifest Asset Pass
- **Scope**: Inspect device screenshots, move secondary toggles to Settings, replace procedural vector placeholders with final manifest icons/micro-SFX, strip all dead assets.
- **Exit Criteria**: Every entry in `manifests/assets_manifest.json` resolves with zero unused resources.

## WO-008: Phase 5 Hostile Read-Only Audit & Store Release Prep
- **Scope**: Independent read-only audit of SQLCipher key management, `allowBackup="false"`, EXIF stripping, TLS-only endpoints, per-read download timeouts, atomic file swaps, and `free`/`pro` entitlement isolation.
- **Exit Criteria**: All audit findings remediated; GitHub Actions CI green on both `free` and `pro` release builds.
