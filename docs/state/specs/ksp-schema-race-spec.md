# SPEC: KSP / Room v5-schema race blocking CI on post-#45 main

Status: INVESTIGATED, root cause proven live 8 Dec 2026 ~16:15 UTC. Fix needs
Glenn's call + laptop/browser (workflow scope) or an Android-dev build change.
Filed by HuntingDog merge coordinator, Turn 2.

## Symptom
`etl-and-android` fails at `:app:kspProDebugKotlin` (sometimes
`:app:kspFreeDebugKotlin`) with:
- `JsonDecodingException: Expected start of the object '{', but had 'EOF'
  instead at path: $`  (empty read), or
- `JsonDecodingException: Unexpected JSON token at offset 2923|3900:
  Expected colon ':', but had 'EOF' instead at path:
  $.database.entities[0|1]`  (torn read)

Re-running failed jobs sometimes passes (flake character). Docs-only PRs fail
identically — the failure is independent of PR content.

## Root cause (verified live, main f8aa80ff)
1. `app/build.gradle.kts:98`: `arg("room.schemaLocation", "$projectDir/schemas")`
   — ONE shared directory for both build flavors.
2. `.github/workflows/ci.yml:40`: a single gradlew invocation runs
   `testFreeDebugUnitTest testProDebugUnitTest assembleFreeDebug
   assembleProDebug ...` — Gradle executes the free and pro KSP tasks in
   parallel, and both write/read the same schema files.
3. `app/schemas/com.huntingdog.data.vault.VaultDatabase/` on main contains
   ONLY `1.json` (7,280 B), `2.json` (8,699 B), `3.json` (12,369 B),
   `4.json` (15,103 B). **`5.json` is NOT committed.** PR #45 (merged
   11:48 UTC as a2b2e20d) bumped VaultDatabase 4→5 (DeltaJournalEntity +
   Migration(4,5)), so every CI run on post-#45 main regenerates 5.json
   fresh during parallel KSP — and one flavor's KSP reads the file while
   the other flavor's KSP is mid-write.

## Evidence (this turn, all on post-#45 main)
- #45 ce93783c run 48037601508: KSP empty JSON, then torn offset 2923;
  re-run passed KSP, then 1 real test failure (fixed, 618258cf).
- #45 618258cf run 48045916173: KSP empty JSON; attempt 2 passed.
- #11 877b2a77 run 48054673051: KSP torn offset 2923 entities[0];
  attempt 2 passed.
- #52 67b9ba08 run 48062413862: KSP empty JSON (old head; rebased away).
- #53 24351e58 run 48065091524: KSP empty JSON (old head; rebased away).
- #53 035de117 run 48074493100: KSP torn offset 3900 entities[1];
  attempt 2 passed.
- #54 cac96313: etl passed; vault failed on emulator smoke flake
  (`tab 'Map' not found`, same as #15 Turn 1); vault re-run passed.
- #57 40c53b0d run 48100787342: KSP empty-JSON EOF, attempts 1, 2 AND 3
  ALL failed identically (16:03, 16:07, 16:12 UTC). First head to fail
  3x in a row. Re-runs stopped per the turn's rule — see below.

Pass rate observed this turn: ~7 of 11 KSP attempts passed; #57 is 0 of 3.

## Fix options (ranked)
1. DETERMINISTIC — per-variant schemaLocation (Android-dev build change):
   make free/pro KSP write to separate dirs, e.g.
   `$projectDir/schemas/<variant>` via variant-aware KSP args in
   `app/build.gradle.kts`. Then each flavor reads/writes only its own
   dir and the race disappears. Open question: where the committed
   1–4.json live after the move (keep shared copies? move per variant?).
   Needs a laptop/Android build + CI verification.
2. DETERMINISTIC — serialize the etl step (workflow edit):
   split `ci.yml:40` into two gradlew invocations (free first, then pro),
   or add `--max-workers=1`. Token lacks `workflow` scope (edits 404),
   so this is Glenn's browser/laptop step.
3. UNCERTAIN — commit a valid 5.json: generate it from a local Android
   build (VM has no Android SDK) or extract it from a CI runner and
   place at `app/schemas/com.huntingdog.data.vault.VaultDatabase/5.json`.
   May NOT fix the race: Room rewrites the schema file on every build,
   so a pre-committed file can still be read mid-write. Do not assume
   this fixes it; verify by watching several CI runs after placing it.
   Hand-crafting 5.json from 4.json is NOT recommended (identity hash
   must match Room's computation; a wrong hash fails migration
   validation at runtime).
4. WORKAROUND (immediate, no change): keep re-running failed jobs until
   KSP passes. Works more often than not, burns CI minutes, defect stays.

Recommendation: pick 1 or 2 (Glenn's call); use 4 as the interim
workaround per PR. Do NOT hand-craft 5.json.

## Affected / blocked now
- #57 head 40c53b0d: 3 consecutive identical KSP failures; LEFT OPEN.
  Resume: re-run failed jobs on run 48100787342 (or rebase + fresh CI)
  once the fix lands, or keep retrying under option 4.
- Every remaining PR whose CI runs on post-#45 main: #58, #59, #62, #63,
  #65 — each may hit the same race and need 1–3 re-runs.
- Also seen this turn (separate flake, re-run fixed): vault emulator
  smoke `tab 'Map' not found` (#54, same as #15 Turn 1).

## Acceptance criteria for the fix
- 3 consecutive fresh CI runs on a post-fix head pass KSP first try
  (no re-runs), and #57 merges green + clean under the standing rule.
