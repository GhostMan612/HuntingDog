# WO-007 — Moto G (2025) UX Polish Verification Receipt

## Result: PASS on Moto and in PR CI (tested source)

- Tested app source: `17ef8d69763b215f15318183f971a9b6b7880164`, embedded in both locally built APKs and confirmed by instrumentation (`hardwareSourceCommit`). Later documentation-only commits are not claimed as installed.
- Canonical checkout: `C:\HuntingDog`, branch `wo-007-ux-restraint-assets`, starting from merged PR #5 (`55344b3`).
- Local debug signer SHA-256: `4f10c7492349ca754b535b2308fb49f5e5f52f1b74a4ba99c5c81823e0fd6361` (existing local debug certificate reused from the pre-reconciliation D: `.android-home` so Moto installs preserved app data; no clearing/uninstalling).
- No app data was cleared and no apps were uninstalled.

## Local and CI verification

- Minnesota seed rebuilt twice: SHA-256 `62afeb579ae9714503db0efa578ebef79afc1189a4f2ad0334d6801452e749ae`.
- Python tests: **10 passed** (5 evidence-parser + 5 asset-manifest).
- `tools/verify_assets_manifest.py`: **passed with zero dead/unreferenced bundled assets**. `bg_drone_recon.jpg` and `ic_pin_drone.png` are explicitly `deferred_wo006b` in the manifest until aircraft work.
- Dual-edition JVM suites: **Free 237 / Pro 236**, zero failures/errors/skips (includes `PinIconCatalogTest` and `BleAdvertisedKeyTest`).
- Both editions' debug APKs and instrumentation APKs built from the tested source.
- PR CI [47498503807](https://github.com/GhostMan612/HuntingDog/actions/runs/47498503807) on the tested source (final attempt): **etl-and-android PASS; android-vault PASS**. Retained reports independently checked: Free 237 / Pro 236 JVM cases and **35 Android tests per edition** with distinct-PID restart proofs on API 35 / x86_64. Earlier attempts on this and superseded heads crashed the CI emulator process around the mesh cleanup Compose test; the final head avoids the emulator virtual Bluetooth/Wi-Fi HALs in that test and guards production GATT-server creation. The physical Moto below exercises the real start/stop path.

## Physical Moto receipt

- Explicit serial: `ZT4222BMWN`; model `moto g - 2025`; Android 16 / API **36**, ABI **arm64-v8a**.
- Installation provenance recorded at `2026-12-05T08:25:23.461619+00:00`; full gate completed at `2026-12-05T08:32:21.870267+00:00`.
- Vault wrapping key reported `TRUSTED_ENVIRONMENT`, raw level **1**; StrongBox not advertised and not claimed.

| Edition | General Android cases | Restart write PID | Restart read PID | Result |
| --- | ---: | ---: | ---: | --- |
| Free | 35 | 31576 | 31622 | PASS; sentinel matched |
| Pro | 35 | 5774 | 5844 | PASS; sentinel matched |

Each 35-case suite includes the prior 34 cases plus `mapToolsSheetHoldsSecondaryControls`, which verifies the restrained Map: `Map tools` is present on the canvas screen, the wind field is absent until the sheet opens, and pack import plus wind controls live in the sheet.

| Installed APK | SHA-256 |
| --- | --- |
| Free debug | `1330e1a9fb2191cd545e789329e3e82aa99cb3c89e583c86bc11352eedec34a1` |
| Pro debug | `e6ce78de588152e5f2367b9f6d36a808800dfd0393e820a985ef8271b550ef24` |
| Free instrumentation | `1acf8d63baab327a4d8080a58ae22f2856208b4d83b512385b5547aa54533585` |
| Pro instrumentation | `f2411dd8d4b749b279e784dd9e27feaf3dcaf9b9ff86f8439bd7919c92d27de4` |

Local machine evidence remains gitignored:

- `artifacts/wo007/moto-android-results-17ef8d6.json` — SHA-256 `ed4140568d02643df00088a42586b34546a2a12844a1ce060de3d73522b9698c`.
- `artifacts/wo007/moto-provenance-17ef8d6.json` — SHA-256 `7978ae5532521756553f03d3926873997c6f97ae7dd0c967da9c32b18ae3b503`.
- `artifacts/wo007/screenshot-inspection-17ef8d6.json` — SHA-256 `5d8d93376f98f54165268af38dfe047619f0e8ac1c0e71251e754295b78b1715`.
- Downloaded PR CI reports: `artifacts/wo007/ci-47498503807/`.

## Screenshot inspection (day + red-light night)

- Captured **20 PNGs** on the Moto via debug-only `huntingdog://verify/<tab>?night=0|1` deep links: both editions × Map/Atlas/Survival/Vault/Settings × day/night. Raw PNGs stay gitignored under `artifacts/wo007/screenshots/`; hashes/sizes are in the JSON above.
- Map (day and night inspected): canvas dominates; compact status strip on top; single pack-status line; only **Drop pin** and **Map tools** actions below the canvas; Hound orb bottom-right. Night frames use the red-light palette consistently (status strip, actions, orb night asset, public-land dots) with readable text. No pack/wind/export chrome clutters the canvas screen.
- Settings night: splash-night backdrop renders behind the title at low alpha; red-light text remains readable over it; Hound Mind & Soul card, persona fields, and Apply remain intact.
- Atlas/Survival/Vault day+night frames and the remaining edition frames were captured at matching dimensions/hashes in the inspection JSON; tab titles and backdrops render in both modes without pushing primary controls off-screen.

## Boundaries

- Two-device BLE/Wi-Fi Direct range/interoperability remain unverified (one-device Moto start/stop/capability only).
- Native GGUF inference remains unverified; no latency/performance claim is made.
- `bg_drone_recon.jpg` / `ic_pin_drone.png` remain deferred to WO-006B; no aircraft capability is implied.
