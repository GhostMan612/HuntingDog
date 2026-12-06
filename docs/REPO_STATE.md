# HuntingDog — repo state snapshot (6 Dec 2026)

Generated from live GitHub state, 6 Dec 2026. Glenn is sole merge authority.

## Main

- **Head: `830061e`** — merge of PR #19, "WO-011 (WO-006B): DJI WPML recon
  planner, FAA/DNR interlock and vault v4" (6 Dec 2026 00:00 UTC).
- Main has moved since the last snapshot: PR #17 (WO-010: native llama.cpp
  GGUF inference, KV-prefix caching, Moto G benchmark) merged 5 Dec 2026
  18:59 UTC, then PR #19 (WO-011) merged as the current head.
- Prior head `58892bd` (merge of PR #12, WO-009 adversarial remediation)
  is no longer current.

## Open PRs — 10, all drafts

| # | Title | Head |
|---|-------|------|
| 20 | WO-012: two-device Sovereign Mantle radio interop (Moto G + BLU) and offline CameraX/ZXing QR scanner | wo-012-mesh-radio-interop-qr |
| 18 | docs(handbooks): add Offline Backup / Restore / Encrypted Portability 10-Pack Masterbook | docs/handbooks-offline-backup-restore-10pack-2026-12-05 |
| 16 | docs(handbooks): add Android Background / Sensors / Thermal 10-Pack Masterbook (v1.1 Patched) | docs/handbooks-android-background-sensors-thermal-10pack-2026-12-04 |
| 15 | docs(handbooks): add Multimedia / MediaStore / FFmpeg / Whisper 10-Pack Masterbook | docs/handbooks-multimedia-mediastore-ffmpeg-whisper-10pack-2026-12-04 |
| 14 | docs(handbooks): add OSS Licensing / Compliance / SBOM 10-Pack Masterbook (v1.1 Patched) | docs/handbooks-oss-licensing-compliance-sbom-10pack-2026-12-04 |
| 13 | docs(handbooks): add Transit / GTFS Multimodal Routing 10-Pack Masterbook | docs/handbooks-transit-gtfs-multimodal-routing-10pack-2026-12-04 |
| 11 | docs(handbooks): add CV / OCR / Drone 10-Pack Masterbook (v1.1 Patched) | docs/handbooks-cv-ocr-drone-10pack-2026-12-04 |
| 10 | docs(handbooks): add Offline Mesh / CRDT 10-Pack Masterbook (v1.1 Patched) | docs/handbooks-offline-mesh-crdt-10pack-2026-12-04 |
| 9 | docs(handbooks): add Play Billing & Store Release 10-Pack Masterbook | docs/handbooks-play-billing-release-10pack-2026-12-04 |
| 7 | docs(handbooks): add Geo/MapLibre 10-Pack Masterbook (v1.2 Patched) | docs/handbooks-geo-maplibre-10pack-2026-12-04 |

Zero open code PRs besides WO-012 (#20). Zero open issues.

## Audit state

- Full adversarial re-audit (5 Dec 2026, main `58892bd`): **NOT RECONCILED —
  9 P1, 46 P2, 48 P3.** Report: `~/workspace/huntingdog/audit-2026-12-05/adversarial-audit-2026-12-05.md`.
  WO-009 headline fixes real, but 6/8 prior P1s only partial. 3 new P1s:
  static-static ECDH (no forward secrecy), QR receive drops while busy,
  silent Wi-Fi bind failure. §9 cross-ref has a false canReceive claim;
  seed gate blind with live drift. Track 4 (build/CI/gates, incl. P1#8 R8
  runtime) NOT re-verified — a fresh Track 4 is Glenn's decision.
  Plans A–G drafted, A–C first; no PRs opened.
- Note: the re-audit ran against `58892bd`. Main has since moved twice
  (WO-010, WO-011 merged) — findings need re-verification against the
  current head before any plan is filed as current.

## Open decisions (Glenn's calls)

- **Geo D14** (closeout, 6 Dec 2026): pin the glyph builder to an exact
  version in package.json (never bare npx); build Latin + extended ranges
  0-255 through 768-1023 for one Noto Sans Regular/Bold fontstack;
  extend the Pack 9 §4 CI check to fail on `.keep`-only glyphs.
  C15 heading-up throttle still live in code; `assets/glyphs/` +
  `sprites/` still `.keep`-only.
- **QA D15** (closeout, 6 Dec 2026): one JSON file per QA run at
  `docs/qa/runs/<date>_<sha>.json`; status `pass | fail | flaky |
  quarantined`. Glenn chose one-file-per-run over a single accumulating
  file.
- **Flutter D1/C9**: C9 parked until the D1 product call (which Flutter
  apps, if any, to monetize). HuntingDog is Kotlin, not Flutter — overlap
  is the Play Billing / PAD guidance only.
- **Billing (set #42, now stale in part)**: billing-ktx:7.1.1 was removed
  by WO-009 commit `af0b3ef`; EntitlementRepository is now implemented in
  both flavors. What survives is "local-only, no Play backend."
- **Mesh**: forward secrecy NOT built (static-static ECDH); replay
  protection is a hook with a permissive default (`isReplay` defaults
  `{ false }`).

## Notes

- Dual editions: free `com.huntingdog` / pro `com.huntingdog.pro`.
  Primary target Moto G (2025).
- No Java/Android SDK on this VM — the Gradle host gate is Glenn's
  laptop / CI only.
- ETL `--verify-reproducible` passed 5 Dec (SHA `2eccd468…`, SQLite
  3.45.1) but the rebuilt `atlas_ref_seed.db` bytes differ from the
  committed blob — the script's SHA is logical-content, not
  byte-identical.
