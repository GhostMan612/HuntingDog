# WO-005 — Moto G (2025) AI boundary and benchmark status

## Native inference: NOT TESTED

No real GGUF weights or llama.cpp adapter are bundled, imported, downloaded, or executed in this work order's current validation. `UnavailableLlamaRuntime` is the shipping bridge implementation. It fails native loading explicitly; it does not substitute rule-engine timings for native measurements.

| Required native measurement | Result |
| --- | --- |
| Model / publisher / license / SHA-256 | Not selected |
| llama.cpp version / native build / tokenizer | Not integrated |
| Cold prefill latency | Not measured |
| Warm follow-up prefill latency | Not measured |
| Peak native / process memory | Not measured |
| Warm follow-up ≤500 ms on Moto | **Unverified; no performance acceptance claim** |
| Offline STT/TTS pack correctness / field accuracy | Not benchmarked; platform availability is checked and text remains available |

The accepted WO-004 hardware baseline is 3.56 GiB total RAM and 6.85 GiB free `/data`, selecting `LITE_1B_Q4`, context 1024. Devices above 4.5 GiB select `STANDARD_3B_Q4`, context 2048. Unsupported ABIs, less than 2 GiB RAM, and insufficient storage reject native-model provisioning. Import/download additionally require at least **2× the supplied expected model size**, measured against current free storage. These are provisioning rules, not proof that an arbitrary model architecture or quantization is compatible.

## Implemented and testable without weights

- `GgufModelStore`: independently supplied expected byte count and SHA-256; GGUF magic; same-directory staged file, fsync and atomic replacement; no-backup storage; failed transfers retain existing installations. Direct HTTPS 200 only, no redirect following or embedded credentials, 30-second connect/per-read timeouts, no short total-call timeout, and Content-Length progress (unknown length is explicit).
- Local imports, model inventory, re-verification before native loading, and explicit confirmed model removal. No placeholder download endpoint or GGUF weights are committed.
- `PersonaStore`: app-private `noBackupFilesDir/persona/{soul.md,intent.md,memory.md}` with atomic replacement of each file. These Markdown files are **not SQLCipher-encrypted**. They must not be treated as storage for secret coordinates.
- Buffered Settings → **Hound Mind & Soul**. Keystrokes only edit local drafts. Apply budgets with the actual selected tokenizer and refreshes the static prefix without unloading/reloading the model. Rules-only mode uses an explicitly named exact UTF-8 byte tokenizer, **not an estimate of GGUF tokens**. Native mode must use the adapter's exact tokenizer. Prefixes use at most half the context, preserving space for a prompt and output. Shortening is visible.
- Narrow `LlamaRuntimeBridge` contracts for load, exact tokenization, static-prefix replacement, completion, measured prefill and unload. Counting fake-runtime tests prove adapter call ordering and prefix reuse only; fixture timings are not device benchmarks.
- Deterministic `drop_pin`, `check_dnr`, `wind_check`, `survival_lookup`, `log_journal`, `remember_preference`, and the `Remember ...` fast path. Commands use the atlas, SQLCipher repository and wind geometry; no model-generated string is executed as a tool. No pin coordinate is invented without a fresh GPS fix.
- DNR results retain official source URLs, unverified effective ranges and **Verify with MN DNR**. A GPS coordinate does not resolve regulation scope or authorize harvest. Wind is manual math, not weather.
- Text-only encrypted journal writes; media and EXIF-sanitization claims are rejected. Secret/private pins remain excluded from mesh, and repository pin caps remain enforced.
- Thumb-reachable Map orb with both manifest orb assets; Free receives a read-only summary. Core operations enforce `EntitlementSnapshot.hasAccess(HOUND_AI_AND_VOICE_ORB)`, including trial expiry. Trial activation and checkout remain unavailable.
- Platform **on-device-only** recognition on API 31+; no fallback to a network recognizer. Missing speech service/language pack yields text fallback. TTS selects an installed non-network voice. Transcripts require review and explicit Send before tools run. Stop, dismissal and `ON_STOP` destroy recognizer/TTS resources and abandon audio focus.

## Validation record

**Infrastructure / deterministic-tool gates: PASS. Native inference / performance: NOT TESTED.**

- Tested app source: `09625432b8b6cfe8a34a50d3614a1511127ef594`, embedded in both locally built APKs and confirmed by instrumentation. This evidence summary is committed afterward; it does not claim the subsequent documentation commit was installed.
- Local dual-edition JVM tests, debug APKs and instrumentation APK builds: PASS. Free **215**, Pro **214** JVM cases; zero failures, errors or skips.
- Minnesota seed built twice with SHA-256 `62afeb579ae9714503db0efa578ebef79afc1189a4f2ad0334d6801452e749ae`; five Python evidence-parser tests passed.
- Source CI: [pull-request run 47431150490](https://github.com/GhostMan612/HuntingDog/actions/runs/47431150490) and [push run 47431142965](https://github.com/GhostMan612/HuntingDog/actions/runs/47431142965) passed `etl-and-android` and `android-vault`. Pro's billing-isolation gate passed. Artifacts `jvm-test-reports`, `dual-edition-debug-apks` and `android-vault-gate` were retained.
- Retained PR-run artifacts independently checked: Free 215 / Pro 214 JVM cases and **30 Android tests per edition**, plus separate force-stop/restart proofs, on API 35 / x86_64. The PR workflow tested GitHub's synthetic merge `7fd4666b5a9da206f8b29e463c6e4117b16e625b`; physical APK provenance below refers to source `0962543`, not that merge.

### Physical Moto receipt

- Explicit serial: `ZT4222BMWN`; model `moto g - 2025`; Android 16 / API **36**, ABI **arm64-v8a**.
- Installation began from APK provenance recorded at `2026-12-04T21:53:07.431876+00:00`; the full gate completed at `2026-12-04T21:57:26.197443+00:00`.
- No app data was cleared, no apps uninstalled and no vault keys reset. Test data writes were confined to isolated fixtures. Persona keystroke tests left the app's saved persona unchanged.
- Vault wrapping key again reported `TRUSTED_ENVIRONMENT`, raw security level **1**. StrongBox was **not advertised**; it is not claimed.

| Edition | General Android cases | Restart write PID | Restart read PID | Result |
| --- | ---: | ---: | ---: | --- |
| Free | 30 | 11511 | 11554 | PASS; sentinel matched |
| Pro | 30 | 12861 | 12905 | PASS; sentinel matched |

Each 30-case suite includes all 24 prior general atlas/vault/spatial/map/navigation/sensor/night-strip cases and these six new AI cases:

1. `houndOrbIsReachableAndFreeIsReadOnly`
2. `houndSettingsDraftsNeverPersistOnKeystrokes`
3. `houndToolsWriteEncryptedVaultAndKeepSecretsPrivate`
4. `houndPersonaAndGgufUseAtomicNoBackupStorage`
5. `houndNativeBoundaryNeverClaimsMeasuredInference`
6. `houndActivityStopReleasesAllVoiceResources`

| Installed APK | SHA-256 |
| --- | --- |
| Free debug | `c1eb2326c22f348a1c2af5a7c56a7f50b435e19c4a3b957bb46e18964c5dc33f` |
| Pro debug | `4b23e4715bbff2ea9105af7b3a48d47c80f9b8a11610fe8152bb1cd30df8f081` |
| Free instrumentation | `e67ffde7a31b0efee42d53b36908be8b7782cdd2cc1668fb890dce1903405e03` |
| Pro instrumentation | `703d7575833abd16db7dd78cfd09f3ef9517bfa88be93f07031801479d6c7b54` |

Local machine evidence remains gitignored:

- `artifacts/wo005/moto-android-results-0962543.json` — SHA-256 `2864b124aa9f71e531697210ae7cf141b5eabc4b9e753910a634902cef42d91f`.
- `artifacts/wo005/moto-provenance-0962543.json` — SHA-256 `3ef91b220532b4357462e7dba55602fa2a925c4a2e66c0f98debafedb518b658`.
- Downloaded source CI reports: `artifacts/wo005/ci-47431150490/`.

Storage fixtures contain only generated header bytes, not executable/compatible GGUF weights. Audio cleanup tests are not proof of STT transcription accuracy or an installed voice pack. WO-004's separate fresh GNSS/pressure/compass field probes were not repeated or relabeled as WO-005 inference evidence. A green device gate does not establish native performance or satisfy a ≤500 ms benchmark.

WO-006 BLE/Wi-Fi Direct mesh and live aircraft wiring remain held for user audit.

<!-- WO-010-BENCHMARK:START -->
## WO-010 native llama.cpp benchmark (Moto G 2025)

- Capture timestamp (UTC): `2026-12-05T18:22:28.943521+00:00`
- Tested source commit: `a2b8879b11c62d262013d19adaf2c388bf91b17c` (embedded APK source verified against instrumentation)
- Device: `moto g - 2025` · API 36 · arm64-v8a · serial `ZT4222BMWN`
- llama.cpp pin: tag `b8999` = commit `b97ebdc98f6053604a19d861c08d8087601b96e0` (CMake FetchContent, CPU-only, `-O3 -DNDEBUG` forced for all variants)
- Model file: `qwen2.5-0.5b-instruct-q4_k_m.gguf` · 491400032 bytes · SHA-256 `74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db` (locally supplied, never committed)
- Context: 1024 tokens, batch 512, threads clamped 1..4 (device cores), greedy sampling, raw completion (no chat template)
- Cold load: 1766 ms
- Cold static-prefix prefill: 1707 ms (38 exact GGUF tokens)
- Warm follow-up prefills (prefix reused): 325 ms, 324 ms, 283 ms
- Warm prefill target <= 500 ms: **MET** (max 325 ms)
- Buffered persona Apply re-encode (no reload): 3544 ms
- Decode throughput (timed completion): 10.526315789473685 tok/s
- Peak PSS (in-test, loaded): 553716 KiB · Peak RSS VmHWM: 662448 KiB
- PSS after unload (in-test): 162183 KiB · dumpsys PSS baseline/after: 239777 / -1 KiB (-1 = unparsable)
- Generated text across warm replies: 625 chars
- Timings are device CLOCK_MONOTONIC measurements from the native bridge and instrumentation wall clock; no fixture timings are substituted.
<!-- WO-010-BENCHMARK:END -->
