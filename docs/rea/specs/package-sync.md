# REA Spec — Versioned Tactical-Pin Project Package + Sync State Machine

**Status:** SPEC-ONLY — design spec, no code in this PR.
**Repo:** GhostMan612/HuntingDog — base `main` `5789185a01217e956a053bdd0175a1fc16a999c1`.
**Branch:** `rea-autocopy/spec-package-sync`
**Source pattern:** REA pass 2, pattern **5B** — "Packaged cloud project: server packaging
job + resumable transfers + auto-push" (`~/workspace/huntingdog/rea/rea-pass-2-2026-12-07.md`).

## 0. License and provenance — read first

- **QField is GPL-2.0-or-later.** HuntingDog is MIT. **Ideas-only: no QField code is
  pasted anywhere in this spec or in this PR.** Every behavior below is described from
  observed behavior of QField's `QfCloudProject` (`qfcloudproject.cpp`, 2,661 lines /
  `qfcloudproject.h`, 645 lines, QField repo head `d10d1a9`, v4.4.0 "Euphrates",
  6 Dec 2026), re-expressed as a from-scratch Kotlin design for HuntingDog. If
  HuntingDog is ever relicensed to GPL-3.0 this verdict changes; until then the
  QField implementation is reference only.
- Related patterns from the same source, same license, same rule: **5A** (JSON delta
  file — the sync unit, see §2) and **5C** (field data model — schema-vs-data split;
  the package defined here carries the schema, §4).
- No QField identifiers, strings, or code fragments appear below except the enum
  *names* and *value names* listed in §6, which are the observed public state vocabulary
  the UI binds to — names are not code.

## 1. Problem

HuntingDog today has no versioned, shareable unit of field work:

- `app/src/main/java/com/huntingdog/core/map/OfflineMapPackManager.kt` lists and
  inspects offline map packs but has **no download queue, no progress, no retry, no
  space check** (pass-1 gap, still open).
- `app/src/main/java/com/huntingdog/core/mesh/AndroidMeshTransport.kt` moves whole
  pins over the mesh; there is **no journal, no per-change record, no sync state**.
- `data/map/SpatialExchangeCodec.kt` exports/imports whole GeoJSON/GPX files; there
  is no "what changed since the last sync" unit.

The result: a hunting party cannot hand a teammate a self-contained, versioned bundle
of the area's pins, layers, and forms, edit it offline in the field, and later push
only the changes — with the app honestly reporting whether a sync is possible at all.

## 2. The sync unit: the delta journal (sibling PR)

The sync unit of this package is the **delta journal**, specified in the sibling
code PR on branch `rea-autocopy/delta-journal` (REA pass-2 pattern 5A: a versioned
JSON delta file — `create` / `patch` / `delete` operations carrying old+new feature
snapshots, keyed by both the local and the source primary key, revertible per delta
by UUID, attachments as filename→checksum pairs).

- This package **consumes** the delta journal; it does not define it. The journal
  lives in `data/vault/VaultDatabase.kt` as a table (not a loose file) — that
  placement decision belongs to the delta-journal PR.
- Package download **resets** the local modification flag (§7); offline edits
  **append to the journal** and set the Local modification flag; push **uploads the
  journal** (rewritten with source layer IDs, per the observed 5A behavior) and,
  on success, clears the Local flag and records `lastLocalPushDeltas`.
- If the delta-journal PR has not landed when this spec is built, the package
  manager must still compile and run with an empty journal (zero deltas = nothing
  to push; §7.3). It must never invent its own second journal.

## 3. Concepts

### 3.1 Tactical-pin project package

A **package** is a versioned, self-contained bundle of field work for one area:

| Contents | Notes |
|---|---|
| Manifest | Package id, version (monotonic integer + content hash), created/updated timestamps, author/owner, role of the local user |
| Pin snapshot | The pins as of packaging time (full state, so a fresh device needs no history) |
| Layer / form / symbology schema | Per pattern 5C: the field schema (pin types, per-type forms, icons, edit locks) authored once and packaged — the device never authors schema (see also CoMapeo preset-as-data, pass-2 pattern 4D) |
| Delta journal reference | The journal is the live change log; the package carries its id and base version, not a copy of its rows |
| Attachments | Photos / media attached to pins, as filename→checksum pairs (checksum verified on receipt, not trusted on name alone) |
| Offline map reference | Which map pack(s) the package expects; the pack itself is downloaded by the pack manager, not embedded |

A package is **immutable once packaged**: a new version is a new package version, never
an edit in place. Version identity is `(packageId, version, contentHash)`.

### 3.2 Packaging job

Packaging is an **asynchronous job**, not a synchronous build:

- Requesting a package starts a job (`Package` job type) and returns immediately.
- The job moves through `JobStatus`: Pending → Queued → Started → Finished /
  Stopped / Failed (observed QField vocabulary; see §6.4).
- The UI binds to `PackagingStatus`, not to the job directly: the job is the
  mechanism, `PackagingStatus` is the display state.
- A package is **repackaged only when needed**: the package carries
  `canRepackage` (the local user is permitted to request a new version) and
  `needsRepackaging` (the source data changed since the last packaged version).
  Requesting a package when `needsRepackaging` is false skips the job and goes
  straight to download of the latest packaged version.
- **Abort is a first-class outcome, not an error.** Setting `PackagingStatus` to
  `Abort` cancels the in-flight job and any in-flight download; every callback
  after an abort checks the abort flag first and returns silently — the aborting
  caller owns informing the user, not the cancelled callback. A download that
  ends in `Abort` must not surface as a download error.
- **Per-layer packaging errors are reported, not swallowed.** A package whose
  layers failed to package carries `packagedLayerErrors: List<String>` (one entry
  per failed layer) alongside the overall `PackagingStatus = Error`, so the UI can
  name the broken layer instead of showing a generic failure.

### 3.3 Where the package comes from

QField's package is produced by a **server-side** job (QFieldCloud). HuntingDog is
offline-first and mesh-first, so the packaging **producer** is deliberately left
open — this spec does not pick one:

- **Option A — peer-produced:** a party member's device packages and serves the
  bundle over the mesh (BLE / Wi-Fi Direct). Matches the mesh-first architecture;
  needs a mesh file-transfer session (see §8).
- **Option B — companion-produced:** a paired laptop / desktop (or a future
  HuntingDog cloud) packages and the phone downloads it over local Wi-Fi.
- **Option C — on-device:** the phone packages its own local project (e.g. export
  a snapshot for QR / file share).

The state machine, transfer discipline, and modification flags in this spec are
identical under all three; only the transport that fetches the file list and the
bytes differs. The build must implement **one** producer first (recommended: A,
peer-produced over the existing mesh transport) and must not hard-code producer
assumptions into the state enums.

## 4. Package contents — what the bundle carries

1. **Manifest** (`package.json`-equivalent, versioned):
   `packageId`, `version: Int`, `contentHash: String` (hash of the packaged
   payload, used as the ETag — §8), `createdAt`, `updatedAt`, `owner`, `name`,
   `description`, `userRole` (reader / editor / coordinator — gates who may
   repackage and who may push), `remoteSizeBytes`, `dataLastUpdatedAt`.
2. **Pin snapshot** — full pin state at packaging time, in the vault's own model
   (`VaultPin`), so a fresh install can open the package with zero history.
3. **Schema** — pin-type definitions as data (geometry, icon, form fields,
   per-aspect edit locks: feature-add / attribute-edit / geometry-edit /
   feature-delete locked, per 5C), versioned with the package. Replaces the
   hardcoded `PinType` enum for packaged projects; unpackaged local pins keep
   the current enum until a schema migration is specced separately.
4. **Delta journal pointer** — journal id + base version the snapshot corresponds
   to. Deltas after the base version are the pushable changes.
5. **Attachments manifest** — filename → checksum (SHA-256) pairs. Attachments
   are **on-demand by default**: the package downloads without them, and each
   attachment downloads only when opened (flag `attachmentsOnDemandEnabled`).
   A checksum mismatch on a received attachment is a download error for that
   file, not a silent accept.
6. **Map-pack reference** — list of required offline map pack ids + minimum
   versions. Download of the package does not embed map tiles; the pack manager
   resolves the reference and downloads missing packs (or reports them missing).

## 5. Lifecycle

```
                 ┌──────────────────────────────────────────────────┐
                 │  packageAndDownload() — only from Idle          │
                 └──────────────────────┬───────────────────────────┘
                                        ▼
                          refresh project data (role, teams,
                          canRepackage, needsRepackaging)
                                        │
                     needsRepackaging? ─┴─ no ──► download latest
                                        │ yes
                                        ▼
                          start Package job; poll job status
                     (2 s retry delay, backoff on repeated polls)
                                        │
                          job Finished? ─┴─ no ──► PackagingStatus=Error
                                        │ yes       (+ packagedLayerErrors)
                                        ▼
                          PackagingStatus=Finished
                                        │
                                        ▼
              download(): fetch file list (skip metadata),
              compare each file's remote ETag against the local
              file's ETag; identical files are skipped, changed
              files are queued as FileTransfers (§8)
                                        │
                                        ▼
              downloadFiles(): resumable per-file transfers with
              progress (bytesTotal / bytesReceived / progress 0..1)
                                        │
                                        ▼
              move downloaded files to permanent storage
              (rename .part → final only after ETag verification)
                                        │
                                        ▼
              ProjectStatus=Idle, modification=NoModification,
              checkout=LocalAndRemote, emit downloaded()
```

Notes on the observed behavior being adapted:

- `packageAndDownload()` is a **no-op unless the project is Idle**. A second
  request while Downloading / Pushing / Uploading is dropped, not queued.
  The UI must disable the action while busy rather than relying on the drop.
- Starting a package run **resets** all transfer counters (`bytesTotal`,
  `bytesReceived`, `progress` → 0), clears `packagingError` /
  `packagedLayerErrors`, resets `errorStatus` to none, and resets modification
  to `NoModification` — the fresh download is the new ground truth.
- **Job-status polling retries indefinitely** in the observed implementation
  ("there should be one day, when we can get the status") — a 2 s single-shot
  retry loop with no cap. For HuntingDog this is **not** adopted verbatim:
  the build must cap polling (recommended: 20 attempts, then `PackagingStatus =
  Error` with a "packaging status unreachable" error) because a phone in the
  field cannot spin a retry loop forever on battery. The cap is a deliberate
  deviation, recorded here so it is a decision, not an accident.
- **Create-project job** (first-time creation of the package on the producer)
  is a separate job with its own bounded retry (observed: 20 attempts, 2 s +
  250 ms × attempt backoff). Same cap applies.
- `removeLocally()` deletes the local copy and resets checkout to Remote-only;
  it does not delete the remote package.

## 6. State enums (the UI binds to these)

All enums are exposed as observable state (Kotlin `StateFlow` in HuntingDog;
the observed QField form is Qt `Q_PROPERTY` + change signals — the mechanism
differs, the contract is the same: **every mutation emits, the UI observes,
the UI never assumes**).

### 6.1 PackagingStatus — the packaging job, as the UI shows it

| Value | Meaning |
|---|---|
| `Unstarted` | No packaging job has run for this package version |
| `Error` | The packaging job failed; `packagingError` + `packagedLayerErrors` carry the reason |
| `Busy` | A packaging job is running |
| `Finished` | The latest version is packaged and ready to download |
| `Abort` | Packaging / download was aborted by the user; not an error |

### 6.2 ProjectStatus — what the project is doing right now

| Value | Meaning |
|---|---|
| `Idle` | Nothing in flight; the only state from which `packageAndDownload()` / `push()` may start |
| `Creating` | The package is being created on the producer (first-time creation job) |
| `Downloading` | Package files are being downloaded (covers the packaging-job wait too: the observed implementation sets `Downloading` before the repackage check) |
| `Pushing` | The delta journal is being pushed (§9) |
| `Uploading` | A local project / file set is being uploaded (local-path upload leg, §9.3) |
| `Failing` | A terminal failure state entered on error; the UI shows `errorStatus` for the cause |

`ProjectErrorStatus` (companion, not a UI primary): `NoError` / `DownloadError` /
`PushError` — set alongside the terminal state so the UI can say *which* leg failed.

### 6.3 ProjectModification — the flags that decide whether a sync is even possible

Bit flags (combinable):

| Value | Bit | Meaning |
|---|---|---|
| `NoModification` | `0` | Local and remote agree; nothing to sync |
| `Local` | `1 << 0` | Local edits exist (delta journal non-empty since last push) |
| `Remote` | `1 << 1` | The remote package has a newer version than the local copy |
| `LocalAndRemote` | both | Both sides changed — sync needs a decision, not a blind push |

**How the flags are computed** (`refreshModification`, observed behavior):

- `Local` is set iff the delta journal has entries since the last successful push
  (`deltasCount > 0` after the last push cleared it); cleared on successful push
  or on a fresh download.
- `Remote` is set iff the producer reports `dataLastUpdatedAt` newer than the
  local copy's `lastLocalDataLastUpdatedAt` (or a newer package version exists).
- The flags are recomputed after every push, every download, and every journal
  append — never cached across those events.

**Sync-possibility matrix** (the UI and the push entry point both enforce this):

| Modification | `push()` allowed? | `packageAndDownload()` allowed? | UI shows |
|---|---|---|---|
| `NoModification` | No (no-op) | Yes (re-check for remote updates) | "Up to date" |
| `Local` | **Yes** | Yes (warns: local changes will be pushed first or held — see §9.1) | "N changes to push" |
| `Remote` | No (nothing local to push) | **Yes** | "Update available" |
| `LocalAndRemote` | **No — blocked** | Yes, but only after the user resolves the conflict (see below) | "Conflict — review before syncing" |

- `LocalAndRemote` **blocks push outright**: pushing local deltas onto a remote
  that has moved would silently fork the project. The user must first download
  the remote version (which preserves local deltas in the journal — download
  never discards the journal) and then push, or explicitly discard local deltas
  (reverse-apply the journal, per 5A `applyReversed`, with a confirmation).
- `push()` with no `Local` flag is a no-op that returns immediately — it must
  not start a network job, reset counters, or emit progress.

### 6.4 DeltaFileStatus — the state of the pushed delta file

| Value | Meaning |
|---|---|
| `Error` | The delta push failed on the producer side; `deltaFilePushError` carries the reason |
| `Local` | Deltas exist only locally (default after offline edits) |
| `Pending` | Deltas uploaded, awaiting producer-side application |
| `Busy` | The producer is applying the deltas |
| `Conflict` | The producer rejected the deltas (e.g. base version moved); user resolution required |
| `NotApplied` | Deltas received but not applied (producer deferred or skipped them) |
| `Applied` | Deltas applied; the push is complete, `lastLocalPushDeltas` is stamped |

The status is **polled** after upload (2 s retry delay, bounded — see §5) until it
reaches a terminal value (`Applied`, `Conflict`, `Error`, `NotApplied`). While
polling, `ProjectStatus` stays `Pushing` and `pushDeltaProgress` is held at its
last value, not reset.

### 6.5 JobStatus — the packaging / creation job on the producer

| Value | Meaning |
|---|---|
| `Pending` | Job created, not yet picked up |
| `Queued` | Job queued on the producer |
| `Started` | Job running |
| `Finished` | Job completed successfully |
| `Stopped` | Job stopped (cancelled on the producer side) |
| `Failed` | Job failed; the error payload is surfaced via `packagingError` |

### 6.6 ProjectCheckout — where the project exists

Bit flags: `Remote` (`1 << 0`), `Local` (`1 << 1`), `LocalAndRemote` (both).
Default for a freshly opened project is `Local`; a package that exists only on
the producer is `Remote`; after a successful download it is `LocalAndRemote`.
`removeLocally()` resets it to `Remote`.

### 6.7 ProjectType

`Regular` (default), `SharedDatasets` (a package that is a shared dataset other
projects reference), `Template` (a starter package). Unknown / empty type strings
from the producer map to `Regular`. HuntingDog v1 needs only `Regular`; the other
two are carried so the wire format stays compatible if a shared-dataset package
is introduced later.

## 7. Offline edits and the modification flags

1. Every offline pin create / edit / delete appends to the delta journal (§2)
   and sets the `Local` modification flag. The flag is set at journal-append
   time, not lazily at push time.
2. `deltasCount` (journal entry count) is observable state; the UI shows it as
   "N changes to push".
3. `lastLocalPushDeltas: Instant?` stamps the last successful push; `lastLocalExportedAt`
   / `lastLocalExportId` stamp the last local export (snapshot share) if the
   export leg is built.
4. A fresh download clears `Local` (the downloaded snapshot is the new base)
   and recomputes `Remote` from the producer's timestamps.
5. `isOutdated` (local copy older than the producer's latest packaged version)
   and `isProjectOutdated` (the package schema/format is older than the app
   understands) are separate flags: the first prompts a re-download, the second
   blocks opening the package until the app is updated. They must not be merged
   into one boolean.

## 8. Resumable transfers (download leg)

Each file in the package downloads as a `FileTransfer` record:

| Field | Meaning |
|---|---|
| `fileName` | Package-relative path |
| `bytesTotal` | Expected size from the producer's file list |
| `etag` | Content hash from the producer (object-storage MD5-style ETag); the identity of *this version* of the file |
| `partialFilePath` | `<fileName>.<etag>.part` in the package dir — the partial file is named with the ETag, so a stale partial from an older version cannot be mistaken for a resume point |
| `bytesTransferred` | Bytes written so far (drives per-file and aggregate progress) |
| `resumableDownload` | `true` unless the producer proved it cannot resume (see below) |
| `retryCount` | Retries used for this file |
| `error` / `redirectsCount` / `lastRedirectUrl` | Last failure and redirect bookkeeping |

**Rules (observed behavior, adapted to Kotlin/OkHttp):**

1. **Skip identical files.** Before queuing, compare the producer's ETag with
   the local file's ETag. Equal → skip (no bytes transferred). Missing/invalid
   producer metadata (no size, empty name, empty ETag) → the file is an error,
   not a skip and not a download.
2. **Stale partials are deleted.** On preparing a transfer, any
   `<fileName>.*.part` whose ETag segment does not match the current ETag is
   deleted. Only the partial matching the current version may be resumed.
3. **Resume with `Range`.** If a matching partial exists, resume with
   `Range: bytes=<partialSize>-` — **unless** any of these holds, in which case
   the partial is deleted and the download restarts from zero:
   - `resumableDownload == false`,
   - partial size < 1,000,000 bytes (below the minimum useful range length —
     resuming a tiny prefix costs more than restarting),
   - partial size > `bytesTotal`,
   - partial size == `bytesTotal` but the partial's ETag does not match the
     producer's ETag (the bytes are all there but they are not *these* bytes).
4. **HTTP 416 handling.** A `416 Range Not Satisfiable` means the producer
   cannot honor the range: set `resumableDownload = false`, increment
   `retryCount`, and restart the file from zero. After 3 retries the file is a
   terminal failure (`DownloadError`), not an infinite loop.
5. **Completion is a rename, not a copy.** On success the `.part` file is
   renamed to its final path. A failed rename is a logged error and the file
   counts as failed — the transfer must not report success for bytes that never
   landed at the final path.
6. **Aggregate progress** is `bytesReceived / bytesTotal` across all queued
   files (0.0–1.0), updated per chunk; per-file progress is available for the
   UI's file list. Progress is emitted on every change; the UI observes it.
7. **Cancel** aborts all in-flight transfers, clears the active-file list, and
   leaves partial files on disk — a later download resumes from them (§8.3).
   Cancel is user-initiated; it is not an error and must not set
   `errorStatus = DownloadError`.

**Offline-first adaptation (HuntingDog, no QFieldCloud):** the producer is a
peer or a companion (§3.3), so "ETag" is the content hash from the package
manifest, and `Range` support depends on the transport: the mesh file-transfer
session must support ranged reads (or the whole file is one unresumable unit
and `resumableDownload` is false from the start — the state machine handles
both, the UI shows which). The HTTP semantics above are the contract; the mesh
transport implements the equivalent (offset + length + hash) in its own framing.

## 9. Push leg (delta upload)

### 9.1 Entry — `push(shouldDownloadUpdates: Boolean)`

1. No-op unless `ProjectStatus == Idle`.
2. If `shouldDownloadUpdates` is true **and** the journal is empty, there is
   nothing to push: run `packageAndDownload()` instead (fetch remote updates).
   This is the observed fast path — push-with-download-requested and no local
   changes is just a download.
3. If the `Local` modification flag is **not** set, return immediately (no-op).
4. If the journal cannot be serialized to its push file, or the journal reports
   an error, log and return — a corrupt journal must never be pushed half-formed.
5. Mark the journal as pushing (no new edits append to the in-flight journal
   snapshot; edits during a push go to the *next* journal segment), set
   `ProjectStatus = Pushing`, `deltaFilePushStatus = Local`, clear
   `deltaFilePushError`, reset `pushDeltaProgress` to 0.
6. Recompute modification flags (`refreshModification`) — the push itself is
   the event that re-derives them.

### 9.2 Upload and apply

1. Serialize the journal to its push file (rewritten with source layer IDs),
   and collect attachment filenames from the journal. Missing attachment files
   are logged and skipped individually — one missing photo must not fail the
   whole push; the skipped attachment is reported in the push result.
2. Upload the delta file + attachments (upload leg: `uploadBytesTotal` /
   `uploadBytesSent` / `uploadProgress`, same resumable discipline as §8 where
   the transport supports it; upload retries capped at 3 per file).
3. Poll the producer for the delta status (§6.4) until terminal. `Applied` →
   clear the `Local` flag, stamp `lastLocalPushDeltas`, set
   `deltaFilePushStatus = Applied`, `ProjectStatus = Idle`, emit
   `pushFinished`. `Conflict` → `deltaFilePushStatus = Conflict`,
   `ProjectStatus = Failing`, `errorStatus = PushError`; the local journal is
   **kept** — the user resolves by downloading the remote version first (§6.3)
   or discarding local deltas. `Error` / `NotApplied` → same terminal
   handling with `deltaFilePushError` set.
4. **Deferred marking (borrowed from Briar pattern 6C, same run):** the local
   journal rows are marked pushed / cleared **only after the producer confirms
   `Applied`** — never on upload success alone. An upload that succeeds but
   whose apply-status poll never resolves leaves the journal intact for the
   next push attempt.

### 9.3 Upload leg — `uploadLocalPath(localPath, deleteAfterSuccessfulUpload)`

A separate, smaller leg for uploading a whole local project path (used by the
export/share flow): uploads the files under the path, reports
`uploadBytesTotal / uploadBytesSent / uploadProgress`, sets
`ProjectStatus = Uploading`, and — only if `deleteAfterSuccessfulUpload` is
true and every file uploaded — deletes the local path afterwards. A failed
upload never deletes. This leg is **optional for v1**; if deferred, the spec's
acceptance criteria in §11 must record it as deferred, not silently dropped.

### 9.4 Auto-push

- `autoPushEnabled: Boolean` (default `false`), `autoPushIntervalMins: Int`
  (default `30`, persisted per package), `forceAutoPush: Boolean` (one-shot
  override: push on the next trigger even if the timer would not fire).
- When enabled, a timer (or a WorkManager periodic task — the build picks the
  mechanism; the timer must survive process death, so WorkManager is the
  recommended choice on Android) calls `push(shouldDownloadUpdates = false)`
  every interval **only if** the `Local` flag is set and the project is `Idle`.
- Auto-push never downloads: `shouldDownloadUpdates` is always `false` for
  timer-triggered pushes. Downloading remote updates is a user-initiated or
  foreground action, never a background surprise that could overwrite local
  state.
- Auto-push is **suppressed** while `LocalAndRemote` (conflict) is set, while
  the device is offline, and while a download/upload is in flight. Suppression
  is silent; the next interval retries.
- Attachments are pushed with the deltas; `attachmentsOnDemandEnabled` controls
  only the *download* direction (§4.5), never the push direction.

## 10. Files this spec touches (build plan)

### 10.1 Existing files — modified

| File | Change |
|---|---|
| `app/src/main/java/com/huntingdog/core/map/OfflineMapPackManager.kt` | Package download / progress / retry (§8); resolve package map-pack references (§4.6); expose `downloadBytesTotal / downloadBytesReceived / downloadProgress` as observable state; space check before queuing (pass-1 gap: check free space against `remoteSizeBytes` and refuse with a named error when insufficient) |
| `app/src/main/java/com/huntingdog/core/mesh/AndroidMeshTransport.kt` | Delta push over the mesh (§9): upload session for the delta file + attachments, ranged-read support for resumable package download (§8, offline-first adaptation), per-peer transfer state; push is the transport's first file-transfer session — do not bolt it onto the pin-broadcast path |
| `app/src/main/java/com/huntingdog/data/vault/VaultDatabase.kt` | Owns the delta journal table — **defined by the delta-journal PR**; this spec only consumes it (§2). No duplicate journal table here |
| `app/src/main/java/com/huntingdog/ui/map/MapScreen.kt` (+ view model) | Binds the §6 enums to UI: package status card, sync-possibility states (§6.3 matrix), progress bars, conflict resolution actions, auto-push settings |

### 10.2 New files — proposed (names are recommendations, not mandates)

| File | Contents |
|---|---|
| `app/src/main/java/com/huntingdog/core/sync/PackageSyncManager.kt` | The state machine: `PackagingStatus`, `ProjectStatus`, `ProjectModification`, `DeltaFileStatus`, `JobStatus`, `ProjectCheckout`, `ProjectType`; `packageAndDownload()`, `push()`, `cancelDownload()`, `cancelPush()`, `refreshModification()`; owns the `FileTransfer` records and the polling loops |
| `app/src/main/java/com/huntingdog/core/sync/PackageManifest.kt` | Manifest model (§4.1) + (de)serialization + content-hash / ETag computation |
| `app/src/main/java/com/huntingdog/core/sync/AutoPushScheduler.kt` | Timer / WorkManager scheduling for §9.4; per-package persisted settings |
| `app/src/main/java/com/huntingdog/core/sync/PackageTransfer.kt` | `FileTransfer` record + resumable-transfer discipline (§8) shared by the download and upload legs |

### 10.3 Explicitly NOT touched

- `data/map/SpatialExchangeCodec.kt` — whole-file GeoJSON/GPX exchange stays as
  is; the journal is the change unit, not a new export format.
- `core/mesh/QrPinPackCodec.kt` — QR pin packs are a separate exchange; the
  package is not a QR payload (a package *reference* — id + version + producer
  address — may later be shared by QR; that is a separate spec).
- `core/mesh/MantlePacketCodec.kt` — packet framing is unchanged; the push leg
  is a session *above* the codec, not a codec change.

## 11. Acceptance criteria

1. [ ] A package can be requested from `Idle`; the UI shows `PackagingStatus`
    transitions `Unstarted → Busy → Finished` (or `Error` with named layer
    errors) and then download progress 0.0 → 1.0.
2. [ ] `packageAndDownload()` called while not `Idle` is a no-op (no duplicate
    job, no counter reset).
3. [ ] A download interrupted mid-file (killed app / lost peer) resumes from the
    matching `.part` file on the next attempt; a stale `.part` (different ETag)
    is deleted, not resumed; a partial < 1 MB restarts from zero.
4. [ ] HTTP-416-equivalent (producer cannot honor the range) disables resume
    for that file and restarts it; after 3 retries the file fails terminally
    with `DownloadError` and the other files' results are still reported.
5. [ ] Identical files (matching ETag) are skipped, not re-downloaded; the
    progress denominator excludes them.
6. [ ] Offline edits append to the journal, set `Local`, and show
    `deltasCount`; `push()` with no `Local` flag is a no-op.
7. [ ] `LocalAndRemote` blocks `push()`; the UI offers download-first or
    discard-local-deltas, and neither path loses the journal silently.
8. [ ] A successful push clears `Local`, stamps `lastLocalPushDeltas`, and sets
    `DeltaFileStatus = Applied`; journal rows are marked pushed only after the
    producer confirms `Applied`, never on upload alone.
9. [ ] A `Conflict` delta status keeps the local journal and surfaces the
    conflict in the UI; a retry after downloading the remote version succeeds.
10. [ ] Auto-push fires on the interval only when `Local` is set, the project is
    `Idle`, the device is online, and no conflict is set; it never downloads.
11. [ ] Abort during packaging or download cancels cleanly: no error status is
    set, partial files remain for resume, and no post-abort callback emits.
12. [ ] Job-status polling is bounded (≤ 20 attempts, then `Error`); no infinite
    retry loop ships.
13. [ ] The spec's license notice (§0) is preserved in the implementation's
    file headers for the new `core/sync/` files: QField GPL-2.0-or-later,
    ideas-only, no QField code.

## 12. Test plan

**Unit (JVM, no device):**
- State machine: every `ProjectStatus` transition, including the illegal ones
  (`packageAndDownload()` / `push()` from non-`Idle` → no-op, verified by
  asserting no job started and no counters reset).
- Modification matrix: all four `ProjectModification` values × `push()` /
  `packageAndDownload()` → the §6.3 table, asserted exactly.
- Enum mapping: producer job-status strings → `JobStatus` (unknown string →
  `Failed`, not a crash); producer type strings → `ProjectType` (unknown →
  `Regular`).
- Transfer discipline: partial-file naming (`<file>.<etag>.part`); stale-part
  deletion; resume-vs-restart decision table (§8.3: resumable flag, < 1 MB,
  > total, == total with mismatched ETag); 416 → `resumableDownload = false`,
  retry increment, restart; 3rd retry → terminal failure.
- ETag skip: identical ETag → file excluded from the transfer list and from
  the progress denominator.
- Journal gating: `push()` with empty journal + `shouldDownloadUpdates` →
  download runs; `push()` with no `Local` flag → no network call (mock
  transport asserts zero requests).

**Integration (local, Robolectric or JVM with fakes):**
- Full cycle against a fake producer: package → download → offline edit →
  push → `Applied`, asserting `lastLocalPushDeltas` is stamped and `Local` is
  cleared, and that journal rows are *not* marked pushed after upload alone
  (kill the fake producer's apply step and assert the journal is intact).
- Interrupted download: fake producer serves half a file, drops; restart the
  manager with the `.part` on disk; assert resume from the partial size and a
  byte-identical final file (hash comparison).
- Conflict: fake producer advances the remote version between local edits and
  push; assert `push()` is blocked, then download-first → push succeeds.
- Auto-push: fake clock advances past the interval with `Local` set → one push
  fires; with `LocalAndRemote` set → zero pushes fire; with auto-push disabled
  → zero pushes fire.

**Device (Moto G 2025, the project's test device — laptop/field leg):**
- Real peer-to-peer package download over the mesh transport between two
  devices, including a mid-transfer peer disconnect and resume.
- Auto-push over a real interval with the app backgrounded (WorkManager leg).
- Storage: package download with insufficient free space → named error, no
  partial package left in a half-installed state.

**Not tested here:** the delta journal's own create/patch/delete semantics —
owned by the delta-journal PR's test plan; this spec's tests consume a fake
journal.

## 13. Open decisions (for Glenn — not settled in this spec)

1. **Producer ( §3.3):** peer-produced (A), companion-produced (B), or on-device
   (C) first? Recommendation: A — it is the only option that needs no new
   hardware or service, and the mesh transport already exists.
2. **Auto-push default interval:** 30 minutes is QField's default and this
   spec's default. In the field, 30 minutes of mesh chatter may be too chatty
   on battery; 60 minutes is the alternative. The setting is per-package and
   user-changeable either way.
3. **WorkManager vs in-app timer for auto-push (§9.4):** WorkManager survives
   process death (recommended); an in-app timer is simpler but dies with the
   process. The build picks one and records it.
4. **Upload leg (§9.3):** build in v1 or defer? Recommendation: defer — the
   download + push legs cover the field workflow; upload-local-path serves only
   the export/share flow.
5. **`isProjectOutdated` behavior:** block opening the package until the app
   updates (strict), or open read-only with a banner (lenient)? Recommendation:
   strict — a package the app cannot interpret must not be editable.

## 14. Sources

- QField `qfcloudproject.cpp` (2,661 lines) / `qfcloudproject.h` (645 lines),
  repo head `d10d1a9`, v4.4.0 "Euphrates" — read in full (header) and in
  targeted sections (implementation) for this spec. GPL-2.0-or-later.
- REA pass 2, patterns 5A / 5B / 5C — `~/workspace/huntingdog/rea/rea-pass-2-2026-12-07.md`.
- HuntingDog mapping targets verified in the local clone:
  `app/src/main/java/com/huntingdog/core/map/OfflineMapPackManager.kt`,
  `app/src/main/java/com/huntingdog/core/mesh/AndroidMeshTransport.kt`.
