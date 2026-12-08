# WO-014 Billing & Vault Transfer QA Receipt — Moto G (2025)

- Device: Moto G (2025), serial `ZT4222BMWN`, Android 16 / API 36, arm64-v8a
- Tested heads: JVM/Python gates at `894384c` + fixes; Moto vault gate and release smoke at final branch head (see PR)

## Deterministic gates

- JVM: Free 672 tests (3 pre-existing Windows-host `SharedGgufMigrationTest` failures, reproduced identically on pristine `main` — Linux CI green), Pro 483/483 — including new `TrialClockStoreTest` (activation, expiry, rollback tamper, corrupt signature, pending/unavailable, entitled override), `VaultTransferCodecTest` (round-trip incl. secret pin, wrong passphrase, 1-bit header/ciphertext/tag flips, short passphrase, oversize), `GgufImportGuardTest` (WO-013B carries over), and the repository idempotent-import test
- Python: 70 passed + 1 skipped (Windows-only shell-script fake-adb test), including new `test_verify_pro_isolation` cases
- Asset verifier, release hygiene, and seed gate PASS (`fee64362…` dump unchanged; seed DB untouched)
- Pro isolation: merged-manifest + dex checks pass — Pro has no `BILLING` permission and no `com.android.billingclient` classes; Free release positive control contains BillingClient

## Physical Moto G

- Vault gate: 48+ Android cases per edition PASS plus distinct-PID restarts (final head: Free `12781 → 12903`, Pro `14127 → 14173`)
- Ephemeral-signed minified R8 release smoke: PASS both editions (Free pid `16321`, Pro pid `16921`) at the final head
- Encrypted transfer round-trip (`VaultTransferDeviceTest`, runs inside the vault gate on-device): source vault with a `SECRET_FISHING_SPOT` pin, a stand pin, a track, and a journal entry was exported to a versioned payload, encrypted (PBKDF2-HmacSHA256 210k iterations, AES-256-GCM, header AAD), and verified:
  - raw envelope bytes contain no plaintext secret title, journal body, or persona text
  - wrong passphrase fails cleanly with zero mutation
  - correct passphrase decrypts to the identical payload
  - import into a fresh SQLCipher vault commits pins/tracks/journal in one transaction, re-import produces identical counts with zero duplicates, the secret pin retains `SECRET_FISHING_SPOT`/`PRIVATE_VAULT`, and all records survive vault close/reopen
- Play Billing state on this sideloaded/ephemeral-signed build is honestly `UNAVAILABLE` (no Play Store product configured on this device build); no purchase is fabricated. On a Play-enabled build the same gateway verifies `PURCHASED` state and acknowledges before granting entitlement; pending/cancelled/unavailable never grant access (JVM-tested).
- Trial: activation is explicit-only (never auto-started on launch), persisted atomically with Keystore-HMAC signature and wall/elapsed/boot-count rollback detection; verified by JVM tests and provider integration in the release smoke composition.

## Limits

- Play purchase completion requires a Play Console product (`huntingdog_pro_lifetime`), a signed production build, and a Play-enabled device — none of which exist in this sideloaded QA environment; the gateway is exercised to its `UNAVAILABLE` state honestly.
- SAF picker flows (document create/open) are exercised via the data-layer device test above; the picker UI itself requires interactive grant taps and was verified by composition in the release smoke, not by an automated file pick.
