# WO-006 — Moto G (2025) Sovereign Mantle Verification Receipt

## Crypto / persistence gates: PASS on Moto and in PR CI

- Tested app source: `61ee76ffa1c8ca0d4ad9cb2f76cdf598ba0ec0e7`, embedded in both locally built APKs and confirmed by instrumentation (`hardwareSourceCommit`). Later documentation-only commits are not claimed as installed.
- Canonical checkout: `C:\HuntingDog` on branch `wo-006-sovereign-mantle-mesh`. The D: checkout remains the pre-reconciliation backup.
- Local debug signer SHA-256: `4f10c7492349ca754b535b2308fb49f5e5f52f1b74a4ba99c5c81823e0fd6361`. This existing local debug certificate was copied from the D: checkout's ignored `.android-home` into C:'s ignored `.android-home` so APKs could overwrite the Moto installation without clearing app data. It is a debug signer only, not a release identity claim.
- No app data was cleared and no apps were uninstalled. Test writes used randomly named fixture databases/files.

## Local and CI verification

- Minnesota seed rebuilt twice: SHA-256 `62afeb579ae9714503db0efa578ebef79afc1189a4f2ad0334d6801452e749ae`.
- Python evidence-parser tests: **5 passed**.
- Dual-edition JVM suites: **Free 231 / Pro 230**, zero failures/errors/skips.
- Both editions' debug APKs and instrumentation APKs built from the tested source.
- PR CI [47492077511](https://github.com/GhostMan612/HuntingDog/actions/runs/47492077511) on the tested source: **etl-and-android PASS; android-vault PASS**. Retained artifacts independently checked: Free 231 / Pro 230 JVM cases and **34 Android tests per edition** with distinct-PID restart proofs on API 35 / x86_64. Artifact IDs: `dual-edition-debug-apks` 15921220984, `android-vault-gate` 15921023446, `jvm-test-reports` 15920876796.
- Earlier CI attempts on superseded heads crashed the emulator process in the mesh cleanup test; the final head avoids invoking the emulator's virtual Bluetooth/Wi-Fi HALs in that one test and guards GATT-server creation in production. The physical Moto below exercises the real start/stop path.

## Physical Moto receipt

- Explicit serial: `ZT4222BMWN`; model `moto g - 2025`; Android 16 / API **36**, ABI **arm64-v8a**.
- Installation provenance recorded at `2026-12-05T07:10:43.755505+00:00`; full gate completed at `2026-12-05T07:17:25.311189+00:00`.
- Vault wrapping key again reported `TRUSTED_ENVIRONMENT`, raw security level **1**. StrongBox was **not advertised**; it is not claimed.

| Edition | General Android cases | Restart write PID | Restart read PID | Result |
| --- | ---: | ---: | ---: | --- |
| Free | 34 | 24972 | 25043 | PASS; sentinel matched |
| Pro | 34 | 25994 | 26058 | PASS; sentinel matched |

Each 34-case suite includes the prior 30 general atlas/vault/spatial/map/navigation/sensor/night-strip/AI cases and these WO-006 cases:

1. `versionTwoMigrationToThreePreservesDataAndPersistsMesh`
2. `meshSecretOutboundRejectedAndReceivedPinsStayEncrypted`
3. `meshSheetReachableAndFreeIsReceiveOnly`
4. `meshDiscoveryCleanupOnActivityStop`

The physical run also exercised the installed app's real v2→v3 vault upgrade path before and during the suites: the existing Moto vault database opened under the WO-006 build and the key-security probe reported the actual key level above.

| Installed APK | SHA-256 |
| --- | --- |
| Free debug | `c9c2cd8a53414dcc3dc352702c38d120c4be4425da5619e33aa47718181394e0` |
| Pro debug | `e12de3510d3c788627649e37e751d0f48dae98ae0a11e6d0031a83830391b4ed` |
| Free instrumentation | `aacc8190d6acf45673a6d290722e85a35acfca52feaf15bf1e7bf2c17d0c9d49` |
| Pro instrumentation | `a6775c8da5f8a38a3fa90736ac7f10d15c211c7994d7ebb678c22594352786ae` |

Local machine evidence remains gitignored:

- `artifacts/wo006/moto-android-results-61ee76f.json` — SHA-256 `756463e80a24406ead4b6b5684747125a44d58f0e21162d2492c484f2e682cdc`.
- `artifacts/wo006/moto-provenance-61ee76f.json` — SHA-256 `6fb5cf611f855a824efa93f24eee49895880696bab8f58b3f674faff7fc6d902`.
- Downloaded PR CI reports: `artifacts/wo006/ci-47492077511/`.

## Radio boundary — NOT two-device verified

The Moto gate verifies foreground discovery start/stop cleanup and honest capability reporting on one physical device. It does **not** establish BLE or Wi-Fi Direct range, two-device pairing interoperability, group-negotiation reliability, or field performance. QR/text packs and the signed/encrypted CBOR codec are covered by JVM/device tests; live aircraft/DJI work remains deferred.
