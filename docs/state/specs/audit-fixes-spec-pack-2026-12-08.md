# Audit-Fix Spec Pack — HuntingDog (8 Dec 2026)

**Repo:** GhostMan612/HuntingDog, main `f8aa80ff` (verified live at build time;
all four draft PRs in this round branch from it).
**Sources triaged:** fresh Track 4 (`audit-2026-12-05/track4-fresh-2026-12-07.md`,
T4-F1..F10, T4-C1..C8) + 5 Dec adversarial audit + 6 Dec re-verification
(60 open at `3602a6e`).
**Built this round (draft PRs, do not merge here):** #66 (T4-F2), #67 (T4-F7/F8),
#68 (T4-F1 code half), #69 (T4-F9). See `pr-log.txt`.
**Scope rule:** a SPEC-ONLY item needs a workflow-file edit (token lacks
`workflow` scope), a device, the laptop, admin rights, or Glenn's decision.
Decision-grade choices get options + a recommendation here, never settled in
a PR body.

---

## 1. T4-F1 (workflow half) — Wire `verify_seed_gate.py` into CI

- **Status:** code half built in PR #68 (the existing CI seed step now enforces
  drift detection). This is the literal Track 4 fix: an explicit gate step.
- **Exact file:** `.github/workflows/ci.yml`, `etl-and-android` job, before the
  `python3 etl/build_mn_seed.py --verify-reproducible` step.
- **Change:** add a step `python3 tools/verify_seed_gate.py` run against the
  pristine checkout (before any rebuild step). The script's own docstring
  prescribes exactly this placement.
- **Acceptance:** a manifest edit without a rebuilt asset fails CI at this
  step; a deliberate seed-content change passes only when the asset is rebuilt
  and `etl/seed_gate.json` re-pinned in the same PR (`--repin`).
- **Verification:** CI run on a head carrying the step; negative test = manifest
  edit without rebuild must go red.
- **Needs:** browser/laptop (workflow scope). No Glenn decision.
- **Recommendation:** land after PR #68 merges; keep both gates (belt and
  braces — the explicit step fails fast with the re-pin instruction).

## 2. T4-F2 (workflow half) — Wire the SBOM `--check` into CI

- **Status:** inventory half built in PR #66 (both missing records added,
  false "in CI" claims corrected). The enforcement step is still missing.
- **Exact file:** `.github/workflows/ci.yml`, `etl-and-android` job, after the
  Python `unittest discover` step (or beside the asset-manifest check).
- **Change:** add a step `python3 tools/generate_sbom.py --check` (fail-closed
  when a declared dependency has no licence record). Optionally also generate
  the SBOM artifact: `python3 tools/generate_sbom.py --out artifacts/sbom.cyclonedx.json`
  and upload it as a CI artifact.
- **Acceptance:** deleting a record from
  `manifests/third_party_dependencies.json` fails CI; the step passes on
  current main (verified locally: 30 components cover every declared dep).
- **Verification:** CI run on a head carrying the step; gutting test as above.
- **Needs:** browser/laptop (workflow scope). No Glenn decision.

## 3. T4-F3 / A-P3-30 — 16 KB ELF `readelf` gate in CI

- **Status:** compliance verified (T4-C1): both arm64 `.so` files
  (`libsqlcipher.so`, `libmaplibre.so` from the pinned AARs) have all LOAD
  segments at 0x4000. No gate exists.
- **Exact file:** `.github/workflows/ci.yml` (new step; the check itself can
  live in a new `tools/verify_16kb_alignment.py` or inline in the workflow).
- **Change:** after the release assemble step, run `readelf -lW` over every
  arm64 `.so` in the built APKs and fail unless every `PT_LOAD` segment has
  `p_align >= 0x4000`. **Must parse every segment** — the handbook's
  substring-check shape is wrong (B-BILL-2: one aligned segment passes the
  whole AAB). CI builds APKs only, never an AAB, so the gate runs against the
  APKs' `.so` files until an AAB exists.
- **Acceptance:** gate passes on current main; a 4 KB-aligned `.so` (e.g. a
  future dependency bump) fails CI.
- **Verification:** CI run on a head carrying the step; negative test with a
  deliberately misaligned `.so` fixture if a real one cannot be staged.
- **Needs:** browser/laptop (workflow scope). No Glenn decision.

## 4. T4-F4 — Protect `main` (branch protection / ruleset)

- **Status:** verified live 7 Dec: `GET .../branches/main/protection` → 404.
  No required status checks, no required reviews. The standing merge rule
  (green on head + MERGEABLE/CLEAN) is process, not enforcement.
- **Exact place:** GitHub repo Settings → Branches (or Rulesets). No repo file
  can do this.
- **Change:** require the CI workflow's status checks on `main` (both jobs,
  `etl-and-android` + `android-vault`) before merge; require PR review
  (at least 1 approval) or, at minimum, require status checks. Do not enable
  "require branches to be up to date" blindly — the handbook-PR rebase queue
  already rebases sequentially; check it does not block the merge coordinator.
- **Acceptance:** a PR with red or absent CI cannot be merged via the GitHub
  UI/API; a green PR merges normally.
- **Verification:** attempt a merge of a red draft via the UI (must be blocked);
  merge a green PR (must succeed).
- **Needs:** admin (Glenn) in the browser. Glenn's call on review-count vs
  checks-only.

## 5. T4-F5 — SHA-pin the CI actions (or record tags-accepted)

- **Status:** all 16 `uses:` references in `ci.yml` are version tags, zero
  SHA-pinned (verified 7 Dec).
- **Exact file:** `.github/workflows/ci.yml` (all 16 `uses:` lines).
- **Change (option A, recommended):** pin every action to its full commit SHA
  with a `# vX.Y.Z` comment (e.g. `actions/checkout@11bd71901bbe5b1630ceea73d27597364c9af683 # v4`).
  Note the handbook pack's own CI fragment violates this (B-OSS-1: unpinned
  `@v0`/`@master`) — do not copy that fragment.
- **Change (option B):** Glenn records that tags are acceptable for CI in this
  repo; the item then closes by decision, not by code, and the decision is
  written into `docs/RELEASE_AUDIT_v0_1_0.md` or `WORK_ORDERS.md`.
- **Acceptance:** option A — `grep -c 'uses:.*@v[0-9]' ci.yml` = 0 and every
  `uses:` line carries a 40-hex SHA; CI green on the head. Option B — the
  decision is recorded in-repo.
- **Verification:** CI run on a head carrying option A.
- **Needs:** browser/laptop (workflow scope) for A; Glenn's decision for B.
- **Recommendation:** option A. Tags are mutable; the repo already treats
  SHA-pinning as policy.

## 6. T4-F6 — Generalise the CI push branch patterns

- **Status:** push triggers cover `main` + `wo-002-*`…`wo-011-*` only. Pushes
  to `feat/*`, `fix/*`, `docs/*`, `rea-autocopy/*`, `wo-012-*`, `wo-013-*`
  get no push CI (PRs to `main` do trigger, so PR work is covered).
- **Exact file:** `.github/workflows/ci.yml`, `on.push.branches`.
- **Change:** replace the `wo-00x-*` enumeration with a pattern that covers
  the branches actually used, e.g. `main`, `wo-*`, `feat/*`, `fix/*`,
  `docs/*`, `rea-autocopy/*` (or drop the `branches` filter for push and let
  every push run CI). Keep the PR trigger as-is.
- **Acceptance:** a push to a `fix/*` branch (or `wo-012-*`) triggers a CI run;
  no existing trigger is lost.
- **Verification:** push a scratch branch matching the new pattern and confirm
  a run starts (or inspect the workflow run list after the change).
- **Needs:** browser/laptop (workflow scope). No Glenn decision.

## 7. T4-F10 — Physical-harness vs CI vault-gate tolerance divergence

- **Status:** `tools/verify_physical_moto.py:require_instrumentation` rejects
  status codes -[1-4] (any skip/failure fails). The CI vault gate
  (`tools/verify_android_vault.py`) tolerates -3 (`@Ignore`d tests) and -4
  (assumption violation, designed skip) with documented rationale. A test that
  passes CI as a designed skip fails the physical harness. Whether it has ever
  bitten a physical run is untested.
- **Exact files:** `tools/verify_physical_moto.py` (~line 65),
  `tools/verify_android_vault.py` (classifier).
- **Change — decision required, two options:**
  - **Option A (recommended): align physical to CI.** Tolerate -3/-4 in
    `require_instrumentation` with the same rationale comment as CI, so a
    designed skip does not fail a physical run. One-line change + test.
  - **Option B: align CI to physical.** Remove the -3/-4 tolerance from the
    CI vault gate (make it fail on any skip). Strictest, but re-litigates the
    run-#117 / run-#78 incidents the tolerance was written for — expect
    flaky reds on the emulator until the underlying skips are fixed.
- **Acceptance:** whichever side moves, both gates apply the same rule, the
  rule is written in both files' comments, and the physical-harness test
  suite covers the -3/-4 cases.
- **Verification:** Python suite green; a physical Moto run with a designed
  skip present passes (A) or fails (B) as specified.
- **Needs:** Glenn's call (A vs B). The code change itself is trivial once
  decided and is VM-placeable — do not build it before the call.

## 8. A-P1-1 — Forward secrecy (static-static ECDH)

- **Status:** verified at `58892bd`, carried STILL OPEN at `3602a6e`.
  `MantlePacketCodec.kt:126` derives the packet key from
  `sender.agree(recipient.x25519PublicKey)` on the long-term identity seed;
  zero `ephemeral`/`rekey`/`rotate` hits in the mesh package. A compromised
  identity key decrypts all past captured traffic. The mesh book v1.1 names
  this exact shape: "NEVER static-static ECDH: breaks forward secrecy!"
- **Exact files:** `app/src/main/java/com/huntingdog/core/mesh/MantlePacketCodec.kt`,
  `MeshIdentityStore.kt` — **do not touch from this repo.**
- **Change (if commissioned):** ephemeral X25519 per session/handshake, signed
  by the Ed25519 identity key, per the book's §7.1. This is Sovereign Mantle
  work (Opus-only per standing boundary).
- **Acceptance:** a compromised long-term identity key does not decrypt
  traffic from before the compromise; interop with existing peers is
  specified (wire-format change — old/new peer compat must be decided).
- **Verification:** Mantle-side tests + two-device interop re-run.
- **Needs:** Glenn's decision #1 — accept static-static ECDH as a Mantle
  property, or commission the Opus-side change. No code fix in this repo.

## 9. A-P2-16 (+ A-P2-15 wire half) — CRDT / sync-engine scope

- **Status:** the mesh is one-shot signed pin/text/SOS/stand packets; no HLC,
  no CRDT merge, no sync engine, no op-log, no peer cursors. Concurrent edits
  to the same pin from two peers have no deterministic winner.
- **Exact files:** `app/src/main/java/com/huntingdog/core/mesh/*`,
  `VaultDatabase.kt` (mesh_ledger), `MantlePacketCodec.kt` (payload vocabulary).
- **Change — decision required, two options:**
  - **Option A:** full sync engine in WO-007 scope (HLC/LWW, op-log, HELLO/
    WANT/BATCH, Merkle tips, delta sync, tombstone/delete propagation).
  - **Option B (recommended if the mesh stays a field tool):** keep WO-006 as
    one-shot shares and record that as the documented architecture in
    `WORK_ORDERS.md` + the mesh README; stop presenting the mesh book's sync
    rules as applicable. Local-only tombstones (retain `deleted=1` rows,
    filter from UI/exports) are still buildable under B as a VM fix.
- **Acceptance:** the decision is recorded in `WORK_ORDERS.md`; under A the
  engine converges in a two-device test; under B the docs no longer promise
  convergence and deleted pins do not resurrect from a peer's re-share
  (local tombstone) or the UI says shares never delete.
- **Verification:** two-device test (A) or doc + local-tombstone test (B).
- **Needs:** Glenn's decision #2. Do not build the engine before the call.

## 10. F2 — Free trial: persist durably or delete the provider

- **Status:** confirmed at `58892bd` and `3602a6e`: the trial is in-memory,
  wall-clock, fails open, and an expired trial can be re-started indefinitely
  (perpetual 14-day trials if ever wired). `EditionEntitlementProvider.kt`
  (free) is byte-identical in behaviour; zero production callers; UI copy
  correctly says unavailable. Latent, not live — until trial UI is wired.
- **Exact files:** `EditionEntitlementProvider.kt` (free), `EntitlementContract.kt`.
- **Change — decision required, two options:**
  - **Option A (recommended):** persist durably (DataStore + HMAC, per the
    billing book) so an expired trial cannot restart — buildable as a VM fix
    once decided.
  - **Option B:** delete the provider entirely before any trial UI is wired.
- **Acceptance:** after expiry, no restart path exists (A: stored expiry is
  enforced; B: no provider code remains); the perpetual re-trial is gone.
- **Verification:** JVM test — expire, restart, assert no new trial; CI green.
- **Needs:** Glenn's decision #3. The perpetual re-trial must not survive
  either way.

## 11. A-P2-19 (+ A-P3-31 upload half) — Play signing / AAB / versioning

- **Status:** `versionCode = 1`, `versionName = "0.1.0-alpha"`, no
  `signingConfig`, no `bundle` block, CI builds APKs only. `ndk.debugSymbolLevel
  = "FULL"` is set (A-P3-31 build half done) with a comment that the
  mapping-upload step awaits this decision. No Play upload path exists.
- **Exact files:** `app/build.gradle.kts`, `.github/workflows/ci.yml`
  (mapping-upload + bundle steps), CI secrets (upload key).
- **Change — decision required:** approve the signing/versioning story, then:
  upload key in CI secrets, `signingConfig` + `bundleRelease` (AAB),
  deterministic monotonically increasing `versionCode`, mapping upload step.
- **Acceptance:** a Play-uploadable build exists (signed AAB, versionCode > 1,
  mapping uploaded); first upload succeeds to an internal track.
- **Verification:** CI release job green including the new steps; Play Console
  accepts the AAB.
- **Needs:** Glenn's decision #4 (signing story) + browser/laptop for the
  workflow steps and the CI secret. Do not build before the decision.

## 12. I3 — GGUF install rejects a smaller tier on larger hardware

- **Status:** by design and test-locked at `58892bd` and `3602a6e`.
- **Exact files:** `GgufModelStore.kt`, its tests.
- **Change — decision required:** keep by design, or relax the rejection.
- **Acceptance:** the chosen behaviour is recorded and the tests match it.
- **Verification:** JVM tests for the chosen behaviour; CI green.
- **Needs:** Glenn's decision #5. Changing it is deliberate, not a drive-by.

## 13. A-P2-10 — SOS payload: accuracy / fix age (wire-format change)

- **Status:** `SosBeaconPayload` carries latitude, longitude, message, `atUtc`
  only. The receiver cannot distinguish a fresh fix from a 119-second-old fix,
  nor a 5 m fix from a 500 m fix.
- **Exact file:** `MantlePacketCodec.kt:35-42` (`SosBeaconPayload`).
- **Change — decision required:** add `accuracyMeters` and `fixAgeMs` (or
  `fixAtUtc`) to the payload — a wire-format change that invalidates the
  WO-012 interop receipt — or document that coordinates may be up to 120 s
  old and leave the format alone.
- **Acceptance:** under the change option, old and new peers interop as
  specified (versioned payload or coordinated upgrade); under the document
  option, the receiver UI states the age bound.
- **Verification:** two-device interop re-run (change option) or doc check.
- **Needs:** Glenn's compat call. Flagged blocked in the 6 Dec build lists.

## 14. P3-a (option a) — Sunset v1 mesh identity files

- **Status:** v1 (no-AAD) identity files are still accepted, auto-upgraded to
  v2 on load, with no sunset; not listed in §9 accepted residuals.
- **Exact file:** `MeshIdentityStore.kt:238, :249-256`.
- **Change — decision required:** (a) dated rejection of v1 files after a
  sunset date, or (b) record v1 acceptance explicitly in §9 residuals with
  rationale (auto-upgrade on load bounds exposure to one load). Option (b)
  is buildable as a VM doc fix; option (a) needs the call.
- **Acceptance:** v1 files are either rejected after the sunset or logged +
  documented as accepted.
- **Verification:** JVM/device test with a v1 file.
- **Needs:** Glenn's call on whether any pre-WO-009 v1 device still matters.

## 15. P1#3 (bind scope) + P1#6 (Wi-Fi binding) — threat-model calls

- **Status:** Wi-Fi Direct still binds `0.0.0.0:19006`, unauthenticated;
  Wi-Fi "binding" is a user-confirmation tap with no cryptographic check.
  The code fixes around them (bind-failure surfacing, permit-after-accept)
  are Plan C VM builds; the scope questions are not.
- **Exact file:** `AndroidMeshTransport.kt` (`:692` bind, `:95` Wi-Fi
  `canSendViaRadio`).
- **Change — decisions required:**
  - Bind scope: document `0.0.0.0` as accepted, or bind to the P2P interface.
  - Pre-auth / Wi-Fi binding: accept tap-confirmation, or design a real
    cryptographic binding for Wi-Fi sends.
- **Acceptance:** the chosen posture is recorded in code comments + the mesh
  README; the transport behaves as documented.
- **Verification:** two-device test for the binding behaviour.
- **Needs:** Glenn's threat-model calls.

## 16. P3-g / P3-h — GATT encryption bits; rotating pseudonym

- **Status:** BLE GATT characteristic is `PERMISSION_READ|WRITE` with no
  encryption bits; the stable 48-bit `SHA256(peerId)` pseudonym is broadcast
  and GATT-readable.
- **Exact file:** `AndroidMeshTransport.kt:511-515` (GATT),
  `BleAdvertisedKey.bytesForPeer` (pseudonym).
- **Change — decisions required:** add `PERMISSION_WRITE_ENCRYPTED` (weigh
  against interoperability — needs a two-device re-run to validate), and/or
  rotate the pseudonym (design change) or document acceptance.
- **Acceptance:** the chosen posture is recorded; two-device interop still
  passes if encryption bits are added.
- **Verification:** two-device re-run.
- **Needs:** Glenn's calls (interoperability + design).

## 17. A-P2-8 (value) — Discovery timeout duration

- **Status:** discovery is indefinite LOW_LATENCY scan + advertise, no timeout
  or duty cycle. The auto-stop mechanism is a Plan C VM build.
- **Exact file:** `AndroidMeshTransport.kt:326-327, :361`.
- **Change:** build the auto-stop mechanism with a documented default; the
  value itself (N minutes) is Glenn's to tune.
- **Acceptance:** discovery auto-stops after N minutes with a message, or drops
  to balanced scan after an initial window.
- **Needs:** Glenn tunes the value; the mechanism needs no decision.

## 18. NEW-C-P3-3 — Compliance gate passes on unknown battery

- **Status:** `ReconComplianceGate.kt:19` — `batteryPercent == null` skips the
  rule (fail-open).
- **Exact file:** `core/recon/ReconComplianceGate.kt`.
- **Change — decision required:** fail-open (unknown battery passes) or
  fail-closed (unknown battery blocks the mission).
- **Acceptance:** the chosen behaviour is in code + a test with null battery.
- **Verification:** JVM test.
- **Needs:** Glenn's call (fail-open vs fail-closed).

## 19. NEW-V4-N1 — `Migration(3,4)` `CREATE TABLE IF NOT EXISTS` hardening

- **Status:** silent no-op edge if a divergent table exists; fail-closed, no
  data loss.
- **Exact file:** `VaultDatabase.kt` (`Migration(3,4)`; now superseded by the
  v5 migration — confirm against current main before acting).
- **Change — decision required:** harden (fail loudly on a divergent table)
  or accept the no-op edge.
- **Needs:** Glenn's call.

## 20. A-P3-35 — Voice VAD / 16 kHz PCM path

- **Status:** voice capture uses platform `SpeechRecognizer` with
  `EXTRA_PREFER_OFFLINE`; zero `AudioRecord`/`VOICE_RECOGNITION`/VAD hits.
  The book's Pack 6 recipe assumes a whisper.cpp path (WO-010).
- **Exact files:** `AndroidOfflineVoiceBackend.kt`.
- **Change:** when a whisper.cpp path lands, apply Pack 6 verbatim (VAD
  chunking, 16 kHz mono PCM16); until then, record the platform recogniser as
  the documented divergence.
- **Needs:** whisper.cpp path decision first. No build before it.

## 21. KSP / Room v5-schema race — DO NOT TOUCH (Glenn's call)

- **Status:** proven live 8 Dec ~16:15 UTC; full spec at
  `~/workspace/huntingdog/merge-run-2026-12-08/ksp-schema-race-spec.md`.
  Single shared `room.schemaLocation` + parallel free/pro KSP tasks race on
  the uncommitted `5.json`; ~7 of 11 KSP attempts passed this turn; PR #57
  failed 3x in a row. Flakes hit docs-only PRs too.
- **Fix options (ranked, from the spec):** (1) per-variant schemaLocation
  (Android-dev build change, needs laptop/Android build + CI verification);
  (2) serialize the gradlew invocation in `ci.yml` (workflow edit —
  Glenn's browser/laptop); (3) uncertain — commit a valid `5.json` (do NOT
  hand-craft it; may not fix the race); (4) interim workaround — re-run
  failed jobs.
- **Acceptance:** 3 consecutive fresh CI runs on a post-fix head pass KSP
  first try; #57 merges green + clean.
- **Needs:** Glenn's call (option 1 or 2); interim re-runs per option 4.
- **Note for this round's PRs (#66–#69):** each may hit the KSP race and need
  1–3 re-runs of failed jobs. That is the known flake, not a defect in these
  PRs. Do not "fix" it inside an audit-fix PR.

## 22. Device legs (Moto G 2025, ZT4222BMWN) — not VM-buildable

These need Glenn's laptop (SDK + adb) and/or the device; no VM PR can prove
them. Do not claim them from CI alone.

- **P1#8 physical leg:** minified-release smoke on the Moto G (CI gate
  passes on the emulator, T4-C3; physical runtime unproven).
- **16 KB-page device runtime:** minified release on a 16 KB-page arm64
  device (binaries comply, T4-C1; runtime untested).
- **Cold-fix SOS** after opening the mesh sheet; **QR receive while busy**
  is queued; **Wi-Fi bind-failure signalling**; **tab-hop discovery
  survival**; **torn-base identity/vault-key recovery** (incl.
  re-materialisation); **v3→v4 migration from a genuine v3 DB** (P3-c,
  NEW-V4-T1); **discovery double-start no-op**; **concurrent sends**;
  **ledger growth under a flooding peer**; **coarse-only grant end-to-end**;
  **two-device BLE/Wi-Fi-Direct interop re-run at current main** with an
  all-four-directions verdict rule (the WO-012 receipt names `b49fbaa`, not
  HEAD, and shows Wi-Fi BLU → Moto FAILED under a "Verdict: PASS" header).
- **Merged release manifests** (Free/Pro BILLING/FG inspection) — needs a
  build; the hygiene verifier now checks the merged manifests in CI, but the
  §9 "measurably free" claim itself can only be re-established from a real
  build artifact.

## 23. PR #35 navigation — DECIDED, do not touch

- PR #35's navigation is decided (adapt to WO-014, rebased). No audit-fix
  work touches #35, #25 (Plan D — open, owns the mesh-data-model items), #21,
  or the KSP race fix. A-P2-1 / A-P2-4 / A-P2-9 / A-P2-15 (Plan D) are
  already owned by open PR #25 — a second PR on the same items would collide.

---

## Appendix A — Triage table

Key: **BUILT** = draft PR this round. **VM-NB** = VM-fixable, not built this
round (Kotlin/code, CI-only verification on this VM — needs a build turn;
see Appendix B). **SPEC** = section in this pack. **FIXED** = closed.
Statuses for 5 Dec items are from the 6 Dec re-verification at `3602a6e`
unless marked "live `f8aa80ff`" (re-verified this turn).

### Track 4 (fresh, 7 Dec)

| Item | Disposition | Reason / PR |
|---|---|---|
| T4-F1 | BUILT (code half) + SPEC §1 | PR #68 makes the existing CI seed step enforce drift; explicit `verify_seed_gate` CI step is a workflow edit |
| T4-F2 | BUILT (inventory half) + SPEC §2 | PR #66 adds both missing records + corrects false claims; SBOM `--check` CI step is a workflow edit |
| T4-F3 | SPEC §3 | `readelf` gate is a CI step (workflow edit); binaries comply (T4-C1) |
| T4-F4 | SPEC §4 | Branch protection is admin/browser |
| T4-F5 | SPEC §5 | SHA-pin is a workflow edit, or Glenn's tags-accepted decision |
| T4-F6 | SPEC §6 | Branch allowlist is a workflow edit |
| T4-F7 | BUILT | PR #67: JVM floor 200→600 |
| T4-F8 | BUILT (FG half) + SUPERSEDED (Free half) | PR #67: FG-service allowlist + tests; Free-BILLING check NOT added — WO-014 made Free ship billing by design |
| T4-F9 | BUILT | PR #69: `SOURCE_COMMIT` `-dirty` marker |
| T4-F10 | SPEC §7 | Alignment direction needs Glenn's call (A vs B) |
| T4-C1..C8 | Confirmations | No action (C1 binaries comply; C2 no drift; C3 smoke passes; C4 licence fields present; C5 no keystore; C6 suites 67/67 — now 74 tests incl. new ones; C7 harness class present; C8 provenance honest) |

### 5 Dec audit — P1 grade (11 items)

| Item | Disposition | Reason |
|---|---|---|
| P1#1 SOS/GPS remainder | VM-NB (Plan A) | Code fix, needs build turn |
| P1#2 torn-base identity | VM-NB (Plan B) | Code fix, needs build turn |
| P1#3 Wi-Fi listener remainder | VM-NB (Plan C) + SPEC §15 | Code half buildable; bind scope/pre-auth are Glenn threat-model calls |
| P1#4 busy-drop (radio) | FIXED | Stays fixed |
| P1#5 double-start discovery | VM-NB (Plan C) | Code fix, needs build turn |
| P1#6 recipient binding | VM-NB (Plan C, BLE leg) + SPEC §15 | BLE leg buildable; Wi-Fi leg is Glenn's call |
| P1#7 ephemeral ledger | FIXED | Stays fixed |
| P1#8 minified runtime | FIXED in CI (T4-C3) + SPEC §22 | CI gate passes; physical Moto leg is device-only |
| A-P1-1 forward secrecy | SPEC §8 | Mantle/Opus-only; Glenn decision #1 |
| A-P1-2 QR busy-drop | VM-NB (Plan A) | Code fix, needs build turn |
| A-P1-3 Wi-Fi bind silent | VM-NB (Plan A) | Code fix, needs build turn |

### 5 Dec audit — prior P2 (46 rows)

| Item | Disposition |
|---|---|
| D1–D3, D5–D8 | FIXED |
| D4 `canReceive` | FIXED (6 Dec: PARTIAL + false §9 claim) — §9 row corrected in Plan E (live `f8aa80ff`: function deleted, §9 corrected; A-P3-15 FIXED) |
| D9 `toolCalls` | FIXED on main (live `f8aa80ff`: zero code hits, only the audit doc mentions it) |
| D10 `clockUncertain` | VM-NB (Plan F) |
| D11 `referencedDrawables` | FIXED on main (live `f8aa80ff`: zero code hits) |
| D12 `loadHoundModel` | FIXED (WO-010) |
| E1 Navigation3 | FIXED |
| E2 Free billing-ktx | SUPERSEDED — Free billing restored by WO-014 (PR #50); policy flipped |
| E3 ui-tooling-preview | FIXED |
| E4 FG perms | SUPERSEDED — FG perms re-added for `TrackRecordingService` |
| F1 `ProFeature` | FIXED (vacuity caveat stands) |
| F2 trial trap | SPEC §10 (Glenn decision #3) |
| G1–G5 journal/breadcrumb/FK/display-name/lastSeen | VM-NB |
| H1 settings persisted | FIXED (test caveat → A-P3-18) |
| I1 GGUF remove | FIXED |
| I2 GGUF no total deadline | VM-NB (Plan E, subsumed by A-P2-20) |
| I3 smaller-tier rejection | SPEC §12 (Glenn decision #5) |
| J1 corrupt pack.json | VM-NB (PARTIAL) |
| J2 re-import block | VM-NB (PARTIAL) |
| J3 MBTiles OOM | VM-NB (PARTIAL → A-P3-27) |
| K1 vault-null silent | VM-NB (Plan F) |
| K2 searchSurvival silent | VM-NB (PARTIAL) |
| K3 map-pack list no error path | VM-NB (Plan F) |
| K4 tab-hop kills discovery/TTS | VM-NB (Plan F, device-confirm) |
| L1–L5 doc overclaims | FIXED |
| M1 Hound `ask()` misroute | VM-NB (Plan F; impact now LIVE with native model loadable) |
| M2 overdue negative hours | VM-NB (Plan F) |
| M3 remember-only selection | VM-NB (Plan F) |
| M4 secret-spot toggle | FIXED |
| M5 TTS focus | VM-NB (Plan F) |
| M6 no title/notes caps | VM-NB (Plan F) |
| M7 persona non-atomic | Accepted residual (documented, no build) |

### 5 Dec audit — new P2 (A-P2-1..20)

| Item | Disposition |
|---|---|
| A-P2-1 ledger unbounded | VM-NB (Plan D) — owned by open PR #25, do not duplicate |
| A-P2-2 trickling Wi-Fi sender | VM-NB (Plan C) |
| A-P2-3 GATT unauthenticated | VM-NB (reassembly half, Plan C) + SPEC §16 (encryption bits) |
| A-P2-4 sent pack never cleared | VM-NB (Plan D) — owned by open PR #25 |
| A-P2-5 concurrent BLE sends | VM-NB (Plan C) |
| A-P2-6 grant-while-open | VM-NB (Plan A) |
| A-P2-7 startDiscovery idempotence | VM-NB (Plan C) |
| A-P2-8 indefinite discovery | VM-NB (mechanism, Plan C) + SPEC §17 (timeout value is Glenn's) |
| A-P2-9 decode-back newest 20 | VM-NB (Plan D) — owned by open PR #25 |
| A-P2-10 SOS no accuracy/age | SPEC §13 (wire-format; Glenn compat call) |
| A-P2-11 stale selectedRadioKey | VM-NB (carried, not re-checked at `3602a6e`) |
| A-P2-12 tab-hop kills discovery | VM-NB (Plan A/F) |
| A-P2-13 peer selection resets | VM-NB (Plan A) |
| A-P2-14 GPS canopy filter | VM-NB (Plan A; book's `acceptFix`, ~15 lines) |
| A-P2-15 hard deletes | VM-NB (local tombstones, Plan D) + SPEC §9 (wire propagation needs CRDT decision) |
| A-P2-16 no CRDT engine | SPEC §9 (Glenn decision #2) |
| A-P2-17 licence inventory | PARTIALLY FIXED on main (inventory/NOTICE/SBOM tooling exist); gaps → PR #66; CI wiring SPEC §2 |
| A-P2-18 GGUF weight licence | VM-NB (Plan E) |
| A-P2-19 signing/AAB/version | SPEC §11 (Glenn decision #4) |
| A-P2-20 Range resume/deadline | VM-NB (Plan E) |

### 5 Dec audit — P3 (minors; P3-a..l + A-P3-1..37 + new)

| Item | Disposition |
|---|---|
| P3-a v1 identity accepted | VM-NB option (b) document (Plan B) + SPEC §14 option (a) sunset |
| P3-b atlas never re-hashes | VM-NB (own WO) |
| P3-c vault secret-guard triggers | VM-NB (Plan B test rework; PARTIAL-CHANGED at `3602a6e`; v5 now) |
| P3-d key-zeroing gaps | VM-NB (Plan B) |
| P3-e FLAG_SECURE absent | VM-NB (Plan F, one-liner) |
| P3-f BLE reassembly DoS | FIXED |
| P3-g GATT unauthenticated | SPEC §16 |
| P3-h stable pseudonym | SPEC §16 |
| P3-i sensor-stop tests | VM-NB |
| P3-j coarse-only dead end | VM-NB (PARTIAL; label fixed, no coarse path) |
| P3-k (same as M6) | VM-NB (Plan F) |
| P3-l XXE hardening | Accepted residual (defence holds) |
| A-P3-1 VaultKeyStore torn-base | VM-NB (Plan B) |
| A-P3-2 CBOR array cap | VM-NB (one-line `require`) |
| A-P3-3 GeoJSON depth underflow | VM-NB (one-line floor check) |
| A-P3-4 import visibility | VM-NB |
| A-P3-5 shared mutable transport state | VM-NB (Plan C) |
| A-P3-6 scope never cancelled | VM-NB (Plan C) |
| A-P3-7 ensureGattServer ignored | VM-NB (Plan C) |
| A-P3-8 UUID-without-key listed | VM-NB |
| A-P3-9 COARSE_ONLY masks states | VM-NB |
| A-P3-10 drop signal overwritten | VM-NB |
| A-P3-11 MeshSheet stops discovery on dispose | VM-NB |
| A-P3-12 reassembly eviction silent | VM-NB |
| A-P3-13 Wi-Fi GO dead end | FIXED (WO-012) |
| A-P3-14 stop() discards queue | VM-NB |
| A-P3-15 canReceive survives | FIXED on main (live `f8aa80ff`: deleted + §9 corrected in Plan E) |
| A-P3-16 dead Wi-Fi perms | VM-NB (remove 2 manifest lines; merged-manifest build check is device/CI) |
| A-P3-17 secret-spot UI-only | VM-NB (Plan F) |
| A-P3-18 UiPreferences untested | VM-NB (Plan F) |
| A-P3-19 tryOffer dead API | VM-NB |
| A-P3-20 map style errors silent | VM-NB (Plan F) |
| A-P3-21 48dp touch slop | VM-NB |
| A-P3-22 camera padding | VM-NB |
| A-P3-23 no KML/KMZ | VM-NB (or document as unsupported) |
| A-P3-24 no offline-URL/pack CI gate | VM-NB in part (inspector half) + workflow half SPEC (CI gate; §3 pattern) |
| A-P3-25 clustering/R*Tree | Do not build speculatively (no impact at current scale) |
| A-P3-26 attribution disabled | VM-NB |
| A-P3-27 MBTiles single-value OOM | VM-NB (Plan F) |
| A-P3-28 MTU 247 vs book 517 | DO NOT FIX (book wrong; 247 legitimate, B-MESH-2) |
| A-P3-29 decode replay default fail-open | VM-NB |
| A-P3-30 16 KB ELF gate | SPEC §3 (= T4-F3) |
| A-P3-31 debugSymbolLevel/mapping | Build half FIXED on main (level FULL set, live `f8aa80ff`); upload half SPEC §11 |
| A-P3-32 asset provenance | VM-NB (Plan E; provenance field exists, per-asset records still unrecorded) |
| A-P3-33 DNR seed licence record | FIXED on main (live `f8aa80ff`: licence fields in manifest + enforced in `build_seed`) |
| A-P3-34 single-flight guard | VM-NB (Plan F; PARTIAL-CHANGED — engine-scoped Mutex exists) |
| A-P3-35 voice VAD/PCM | SPEC §20 (whisper.cpp path decision first) |
| A-P3-36 MBTiles integrity_check | VM-NB (Plan F) |
| A-P3-37 heading smoothing | VM-NB (book's circular EMA) |
| NEW-C-P2-1 generation abort | VM-NB (Plan F) |
| NEW-C-P3-1 compliance gate bypass | VM-NB (Plan F) |
| NEW-C-P3-2 silent empty reply | VM-NB (Plan F) |
| NEW-C-P3-3 unknown battery | SPEC §18 (Glenn fail-open vs fail-closed) |
| NEW-V4-T1 forged v3→v4 test | VM-NB (folds into P3-c) |
| NEW-V4-N1 IF NOT EXISTS | SPEC §19 (Glenn call) |

### Handbook-lens book-is-wrong items (B-*)

13 items (B-GEO-1/2, B-SEN-1/2, B-BILL-1/2, B-OSS-1/2/3, B-CV-1/2, B-MESH-2/3):
the **book** should change, not the code. No repo PR; the corrections belong
to the Drive handbook rebuilds (Codex Brain territory). B-OSS-1 is
cross-referenced in SPEC §5 (do not copy the unpinned CI fragment).

---

## Appendix B — VM-fixable, not built this round (next build turn)

These are placeable via the GitHub API (no workflow edit, no device, no
decision needed) but were **not** built this turn: they are Kotlin code
changes this VM cannot compile (no Java/Android SDK), so CI on the PR head
would be the only verification, and the KSP race (§21) makes CI flaky.
Build them as a follow-up turn, one draft PR per plan, in the 6 Dec
re-verification's build-list order (that document is the authoritative
per-item build spec — do not re-derive it here):

- **Plan A** (SOS/mesh-safety, 7 items): P1#1 remainder, A-P1-2, A-P1-3,
  A-P2-6, A-P2-12, A-P2-13, A-P2-14. (A-P2-10 excluded — SPEC §13.)
- **Plan B** (identity/vault, 4 items + test rework): P1#2, A-P3-1, P3-d,
  P3-a option (b), P3-c remainder (+ NEW-V4-T1).
- **Plan C** (transport, 10 items): P1#3 remainder, P1#5 remainder, P1#6 BLE
  leg, A-P2-2, A-P2-3 reassembly half, A-P2-5, A-P2-7, A-P2-8 mechanism,
  A-P3-5, A-P3-6, A-P3-7. (Bind scope, Wi-Fi leg, encryption bits, pseudonym
  excluded — SPEC §§15–16.)
- **Plan D** (mesh data model): **owned by open PR #25 — do not duplicate.**
  A-P2-1, A-P2-4, A-P2-9, A-P2-15 local slice.
- **Plan E** (release readiness, remaining): A-P2-18, A-P2-20, A-P3-32.
  (A-P2-17 remainder → PR #66 + SPEC §2; A-P2-19 → SPEC §11; seed gate →
  PR #68; §9 corrections → PR #67 for the deps row + A-P3-15 already fixed.)
- **Plan F** (app/UI/Hound, 19 items + 2 additions): K1, K3, K4, M1, M2, M3,
  M5, M6, A-P3-17, A-P3-18, A-P3-20, D10, A-P3-27, A-P3-36, A-P3-34,
  NEW-C-P2-1, NEW-C-P3-1, NEW-C-P3-2, P3-e. (A-P3-35 → SPEC §20; NEW-C-P3-3
  → SPEC §18; D9/D11/D12 already fixed.)
- **Small P3s not in a plan** (one-line / dead-code, good first PRs for the
  build turn): A-P3-2, A-P3-3, A-P3-4, A-P3-8, A-P3-9, A-P3-10, A-P3-11,
  A-P3-12, A-P3-14, A-P3-16, A-P3-19, A-P3-21, A-P3-22, A-P3-23, A-P3-26,
  A-P3-29, A-P3-37, P3-i, P3-j, G1–G5, J1, J2, K2.

---

## Appendix C — Verified live this turn (main `f8aa80ff`)

- A-P3-15 FIXED: `canReceive()` deleted, §9 row corrected (Plan E note in code
  + doc). D9/D11 FIXED: zero code hits for `toolCalls` / `referencedDrawables`
  (GitHub code search; only the audit doc mentions them).
- A-P3-33 FIXED: seed manifest carries `license` + `terms_url`, enforced by
  `build_seed()`.
- E2/E4 SUPERSEDED: Free `billing-ktx` restored by WO-014 (PR #50);
  `FOREGROUND_SERVICE[_LOCATION]` re-added for `TrackRecordingService`.
  The §9 "Free BILLING/FG-free" row was false on current main; PR #67
  corrects it.
- T4-F2 live re-check: `--check` failed on TWO missing dependencies
  (`documentfile` + `billing-ktx`), not one as Track 4 recorded at `5789185`
  (billing-ktx arrived with WO-014 after that audit).
- A-P3-31 build half FIXED: `ndk.debugSymbolLevel = "FULL"` is set on main.
- Main has moved well past `3602a6e` (Plan E work merged): licence inventory,
  NOTICE, SBOM tooling, seed-gate script, and `verify_seed_gate.py` all exist
  on main. The 6 Dec "60 open" count is stale for the items marked FIXED /
  SUPERSEDED / PARTIALLY FIXED above; everything else is carried from the
  6 Dec re-verification and was NOT re-verified line-by-line at `f8aa80ff`
  in this turn.
- P1 count note: the 5 Dec summary's "9 P1" counts *open* P1s (6 partial
  prior P1#1–#6 + 3 new A-P1-1..3); the "8 numbered P1 items" counts P1#1–#8.
  Both are correct under different rules. The 6 Dec re-verification's
  "11 P1-grade items" (8 numbered + 3 new) is the reconciled count.
- No exec in this turn tripped an execution-risk flag. No merges performed.
  #35, #25, #21, and the KSP race fix were not touched.
