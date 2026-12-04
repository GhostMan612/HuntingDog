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

Local and CI results will be recorded after the dual-edition builds, JVM suite, six AI device tests, existing Android tests, and distinct-process vault restart proofs complete. A green infrastructure/device gate does not convert the untested native boundary into an inference or ≤500 ms benchmark claim.

WO-006 BLE/Wi-Fi Direct mesh and live aircraft wiring remain held for user audit.
