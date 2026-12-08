// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

# Shared GGUF Store — Moto G (2025) device spec

Spec: `~/workspace/shared-gguf-store/SPEC.md` (v1). This doc is the manual
device leg of that spec for HuntingDog: the steps a person runs on a Moto G
(2025) to verify what CI cannot. Nothing here runs on the CI emulator — the
corresponding instrumented tests are written out in full but `@Ignore`d, and
each section below names the test it stands in for.

## 0. Setup (once, laptop + phone)

- **Phone:** Moto G (2025), 4 GB RAM. **Build:** a debug APK built from
  branch `feat/gguf-picker-verifier` (the GGUF picker + verifier step).
  Install with `adb install -r <apk>`. The package under test is `com.huntingdog`
  (free) or `com.huntingdog.pro` (pro) — whichever flavor was installed;
  the steps below say `com.huntingdog`, substitute `.pro` as needed.
- **Hound access required:** the Hound Mind & Soul screen is Pro-gated
  (Pro edition, or an active eligible trial). On a free build without a
  trial the "Shared model folder" section does not appear — that is
  expected, not a failure. Get access first, then run the sections below.
- **Model file (for §A):** LFM3-1.7B Q4_K_M, the one model with a pinned
  publisher hash in `SharedModelCatalog`:
  - URL: `https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF/resolve/main/LFM3-1.7B-Q4_K_M.gguf`
  - Size: 1,099,627,808 bytes. SHA-256:
    `3793e1e6e2266919d6e015287221b41100175a98eddaba92e111aed3b05c93c4`
  - On the laptop, download it and verify the hash before copying it to the
    phone: `sha256sum LFM3-1.7B-Q4_K_M.gguf` must print the hash above.
    A mismatched file must be deleted on the laptop, never pushed.
- **Getting the file onto the phone:** the folder is dot-prefixed, so it is
  hidden from file managers and MTP. Use adb:
  ```
  adb shell mkdir -p /sdcard/Documents/.Sovereign_GGUFs
  adb push LFM3-1.7B-Q4_K_M.gguf /sdcard/Documents/.Sovereign_GGUFs/lfm3-1.7b-q4_k_m.gguf
  ```
  The lowercase destination name matters: it must match the catalog
  filename `lfm3-1.7b-q4_k_m.gguf` (the publisher file is mixed-case).
  Do **not** place the file in the app-private dir — §A verifies exactly
  that no copy ever lands there.
- **Starting state:** fresh install (or Clear storage) before §A, so no
  shared folder is set up yet. Keep the phone on Wi-Fi off / offline for
  the app steps unless a step says otherwise — nothing in this spec needs
  the network after the file is on the phone.

## A. First-run onboarding + fd-path load + short generation

Manual steps for the `@Ignore`d test
`SharedGgufLoaderDeviceTest.sharedModelLoadsViaFdAndGeneratesWithNoPrivateCopy`
(`app/src/androidTest/java/com/huntingdog/SharedGgufLoaderDeviceTest.kt`).

1. Complete §0, with the LFM3 file already in
   `/sdcard/Documents/.Sovereign_GGUFs/` on the phone.
2. Open HuntingDog → **Settings** tab → scroll to **Hound Mind & Soul**.
3. **Expect:** a **Shared model folder** section reading: "Your Sovereign
   apps share one model folder so you download each model once. Pick
   Documents (recommended) and we'll create a hidden .Sovereign_GGUFs
   folder inside it." plus a **Choose shared folder** button.
4. Tap **Choose shared folder**. The system folder picker opens.
   Tap **Documents** (the picker may show it as "Documents" under
   internal storage), then **Use this folder** / **Allow**.
5. **Expect:** the section now reads
   "Shared folder: Documents / .Sovereign_GGUFs", the model row reads
   "LFM3-1.7B • 1.02 GB • Q4_K_M • 1.7B params" with the filename
   `lfm3-1.7b-q4_k_m.gguf` underneath, marked **Verified** with its
   (short) SHA-256, and a **Suggestion** reading "Suggested: LFM3-1.7B" with an
   expected RAM around 1.2 GiB and the reason "already in the shared
   folder and verified", plus the device-profile line
   "4.0 GiB RAM • LITE_1B_Q4 tier (≤ 2.0B params, 1024 context tokens) •
   … free /data" (the free-space figure is whatever the phone reports).
   No 3B model is suggested anywhere.
6. Tap **Load model** on the LFM3 row. No confirmation dialog appears
   (a verified model never asks).
7. **Expect:** the row changes to "Loaded from the shared folder • GGUF
   native tokenizer" with an **Unload model** button, and the message line
   reads "Shared model LFM3-1.7B loaded from the shared folder (fd path,
   no private copy). Context 1024 tokens." (1024 = the LITE tier context
   on a 4 GB phone.)
8. Open the **Hound Voice Orb** (orb button), type
   "Say hello in one short sentence." and tap **Send**.
9. **Expect:** a reply appears in one short sentence. (First-token time
   on this phone is slow — tens of seconds is normal; a reply that never
   arrives is a failure, a slow one is not.)
10. Back in Settings, tap **Unload model**. **Expect:** the row returns to
    "Load model".
11. **No-private-copy check — run the test, do not eyeball it.** On the
    laptop, in the repo at the same branch: remove the `@Ignore` from
    `sharedModelLoadsViaFdAndGeneratesWithNoPrivateCopy`, run that one
    instrumented test against the phone, then restore the `@Ignore`
    immediately afterwards. **Expect:** the test passes. It asserts the
    fd path (`/proc/self/fd/...`), a non-blank generation, and — the point
    of the whole store — that no `.gguf` exists anywhere under
    `noBackupFilesDir` afterwards, including the legacy `models` dir.
    A manual `adb shell` listing cannot see that dir on a non-rooted
    phone, which is why the test is the check.
12. **Grant persists across restarts:** force-stop the app (or reboot the
    phone), reopen it, go to Settings → Hound Mind & Soul.
    **Expect:** the section still reads "Shared folder: Documents /
    .Sovereign_GGUFs" with the model listed — no re-prompt, no re-pick.
    This is the §13 "grant persists across restarts" item.

Failure modes that count as real failures (not flakes): the picker never
adopts the folder (stuck on the onboarding text after picking Documents);
the model listed as "Unrecognized" or "Not verified" (hash mismatch —
re-check the laptop `sha256sum`); "Load model" shows the unknown-hash
dialog for this file (it is catalog-pinned, so that dialog must never
appear for it); the reply never arrives; the `@Ignore`d test fails on the
no-private-copy assertion. One expected refusal, not a failure: if the
phone has less than twice the model size free (2.2 GB for LFM3), the load
refuses with "At least 2× model-size free /data storage is required" —
free space first, then re-run.

## B. Legacy migration, once

Manual steps for the `@Ignore`d test
`SharedGgufMigrationDeviceTest.legacyModelMovesOnceAndNeverReprompts`
(`app/src/androidTest/java/com/huntingdog/SharedGgufMigrationDeviceTest.kt`).
The test itself uses a tiny synthetic GGUF; the steps below use a real
model through the UI. Do §B on a fresh install, or after §A with the
shared folder already set up — the migration prompt only appears while a
grant is held.

1. **Put a model in the legacy private dir first.** In Settings →
   Hound Mind & Soul → **Model import / download**, fill in
   Expected SHA-256 and Expected model bytes for a Qwen3.5-0.8B Q4_K_M
   build you have verified on the laptop (publisher hash required — the
   legacy import refuses an unverified file), tap **Import local GGUF**,
   pick the `.gguf` from the phone's Downloads. **Expect:** the legacy
   model list shows the tier, size, and SHA-256.
2. If the shared folder is not set up yet, set it up now per §A steps
   2–5 (pick Documents; the LFM3 file need not be present for §B).
3. Leave Settings and come back to it (or tap **Rescan**).
   **Expect:** a **Move legacy models to the shared folder?** prompt
   listing the imported model with its size, with **Move** / **Skip**
   per model, plus **Apply choices**, **Move all**, and **Decide later**.
4. Tap **Move all**.
5. **Expect:** a **Migration results** list reading "Moved <name> to the
   shared folder; original deleted." The legacy model list is now empty,
   and the shared folder list shows the moved model. The moved model
   loads from the shared folder exactly as in §A steps 6–8.
6. Leave Settings and come back, then tap **Rescan**.
   **Expect:** no migration prompt appears. The move is recorded
   (marker file `shared_gguf_migration.txt` in `noBackupFilesDir`,
   one `moved|<path>|<versionCode>` line) and the model is never
   re-prompted.
7. **Decline path (optional, second legacy model):** import another
   legacy model, and on its prompt tap **Skip** for that model, then
   **Apply choices**. **Expect:** "Kept <name> in the private folder.",
   the file stays in the legacy list, and the prompt does not reappear
   until the next app update. Do not expect it to reappear on the next
   launch — that is the spec (§9), not a bug.
8. **Assertion leg — run the test.** Remove the `@Ignore` from
   `legacyModelMovesOnceAndNeverReprompts`, run it, restore the
   `@Ignore`. **Expect:** it passes — copy hash-identical to the
   original, original deleted, index entry carries `added_by` =
   this app's package and a non-blank `verified_at`, and the marker
   prevents a second prompt. The test cleans up after itself (removes
   the shared test file and the marker).

Failure modes: the prompt never appears (grant not held — check §A
step 5 first); "Move all" reports a failure with "the original was
kept" (copy or verify failed — check free space: the copy needs the
model size free in Documents); the original still exists after a
reported success; the prompt reappears on the next visit after a move.

## C. Grant loss re-prompts (no silent private download)

The programmatic-release path is covered by the runnable instrumented
test `SharedGgufGrantLossDeviceTest.storedButUnpersistedGrantIsLostAndClearsCleanly`
(`app/src/androidTest/java/com/huntingdog/SharedGgufGrantLossDeviceTest.kt`,
runs on CI): it stores a grant the OS holds no persistable permission
for, asserts `grantLost()` is true with no model list, then releases it
via the app's own `SharedGgufStore.clearGrant()` and asserts the stored
grant is forgotten. The refusal path is also covered by the unit test
`SharedGgufStoreTest.grantLostWhenStoredButNotPersisted` and by the
loader device test's no-grant refusal
(`loaderRefusesSharedModelWithNoGrantAndNeverLoadsRuntime`, which runs on
CI). This section is the manual UI leg — the true revoke-by-hand check,
which no test can drive unattended.

> **Warning — destructive on that install.** The only reliable way to
> lose the grant by hand is to clear the app's data (or uninstall and
> reinstall). That wipes the encrypted vault, the persona files, the
> stored grant, and the migration markers on that install. Do §C on a
> test install with no real vault data, or after a vault backup you have
> verified restores. Never do it on a phone holding the only copy of
> real pins or journal entries.

1. Complete §A so the shared folder is set up and a model is listed.
2. Leave HuntingDog. On the phone: **Settings → Apps → HuntingDog →
   Storage & cache → Clear storage** (tap **Clear cache** first if you
   want the cache gone too; the storage clear is the step that matters).
   Confirm the deletion.
3. Reopen HuntingDog (grant Hound access again if the trial/entitlement
   needs it — a cleared install may need the Pro/trial state restored
   first; that is outside this spec).
4. Go to **Settings → Hound Mind & Soul**.
5. **Expect:** the **Shared model folder** section reads "Access to the
   shared model folder was revoked (or app data was cleared). Pick the
   folder again to restore it. Models are never downloaded into this
   app privately." with a **Choose shared folder again** button. There
   is no model list, no Load button, and nothing has been downloaded
   anywhere — no private copy, no background fetch. A crash here, a
   silent fallback to a private download, or the onboarding text
   pretending nothing was ever set up (with no mention of the loss)
   are all failures; the revoked-access wording is the expected state.
6. Tap **Choose shared folder again**, pick **Documents**, allow.
7. **Expect:** the section returns to "Shared folder: Documents /
   .Sovereign_GGUFs" with the same models listed. The folder was
   adopted (not duplicated — there is still exactly one
   `.Sovereign_GGUFs` under Documents; check with
   `adb shell ls -a /sdcard/Documents | grep Sovereign` (the `-a` matters
   — the folder is dot-prefixed and plain `ls` hides it), which must print
   exactly one line).

## D. Spec §13 acceptance checklist — status

| §13 item | Status | Where |
|---|---|---|
| First-run flow creates/adopts `.Sovereign_GGUFs` under the picked parent; the grant persists across restarts | Done in PR (code + UI); verify on device | §A steps 2–5, §A step 12 |
| Scanner lists every `.gguf` with name/quant/params/verified state; unparseable files listed as unrecognized, never suggested | Done in PR (Piece 1 + UI rows); verify on device | §A step 5; add a garbage `.gguf` (e.g. a text file renamed `.gguf`) to the folder and Rescan — expect it listed as "Unrecognized file: listed only, never suggested or loaded" with no Load button |
| Suggester recommends a fitting model on the Moto G profile and refuses 3B+ there | Done in PR (Piece 1 + UI); verify on device | §A step 5 — expect Qwen3.5-0.8B or LFM3-1.7B, never a 3B model |
| Picker rows show per-model SHA-256 status (Verified / Unverified / Failed / Unrecognized / Unhashable) and the recommendation card shows the device-profile line | Done in this PR (Part B + UI); verify on device | §F |
| "Verify installed models" surfaces every mismatch (file-differs, index/catalog disagreement, unknown, unhashable) and never silently trusts a hash | Done in this PR (Part C + UI); verify on device | §G |
| Download lands in the shared folder with a verified hash and an index entry; a tampered download is rejected and leaves no file behind | Done in this PR (Part D + UI); verification is device-only | §H |
| A model loads from the shared folder via the fd path and generates; no copy exists in app-private storage after | Done in PR (Piece 2 + UI wiring); verification is device-only | §A |
| Migration moves a legacy model once (copy + verify + delete original) and never re-prompts | Done in PR (Piece 3 + UI wiring); verification is device-only | §B |
| Losing the SAF grant re-prompts instead of silently downloading privately | Done in PR (UI wiring); verification is device-only | §C |
| Unit tests: GGUF header parse, fit math, index merge | Done in PR (Pieces 1–3 unit tests) | CI |
| Device tests: fd load, migration, grant loss | Written as `@Ignore`d/manual tests for fd load and migration; grant loss has the unit test + the runnable `SharedGgufGrantLossDeviceTest` + §C | §A, §B, §C |
| Draft PR per repo; CI green + MERGEABLE/CLEAN; merge under the standing mandate | Coordinator's step after this build; device-only legs are specced here for the laptop/phone | — |

## E. Hardened status quo (SPEC D9–D13) device legs

Spec: `~/workspace/shared-gguf-store/SPEC.md` D9–D13 + design
`~/workspace/shared-gguf-store/GLOBAL-SHARED-PATH-DESIGN.md` §6 (legs T1,
T2, T7). These legs verify what CI cannot: the picker hint, the
rename-resilient resolution, grant recovery, rescan-rebuild, and the
lease deletion guard. Build: a debug APK from branch
`feat/global-gguf-path-hardening`. Setup §0 applies (same phone, same
LFM3 file).

### E1. T1 — Picker opens at the canonical folder (D9)

1. Uninstall the app (fresh install, no grant stored) or clear data.
2. Open Hound Mind & Soul → "Choose shared folder".
3. **Pass:** the system picker opens at `Documents/.Sovereign_GGUFs`
   when the folder already exists (created in §0). Record the exact
   picker behaviour when the folder does NOT yet exist (delete it first
   via adb, then pick): where the picker lands, and whether picking
   Documents still creates/adopts the folder. If the initial URI is
   wrong, the string to correct is `CANONICAL_GGUF_FOLDER_INITIAL_URI`
   in `SharedGgufStore.kt`.

### E2. T7 — Rename resilience (D10)

1. With the folder set up and the LFM3 model listed, rename the folder
   via the Files app (or adb): `Documents/.Sovereign_GGUFs` →
   `Documents/.Sovereign_GGUFs-old`.
2. Reopen the Model screen (or tap Rescan).
3. **Pass:** the model is still listed — the app resolved the folder by
   its stored document ID, no second empty folder was created.
   **Fail:** an empty folder appears and the model vanishes (the pre-D10
   behaviour). Confirm via adb that only one `.Sovereign_GGUFs*` folder
   holds the model file.
4. Rename it back and confirm the listing survives.

### E3. T2 — Grant recovery after data-clear (D11)

1. With the folder set up, go to Settings → Apps → HuntingDog →
   Storage → Clear data. (This wipes the stored tree URI file.)
2. Reopen the app → Hound Mind & Soul.
3. **Pass:** the shared folder and model appear WITHOUT a re-prompt —
   the persisted OS grant was recovered. **Fail / re-prompt:** the
   section asks to pick the folder again — record whether
   `getPersistedUriPermissions()` still listed the grant (the recovery
   only works if the system grant survives clear-data; if it does not,
   the re-prompt is the correct fallback, and D11's device leg is
   answered "grant does not survive").

### E4. Rescan-rebuild after a lost index (D12)

1. With the folder set up and the model listed, delete `models.json`
   via adb (`adb shell rm /sdcard/Documents/.Sovereign_GGUFs/models.json`).
2. Tap Rescan.
3. **Pass:** the model is still listed, and `models.json` exists again
   with an entry for it (rebuilt from disk truth). **Fail:** the model
   drops from the list or the index stays empty.

### E5. Deletion guard — live lease blocks, stale lease does not (D13)

1. Load the LFM3 model from the shared folder (this writes this app's
   lease, `last_open` = now). Unload it.
2. In the Model screen, tap Delete on the model.
3. **Pass (live lease):** the prompt names the file AND this app's
   package (`com.huntingdog`) as the leasing app. Cancel — the file
   must still be on disk.
4. To prove the stale path without waiting 30 days: edit `models.json`
   on the laptop, set the lease's `last_open` to 40 days ago, push it
   back, tap Rescan, then Delete.
5. **Pass (stale lease):** the prompt is the only-copy confirmation
   (no leasing app named), and confirming deletes the file AND removes
   the stale lease entry from `models.json`.
6. **Only-copy rule:** with no leases at all in `models.json`, Delete
   still prompts with the only-copy confirmation naming the file.
7. **Two-copy case:** copy the same file under a second name in the
   folder, Rescan, Delete one copy — **pass** when the prompt is the
   plain delete confirmation (another copy exists, no lease blocks it).

### E6. Missing-model scan lists absent + wrong files (D14)

1. Empty the shared folder (move the models out on the laptop), Rescan.
2. **Pass:** the "Missing models" list shows Qwen3.5-0.8B and LFM3-1.7B,
   each with size + expected RAM + a fits line, and the recommended
   model (Qwen3.5-0.8B on the Moto G) is marked "★ Recommended".
3. Put a truncated copy of `lfm3-1.7b-q4_k_m.gguf` in the folder
   (first 100 MB), Rescan.
4. **Pass:** LFM3-1.7B still lists as missing with "wrong size" (the
   truncated file is 100 MB against the exact 1,099,627,808 bytes),
   and the row names the on-disk file.
5. Replace it with a full-size file of random bytes under the same
   name, Rescan.
6. **Pass:** LFM3-1.7B still lists as missing, now with "wrong hash".
7. Put the real LFM3 file in, Rescan.
8. **Pass:** LFM3-1.7B leaves the missing list; the suggestion shows
   it as present and verified.

### E7. Per-model download into the shared folder (D14/D6)

1. Empty folder, Rescan, tap "Download into shared folder" on LFM3-1.7B.
2. The licence dialog names "LFM Open License v1.0" and the $10M
   commercial-use note. Check "This licence permits commercial use",
   confirm.
3. **Pass:** progress shows, the file lands in `.Sovereign_GGUFs`
   as `lfm3-1.7b-q4_k_m.gguf` with the pinned SHA-256, `models.json`
   gains the entry (`added_by` = this app, `verified_at` = now), and
   no copy remains in the app's private models dir or cache staging
   dir afterwards. The missing list shrinks and the model loads.
4. In the Pro edition, the dialog's Download button stays disabled
   until the licence checkbox is checked — **pass** when an unchecked
   tap cannot start the download.

### E8. Free-space gate blocks with numbers (D6)

1. Fill the phone's free space (large dummy file on the laptop via
   `adb push`) until under 2× the LFM3 size (2,199,255,616 bytes).
2. Tap "Download into shared folder" on LFM3-1.7B and confirm the licence.
3. **Pass:** no network starts; the message names the space needed
   (2.05 GB) and the space available. Delete the dummy file and retry
   — **pass** when the download starts.
4. (Boundary is unit-tested: exactly 2× passes, 2× − 1 byte blocks.)

### E9. Leased wrong file blocks a re-download (D13 × D14)

1. Put a wrong-hash `lfm3-1.7b-q4_k_m.gguf` in the folder, Rescan
   (it lists as missing, wrong hash). Load it? No — it cannot load.
   Instead: write a live lease for it in `models.json` (another app's
   package, `last_open` = now), Rescan, tap Download on LFM3-1.7B,
   confirm the licence.
2. **Pass:** the download is blocked before any network, and the
   message names the leasing app's package. The wrong file is still
   on disk.
3. Edit the lease's `last_open` to 40 days ago, Rescan, tap Download
   again, confirm.
4. **Pass:** the download proceeds (the stale lease does not block),
   the wrong file is replaced by the verified build, and the stale
   lease entry is gone from `models.json`.
## F. Picker (Part B)

Manual leg for the picker rows and the recommendation card. Do §F after
§A steps 2–5 (shared folder set up, LFM3 present and verified).

1. **Expect:** the **Suggestion** card shows the device-profile line:
   "4.0 GiB RAM • LITE_1B_Q4 tier (≤ 2.0B params, 1024 context tokens) •
   … free /data". The numbers are the measured device facts the
   recommendation rests on — total RAM 4 GiB, LITE tier, 2.0B param cap,
   1024 context tokens. No 3B model is suggested anywhere.
2. The LFM3 row reads **Verified • SHA-256** followed by the first 12
   hex digits of `3793e1e6e226…`. **Expect:** a short hash, not the full
   64 digits, and a **Load model** button.
3. Push a second file into the folder that is a real GGUF header but is
   in no index or catalog (copy the LFM3 file under a different name,
   e.g. `other-1b-q4_k_m.gguf` — same bytes, different filename — then
   delete its index entry if one was created, or use a small community
   GGUF you have verified on the laptop). Tap **Rescan**.
   **Expect:** the row reads **Not verified • SHA-256 …** and tapping
   **Load model** shows the §11 confirmation dialog naming the file and
   its hash; **Cancel** does not load it.
4. Push a garbage file (`echo hello > /sdcard/Documents/.Sovereign_GGUFs/junk.gguf`)
   and tap **Rescan**. **Expect:** the row reads "Unrecognized file:
   listed only, never suggested or loaded." with no Load button, and the
   suggestion never names it.
5. Nothing-fits: there is no phone leg for this — do not fake it on the
   phone. The branch is covered by the unit tests
   (`SharedModelSuggesterTest.nothingFitsUnderTwoGiBRamNamesBlocker`,
   `nothingFitsForNonArm64AbiNamesBlocker`), which assert the card
   states the blocker ("No model fits this device." + the reason) and
   never suggests a model that will OOM.

## G. Verifier (Part C)

Manual leg for "Verify installed models". Do §G after §A steps 2–5.

1. Tap **Verify installed models** (next to **Rescan**). **Expect:**
   per-file progress ("Verifying 1 of …"), then the LFM3 row still reads
   **Verified** and `models.json` in the shared folder carries a
   non-blank `verified_at` for it (check on the laptop:
   `adb pull /sdcard/Documents/.Sovereign_GGUFs/models.json` and read it).
2. Tampered-file leg: copy the LFM3 file under a different name
   (`adb shell cp /sdcard/Documents/.Sovereign_GGUFs/lfm3-1.7b-q4_k_m.gguf /sdcard/Documents/.Sovereign_GGUFs/tampered.gguf`),
   then flip one byte of the copy on the laptop (`printf '\x00' | dd
   of=tampered.gguf bs=1 seek=100 conv=notrunc`) and push it back.
   Tap **Rescan**, then **Verify installed models**. **Expect:** the
   tampered row reads "Failed verification — will not load" with a
   **Delete file** button and no Load button — and tapping **Load model**
   is impossible for it; the load gate refuses it (unit-proved in
   `SharedGgufLoaderTest.mismatchRefusesAndNeverCallsNativeLoad`).
   Tap **Delete file**, confirm. **Expect:** the file and its index
   entry are gone on the next Rescan.
3. Index/catalog disagreement leg: on the laptop, pull `models.json`,
   hand-edit the LFM3 entry's `sha256` to a different 64-hex value, and
   push it back. Tap **Rescan**, then **Verify installed models**.
   **Expect:** the LFM3 row names both hashes (short form) and states
   the loader trusts the index hash, with a **Re-verify against catalog
   hash** button. Tap it. **Expect:** the row returns to **Verified**
   and the index entry now carries the catalog hash
   (`3793e1e6…`) with a fresh `verified_at`.
4. Grant loss mid-run: start a verification, then revoke the folder
   access mid-run (only practical by clearing storage, as in §C — do
   this leg only on a test install). **Expect:** the run stops, the
   section shows the §C re-prompt, and no "verification complete"
   success is reported for files never hashed. The unit test
   (`SharedGgufVerifierTest.grantLostMidRunStopsCleanlyAndKeepsPriorResults`)
   proves the same stop-early behavior without the destructive step.
5. Cancel leg: tap **Verify installed models**, then **Cancel
   verification** part-way through. **Expect:** the run stops, results
   so far stay on their rows, and no success message claims a full run.

## H. Downloader (Part D)

Manual leg for the spec §7 downloader. Do §H on the Moto G over Wi-Fi,
on a fresh install (or after deleting the LFM3 file from the shared
folder — the suggestion card must offer a download, not a present model).

1. Complete §A steps 2–4 with an **empty** `.Sovereign_GGUFs` folder
   (no model file pushed). **Expect:** the **Suggestion** card reads
   "Suggested: Qwen3.5-0.8B … not present in the shared folder" with the
   device-profile line, and the **Models you can download** list shows
   LFM3-1.7B with a **Download** button and Qwen3.5-0.8B with the note
   "No pinned publisher download — use Model import / download below…"
   (Qwen has no pinned publisher build; that is D-2, not a bug).
   Tapping **Download Qwen3.5-0.8B** on the suggestion card shows the
   same unpinned explanation instead of downloading — no hash is ever
   invented.
2. Tap **Download LFM3-1.7B** on the catalog row. **Expect:** progress
   ("Downloading … / 1.02 GB"), then a verified hash, then the model
   row appears marked **Verified** with its short SHA-256. Pull
   `models.json`: **expect** an entry for `lfm3-1.7b-q4_k_m.gguf` with
   `added_by` = this app's package (`com.huntingdog` or
   `com.huntingdog.pro`) and a non-blank `verified_at`.
3. Load the downloaded model per §A steps 6–8. **Expect:** it loads via
   the fd path and generates, with no copy in app-private storage.
4. Dedupe leg: delete `lfm3-1.7b-q4_k_m.gguf` from the folder, then push
   the same bytes back under the publisher's mixed-case name
   (`LFM3-1.7B-Q4_K_M.gguf`) and tap **Rescan**. The catalog row still
   offers **Download LFM3-1.7B** (that exact filename is absent). Tap
   it. **Expect:** a no-op — "already in the shared folder — no
   download needed" — with no network fetch: dedupe is by SHA-256, not
   by filename, so the identical bytes under another name count as
   present.
5. Cancel leg: start a second download (fresh install, or delete the
   model first) and tap **Cancel download** mid-way. **Expect:** no
   partial file in the shared folder (`adb shell ls -a
   /sdcard/Documents/.Sovereign_GGUFs` shows no `.gguf` and no
   `.partial`); a resume file may remain in the app cache, which is
   not the shared folder. A real 1.1 GB download is never run in CI —
   the transport rules (Range resume, Content-Range validation,
   hash-mismatch rejection, cancel) are unit-proved in
   `SharedGgufDownloaderTest` with in-memory fixtures.

## Notes / known edges (not built in this step)

- **Folder deleted externally:** if the user deletes `.Sovereign_GGUFs`
  (or the parent) from outside the app while the grant is still held,
  the section falls back to the first-run onboarding text and offers the
  picker again. That recovers cleanly (re-pick re-adopts/creates), but
  the copy does not say the folder went missing. A "folder missing"
  state is a follow-up, not built here.
- **Change folder leaves the old grant held:** picking a new parent
  overwrites the stored tree URI but does not release the old
  persistable permission. Deliberate (switching back stays working);
  the old grant is harmless and visible only in the OS permission list.
- **Grant-loss instrumented test gap — closed for the programmatic
  path:** grant loss is covered by the unit test
  (`SharedGgufStoreTest.grantLostWhenStoredButNotPersisted`), the
  loader's no-grant refusal device test, the runnable
  `SharedGgufGrantLossDeviceTest` (stored-but-unpersisted grant +
  `clearGrant()` release), and manual §C. No instrumented test revokes
  a real grant by hand and asserts the re-prompt — that needs a
  Settings interaction no test can drive unattended, so §C stays the
  true revoke-by-hand check. (One wording note: the WO's literal
  sequence "release via clearGrant, then assert grantLost() is true"
  cannot hold — `clearGrant()` forgets the stored URI by design, so
  after it runs there is no stored grant left to be "lost". The test
  asserts grantLost() true while the unpersisted grant is stored, and
  the cleared state afterwards.)
- **Catalog hashes:** only LFM3-1.7B has a pinned publisher hash
  (`SharedModelCatalog`). Qwen3.5-0.8B has none (the publisher ships
  SafeTensors only; every GGUF build is a community quant). A Qwen
  file therefore always takes the unknown-hash confirmation dialog
  (§11) until Glenn pins one publisher build. That is the spec working
  as designed, not a bug.
