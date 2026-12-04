# Hunting Dog

**Your personal outdoors companion** (`GhostMan612/HuntingDog`)

Hunting Dog is an offline-first native Kotlin Android outdoors reference and private field-journal app. WO-002 adds a Minnesota reference atlas, survival search, SQLCipher-encrypted vault, and four-tab shell. Offline MapLibre mapping, mesh communications, and on-device AI are later work orders, not current capabilities. Autonomous hunting/recovery recon is excluded.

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
python3 etl/build_mn_seed.py --verify-reproducible
./gradlew testFreeDebugUnitTest testProDebugUnitTest
./gradlew assembleFreeDebug assembleProDebug
```

In PowerShell:

```powershell
. .\tools\enter_build_shell.ps1
python etl/build_mn_seed.py --verify-reproducible
.\gradlew.bat testFreeDebugUnitTest testProDebugUnitTest assembleFreeDebug assembleProDebug
```

The optional shell helper keeps Gradle/Android user caches, native/JVM temp
files, and Kotlin daemon state in ignored directories under this checkout;
on `D:\HuntingDog-WO002` they stay on D:. It changes only the current shell.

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
and four-tab navigation. It then writes an encrypted sentinel, force-stops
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
  Mesh transport, media import/EXIF processing, and encrypted cross-edition
  transfer are not implemented or exposed.
- The old Free trial provider remains a scaffold only. No activation or
  checkout is exposed; restart/expiry/clock-change eligibility gates are still
  required before production entitlements. Pro contains no Play Billing.

See [the work orders](docs/WORK_ORDERS.md) for completion gates. WO-003 remains
on hold until both builds and both Android vault gates pass **and the user
audits and accepts the results**.

## Target Hardware Baseline

- Primary field target: Motorola Moto G (2025)
- Secondary budget check: BLU B160V
- UI stack: Jetpack Compose 1.13.0 (BOM `2026.11.01`), Material 3 `1.5.0`, Navigation 3 `1.2.0`
- Build stack: AGP `9.1.1`, Gradle `9.3.1`, Kotlin `2.2.10` (AGP built-in), JDK 17
- Android: compile SDK 37, target SDK 36, minimum SDK 26
