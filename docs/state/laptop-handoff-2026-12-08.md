# HuntingDog — Laptop Handoff (fleet-order reconciliation, 8 Dec 2026)

- **Repo:** GhostMan612/HuntingDog (public Kotlin Android outdoors companion)
- **Main at handoff:** `23405e3d` (fleet order started at `6604c05`; 40 merges landed during the program — see §1)
- **Date:** 8 Dec 2026 ~13:30 CST
- **Status:** VM-doable work is exhausted. Everything below is what the VM cannot do: device-only, laptop-only, workflow-scope, or decision-gated work, with exact paths, commands, refs, acceptance criteria, and verification.
- **Standing rule (unchanged):** merge only after CI is verified green on the PR head AND the PR is MERGEABLE/CLEAN; mark drafts ready first (`gh pr ready` + `gh pr merge --squash` — the REST merge/ready endpoints 404 on this token); squash-merge; prune only after confirming the merge, as a separate step, never chained; red stays open.

## 1. What the VM finished (8 Dec 2026, fleet order ~02:18 CST)

- **Phase 1 — Brain re-check:** verdict NEEDS-UPDATE, NEED-NEW none. Drive live 65 items = 64 sets + 1 zip (no new sets). Staleness pass on the 3 books then on main: Geo v1.2 STALE (Meshtastic licensing absent, bare `npx build-glyphs` violates Geo D14), Play Billing STALE (superseded — Drive v1.1 with Pack 11 Addendum, D5 Declaration Form), Mesh/CRDT v1.1 CURRENT. Both stale items are now closed on main (#62 re-placed Play Billing v1.1, #63 Geo README errata — both merged).
- **Phase 2 — GGUF canonical:** verdict DRIFT (3 pre-#47 legacy paths live on main). Fix PR #64 merged (`36d6f776`): root path removed, link/copy flow removed, user-supplied-hash shared Qwen download added, SPEC.md §2 now records D-2/D-3. Canonical folder stays `/storage/emulated/0/Documents/.Sovereign_GGUFs`; root is out. Catalog Qwen3.5-0.8B + LFM3-1.7B (D-1 dropped 3B); D-2 Qwen user-supplied hash; D-3 stray sweep still open (§3.4).
- **Phase 3 — Merge chain (3 turns, 40 merges, main `6604c05` → `23405e3d`):**
  - Handbooks 20: #7 Geo, #9 Play Billing, #10 Mesh/CRDT, #13 Transit, #14 OSS, #15 Multimedia, #16 Background/Sensors, #18 Backup, #49 Compose, #51 Local AI, #52 Security, #53 Kotlin, #54 Gradle/NDK, #55 SQL, #56 Sensors, #57 Testing & QA, #58 Graphics, #59 Git/CI-CD, #62 Play Billing v1.1, #63 Geo errata. `docs/handbooks/` on main now holds README + 19 PDFs.
  - REA copies 13: #36 C2 tile-count, #37 S1 geofence, #38 S2 package-sync, #39 C7 WindCast, #40 S3 mesh trust, #41 C6 Remote Marker, #42 G1 bearing/legends, #43 C4 KML, #44 C3 track recording, #45 C9 delta journal, #46 C5 invite links, #48 C1 pack download queue, #61 GPX writer (2maps-and, MIT). #61's wiring gap is resolved — #44's TrackRecordingService is on main.
  - Code fixes 5: #64 GGUF drift, #66 T4-F2 licence inventory, #67 T4-F7/F8 hygiene + JVM floor 200→600, #68 T4-F1 seed gate, #69 T4-F9 SOURCE_COMMIT `-dirty`.
  - Foundation 1: #65 soul/intent/memory/brain at root (602 lines).
  - Pre-existing 1: #60 WO-014B (billing/trial/map polish).
  - Real compile errors fixed on PR branches and re-verified: #41 compass math, #43 Room `@Ignore groupId`, #44 `onFix` → `internal`, #45 DeltaJournal types, #35 BoxScope receiver for `matchParentSize`.
- **Phase 4 — Foundation:** #65 merged (`16414163`); `soul.md`/`intent.md`/`memory.md`/`brain.md` at root.
- **Phase 5 — State:** #70 REPO_STATE refresh placed as a draft PR (head `d14e8ec0`, CI running at placement); `docs/state/` + `REPO_STATE.md` + 3 spec copies. It supersedes #21 (not closed — see §2.1).
- **Audit fixes:** #66–#69 merged; #71–#77 placed as drafts (Appendix B P2/P3 items — see §2.3). Triage + spec pack: `~/workspace/huntingdog/audit-fixes-2026-12-08/spec-pack.md` (23 spec-only sections, full triage table, Appendix B list).
- **#35 cyberdeck:** rebased onto WO-014's structure per Glenn's 8 Dec ~08:27 decision (adapt to WO-014): 52dp AppBanner themed (brass/topo/brass rule), logo → full-screen settings, Tune → per-tab drawer `"Settings • {tab}"`, Hound Mind & Soul back in the drawer. Attribution "i" button already on main via WO-014 map polish (36dp circle, "Tile information") — #35's 32dp dialog variant dropped as duplicate. Swipe-zone fix adapted to the right edge (96dp offset). Still open — real drawer defect (§2.2).
- **Known history items (Glenn's calls, already reported to main chat — do not re-litigate):** 7 handbook PRs (#11, #52–#57) landed via rebase-merge instead of squash-merge (confirmed by `rebase:` commit messages on main); #52 landed while main showed etl-and-android FAILURE (whether its head was green at landing is unverified). The books are on main either way; leave history alone.

## 2. What is left (open PRs at handoff: 11)

### 2.1 Open PRs

| PR | Head | State | What it needs |
|---|---|---|---|
| #35 cyberdeck P2–P6 | `6d9e7424` | RED (vault, real defect) | §2.2 — device/laptop drawer diagnosis |
| #25 Plan D mesh data model | `b211d9e` | RED (etl) + laptop-gated | §2.4 — laptop Room `5.json` export |
| #21 knowledge-base (2026-12-06 snapshot) | `46551ba` | Green + CLEAN but stale | Close unmerged once #70 merges (Glenn's call — the snapshot is superseded, do not merge it) |
| #70 REPO_STATE refresh | `d14e8ec0` | CI running at placement | Merge when green + CLEAN (standing rule); then close #21 |
| #71 codec caps (A-P3-2/3/29) | `8d2072a6` | CI running | Merge when green + CLEAN |
| #72 mesh BLE labels (A-P3-8/10/12/16) | `22277af0` | CI running | Merge when green + CLEAN |
| #73 lifecycle (A-P3-11/14) | `d9074a76` | CI running (1 KSP re-run used) | Merge when green + CLEAN |
| #74 vault imports (A-P3-4, J1, J2, K2, G5) | `c051bace` | CI running | Merge when green + CLEAN |
| #75 sensors (A-P3-9/37, P3-j/i) | `14ba3142` | CI running | Merge when green + CLEAN |
| #76 map tap/padding (A-P3-21/22/26) | `5f1cc897` | CI running (1 KSP re-run used) | Merge when green + CLEAN |
| #77 journal telemetry (G1, G4) | `d72efd2d` | CI running | Merge when green + CLEAN |

Kotlin cannot compile on the VM (no Android SDK) — CI on each head is the verification. The KSP schema race (§3.1) can flake any of these runs; re-run failed jobs only when the failure signature matches the race spec, max 2–3 per PR, then leave it open.

### 2.2 #35 drawer defect (real, specced, needs device/laptop)

- **Spec:** `~/workspace/huntingdog/merge-run-2026-12-08/35-drawer-defect-spec.md` (also copied into `docs/state/specs/` by #70).
- **Symptom:** vault smoke gate, run 48104401279 (jobs 147621775593 / 147626994733): "settings drawer content not shown after opening" — Tune tap never produces `"Settings • Vault"` in 15 s of polling; app alive, no crash. Failed identically twice; do not re-run without a code change. ETL is SUCCESS on the head (compile fix verified); only the vault smoke fails. The drawer check is new in #35 and has never passed on any head.
- **Static wiring reads correct at every level** (Tune → `settingsDrawerOpen=true` → AnimatedVisibility drawer with that title). The defect is in runtime behaviour, not the static wiring.
- **Acceptance:** smoke gate opens the drawer from Vault and sees `"Settings • Vault"`; drawer opens/closes by Tune tap and swipe on the Moto G; no regression in the Map tab (no swipe zone there — drawer opens via Tune only).
- **Verification:** Moto G run of the vault smoke gate + eyeball of the drawer open/close; CI vault green on the head after any fix.

### 2.3 Appendix B — not built (needs a decision, UI flow, or device)

From `~/workspace/huntingdog/audit-fixes-2026-12-08/spec-pack.md` Appendix B / spec-only sections:
- **G3 (journal→pin FK):** no UI affordance exists — the only journal UI is the plain title/body form with no pin context; needs a UI-flow decision.
- **G2 (track recorder):** feature-size wire-up. `TrackRecordingService` exists, is registered, and produces `BreadcrumbTrack` via `lastCompletedTrack`, but `FieldViewModel` never references it — no UI starts it or persists its output; needs device verification of the recording loop.
- **P3-b (atlas re-hash):** spec-pack assigns it its own WO. Evidence: `AndroidAtlas.install()` hashes only the seed asset and checks the SQLite header of the installed file, never re-hashes the installed body against the stamp.
- **Decision-gated (options + recommendation in the spec pack, never settled in a PR body):** A-P1-1 forward secrecy (Mantle/Opus, Glenn decision #1), A-P2-16, F2 (Glenn #3), A-P2-19 (Glenn #4), I3 (Glenn #5), A-P2-10 wire-format compat, P3-a sunset option, P1#3 bind scope, P1#6 Wi-Fi binding, P3-g/h, NEW-C-P3-3, NEW-V4-N1, A-P3-35, T4-F10 alignment direction.

### 2.4 #25 Plan D — laptop Room 5.json export

- **Branch:** `fix/plan-d-mesh-data-model`, head `b211d9e`. **Gate:** on Glenn's laptop, run `./gradlew assembleFreeDebug`, export Room schema `5.json`, verify schema v5 and the two new `tactical_pins` columns, then commit/push on the branch. Suspected (not proven): missing `5.json` → KSP link.
- **Acceptance:** `5.json` present under `app/schemas/…/VaultDatabase/`; CI etl green on the head; PR MERGEABLE/CLEAN; then squash-merge + separate prune.
- **Note:** this is the same `5.json` the KSP race spec references (§3.1) — committing it may or may not fix the race (Room rewrites the file each build); do not assume it does.

## 3. Decisions owed (Glenn's calls — options + recommendation, never settled in a PR body)

### 3.1 KSP schema-race fix (gating defect — blocks every remaining CI run)

- **Spec:** `~/workspace/huntingdog/merge-run-2026-12-08/ksp-schema-race-spec.md` (also in `docs/state/specs/` via #70).
- **Root cause (proven deterministically):** `app/build.gradle.kts:98` sets one shared `room.schemaLocation` (`$projectDir/schemas`); `ci.yml:40` runs free+pro KSP in parallel in one Gradle invocation; `app/schemas/…/VaultDatabase/` on main has only `1–4.json` — `5.json` (from #45's v4→5 bump) is uncommitted, so every post-#45 CI run regenerates it fresh under a parallel write/read race (`kspFreeDebugKotlin` / `kspProDebugKotlin`, `JsonDecodingException: Expected start of the object '{', but had 'EOF'`). 11 KSP attempts in one turn, ~7 passed; #57 failed 3× identically, #58 3×, #67 2× — all passed on re-run.
- **Option 1 — per-variant schemaLocation (build change, VM-buildable):** give free/pro separate schema dirs in `app/build.gradle.kts`. Deterministic; no workflow edit. **Recommendation: this one.**
- **Option 2 — serialize the etl step (workflow edit):** run free/pro KSP sequentially in `ci.yml`. Token lacks workflow scope — Glenn's browser/laptop step.
- **Interim workaround (until the fix lands):** re-run failed jobs when the failure signature matches the race spec (~60% pass per attempt); max 2–3 re-runs per PR per turn.

### 3.2 Forward secrecy (A-P1-1) — still open

- Mesh packet key derives from static-static ECDH using the long-term identity seed; no ephemeral/rekey/rotate mechanism in the mesh package. A compromised identity key decrypts all past captured traffic. Proper fix is ephemeral X25519 per session/handshake signed by the Ed25519 identity key. The fix belongs in Sovereign Mantle (Opus-only) — HuntingDog work must not touch Mantle directly.
- **Options:** (a) accept and document for now, queue the Mantle fix; (b) commission the Mantle change now. **Recommendation:** (a) — document the limitation in the mesh spec and queue it; the app is pre-alpha and the Mantle change is a protocol change, not a patch.

### 3.3 Other decisions owed

- **CRDT scope** (mesh sync scope — how much of the CRDT surface ships in v0.1.0).
- **Trial persistence** (F2 — trial state survive-or-delete across reinstall; WO-014's 7-day trial is on main).
- **Play signing / AAB** (versionCode still 1, no signing config, no AAB — Play submission path).
- **Smaller-tier GGUF rejection** (whether sub-LITE tiers are refused or offered).
- **Fix B-full — legacy private GGUF section** (remove vs gate the "Model import / download" private-dir section in `HoundMindSoulSettings.kt:82-119`). **Recommendation:** remove once the shared migration has run for existing private models (removing now could strand unmigrated private models). Recorded in PR #64's body (merged).
- **D-3 stray `.gguf` sweep** (post-#47 scope — see §3.4).
- **T4-F10 alignment direction** (physical harness vs CI vault-gate tolerances diverge — which side moves).
- **Possibly-older #57/#59 Drive revisions** (noted in the placement run's report — verify the placed Testing & QA and Git/CI-CD PDFs against current Drive before citing them).

## 4. Specs for the laptop crew

### 4.1 D-3 stray `.gguf` sweep (post-#47, spec + build)

- **Decision (Glenn, 7 Dec ~22:20 CST):** yes, sweep and adopt stray `.gguf` files. Access via user-granted SAF folder trees only (`ACTION_OPEN_DOCUMENT_TREE`); no broad storage access, no `MANAGE_EXTERNAL_STORAGE`; adoption per file, never automatic, copy into the shared folder with SHA-256 verification.
- **Build:** new picker scope after PR #47. Spec first (exact UI flow: grant → scan → per-file adopt prompt → copy + verify → index `added_by`/`verified_at`), then build as a draft PR; device legs on the Moto G (grant a tree with stray files, adopt one, verify it appears in the shared scanner with the right hash).

### 4.2 Device legs (Moto G 2025, serial ZT4222BMWN — all specced, none run)

- GGUF picker/verifier/downloader (fd load, migration, grant loss/recovery, rename resilience, §E E5–E9 device legs in `docs/SHARED_GGUF_STORE_DEVICE_SPEC.md`); Qwen shared download with user-supplied hash (hash verified, mismatch deletes temp, no file lands); orb-sheet `Documents/.Sovereign_GGUFs` display.
- Theme: dial/banner/splash/red-light/performance, 28dp logo eyeball, drawer open/close by Tune tap + swipe, splash cold-start, screenshots/recording.
- #35 drawer defect (§2.2) + minified release smoke + 16 KB-page device runtime (CI passes the minified smoke gate; physical Moto release smoke unproven).
- WO-012 two-device interop rerun on final head; live camera-to-screen QR scan; G2 track-recorder loop; A-P3-11 rotation survival; A-P3-21 tap slop; A-P3-22 camera padding; A-P3-26 attribution display; K2 corrupt-pack listing; G4 mesh display-name setting.
- Plan D Room `5.json` export (§2.4) is the laptop leg, not the device leg.

### 4.3 Laptop / workflow-scope legs

- **Workflow files (token lacks workflow scope — Glenn's browser/laptop step):** CI gates from Track 4 — `readelf` 16 KB gate, SBOM generation, branch allowlist, JVM floor value, serialize etl step (KSP race option 2, §3.1); Plan E workflow file (`~/workspace/huntingdog/build/plan-e/.github/workflows/ci.yml` staged); LX-4a-style 16 KB CI step if adopted.
- **Branch protection:** main has no branch protection (T4-F4) — admin step, cannot be set via this token.
- **Font bundling:** Black Ops One (display/headings) + Share Tech Mono (readouts/labels/body), both SIL OFL 1.1 — bundle TTF + `OFL.txt` under `res/font/`; verify licence evidence live before committing binaries.
- **Gradle gates:** `./gradlew assembleFreeDebug` / `assembleProDebug` + unit tests on the laptop for any Kotlin change the VM could not compile (#71–#77 bodies flag their device-only legs).
- **CI `-dirty` SOURCE_COMMIT flag (§5):** check why the runner tree is dirty at Gradle configure time — if every CI build is dirty-tree, the `-dirty` marker fires on release builds too.

### 4.4 Audit remainder

- The 5 Dec adversarial audit is NOT RECONCILED. P1 counts disagree by rule (8 numbered P1#1–#8 by direct count; 9 open P1s; 11 P1-grade reconciled 6 Dec) — use the spec-pack triage table (`~/workspace/huntingdog/audit-fixes-2026-12-08/spec-pack.md`, Appendix A) as the working list, not the headline counts. The 6 Dec "60 open" figure is stale for items marked FIXED/SUPERSEDED in Appendix C.
- Track 4 workflow halves (T4-F1/F2/F3/F4/F5/F6) are in the spec pack §1–§6 — all workflow/admin scope.
- **#69 flag (carried):** CI builds appear to produce a `-dirty` SOURCE_COMMIT — see §4.3.

## 5. Verification notes (what was verified / assumed / untested)

- **Verified live during the program:** every merge (CI green on the exact head + MERGEABLE/CLEAN immediately before merging, squash, 1 parent, branch pruned + verified absent); every placed PDF hash-verified against its Drive source at placement; GGUF drift code locations read live at main `56592c2`; staleness extraction on the 3 placed books (Geo/Play/Mesh PDFs + text).
- **Assumed (labelled in the source reports):** D12 single-writer convention (process rule); `HoundOrbSheet` liveness via its `MapScreen.kt` caller; the legacy private-dir section was intentionally kept (its own comment says "untouched"); test counts in `memory.md` are Track 4 figures on head `5789185` — re-verify before citing in a gate.
- **Untested:** all Moto G device legs; laptop Gradle gates; cold-start checks; compile of any Kotlin change (no Android SDK on this VM — CI is the verification); #70/#71–#77 CI outcomes (all still running at handoff time).
- **Work dirs (all under `~/workspace/huntingdog/`):** `merge-run-2026-12-08/` (run record, merge-one.sh, rebase-one.sh, ksp-schema-race-spec.md, 35-drawer-defect-spec.md), `codex-brain/staleness-2026-12-08/`, `gguf-picker/canonical-check-2026-12-08.md` + `drift-fix-2026-12-08/`, `foundation-2026-12-08/`, `audit-fixes-2026-12-08/` (spec-pack.md + appendix-b/), `state-handoff-2026-12-08/`, `cyberdeck-theme/pr35-rebase-wo014/`, `handbooks/placement-7sets/` (note: `place_set.py` hardcodes a stale MAIN `5789185` — fix it before reuse).
