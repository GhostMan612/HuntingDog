# Moto G (2025) — Physical Device QA

**Result: PASSED**. WO-005 remains on hold pending user audit.

- Tested source commit: `ecea3bf30c52699895c09713ed2a3f4c5c92ea22`
- Capture timestamp (UTC): `2026-12-04T07:31:18.072310+00:00`
- Explicit ADB serial: `ZT4222BMWN`
- Local evidence directory: `artifacts\device_qa\moto_g_2025\20261204T073117Z-68a53ae1`
- The tested source commit is embedded in both APKs and checked against instrumentation output.
  This generated report may be committed separately; it does not claim a later documentation commit was in those APKs.
- No app data was cleared, no apps uninstalled, no mock GNSS/provider injected, and no vault keys reset.
- Temporary QA location grants are restored to their original state. Exact GNSS coordinates are not recorded in this report.

## Device

| Property | Observed value |
|---|---|
| Manufacturer | motorola |
| Model | moto g - 2025 |
| Android | 16 |
| API | 36 |
| ABI | arm64-v8a |
| Build fingerprint | motorola/kansas_g_sys/kansas:16/W1VKS36H.9-12-12-2-1/dd5f61-58d07:user/release-keys |
| Security patch | 2026-11-01 |
| RAM (KiB) | 3730064 |
| Free /data storage (KiB) | 7177952 |
| Location enabled | true |

## Local cache/temp paths

- `GRADLE_USER_HOME`: `D:\HuntingDog-WO002-gradle`
- `ANDROID_USER_HOME`: `D:\HuntingDog-WO002\.android-home`
- `TEMP`: `D:\HuntingDog-WO002\.tmp`
- `TMP`: `D:\HuntingDog-WO002\.tmp`

- Full physical Android/restart JSON SHA-256: `497b4fde15c158992416cd36edc8ad71a5c90d31816045a816db43763b607531`

## Machine-verified checks

| Check | Result |
|---|---|
| Explicit physical target / metadata | PASS |
| Both-edition Android vault/spatial/sensor/restart gate and APK commit | PASS |
| free: fresh physical GNSS / live sensors / onStop | PASS |
| free: observed hardware-backed vault wrapping key | PASS |
| pro: fresh physical GNSS / live sensors / onStop | PASS |
| pro: observed hardware-backed vault wrapping key | PASS |
| free: map night=0 deep link / PNG | PASS |
| free: map night=1 deep link / PNG | PASS |
| free: atlas night=0 deep link / PNG | PASS |
| free: atlas night=1 deep link / PNG | PASS |
| free: survival night=0 deep link / PNG | PASS |
| free: survival night=1 deep link / PNG | PASS |
| free: vault night=0 deep link / PNG | PASS |
| free: vault night=1 deep link / PNG | PASS |
| free: settings night=0 deep link / PNG | PASS |
| free: settings night=1 deep link / PNG | PASS |
| pro: map night=0 deep link / PNG | PASS |
| pro: map night=1 deep link / PNG | PASS |
| pro: atlas night=0 deep link / PNG | PASS |
| pro: atlas night=1 deep link / PNG | PASS |
| pro: survival night=0 deep link / PNG | PASS |
| pro: survival night=1 deep link / PNG | PASS |
| pro: vault night=0 deep link / PNG | PASS |
| pro: vault night=1 deep link / PNG | PASS |
| pro: settings night=0 deep link / PNG | PASS |
| pro: settings night=1 deep link / PNG | PASS |
| free: UID-scoped fatal/native and normal-UI SQL log scan | PASS |
| pro: UID-scoped fatal/native and normal-UI SQL log scan | PASS |

## Free edition

- `hardwareLifecycleStopped`: `true`
- `hardwareCompassPresent`: `true`
- `hardwareGpsProviderPresent`: `true`
- `hardwarePressureSensorPresent`: `true`
- `hardwareSourceCommit`: `ecea3bf30c52699895c09713ed2a3f4c5c92ea22`
- `hardwareStrongBoxAdvertised`: `false`
- `hardwareStrongBoxProbe`: `NOT_ADVERTISED`
- `hardwareVaultSecurityLevel`: `TRUSTED_ENVIRONMENT`
- `hardwareVaultSecurityRaw`: `1`
- `physicalAfterStopGnssActive`: `false`
- `physicalAfterStopGpsActive`: `false`
- `physicalAfterStopSensorCount`: `0`
- `physicalCompassAccuracy`: `HIGH`
- `physicalCompassObserved`: `true`
- `physicalDeclinationObserved`: `true`
- `physicalGnssAccuracyMeters`: `5.3`
- `physicalGnssFixAgeMs`: `120`
- `physicalGnssSatellitesUsed`: `13`
- `physicalGnssState`: `FIX`
- `physicalGnssVerified`: `true`
- `physicalPressureHpa`: `977.8299560546875`
- `physicalPressureObserved`: `true`
- `physicalPressurePresent`: `true`
- `physicalPressureTrend`: `UNAVAILABLE`
- `physicalSensorsObserved`: `true`
- `physicalSourceCommit`: `ecea3bf30c52699895c09713ed2a3f4c5c92ea22`
- `physicalTrueHeadingObserved`: `true`
- Vault force-stop/restart PID proof: `25389 → 25440` (distinct; sentinel token matched).
- General Android tests: `24`.
- Fatal/native-link errors in complete UID-filtered QA capture: `0`.
- SQL error lines during instrumentation (includes deliberate wrong-key/constraint tests): `65`.
- Unexpected SQL error lines during normal deep-link UI use: `0`.
- Captured UID log SHA-256: `426c3eb1e9b578bc08fc59ab4d67561ef9a7cbf660b8f677054c3cab1e945eee`.

## Pro edition

- `hardwareLifecycleStopped`: `true`
- `hardwareCompassPresent`: `true`
- `hardwareGpsProviderPresent`: `true`
- `hardwarePressureSensorPresent`: `true`
- `hardwareSourceCommit`: `ecea3bf30c52699895c09713ed2a3f4c5c92ea22`
- `hardwareStrongBoxAdvertised`: `false`
- `hardwareStrongBoxProbe`: `NOT_ADVERTISED`
- `hardwareVaultSecurityLevel`: `TRUSTED_ENVIRONMENT`
- `hardwareVaultSecurityRaw`: `1`
- `physicalAfterStopGnssActive`: `false`
- `physicalAfterStopGpsActive`: `false`
- `physicalAfterStopSensorCount`: `0`
- `physicalCompassAccuracy`: `HIGH`
- `physicalCompassObserved`: `true`
- `physicalDeclinationObserved`: `true`
- `physicalGnssAccuracyMeters`: `4.0`
- `physicalGnssFixAgeMs`: `127`
- `physicalGnssSatellitesUsed`: `15`
- `physicalGnssState`: `FIX`
- `physicalGnssVerified`: `true`
- `physicalPressureHpa`: `977.8099975585938`
- `physicalPressureObserved`: `true`
- `physicalPressurePresent`: `true`
- `physicalPressureTrend`: `UNAVAILABLE`
- `physicalSensorsObserved`: `true`
- `physicalSourceCommit`: `ecea3bf30c52699895c09713ed2a3f4c5c92ea22`
- `physicalTrueHeadingObserved`: `true`
- Vault force-stop/restart PID proof: `26610 → 26677` (distinct; sentinel token matched).
- General Android tests: `24`.
- Fatal/native-link errors in complete UID-filtered QA capture: `0`.
- SQL error lines during instrumentation (includes deliberate wrong-key/constraint tests): `65`.
- Unexpected SQL error lines during normal deep-link UI use: `0`.
- Captured UID log SHA-256: `c771133defe26f4b7fc961a2126d47443321bf8531978be95aa040906b87f64a`.

## APK provenance

| Edition | SHA-256 |
|---|---|
| free | `01d5b3b25ec0b8e12f8edc54ec054302351184cd6d565699aa2ac847a40b8767` |
| pro | `a76daf87a0569b0e1e456b25807ba27f8996fdabd733877a442802303b37e558` |

## Deep-link screenshots

Each capture requires the requested visible heading and the app's actual tab/night semantics, plus a complete PNG.
Raw PNG/XML/log files remain gitignored under `artifacts/device_qa/moto_g_2025/`.

| Edition | Tab | Night | Dimensions | PNG SHA-256 |
|---|---|---:|---|---|
| free | map | 0 | 720×1604 | `195f4dcf2d95cee09958126bba74cfb16e3246c601e63ddd34bc66fbdaf10d97` |
| free | map | 1 | 720×1604 | `65d4efdaf23a3d9b1436d778e476fb66389004193a3c388507fba6a218ff260e` |
| free | atlas | 0 | 720×1604 | `3c66ab7d23f9f0674ca54593759695eb1a268b5638cc0478e033998aded90a03` |
| free | atlas | 1 | 720×1604 | `f17eaa5b9e0730231d1e38af397d625083a71699705347dcc163dc130f6f4188` |
| free | survival | 0 | 720×1604 | `b710f96784093fad1e8c59ad40f7a63ca4485b2ce502afb47d05d855dcb43e8e` |
| free | survival | 1 | 720×1604 | `84e966225c2d1f7d2e20ac70a34f7ad63fa5e6fd4f24cd1007446fee93466fe0` |
| free | vault | 0 | 720×1604 | `3033c403696ff5860ee354e63ba4e52b2a698f029f96cbaf532bdbf2a289537b` |
| free | vault | 1 | 720×1604 | `1b579f8b2e57eb1197999ed48e73ab400fe94da87f08a931003f20d79ca22ec2` |
| free | settings | 0 | 720×1604 | `2de8d65373f6ee4ca17707616b1427085bfe39b2e53c45bd4fa39c3de578dbe2` |
| free | settings | 1 | 720×1604 | `ca624b2728d16db0eb750303bae68e9be8bd5a667b21f30fa74e5128f957e1dd` |
| pro | map | 0 | 720×1604 | `5b01a2b6dd2c68b96c2bd351b44ac7062e678ee541b7d09f416b0f0f42a373b2` |
| pro | map | 1 | 720×1604 | `d21e5a4212ced973da4bb60cd9582a4f3eea1bd9ac03e59beb5558ed236c3b29` |
| pro | atlas | 0 | 720×1604 | `7ef3457914bd32c385fbd9b654f39eeb44ad140c12e74a49b2e1d1aad92bc135` |
| pro | atlas | 1 | 720×1604 | `29184e36ce3520019f5495dc68dca2eea455f63cce2950421f7691b3e6cbd596` |
| pro | survival | 0 | 720×1604 | `1c710f12214e4fa803aee4355311320789f37cbc85da608b49f19aa4baa0fa85` |
| pro | survival | 1 | 720×1604 | `e5a89f90998ccfef31ee6fbfa0525ee6889565c9db35528b93bfc4b69b2646c9` |
| pro | vault | 0 | 720×1604 | `acfde3d8dae9fb3e3a3368e2d45b009fa646dc30bf03a12bf5cc470af0df987f` |
| pro | vault | 1 | 720×1604 | `2ac3615a2d081995eab1c8a912ffacbb95b52596a3a17aeb402a144ea8ecce36` |
| pro | settings | 0 | 720×1604 | `b6ecfa4c44fdc6edcbafc444cab1c559d7ebf1638af6e81e6f62d83fe8280048` |
| pro | settings | 1 | 720×1604 | `199aceceef5b0d92e96351003fe35968d1948749d7a179bdd80e7c1a3c797d73` |

## Coverage and limitations

- Both editions run every WO-002/WO-003 vault, spatial, raster-pixel, navigation and process-restart gate, plus sensor teardown and key-security tests.
- A separate physical-only probe requires a new non-mocked GPS fix, at least four satellites, age ≤30 s and accuracy ≤100 m. It is not replaced by an emulator or a cached position.
- Compass/pressure samples are checked only for sensors the device actually exposes. True heading requires a fresh location for magnetic declination and medium/high sensor accuracy.
- Pressure trend needs 30 minutes of readings; `UNAVAILABLE`/warm-up is reported honestly. A short hardware probe is not a weather/feeding prediction validation.
- Sunrise/sunset use an offline NOAA-style estimate; moon illumination is a mean synodic approximation. The ±30-minute light window is not legal harvest clearance: Verify with MN DNR.
- The vault wrapping-key KeyInfo level and the separate disposable StrongBox probe are reported separately. StrongBox advertising or a successful disposable probe never implies that the vault key uses StrongBox.
- Logs are scoped to the two app UIDs across process restarts. Deliberate authentication/constraint test errors are counted separately from the normal UI zero-SQL-error window; fatal/native-link errors are never exempted.
