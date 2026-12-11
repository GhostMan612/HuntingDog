# REPO_STATE — HuntingDog (GhostMan612/HuntingDog)

**Snapshot date:** 2026-12-08 (UTC, ~13:05 CST placement run)
**Base main head described:** `23405e3d7b5b125a69176e384c14938fb0b3f075`
**Snapshot status:** DATED SNAPSHOT. Main moves; re-verify the head before trusting this file.
**Supersedes:** PR #21 (`docs/REPO_STATE.md` + closeout snapshot, head `46551ba`, dated 2026-12-06) — #21 is left open, NOT closed by this PR. This file lives under `docs/state/` as a replacement candidate; promoting it to `docs/REPO_STATE.md` is the merge coordinator's call.
**Placement:** draft PR only. Do NOT merge under the handoff instruction alone — merging follows the standing rule (CI green on the PR head + MERGEABLE/CLEAN, draft marked ready first, squash-merge, prune only after confirming the merge).

## What this repo is

Public Kotlin Android outdoors companion — MN atlas, encrypted field-vault, MapLibre offline maps. Free `com.huntingdog` / pro `com.huntingdog.pro`. Target device Moto G 2025. License: see `LICENSE` on main (present).

## Live state at snapshot time (verified via GitHub API this run)

- **Main head:** `23405e3d` (verified live). CI run on main head `48137548853` ("Hunting Dog CI") was **in_progress** at placement time — main green unconfirmed.
- **`docs/handbooks/`:** README + **19 PDFs** — all 19 handbook PRs merged. Verified live by listing the directory.
- **`docs/state/`:** did NOT exist on main (404) before this PR.
- **`docs/REPO_STATE.md`:** does NOT exist on main (404) — #21 never merged.
- **Root overlay files on main:** `soul.md`, `intent.md`, `memory.md`, `brain.md` (4-file foundation, PR #65, 602 lines, merged).
- **Open PRs: exactly 3** (verified live):
  - **#35** — cyberdeck banner/settings/splash (P2–P6), head `6d9e7424`, draft, **red**. Real drawer defect: Tune tap never produces "Settings • Vault" in the vault smoke gate (2 identical runs). Needs device/laptop diagnosis. Spec: `docs/state/specs/35-drawer-defect-spec.md` in this PR.
  - **#25** — Plan D mesh data model, head `b211d9e`, draft, **red + laptop-gated** (Room `5.json` export).
  - **#21** — knowledge-base closeout + repo state snapshot (2026-12-06), head `46551ba`, draft. Stale; **this snapshot supersedes it**. Do NOT close #21 from this PR.
- **Merged PRs verified live (closed, merged):** #29–#34, #36–#69 except #35 (open). That covers, per the turn brief: all 12 REA copy PRs (#36–#46, #48, #61), GGUF picker #47, GGUF drift fix #64, cyberdeck P1 #34, WO-014 #50 + WO-014B #60, 19 handbooks, 4 audit fixes (#66–#69), foundation #65.

## Brain verdict (masterbook check)

- **NEEDS-UPDATE:** Geo v1.2 stale — Meshtastic licensing absent + D14 glyph pin. Play Billing superseded — v1.1 now placed as #62 and merged.
- **NEED-NEW:** none.
- Handbook count on main: 19 PDFs + README (see `docs/handbooks/`; referenced here, NOT re-placed — byte-identical files already on main are not duplicated).

## Standing decisions (recorded, not re-decided here)

- **Merge rule:** merge ONLY after CI is verified green on the PR head AND the PR is MERGEABLE/CLEAN; mark drafts ready first; squash-merge; prune the branch ONLY after confirming the merge succeeded, as a separate step, never chained; red stays open. Repos with no CI merge nothing until CI exists.
- **GGUF canonical path:** `Documents/.Sovereign_GGUFs` (`/storage/emulated/0/Documents/.Sovereign_GGUFs`) for ALL AI apps. Catalog per brief: Qwen3.5-0.8B + LFM3-1.7B. **Verified this run:** LFM3-1.7B Q4_K_M is pinned with SHA-256 in `docs/SHARED_GGUF_STORE_DEVICE_SPEC.md` on main. Qwen3.5-0.8B entry not re-verified in this run — briefed, not live-checked. D-1: 3B model dropped. D-2: user-supplied hash. D-3: stray sweep open.
- **KSP schema race (proven CI defect):** shared `room.schemaLocation` + parallel free/pro KSP + uncommitted `5.json` produces torn/empty schema reads (`JsonDecodingException`) and flaky `etl-and-android` failures independent of PR content. Fix decision owed to Glenn: per-variant schemaLocation vs serialized ETL. Spec: `docs/state/specs/ksp-schema-race-spec.md` in this PR.
- **#35 navigation:** DECIDED 8 Dec ~08:27 CST — adapt to WO-014's structure (this settles the earlier #35-vs-WO-014 navigation-structure question).
- **Forward secrecy:** OPEN — Mantle/Opus, Glenn decision owed.
- **License gate:** none — repo carries a license on main.

## Audit status — NOT RECONCILED

- **5 Dec adversarial audit:** NOT RECONCILED. Counts as briefed: 8 numbered P1 items by direct count / 9 open P1s / 11 P1-grade reconciled (the three figures disagree because they count different things — do not quote a single P1 number without saying which count it is).
- **6 Dec re-verification:** 60 open at `3602a6e` — now STALE for items fixed or superseded since.
- **8 Dec audit-fix round:** PRs #66–#69 merged (T4-F2 inventory, T4-F7/F8, T4-F1 code half, T4-F9). Full spec pack placed in this PR: `docs/state/specs/audit-fixes-spec-pack-2026-12-08.md` (source: `~/workspace/huntingdog/audit-fixes-2026-12-08/spec-pack.md`, built from main `f8aa80ff`).
- **Still owed:** a fresh re-verification pass against current main `23405e3d`; workflow-half fixes in the spec pack need browser/laptop (token lacks workflow scope).

## Open items / blockers

1. **#35 drawer defect** — device/laptop diagnosis owed (spec in this PR).
2. **#25 Plan D** — red + laptop-gated Room `5.json` export.
3. **KSP schema race fix decision** — Glenn's call (per-variant schemaLocation vs serialized ETL).
4. **Forward secrecy** — Glenn's decision (Mantle/Opus).
5. **Main CI on `23405e3d`** — in progress at snapshot time; green unconfirmed. `etl-and-android` flakes intermittently on docs-only heads; cause unverified (KSP race is the proven instance).
6. **Audit re-verification** against current main — owed.
7. **Geo v1.2 errata** (Meshtastic + D14 glyph pin) and Testing & QA / Git books possibly older Drive revisions — follow-up re-place or README-errata.

## What this handoff does and does not do

This handoff makes repo state visible and self-aware. It is placement + state snapshot only — NOT reconciliation and NOT completing the app. Self-healing, self-improving, and self-teaching come from the loop running, not from these files. The handoff gives the loop memory; it does not run the loop. Code PRs, rebases, merges, and device gates stay separate work. Nothing in this snapshot claims the repo is complete, healed, or improving.

## Verification labels

- **Verified live this run (GitHub API):** main head `23405e3d`; 3 open PRs and their heads; handbooks README + 19 PDFs; `docs/state/` 404; `docs/REPO_STATE.md` 404; merged PR range #29–#69 (minus #35); root overlay files present; LFM3-1.7B pin in the GGUF device spec; main CI run `48137548853` in_progress.
- **Briefed, not re-verified this run:** the turn-1–3 merge narrative details; audit P1 counts; Qwen3.5-0.8B catalog entry; GGUF D-1/D-2/D-3; forward-secrecy status.
- **Untested here:** all device legs (Moto G), laptop Gradle gates, cold-start checks — none run on this VM.
