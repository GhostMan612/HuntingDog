# Device QA receipt - BLU B160V (Free and Pro editions)

Date: 2026-12-15
Device: BLU B160V (`7040016025040287`), Android 14 / API 34, arm64-v8a
Build: `field-audit-remediation` head (the commit closing the HD-28/33/34/48 review fixes)
Gate: `python tools/verify_android_vault.py --serial 7040016025040287 --edition free --instrument-timeout 900` (and `--edition pro`)

## Result: PASSED

- 65 tests scheduled, **63 executed OK** (2 ignored on-device with `-3`: the shared GGUF
  loader test and the legacy-model migration test, because no shared/legacy models are
  present on this device).
- SQLCipher wrong-key rejection and non-destructive recovery, Keystore envelope tamper
  rejection, secret-spot guards, FTS5, four-tab navigation with the Settings drawer,
  encrypted spatial round trips, genuine v1-v4 migrations, encrypted transfer round trip,
  and the new `RecorderDurabilityDeviceTest` all passed.
- **Actual process restart**: sentinel written in PID `31959`, read back in PID `32002`
  with the same token - a real process death, not a close/reopen.
- Report: `artifacts/android-vault-results.json` (status `passed`).

## What this proves

The Free edition's full instrumentation gate runs green on a second, non-Moto device,
including the durable recorder and the process-death vault proof.

## What it does not prove

- Nothing about the Pro edition remains unrun: the Pro gate also passed on this device
  (process restart write PID `23326`, read PID `23390`).
- Hardware-backed key claims: the device reports TEE, not StrongBox; this is not a Moto
  hardware gate.
- Two-device mesh interop (HD-48): the radios were not exercised between devices here.
- Visual quality: screenshots on this device are not part of the gate.
