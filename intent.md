<!-- Genesis: new file, 8 Dec 2026 — HuntingDog repo-root cognitive file, 4-file protocol (Phase 4). Follows the Vision-Engine pilot (PR #47); adapted, not copied. -->
# intent.md — HuntingDog

**What this file is.** HuntingDog's repo-root cognitive file under the
4-file Cognitive Root Protocol. The north star, the locked decisions, the
active milestone and its Work Orders, and the explicit non-goals. Updated
per milestone or decision lock; finished phases move to history, not to
the bin. Distinct from the Codex Brain skill and from the Drive/SQLite
Codex store. If this file disagrees with `README.md`, `README.md` wins.

## North star

Finish the offline-first outdoors companion an agent can verify end to
end on the Moto G: the Minnesota atlas loads offline, the encrypted
vault holds field notes under a key only the device has, mesh packets
move between two devices at bench range and beyond, and the Hound
answers from a local model in the shared folder. Nothing ships on a
claim the gates did not prove — and nothing ships to Play until the
signing/AAB decision is made.

## Where the product stands (verified live 8 Dec 2026)

- Main: `2d4e2aaa` ("REA auto-copy C1: offline pack download queue
  (Organic Maps MapManager, Apache-2.0) (#48)"). 24 open PRs, all
  drafts. Two REA copies merged most recently: #48 (C1) and #61
  (2maps-and GPX track writer, `core/track/GpxLogger`).
- Landed per `README.md`: WO-003 (MapLibre map, MN atlas, tactical
  pins, GPX/GeoJSON), WO-005 (Hound voice orb), WO-006 (Mantle mesh
  over QR/BLE/Wi-Fi Direct), WO-010 (native llama.cpp GGUF bridge,
  Moto G inference measured), WO-012 (two-device Moto ↔ BLU exchange
  at bench range; range characterization remains unclaimed).
- Open PRs: #64 GGUF drift fix (mergeable, CI unstable), #63 Geo
  v1.2 errata, #62 Play Billing v1.1 re-place, #59–#51 + #49 handbook
  chain, #45/#44/#43/#41 REA copies, #35 cyberdeck (P2–P6), #25 Plan
  D mesh data model, #21 knowledge-base (6 Dec), #18/#16/#15/#11
  handbooks. Zero open PRs are green+clean as of this writing —
  re-check live before any merge call.
- Handbooks: 5 PDFs on main (`docs/handbooks/`: Geo v1.2, Play
  Billing v1.0, Mesh/CRDT v1.1, Transit, OSS v1.1) + README; 13+ more
  in open draft PRs, colliding on `docs/handbooks/README.md` — only
  the first merges cleanly, the rest need rebase + cumulative index.
- Version: `0.1.0-alpha`, versionCode 1 (per Track 4, head `5789185`).
  No signing story, no AAB, no mapping upload. There is no releasable
  artifact identity yet.

## Locked decisions

- **GGUF store — `Documents/.Sovereign_GGUFs` via SAF, never storage
  root.** Canonical for ALL Sovereign Android apps (Glenn, 6 Dec 2026,
  re-confirmed 7 Dec). Root was reversed 6 Dec 22:13 CST and must not
  be re-proposed. PR #64 removes the drift that reintroduced it.
- **GGUF catalog — LFM3-1.7B-Q4_K_M pinned; Qwen3.5-0.8B suggested
  but unpinned; 3B refused on Moto G.** D-1: no 3B model is suggested
  anywhere. D-2: a Qwen download into the shared folder needs a
  user-supplied expected SHA-256, verified before copy-in (B-minimum
  implemented in PR #64). `manifests/gguf_models.json` stays empty by
  design (Plan E: no model URL shipped or suggested in-app).
- **QA D15 — one JSON file per QA run** at
  `docs/qa/runs/<date>_<sha>.json`; status `pass | fail | flaky |
  quarantined`. Settled by Glenn, 6 Dec 2026 (fleet decision). No
  `docs/qa/` exists on main yet — the decision applies when QA runs
  land here.
- **Dual editions + Pro billing-free.** Free `com.huntingdog`, Pro
  `com.huntingdog.pro`, Pro ships zero billing SDKs (`README.md`).
  The split is locked; the Free-side BILLING check gap (T4-F8) is a
  missing gate, not a decision to revisit.
- **Auto-merge order (Glenn, 7 Dec 2026 ~17:17 CST):** merge only after
  CI is verified green on the PR head AND the PR is MERGEABLE/CLEAN;
  mark drafts ready first; squash-merge; prune the branch only after
  confirming the merge, as a separate step, never chained; red stays
  open. Applies to handbook and knowledge-base draft PRs too.
- **Work Orders WO-001–WO-008** in `docs/WORK_ORDERS.md` are the
  build record for the early lanes. Later WOs (WO-010, WO-012, WO-014)
  live in `README.md` + their PRs — `docs/WORK_ORDERS.md` was not
  extended past WO-008, and that gap is recorded, not papered over.

## Active milestone — reconciliation queue

The 5 Dec adversarial audit is NOT RECONCILED and the 6 Dec
re-verification counted 60 findings still open. The milestone is:
land the open queue in order, close Track 4 (Plan G), and reconcile
the audit — with CI + the laptop/device gates proving each landing.

- **GGUF drift fix (#64):** the load-bearing code PR. Fix A (root
  path), Fix C (shared→private copy), Fix B-minimum (D-2
  user-supplied hash). Mergeable but CI-unstable as of 8 Dec — re-check
  live; do not merge on unstable.
- **Knowledge-base (#21):** closeout decisions + repo state snapshot
  (6 Dec). Mergeable. Landing it puts the decision record on main.
- **Cyberdeck (#35):** banner / settings / splash (P2–P6). Blocked on
  Glenn's navigation-structure decision (see below). No other PR
  touches its files.
- **Plan D (#25):** mesh data model — ledger bounds, sent-pack
  clearing, local tombstones.
- **REA copies (#41, #43, #44, #45):** C3 track recording, C4 KML +
  pin groups, C6 Remote Marker, C9 offline delta journal. #44's
  TrackRecordingService is the intended caller of merged #61's
  `GpxLogger` — that wiring is still open.
- **Handbook chain (#11, #15, #16, #18, #49, #51–#59, #62, #63):**
  rebase sequentially after each merge; cumulative README handling.
- **Track 4 / Plan G:** T4-F1..T4-F10
  (`~/workspace/huntingdog/audit-2026-12-05/track4-fresh-2026-12-07.md`
  in the workspace; the audit itself is not in the repo). F1 seed gate
  unwired, F2 SBOM unwired + `documentfile:1.0.1` record missing, F3
  no 16 KB gate, F4 main unprotected, F5 actions unpinned, F6 stale CI
  branch allowlist, F7 JVM floor a tripwire, F8 hygiene holes, F9
  `SOURCE_COMMIT` no dirty check, F10 physical harness stricter than
  CI vault gate. F4/F5/F6 touch `.github/workflows/ci.yml` — laptop /
  browser route only, never from this VM.

## Work Orders (build instructions, not authorization)

- **Plan G (Track 4 remediation)** — the ten findings above,
  F1–F4 first (seed gate, SBOM, 16 KB gate, branch protection).
- **WO-014 navigation structure** — the decision, not the build:
  52dp AppBanner + logo→full-screen settings + per-tab drawer vs
  #35's short banner + logo→drawer + global drawer. PR #35 is built
  on the second shape; the decision re-shapes it or ratifies it.
- **REA auto-copy queue** — C3/C4/C6/C9 in flight; further copies
  follow the same rule: permissive license only, attribution, one
  draft PR each, no merges outside the standing rule.

## Explicit non-goals

- No Play release until the signing/AAB decision lands (versioning,
  signingConfig, bundle block, mapping upload — all absent today).
- No cloud backend, no cloud sync. Mesh is device-to-device only.
- No autonomous hunting / recovery recon, ever (`README.md`).
- No 3B+ GGUF model suggested or loaded on the Moto G profile.
- No app-private GGUF downloads once the shared migration has run
  (spec D6; the legacy section's removal is Glenn's call, PR #64).
- No iOS port. No billing SDK in Pro, no trial/checkout in Free.
- No re-freeze of a release version until the audit + Track 4
  blockers clear; `0.1.0-alpha` stands until Glenn bumps it.

## The loop (honest note)

These four files make the repo self-aware; they are not the loop. The
loop is the standing merge rule + CI + the laptop Gradle/device gates
+ the reconciliation rounds, run by agents and by Glenn. If the files
and the live repo disagree, the live repo wins and the files get fixed.
