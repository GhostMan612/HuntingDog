# Handbooks

Reference masterbooks placed here as read-only documentation. They are not
part of the app build. Each entry below links the PDF in this directory and
summarises the findings that matter to this repo. Glenn is the sole merge
authority for any work derived from them.

## Offline Backup, Restore, Encrypted Portability & Schema Migration — Complete 10-Pack Masterbook

- PDF: `offline_backup_restore_encrypted_portability_complete_masterbook.pdf` (1,299,748 bytes, 12 pp A4)
- Set #59 (Wave 4). Closes matrix gap #8: backup, restore & data portability (LexiForge X-M1).
- Notes: `~/workspace/research_notes/offline-backup-restore-portability-master-handbook-notes.md`

### Fit for HuntingDog: MEDIUM-STRONG

- **C6 — vault key is device-bound; track export exists, vault backup doesn't.**
  `VaultDatabase.kt`: Room + SQLCipher 4.21.0, version 3, with real
  `Migration(1, 2)` and `Migration(2, 3)` — Pack 6 discipline partially
  present (a migration chain exists; no golden fixtures, no exportSchema
  note). `VaultKeyStore.kt`: envelope encryption — random 32-byte SQLCipher
  password, AES-wrapped by a Keystore key, wrapped blob persisted,
  `password.fill(0)` after use. Same device-bound shape as IndiOSINT: a raw
  vault copy would be unreadable on a new phone. Pack 3's portable-passphrase
  shape is the missing piece for the vault. No vault backup/export exists.
  What exists: SAF `CreateDocument("application/gpx+xml")` /
  `("application/geo+json")` track export in `MapScreen.kt` with a good
  plaintext warning ("Including private locations writes an UNENCRYPTED file
  to your chosen destination, including secret spots and tracks"), and an
  `OpenDocument` import path (`importPack`, `importSpatial`). Pack 4's SAF
  shape is proven in-app; Packs 1/2/3/5 for the vault are not.
- **C2 — the allowBackup="false" D2D finding.** HuntingDog (targetSdk 36):
  `allowBackup="false"`, **no** `data_extraction_rules`. Google's own docs:
  `data_extraction_rules` arrived in API 31; for apps targeting API 31+,
  `allowBackup="false"` still turns off cloud backup but **no longer turns
  off device-to-device transfer** — that needs `data_extraction_rules`.
  The book's Pack 8 never states this. MemoirForge has the most complete
  opt-out in the program (exclude-everything rules) and is the model.
- **C9 — Pack 9's "zero emulator needed" JVM suite does not cover SQLCipher
  apps as printed.** HuntingDog's vault is SQLCipher, so the bit-flip /
  round-trip / golden-restore gates need a device leg (or a SQLCipher-capable
  JVM harness).
- **C10 — the book never names an Argon2id implementation for Android.**
  Argon2id is not in the Android SDK (PBKDF2WithHmacSHA256 600k iterations is
  the zero-dependency choice); Bouncy Castle's `Argon2BytesGenerator` is the
  usual JVM path. Book params (64 MiB, t=3) are stronger than OWASP minimum
  (m=19 MiB, t=2), so the params are defensible; the implementation and the
  measurement on the 4 GB Moto G are missing.
- **C1 — the book's size numbers are template values, not Glenn's repos.**
  "137 MB lexicons, 141 MB Whisper weights, 140 MB models" describe no repo
  here. Do not quote them in a PR body. The direction of the advice
  (rebuildable assets in `noBackupFilesDir`, never in backups) is right.

### Decisions for Glenn

- **D5 — HuntingDog vault portability: passphrase .sbk export, or vault stays
  non-portable?** The vault key is device-bound by design; a portable export
  needs a passphrase-derived key (Prompt 2) and a decision about what it
  covers (vault DB only, or + media/attachments per Pack 7). Interacts with
  the mesh identity story — the mesh keys are device-bound too; decide
  whether backup portability extends to them or explicitly excludes them.
- **D3 — D2D gap: add `data_extraction_rules.xml`?** Decide the posture
  (exclude-everything like MemoirForge, or include-with-exclusions like
  Atlas). Prompt 3 is the work order.
- **D8 — Golden CI (Pack 9): adopt the 6-gate suite?** SQLCipher apps need a
  device leg or a SQLCipher-capable JVM harness (C9). Fixtures < 50 KB,
  committed per schema version.
- **D10 — One key-management rule across apps: portable = passphrase-derived,
  never Keystore-wrapped.** Any export whose key is Keystore-wrapped must be
  labeled same-device-only in UI and docs; any export offered as portable
  must use a passphrase KDF (Argon2id per the book, or PBKDF2 ≥ 600k as the
  zero-dependency floor).

### Verified correct in the book (no correction)

VACUUM INTO added SQLite 3.27.0, cannot run inside a transaction, takes only
a read lock on the source; Auto Backup 25 MB/app cap; ZipEntry.STORED for
already-compressed media; SAF CreateDocument/OpenDocument with zero storage
permissions and magic-byte validation, never `File(uri.path)`; Room
`Migration(n, n+1)` chain, `fallbackToDestructiveMigration()` destroys
restores; PRAGMA quick_check / user_version; `data_extraction_rules` API 31+;
"Keystore keys die with the phone" — correct, and live in HuntingDog today.
