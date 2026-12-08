<!-- Genesis: new file, 8 Dec 2026 — HuntingDog repo-root cognitive file, 4-file protocol (Phase 4). Follows the Vision-Engine pilot (PR #47); adapted, not copied. -->
# memory.md — HuntingDog

**What this file is.** HuntingDog's repo-root cognitive file under the
4-file Cognitive Root Protocol. A compact snapshot of verified state:
main SHA, test counts, open audit items, hardware quirks, post-mortems.
Updated post-merge or on a milestone — not on every PR. Distinct from
the Codex Brain skill and from the Drive/SQLite Codex store. If this
file disagrees with `README.md`, `README.md` wins.

**Snapshot date:** 8 Dec 2026. Main verified live this day.

**For changing state, read the live PR list + `docs/`** — there is no
`docs/state/` and no `REPO_STATE.md` on main (both verified absent 8
Dec 2026; a refresh PR is planned in a later phase). Open-PR states
and CI results go stale within hours; they live in the live PR list,
not here.

## Verified main

- Main: `2d4e2aaa9ae4374ea71cfc4f5ccb4d547e30072e` — "REA auto-copy C1:
  offline pack download queue (Organic Maps MapManager, Apache-2.0)
  (#48)", squash-merged 8 Dec 2026.
- 24 open PRs, all drafts, zero green+clean as of this writing.
  Mergeable-but-unstable: #64 (GGUF drift fix). Mergeable, checks
  uncomputed: #21 (knowledge-base). Everything else re-check live.
- Merged recently: #48 (C1 offline pack queue), #61 (2maps-and GPX
  track writer, `core/track/GpxLogger`, head `43e4615d`).
- No `docs/state/`, no `REPO_STATE.md`, no `AGENTS.md`, no `RULES.md`
  at the root. The law lives in `README.md` + `docs/WORK_ORDERS.md`
  + `docs/ARCHITECTURE.md`.
- `main` is NOT branch-protected (verified live: protection endpoint
  returns 404). The standing merge rule is process, not enforcement.

## Test counts (verified — but note the head)

- JVM suite: **free 656 tests, pro 655 tests, 0 failures / 0 errors /
  0 skipped in both editions** — CI run 47980430787, on head
  `5789185` (per the Track 4 fresh audit, 7 Dec 2026). Re-verify
  before citing in a gate: current main `2d4e2aaa` is newer than the
  audited head.
- CI JVM floor is **≥200 tests per edition** (`tools/verify_jvm_results.py`)
  — ~30% of the actual suite. A tripwire, not a ratchet (T4-F7).
- Python suites (`tools/test_*.py`): **67/67 pass locally** (Track 4,
  head `5789185`).
- CI is two jobs (`.github/workflows/ci.yml`): `etl-and-android`
  (seed repro → Python unittest → asset manifest → Gradle dual-edition
  tests + builds → JVM ≥200 gate → hygiene → Pro billing isolation)
  and `android-vault` (ephemeral-keystore signing → minified release
  smoke → vault + fresh-process gates). CI builds APKs only, never an AAB.
- The minified release smoke gate PASSED on head `5789185`, both
  editions, first attempt (CI run 47980430787; Track 4 T4-C3) —
  P1#8 from the 5 Dec audit is closed by that evidence. Physical Moto
  G release smoke is still unproven (emulator only).

## Open audit items

- **5 Dec adversarial audit** (`docs/ADVERSARIAL_AUDIT_2026-12-05.md`,
  audited at HEAD `3af1371`): **NOT RECONCILED**. Its P1 section
  lists 8 numbered items — sharpest: P1#1 SOS packs carry no GPS,
  P1#2 mesh identity rotates after a crash during write, P1#6 radio
  send not bound to recipient, P1#8 minified release unproven (now
  passing in CI per Track 4). The 6 Dec re-verification counted
  **60 findings still open**.
- **Fresh Track 4** (7 Dec 2026, head `5789185`,
  `~/workspace/huntingdog/audit-2026-12-05/track4-fresh-2026-12-07.md`):
  T4-F1 seed gate built but unwired; T4-F2 SBOM unwired, `NOTICE`'s
  "SBOM in CI" claim false, `documentfile:1.0.1` licence record
  missing; T4-F3 no 16 KB `readelf` gate (binaries comply); T4-F4 main
  unprotected; T4-F5 16 CI action uses, 0 SHA-pinned; T4-F6 push
  allowlist ends at `wo-011-*`; T4-F7 JVM floor a tripwire; T4-F8
  hygiene verifier: no Free-BILLING check, no FG-service check; T4-F9
  `SOURCE_COMMIT` has no `--dirty` check; T4-F10 physical harness
  stricter than CI vault gate. Verdict: **v0.1.0-alpha is not
  sign-off ready.**
- Sound areas — do not re-litigate without new evidence: seed asset
  has no drift (byte-identical to `3602a6e`); both arm64 `.so` files
  are 16 KB-aligned; no keystore is tracked; the vault and smoke gates
  are fail-closed (one retry on process crashes only; any of 7 crash
  markers fails the smoke gate).

## Hardware quirks

- **Moto G (2025)** — primary device. GGUF inference measured on it
  (`docs/AI_BENCHMARK_MOTO_G_2025.md`); 3B models are refused on its
  profile; minified-release smoke on the physical Moto G is still
  unproven (CI gate runs on an x86_64 emulator).
- **BLU B160V** — interop device. Moto ↔ BLU BLE/Wi-Fi Direct
  exchange verified at bench range (WO-012,
  `docs/MESH_INTEROP_QA_MOTO_BLU.md`); range characterization remains
  unclaimed.
- **This VM has no Android SDK and no device.** Gradle builds, JVM/
  Android test suites, and device gates cannot run here — CI on the PR
  head is the compile + unit-test gate, and the laptop + Moto G are
  the acceptance authority for release behavior.
- `/tmp` on this VM is wiped mid-task and nearly full — keep working
  files under `~/workspace/`, never `/tmp`.

## Post-mortems (durable lessons, earned the hard way)

1. **Never chain a branch delete after a merge.** 4 Dec 2026: a failed
   draft-PR merge was followed by the chained delete, which removed
   the PR's head branch and auto-closed the PR. Prune only after
   confirming the merge succeeded, as a separate step.
2. **Never merge on a fabricated padded SHA.** Copy SHAs verbatim from
   tool output only.
3. **Draft PRs cannot merge via the API.** Mark ready first
   (`gh pr ready N`), then squash-merge (`gh pr merge --squash`).
   The REST merge endpoint 404s on this token even when the PR is
   clean and green, and the REST `ready_for_review` endpoint 404s too.
4. **Handbook PRs collide on `docs/handbooks/README.md`.** Only the
   first merges cleanly; the rest need rebase + cumulative README
   handling. That is the known pattern, not a new problem.
5. **The GitHub token lacks `workflow` scope.** Workflow edits 404
   via the API — browser/laptop route. Never fight it from the VM.
6. **GGUF paths drift.** The root path Glenn reversed out of on 6 Dec
   came back into the code (PR #64 DRIFT-1). Grep for
   `/storage/emulated/0`, `getExternalStorageDirectory`, and
   `sharedRootPath` after any GGUF change; zero hits in `app/src/main`
   is the acceptance check.
7. **CI green proves the CI half only.** The vault gate tolerates
   designed skips (`-3`/`-4`); the physical harness rejects them.
   A CI-green PR is not a device-proven PR.

## Decisions still Glenn's (do not settle in a PR body)

- **Navigation structure (#35 vs WO-014):** 52dp AppBanner +
  logo→full-screen settings + per-tab drawer vs #35's short banner +
  logo→drawer + global drawer.
- **Play signing / AAB (A-P2-19):** versionCode 1, `0.1.0-alpha`, no
  signingConfig, no bundle block, no mapping upload. No Play upload
  path exists until this is decided.
- **Forward secrecy:** mesh key is static-static ECDH, no
  ephemeral/rekey. The fix belongs in Sovereign Mantle (Opus-only).
- **CRDT scope** (Mesh/CRDT handbook v1.1 is on main; the scope
  question is open) and **Plan D ledger bounds** (PR #25).
- **Trial persistence:** `startProTrialIfEligible` is unreachable
  from UI today (5 Dec audit P2) — whether a trial persists, and how,
  is undecided.
- **Smaller-tier GGUF rejection** (Moto G suggester already refuses
  3B+) and **D-3 stray-.gguf sweep** (not built, SAF-only, PR #64).
- **Legacy private-dir GGUF import/download removal:** remove once
  the shared migration has run (PR #64 recommendation) — Glenn
  confirms the migration has run first.

## Standing rules (pointers, not copies)

- Shared GGUF store: `Documents/.Sovereign_GGUFs` via SAF, never
  storage root. `manifests/gguf_models.json` stays empty (Plan E).
- Merge rule: green CI on the head + MERGEABLE/CLEAN, drafts ready
  first, squash-merge, prune after confirming, red stays open.
- QA D15: one JSON per run at `docs/qa/runs/<date>_<sha>.json`
  (fleet decision; no `docs/qa/` on main yet).
- Offline-first; dual-edition isolation; SQLCipher vault; no
  forward-secrecy claims; no decompiled code; REA copies
  permissive-only with attribution, one draft PR each.
