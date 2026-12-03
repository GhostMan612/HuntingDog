# Hunting Dog

**Your personal outdoors companion** (`GhostMan612/HuntingDog`)

Hunting Dog is an offline-first native Kotlin Android outdoorsman, hunting, fishing, survival, and backcountry navigation companion combining MapLibre topo/bathymetry mapping, Minnesota DNR regulation engines, SQLCipher-encrypted field journaling, Sovereign Mantle E2EE mesh comms, LexiForge on-device GGUF AI with the Hound Voice Orb, and DJI Mobile SDK autonomous recon with FAA/DNR safety interlocks.

## Dual-Edition Commercial Flavors

| Edition | Application ID | Model |
| :--- | :--- | :--- |
| `free` | `com.huntingdog` | Free core safety/mapping + time-boxed Pro Trial + store-agnostic `BillingAdapter` |
| `pro` | `com.huntingdog.pro` | Full upfront paid edition (`BuildConfig.IS_PRO_EDITION = true`), zero billing SDKs or upsell UI |

## Quick Verification

Prerequisites: Python 3.12+, JDK 17, and an Android SDK with
`platforms;android-37.0` and `build-tools;36.0.0`. Set `JAVA_HOME` to your JDK
and `ANDROID_HOME` to your SDK (or set `sdk.dir` in an untracked
`local.properties` file). The checked-in Gradle 9.3.1 wrapper downloads its
checksum-verified distribution; no global Gradle installation is needed.

```bash
python3 etl/build_mn_seed.py
./gradlew testFreeDebugUnitTest testProDebugUnitTest
./gradlew assembleFreeDebug assembleProDebug
```

In PowerShell:

```powershell
python etl/build_mn_seed.py
.\gradlew.bat testFreeDebugUnitTest testProDebugUnitTest assembleFreeDebug assembleProDebug
```

CI runs the same seed verification, flavor-specific entitlement smoke tests,
and both debug builds on pushes and pull requests to `main`.

## Phase 0 Status

This is a scaffold, not a field-ready navigation or safety app. The bundled
regulations and survival entries are seed data, not independently verified
current guidance. Offline maps, encrypted repositories, billing, AI, mesh,
and physical DJI integration remain work-order deliverables. The Free trial
is currently in-memory only and is not a production entitlement system.
See [the work orders](docs/WORK_ORDERS.md) for the remaining phases.

## Target Hardware Baseline

- Primary field target: Motorola Moto G (2025)
- Secondary budget check: BLU B160V
- UI stack: Jetpack Compose 1.13.0 (BOM `2026.11.01`), Material 3 `1.5.0`, Navigation 3 `1.2.0`
- Build stack: AGP `9.1.1`, Gradle `9.3.1`, Kotlin `2.2.10` (AGP built-in), JDK 17
- Android: compile SDK 37, target SDK 36, minimum SDK 26
