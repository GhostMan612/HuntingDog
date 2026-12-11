# State Handoff — HuntingDog (GhostMan612/HuntingDog)

**Placement date:** 2026-12-08
**Base main head:** `23405e3d7b5b125a69176e384c14938fb0b3f075` (verified live via GitHub API immediately before placement)
**Branch:** `docs/state-handoff-2026-12-08`
**Status:** DRAFT PR only — snapshot, not a merge decision. Merging follows the standing rule (CI green on the PR head + MERGEABLE/CLEAN, draft marked ready first, squash-merge, prune only after confirming the merge).
**Warning:** this snapshot describes main `23405e3d`. Main moves; re-verify the head before trusting it. Refresh as a follow-up PR when main has moved past it.

**Supersedes:** PR #21 (`docs/REPO_STATE.md` + closeout snapshot, head `46551ba`, 2026-12-06). #21 is left open and is NOT closed by this PR.

## Files placed (all under `docs/state/`)

| File | SHA-256 | Bytes | Source |
|---|---|---|---|
| `docs/state/REPO_STATE.md` | `6c1317043d0215944ea60b1a499b7e94800362b85abe368dcc2f4d72efbdebf9` | 7109 | Written fresh this run from live API inventory |
| `docs/state/specs/35-drawer-defect-spec.md` | `0ae47b53aa82d5ced7c85bd440aa1525672c4d7f6ad1efc4db8e8e6dbe11a497` | 3814 | `~/workspace/huntingdog/merge-run-2026-12-08/35-drawer-defect-spec.md` |
| `docs/state/specs/ksp-schema-race-spec.md` | `5be6ed6f6b6521e4a99668ba6054c28c069bebb7f0c19057d457b4f4f9074715` | 4923 | `~/workspace/huntingdog/merge-run-2026-12-08/ksp-schema-race-spec.md` |
| `docs/state/specs/audit-fixes-spec-pack-2026-12-08.md` | `e6e62aabb5805ca736a55c74290a9fef3c2705ec7e24ba3696c1d49de7c89746` | 36076 | `~/workspace/huntingdog/audit-fixes-2026-12-08/spec-pack.md` |

Total: 5 files (this README + 4 above), 51,922 bytes. Blob verification: 5 of 5 hash-checked before the tree was built; blobs re-fetched after the PR opens (see PR body).

This README's own SHA-256 is recorded from the placed blob after the PR opens (self-hash cannot be embedded before writing).

## Referenced, NOT re-placed (already on main, byte-identical)

- `docs/handbooks/README.md` + 19 handbook PDFs — all 19 handbook PRs merged; verified live by directory listing.
- Root overlay files `soul.md`, `intent.md`, `memory.md`, `brain.md` (foundation PR #65, 602 lines).
- `docs/SHARED_GGUF_STORE_DEVICE_SPEC.md` (LFM3-1.7B pin verified live this run).
- `docs/rea/` reports and other `docs/` material — left on main, not duplicated.

## What the snapshot covers

- Live inventory at base head `23405e3d`: 3 open PRs (#35 red drawer defect, #25 red + laptop-gated, #21 stale snapshot superseded here), merged range #29–#69 (minus #35), 19 handbooks on main, no `docs/state/` and no `docs/REPO_STATE.md` on main before this PR.
- Brain verdict: NEEDS-UPDATE (Geo v1.2 stale, Play Billing superseded by merged #62); NEED-NEW none.
- Standing decisions: merge rule, GGUF canonical `Documents/.Sovereign_GGUFs`, KSP schema-race fix decision owed to Glenn, #35 navigation decided (adapt to WO-014), forward secrecy open (Glenn decision).
- Audit status: NOT RECONCILED (5 Dec audit; 6 Dec re-verification 60 open, now stale; #66–#69 merged 8 Dec). See `REPO_STATE.md` for the full record and the spec pack for the fix specs.

## Open decisions / blockers carried (not resolved here)

1. #35 drawer defect — device/laptop diagnosis owed.
2. #25 Plan D — red + laptop-gated Room `5.json` export.
3. KSP schema-race fix — Glenn's call (per-variant schemaLocation vs serialized ETL).
4. Forward secrecy — Glenn's decision (Mantle/Opus).
5. Main CI on `23405e3d` in progress at snapshot time (run `48137548853`); green unconfirmed.
6. Audit re-verification against current main — owed.
7. Geo v1.2 errata; Testing & QA / Git books possibly older Drive revisions.

## Exclusions

- No decompiled content placed; no clean-room material exists in this handoff (decomp check: REA reports stay on main under `docs/rea/`; nothing decompiled was copied in).
- No `.github/workflows/*` touched (token lacks workflow scope); no workflow copies placed in this PR.
- No files placed at the repo root or under `docs/` outside `docs/state/`.
- `docs/REPO_STATE.md` is NOT overwritten in place (it does not exist on main); the refreshed state lives at `docs/state/REPO_STATE.md` as a replacement candidate — promoting it is the merge coordinator's call.
- Worktree scratch, logs, and chunk noise from the work dirs were not placed.

## What this handoff does and does not do

It makes repo state visible and self-aware: placement + state snapshot only, not reconciliation and not completing the app. The handoff gives the loop memory; it does not run the loop. Code PRs, rebases, merges, and device gates stay separate work. Nothing here claims the repo is complete, healed, or improving.
