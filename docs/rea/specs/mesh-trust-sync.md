# Mesh Trust + Sync — Design Spec (REA auto-copy, SPEC-ONLY)

- **Status:** Design spec only. No code in this PR, no code was written for it.
- **Base:** `main` `5789185a01217e956a053bdd0175a1fc16a999c1` (GhostMan612/HuntingDog)
- **Branch:** `rea-autocopy/spec-mesh-trust-sync`
- **Sources:** REA pass 2, patterns 6A–6D (Briar) and 4A–4B (CoMapeo), in
  `~/workspace/huntingdog/rea/rea-pass-2-2026-12-07.md`,
  `~/workspace/huntingdog/rea/pass2-workers/briar-plus.md`,
  `~/workspace/huntingdog/rea/pass2-workers/comapeo-qfield.md`;
  CoMapeo core design sources in `~/workspace/huntingdog/rea/sources/comapeo/`
  (`core_src_sync_sync-api.js`, `core_src_discovery_local-discovery.js`).
- **HuntingDog files as verified at base** (line counts from the pass-2 mapping):
  `app/src/main/java/com/huntingdog/core/mesh/AndroidMeshTransport.kt` (1,271 lines),
  `core/mesh/MantlePacketCodec.kt` (471), `core/mesh/QrPinPackCodec.kt` (96),
  `data/vault/VaultDatabase.kt` (319, Room/SQLCipher).
  `QrPinPackCodec.kt` at base holds `MantleTrustCardCodec` (`HDTRUST1.` text
  cards: `v`, `peer`, `name`, `ed`, `x`, `fp` via `CanonicalCbor`) and
  `QrPinPackCodec` (`HDM1.` text prefix, Base64URL envelope, `MAX_TEXT_CHARS =
  90_000`). There is no format/version byte, no commitment check, and no
  confirm round-trip anywhere in the mesh stack today.

## 0. What this spec is for

HuntingDog's mesh today moves signed packets between devices that already
trust each other, over BLE / Wi-Fi Direct. It has no tamper-evident way to
*establish* that trust from a QR scan, no way to tell one kind of QR code
from another, no store-and-forward for a peer that is out of range, no
per-peer "are we caught up yet" state, and no Wi-Fi-LAN discovery leg.
This spec designs all five, as five buildable items, each with the exact
files it touches, acceptance criteria, and a test plan. A builder implements
items in order 1 → 2 → 3 → 4 → 5; items 1 and 2 share `QrPinPackCodec.kt`
and should land together.

## License verdicts (read before building)

| Source | License (verified in pass 2) | Verdict for MIT HuntingDog |
|---|---|---|
| Briar (`bramble-core`, patterns 6A–6D) | **GPL-3.0-or-later** — LICENSE.txt grants "either version 3 of the License, or (at your option) any later version" (pass 1's "GPL-3.0-only" was wrong; corrected in pass 2) | **Ideas-only.** Reimplement the *designs* from scratch in HuntingDog's own Kotlin. Do not copy, port, or adapt Briar source. |
| CoMapeo `@comapeo/core` (patterns 4A sync, 4C invite — designs only; 4A's `sync-api.js` / `local-discovery.js` read here) | **MIT** — `LICENSE.md` read in full: "MIT License, Copyright 2022, Digital Democracy" | **Design reusable.** The code is JavaScript/TypeScript for a Node/React-Native runtime; there is nothing to drop into Kotlin. A clean-room Kotlin port of a core *design* carries no GPL obligation from core. **Port designs only, never code.** |
| CoMapeo mobile shell (pattern 4B discovery lifecycle, `LocalDiscoveryContext.tsx`) | **GPL-3.0** — `LICENSE` file text read at head `2b8493e` | **Ideas-only.** The lifecycle state machine may be reimplemented; shell code may not be lifted. |

**Attestation:** no source from Briar, CoMapeo core, or the CoMapeo shell was
pasted into this spec or into any file in this PR. Short behavioral
descriptions only. The spec's constants, names, and state machines are
HuntingDog's own design, informed by the cited patterns; where a value is
taken over from a source (e.g. the 1 s bounded discovery stop, the 30 s TCP
keepalive), it is a *number in a design*, not copied code.

**If Glenn ever relicenses HuntingDog to GPL-3.0**, the Briar and
CoMapeo-shell verdicts flip to reusable. Until then they are reference only.

## Cross-cutting rules (apply to all five items)

- **Offline-first, no server, no internet.** Every item works with zero
  connectivity beyond the two devices (BLE, Wi-Fi Direct, or same-subnet
  Wi-Fi LAN). Nothing phones home; nothing requires an account.
- **Crypto stays in HuntingDog's existing primitives.** Ed25519 / X25519
  keys from `MeshIdentityStore` / `MeshKeyMaterial`, `CanonicalCbor`
  encoding, SHA-256 commitments, signatures via the existing packet
  signing path in `MantlePacketCodec`. No new crypto library, no new
  algorithm negotiation in this spec.
- **Fail closed, abort loudly.** Any trust or sync failure aborts the
  exchange, deletes in-memory session state, and surfaces a human-readable
  reason in the UI. Never silently downgrade to an unauthenticated exchange.
- **Legacy QR codes keep working.** The existing `HDM1.` pin-pack and
  `HDTRUST1.` trust-card text formats remain decodable (see item 2,
  §2.5). New codes are distinguishable from legacy codes on the first byte.
- **No new permissions beyond what the mesh already requests.** BLE /
  Wi-Fi Direct / local-network discovery use the permissions the transport
  already holds; item 5 must not add a location-permission dependency
  beyond what BLE scanning already requires.

---

## 1. BQP tamper-evident QR trust exchange (pattern 6A)

### 1.1 Goal

Two devices that have never met establish mutual trust by scanning a QR
code, such that a man-in-the-middle who can see and modify the over-the-air
traffic — but cannot modify the printed/displayed QR — cannot substitute
their own key. Today the QR carries a trust card and the transport carries
keys, but nothing binds the two together: a received key is trusted on its
own.

### 1.2 Source pattern (Briar 6A, ideas-only)

Briar's BQP (`KeyAgreementProtocol`): the QR payload carries a *commitment*
to the presenter's key; the key itself travels over the transport; the
receiver checks the received key against the scanned commitment *before*
sending its own key; both sides derive a shared secret, then exchange
confirmation records computed over **both payloads and both keys**; any
mismatch aborts the exchange and sends an abort record.

### 1.3 Behavior

Roles: **Presenter** (shows the QR) and **Scanner** (scans it). The exchange
runs over the existing mesh transport once the scanner knows how to reach
the presenter (transport descriptors in the QR payload, §2.4).

1. **Commit (QR, out-of-band).** The presenter's QR payload contains
   `commit`: `SHA-256(canonical-CBOR({ "x": <presenter X25519 public key>,
   "ed": <presenter Ed25519 public key>, "transports": [...] }))`.
   `COMMIT_LENGTH = 32` bytes. The commitment is a hash, not the key: the
   QR never exposes the raw public keys in a form a shoulder-surfer can
   reuse without the transport leg, and a 32-byte hash keeps the QR dense.
   The QR payload format itself is defined in item 2; the commitment field
   is mandatory for format `KEY_EXCHANGE` (format ID 0).
2. **Key (transport).** After scanning, the scanner opens a transport
   session to the presenter and the presenter sends its X25519 + Ed25519
   public keys over the transport. The scanner computes the commitment
   over the received keys + the scanned transport descriptors and compares
   it to the scanned `commit`. **Mismatch → abort immediately** (step 5);
   the scanner sends nothing further, stores nothing, and shows
   "QR does not match the device that answered — possible tampering".
3. **Reciprocate.** Only after the commitment check passes does the
   scanner send its own X25519 + Ed25519 public keys. The presenter
   performs the mirror check only if it also scanned a QR from the scanner
   (mutual-scan flow); in the common single-scan flow the presenter
   accepts the scanner's keys as *uncommitted* and marks the resulting
   trust record `oneWayVerified = true` (see §1.4) — the trust it grants
   is explicitly weaker, and the UI must say so.
4. **Derive + confirm.** Both sides derive the shared secret with X25519
   (existing `MeshKeyMaterial` path) and exchange a confirmation record:
   `confirm = HMAC-SHA-256(sharedSecret, canonical-CBOR({
   "qrPayload": <exact scanned QR payload bytes>,
   "presenterKey": <presenter X25519 pub>, "scannerKey": <scanner X25519 pub> }))`.
   Each side verifies the peer's confirmation against its own computation.
   **Any mismatch → abort.**
5. **Abort.** On any failure (commitment mismatch, confirmation mismatch,
   timeout, malformed record) the failing side sends a one-byte abort
   record, deletes all in-memory session state (keys, shared secret,
   scanned payload), and reports the failure. The abort record carries a
   short reason code (`COMMIT_MISMATCH`, `CONFIRM_MISMATCH`,
   `TIMEOUT`, `MALFORMED`) — reason codes are diagnostics, never key
   material. A peer that receives an abort must not retry automatically.
6. **Success.** Only after mutual confirmation does either side write a
   `PeerTrust` record (existing `MantleTrustCardCodec` shape) into the
   vault. The record stores `verifiedVia = QR_COMMIT` and, for the
   single-scan flow, `oneWayVerified = true`.
7. **Timeouts.** A single exchange must complete or abort within 60 s of
   the scan; each leg (key, confirm) has a 15 s leg timeout. Timeouts are
   aborts, not retries.

### 1.4 Files touched

| File | Change |
|---|---|
| `app/src/main/java/com/huntingdog/core/mesh/QrPinPackCodec.kt` | Add commitment computation (`SHA-256` over canonical CBOR, `COMMIT_LENGTH = 32`) and the `KEY_EXCHANGE` QR payload encode/decode: commitment + transport descriptors. Reuse `CanonicalCbor`. No change to the legacy `HDM1.` / `HDTRUST1.` decoders (see §2.5). |
| `app/src/main/java/com/huntingdog/core/mesh/AndroidMeshTransport.kt` | New trust-exchange session: states `AWAITING_KEY → AWAITING_CONFIRM → VERIFIED / ABORTED`; sends/receives the key and confirm records over the existing transport; enforces the leg timeouts; sends the abort record; deletes session state on abort. Owns no persistence — it hands a verified `PeerTrust` to the vault layer. |
| `app/src/main/java/com/huntingdog/core/mesh/MantlePacketCodec.kt` | New packet types for the exchange: `KEY_EXCHANGE_KEY`, `KEY_EXCHANGE_CONFIRM`, `KEY_EXCHANGE_ABORT` (with the reason code enum). Packets are signed with the existing packet-signing path. |
| `app/src/main/java/com/huntingdog/data/vault/VaultDatabase.kt` (+ `VaultModels.kt` if the trust record lives there) | `PeerTrust` gains `verifiedVia` (`QR_COMMIT` / `LEGACY_CARD` / `MANUAL`) and `oneWayVerified: Boolean` (default `false` for records predating this change). Migration for the new columns. |

### 1.5 Acceptance criteria

- [ ] A tampered key (any single byte changed in transit) is detected at
  the commitment check; no trust record is written; the UI shows the
  tamper message; an abort record is sent.
- [ ] A tampered confirmation record is detected; no trust record is
  written on either side.
- [ ] A successful single-scan exchange writes exactly one `PeerTrust`
  per side, with `verifiedVia = QR_COMMIT` and `oneWayVerified = true`
  on the presenter side.
- [ ] A successful mutual-scan exchange writes `oneWayVerified = false`
  on both sides.
- [ ] Abort deletes all in-memory session state (verified: no key or
  secret retained — see test plan).
- [ ] Exchange aborts (no hang) if the peer goes silent: 60 s overall,
  15 s per leg.
- [ ] Legacy `HDTRUST1.` cards still decode and still produce
  `verifiedVia = LEGACY_CARD` records.

### 1.6 Test plan

- **Unit (`QrPinPackCodec`):** commitment is deterministic for fixed
  inputs; changes if any input byte changes; `COMMIT_LENGTH` is 32;
  encode/decode round-trips the commitment + transport descriptors.
- **Unit (transport session, fake transport):** happy path reaches
  `VERIFIED`; each failure injection (flipped key byte, flipped confirm
  byte, peer sends garbage, peer sends nothing) reaches `ABORTED`, sends
  exactly one abort record with the right reason code, and leaves no
  session state (assert the session object holds no keys/secret after
  abort).
- **Integration (two devices / two emulator instances):** full single-scan
  and mutual-scan exchanges over BLE; tamper test with a proxy that flips
  one byte of the key record in transit; timeout test with a peer that
  never answers.
- **Regression:** existing `HDTRUST1.` / `HDM1.` decode tests still pass;
  no trust record is written by any abort path (query the vault after
  each failure case).

---

## 2. First-byte QR classifier — 3-bit format ID + 5-bit version (pattern 6B)

### 2.1 Goal

One scanner accepts every kind of HuntingDog QR code without ambiguity,
and old app versions fail cleanly — not silently — on codes from newer
versions. Today there is no format or version byte at all: the scanner
distinguishes codes only by text prefix (`HDM1.` / `HDTRUST1.`).

### 2.2 Source pattern (Briar 6B, ideas-only)

Briar's `QrCodeClassifierImpl` reads the first byte of any scanned QR
payload: top 3 bits are the format ID, low 5 bits the version. Format
selects BQP (key agreement) vs MAILBOX (mailbox pairing) vs UNKNOWN; the
parser enforces the exact format version (too-old vs too-new
distinguished) and strict structure (empty payload rejected, trailing
bytes rejected, commitment exactly `COMMIT_LENGTH`).

### 2.3 Behavior

1. **First byte layout (new binary QR payloads only).** Byte 0 =
   `formatId (bits 7–5) | version (bits 4–0)`. Format IDs (HuntingDog's
   own allocation):
   - `0` — `KEY_EXCHANGE`: BQP trust exchange (§1). Version 1.
   - `1` — `MAILBOX_PAIRING`: mailbox pairing (§3). Version 1.
   - `2` — `PIN_PACK`: pin/track pack (the current `HDM1.` payload,
     re-wrapped in the classified envelope). Version 1.
   - `3–7` — reserved. A scanner that sees a reserved format ID rejects
     with `UNKNOWN_FORMAT`.
2. **Version enforcement.** Each format has a `CURRENT_VERSION = 1`.
   - `version < CURRENT_VERSION` → reject `VERSION_TOO_OLD` ("This code
     was made by an older HuntingDog — update the other device").
   - `version > CURRENT_VERSION` → reject `VERSION_TOO_NEW` ("This code
     needs a newer HuntingDog — update this device").
   - The two directions are distinguished in both the error type and the
     UI string; never collapse them into a generic "bad code".
3. **Strict structure.** After the first byte, each format's parser
   enforces its exact layout: empty payload rejected; trailing bytes
   after the declared fields rejected; for `KEY_EXCHANGE`, the commitment
   must be exactly `COMMIT_LENGTH` (32) bytes; length prefixes must match
   the bytes actually present. Any violation → `MALFORMED_QR`, no partial
   state retained.
4. **Payload carries its own transport descriptors.** Like Briar, the QR
   payload includes how to reach the presenter (BLE identity and/or
   Wi-Fi-LAN address/port — see item 4 for the LAN leg), so the scanner
   learns the route from the same code that authenticates the peer.
   Transport descriptors are part of the commitment input (§1.3 step 1),
   so a tampered descriptor fails the commitment check rather than
   misdirecting the scanner.
5. **Legacy compatibility.** The existing text formats are detected
   *before* the classifier: if the scanned text starts with `HDM1.` or
   `HDTRUST1.`, take the legacy path unchanged. The classifier applies
   only to payloads that do not match a legacy prefix. Legacy codes are
   therefore never misclassified, and new classified codes are never
   mistaken for legacy text (byte 0 of a classified payload is a raw
   byte, not ASCII text). No migration of already-printed/exported legacy
   codes is required. **Decision recorded:** legacy formats are frozen —
   no new fields will ever be added to `HDM1.` / `HDTRUST1.`; all new QR
   work uses the classified envelope.
6. **Unknown-format UX.** `UNKNOWN_FORMAT` and `VERSION_TOO_NEW` are
   user-facing, actionable errors, not crashes and not silent ignores.

### 2.4 Files touched

| File | Change |
|---|---|
| `app/src/main/java/com/huntingdog/core/mesh/QrPinPackCodec.kt` | The whole item lives here: `QrFormat` enum (format IDs + `CURRENT_VERSION` per format), `classify(firstByte)` returning format + version or an error, per-format strict parsers, `KEY_EXCHANGE` / `MAILBOX_PAIRING` / `PIN_PACK` payload encode/decode, and the legacy-prefix dispatch (§2.3 step 5). This is the only file item 2 touches. |

### 2.5 Acceptance criteria

- [ ] First byte `0b000_00001` classifies as `KEY_EXCHANGE` v1;
  `0b001_00001` as `MAILBOX_PAIRING` v1; `0b010_00001` as `PIN_PACK` v1.
- [ ] Version 0 on any format → `VERSION_TOO_OLD`; version 2 →
  `VERSION_TOO_NEW`; reserved format IDs → `UNKNOWN_FORMAT`.
- [ ] Trailing bytes, empty payload, short commitment (≠ 32 bytes), and
  length-prefix mismatch all → `MALFORMED_QR` with no partial state.
- [ ] Legacy `HDM1.` and `HDTRUST1.` strings still decode via the legacy
  path and are never fed to the classifier.
- [ ] A `KEY_EXCHANGE` payload whose transport descriptor was tampered
  with fails the item-1 commitment check (cross-item criterion).

### 2.6 Test plan

- **Unit:** exhaustive first-byte table test — all 8 format IDs ×
  versions 0, 1, 2, 31 assert the expected classification or error.
- **Unit:** round-trip encode/decode for each of the three formats;
  mutation tests (flip each structural byte in turn) assert
  `MALFORMED_QR`.
- **Unit:** legacy-prefix dispatch — `HDM1.` / `HDTRUST1.` inputs take
  the legacy path; a classified payload whose first byte happens to be
  ASCII is not misrouted.
- **UI/manual:** scan a v2 (too-new) code on a v1 build; confirm the
  "update this device" message appears (not a crash, not a silent no-op).

---

## 3. Mailbox store-and-forward (pattern 6C)

### 3.1 Goal

Deliver queued pins/tracks to a peer that is out of range now and in range
later, without a server and without ever marking something delivered that
wasn't. Today the mesh is live-or-nothing: if the peer isn't reachable,
the data waits in the sender's outbox with no defined handoff.

### 3.2 Source pattern (Briar 6C, ideas-only)

Briar's mailbox: pair from a `briar-mailbox://` QR payload, keep a single
pairing task (a second start returns the running one), negotiate versions,
record success/failure with timestamps, wipe server-side on unpair. The
key discipline, in `MailboxOutgoingSession`, is **deferred bookkeeping**:
messages and acks are written into the upload file, but the DB is only
marked sent/acked **after the file uploads successfully** — the session
holds the IDs in memory until then — and capacity is computed from
remaining bytes, capped per record.

### 3.3 Behavior

1. **Mailbox host role (HuntingDog adaptation — no server exists).** A
   mailbox is hosted on a *device*, not a server: any paired peer can act
   as a mailbox host for its peers (the natural host is a device that
   stays in camp / in the vehicle while others range out). Pairing a
   mailbox means: the future recipient scans the host's `MAILBOX_PAIRING`
   QR (format ID 1, §2), which carries the host's identity, the mailbox
   address, and a pairing secret. **Open decision for Glenn (see §6):**
   whether every device may host, or hosting is a per-device opt-in role
   with a visible "Mailbox host" toggle. The spec assumes opt-in hosting;
   the builder must not ship always-on hosting.
2. **Pairing discipline.** One pairing task per mailbox at a time: a
   second pairing attempt while one is running returns the running task
   (no duplicate pairings, no duplicate mailboxes for the same host).
   Pairing negotiates a mailbox protocol version and records
   success/failure with timestamps. Unpairing wipes the mailbox contents
   on the host and deletes the pairing on the client.
3. **Upload = one batch file.** Queued items (pins, tracks, packets) for
   an offline peer are serialized into a single upload batch file (signed
   packets, same `MantlePacketCodec` envelope). The batch is uploaded to
   the mailbox host over the live transport when the host is reachable.
4. **Deferred marking (the hard rule).** The sender's DB is marked
   sent/acked **only after the batch file uploads successfully**. Until
   then, the IDs of the included items live only in the in-memory session
   record. If the upload fails, is interrupted, or the app dies mid-way,
   the items stay `QUEUED` and are re-batched on the next attempt. There
   is no code path that marks an item sent before its batch is confirmed
   uploaded — audit for this in review.
5. **Capacity-bounded ack records.** Ack records are bounded by the
   remaining bytes of the batch: `maxAckIds = (remainingBytes -
   RECORD_HEADER_BYTES) / MESSAGE_ID_LENGTH`, capped at a
   `MAX_MESSAGE_IDS` per record. A batch that cannot fit all pending acks
   splits across records; it never truncates silently.
6. **Download + delivery.** When the recipient next reaches the host, it
   downloads its batches, verifies signatures, applies the pins/tracks
   to the vault, and returns ack records; the host deletes delivered
   batches only after receiving the ack. A batch is never deleted
   un-acked.
7. **Retention bounds.** A mailbox holds at most `MAX_BATCHES = 50`
   batches per recipient and `MAX_MAILBOX_BYTES = 64 MiB` total; the
   oldest undelivered batch is dropped first, and the drop is recorded
   (recipient sees "N batches expired before delivery" on next sync).
   These numbers are defaults the builder may tune only with a reason
   recorded in the PR.

### 3.4 Files touched

| File | Change |
|---|---|
| `app/src/main/java/com/huntingdog/core/mesh/AndroidMeshTransport.kt` | Mailbox session management: pairing task (single-flight), batch upload/download over the live transport, deferred-marking session record (IDs held in memory until upload success), capacity-bounded ack record construction, unpair wipe. |
| `app/src/main/java/com/huntingdog/data/vault/VaultDatabase.kt` | New Room tables: `mailbox_pairings` (host peer, pairing secret ref, protocol version, paired/failure timestamps), `mailbox_outbox` (queued item → batch, state `QUEUED / UPLOADING / SENT / ACKED`, never `SENT` before upload success), `mailbox_batches` (host-side stored batches, recipient, size, ack state). Migration. Queued items reference existing vault pin/track rows; no duplication of pin data. |
| `app/src/main/java/com/huntingdog/core/mesh/QrPinPackCodec.kt` | `MAILBOX_PAIRING` payload (format ID 1): host identity + mailbox address + pairing secret, strict-parsed per item 2. |

### 3.5 Acceptance criteria

- [ ] Pairing a mailbox from its QR works; a second concurrent pairing
  attempt returns the running task instead of creating a second pairing.
- [ ] An item queued for an offline peer is delivered after the peer
  comes back in range via the host, with signatures verified.
- [ ] **Kill test:** the app is killed mid-upload; on restart every item
  in the interrupted batch is still `QUEUED`, none is `SENT`, and the
  batch is re-attempted.
- [ ] Upload failure (host drops mid-transfer) leaves all items
  `QUEUED`.
- [ ] Ack records never exceed the capacity formula; oversized ack sets
  split across records.
- [ ] Unpair wipes the host-side mailbox and deletes the client pairing.
- [ ] Mailbox bounds hold: 51st batch drops the oldest, with the drop
  recorded and surfaced to the recipient.

### 3.6 Test plan

- **Unit (transport, fake host):** deferred-marking rule — assert DB
  state after each of: upload success (→ `SENT`), upload failure
  (→ `QUEUED`), process-death simulation between file-write and
  mark (→ `QUEUED`). Capacity formula unit tests at boundary byte
  counts.
- **Unit (Room):** migrations apply cleanly from the base schema;
  `mailbox_outbox` state machine has no transition into `SENT` except
  from a confirmed upload.
- **Integration (three devices / emulators: sender, host, recipient):**
  sender out of range of recipient, in range of host → upload → sender
  leaves → recipient arrives → download → ack → host deletes batch.
  Verify end-to-end content equality (pins identical, signatures valid).
- **Manual:** kill the app mid-upload (large batch, slow link) and
  confirm the kill test criterion above.

---

## 4. Per-peer sync state + `waitForSync(peer, abortSignal)`; Noise-authenticated TCP as the Wi-Fi-LAN leg (pattern 4A)

### 4.1 Goal

Know, per peer, whether that peer has everything we have (and vice
versa), and be able to wait for it — so the UI can say "synced with
Kamal" instead of guessing, and so a share/export flow can block until
the peer is actually caught up. Today the transport moves packets but
tracks no per-peer sync state and offers no wait primitive. The Wi-Fi-LAN
leg also gives the mesh a high-bandwidth path beside BLE when both
devices are on the same subnet.

### 4.2 Source pattern (CoMapeo 4A, core MIT design-reusable)

CoMapeo core's sync API (`src/sync/sync-api.js`, 878 lines, MIT): each
device runs a TCP server authenticated with a Noise handshake; peers sync
append-only logs directly, no server. The API tracks sync state per peer
and per namespace, waits for a peer to catch up with an abort signal, and
validates a peer's role/cores before adding it. Three semantics are
carried over as design (not code):
- `waitForSync` options: a timeout, `errorOnNoPeers` (fail fast if no
  peer ever appears), and an initial-peer wait — with the validation that
  the initial wait may not exceed the timeout.
- **Vacuous-sync guard:** "synced" is vacuously true with no peers, so
  losing all peers mid-wait must *reject* (peer-disconnected), never
  resolve as synced.
- **Unthrottled vs throttled state:** the per-peer wait subscribes to the
  unthrottled state-change event, not a throttled/coalesced one — a peer
  can reach fully-synced and disconnect before a throttled emission
  fires, and the wait must not miss that window. On abort, re-check the
  live state once before rejecting, so an abort that lands exactly at
  sync still resolves.
- Transport shape from `src/discovery/local-discovery.js` (336 lines,
  MIT): TCP server with keepalive (30 s initial delay), Nagle off,
  every connection wrapped in a Noise-authenticated stream, identity
  keypair, per-connection map keyed by peer.

### 4.3 Behavior

1. **Per-peer sync state.** The transport keeps, per connected peer, a
   `PeerSyncState`: peer ID, the set of namespaces (pin vault, tracks,
   mailbox — the sync units HuntingDog already has) with each side's
   latest sequence/version per namespace, and a derived status
   `SYNCED / BEHIND / AHEAD / DIVERGED / UNKNOWN`. State updates on
   every real state change (unthrottled) and is exposed as an observable
   the UI can bind to. A peer's role is validated before its state is
   trusted (a peer with no vault role contributes no sync state).
2. **`waitForSync(peer, abortSignal)` primitive.** Signature, Kotlin
   idiom of the JS original:
   `suspend fun waitForSync(peerId: PeerId, namespaces: Set<Namespace>, abortSignal: AbortSignal)` — resolves when the named peer is synced
   for all named namespaces; rejects with `AbortSignal.reason` on abort
   (after one final live-state re-check, per §4.2); rejects with
   `PeerDisconnected` if all peers are lost mid-wait (vacuous-sync
   guard); resolves immediately if already synced. A whole-mesh variant,
   `waitForSync(namespaces, timeoutMs, errorOnNoPeers, initialPeerWaitMs)`,
   mirrors the core API: `initialPeerWaitMs` must not exceed `timeoutMs`
   (validated, throws on misconfiguration).
3. **Noise-authenticated TCP (Wi-Fi-LAN leg).** Beside BLE, the transport
   runs a TCP server on the LAN, authenticated with a Noise handshake
   (Noise XX pattern, static keys from `MeshIdentityStore`; the exact
   Noise protocol name and prologue are builder decisions, recorded in
   the build PR — the spec requires XX with mutual static-key
   authentication and forbids unauthenticated or PSK-only modes).
   Parameters carried over as design: TCP keepalive with 30 s initial
   delay, Nagle off (`TCP_NODELAY`), one authenticated connection object
   per peer in a map keyed by peer ID, duplicate-connection
   deduplication (second connection from the same peer reuses or
   replaces the first deterministically — never two live connections to
   one peer). The LAN leg carries the same signed packets as BLE
   (`MantlePacketCodec` envelopes); the transport, not the packet layer,
   chooses the leg. No internet is involved: the server binds to the
   LAN interface only.
4. **Sync units.** The namespaces are HuntingDog's own: vault pins,
   tracks, mailbox batches (§3). The builder defines a per-namespace
   version vector (latest sequence number + hash of the head) — the
   *design* of the vector is the builder's, but it must be a
   monotonic, comparable value per namespace, not a wall-clock timestamp.
5. **Disconnect handling.** On peer disconnect, that peer's sync state
   becomes `UNKNOWN` (not `SYNCED`, not `BEHIND`); any in-flight
   `waitForSync` for that peer re-checks live state and rejects unless
   the peer re-syncs before the abort/timeout.

### 4.4 Files touched

| File | Change |
|---|---|
| `app/src/main/java/com/huntingdog/core/mesh/AndroidMeshTransport.kt` | `PeerSyncState` store (per-peer, per-namespace), the unthrottled state-change event source, `waitForSync(peer, abortSignal)` + the whole-mesh variant, the Noise-authenticated TCP server (LAN leg), connection map keyed by peer ID, leg selection between BLE / Wi-Fi Direct / TCP-LAN. |
| `app/src/main/java/com/huntingdog/core/mesh/MantlePacketCodec.kt` | New packet types: `SYNC_STATE` (per-namespace version vector advertisement) and `SYNC_REQUEST` (ask a peer for what we're missing). Envelopes unchanged; signing unchanged. |

### 4.5 Acceptance criteria

- [ ] After two devices exchange their full vaults over any leg, each
  reports the other `SYNCED` for the vault namespace.
- [ ] `waitForSync(peer, abortSignal)` resolves when the peer catches
  up, resolves immediately if already synced, and rejects (not hangs)
  on abort and on peer disconnect.
- [ ] Losing all peers mid-wait rejects with peer-disconnected — it
  never resolves as "synced" with zero peers (vacuous-sync guard).
- [ ] A peer that syncs and disconnects inside one throttled-UI tick is
  still observed as synced by the wait (unthrottled event criterion).
- [ ] Noise TCP leg: an unauthenticated TCP connection is rejected
  before any packet is processed; a second connection from the same
  peer does not create a duplicate live connection; keepalive 30 s and
  Nagle-off are set on the socket.
- [ ] `initialPeerWaitMs > timeoutMs` is rejected at call time.

### 4.6 Test plan

- **Unit (sync state):** version-vector comparison table (behind /
  ahead / synced / diverged) across namespaces; role validation rejects
  a peer with no vault role.
- **Unit (`waitForSync`, fake peers):** already-synced resolves
  immediately; peer catches up → resolves; abort before sync → rejects
  with the abort reason; abort landing exactly at sync → resolves
  (final live-state re-check); all peers lost mid-wait → rejects
  peer-disconnected; `errorOnNoPeers` with no peer in the initial
  window → rejects; `initialPeerWaitMs > timeoutMs` → throws.
- **Integration (two devices, same Wi-Fi):** full vault sync over the
  Noise TCP leg; then disable Wi-Fi and confirm the BLE leg still syncs;
  unauthenticated TCP probe (raw socket, no Noise handshake) is
  rejected with no packets processed.
- **Manual:** UI shows per-peer sync status live while a large pin set
  transfers; status flips to `SYNCED` only when the transfer actually
  completes.

---

## 5. mDNS/Zeroconf discovery lifecycle (pattern 4B)

### 5.1 Goal

Find nearby HuntingDog devices on the same Wi-Fi subnet with no pairing
step, without draining battery, wedging the discovery state machine, or
advertising the user when the app isn't in use. Today discovery is
BLE / Wi-Fi Direct only; there is no Wi-Fi-LAN leg.

### 5.2 Source pattern (CoMapeo 4B, shell GPL-3.0, ideas-only)

CoMapeo's `LocalDiscoveryContext` (452 lines, GPL-3.0): publishes and
browses a `_comapeo._tcp.local.` service, but only while the app is
foregrounded and on Wi-Fi; restarts discovery when the SSID or the
device IP changes; stops advertising on backgrounding — while
deliberately **never stopping the discovery server if peers are
connected**, because closing it is non-cancellable and would wedge the
state machine. Wi-Fi polled every 2 s; presence of an IP address (not
`isConnected`, which requires internet) is the "on a local network"
test; `0.0.0.0` means unassigned. Stop is bounded by a 1 s timeout.
Name-conflict handling: NSD appends ` (1)` to a colliding published
name, so the name is stripped at the first non-hex character before
connecting — the service name *is* the peer name.

### 5.3 Behavior

1. **Service identity.** Service type `_huntingdog._tcp.local.`
   (HuntingDog's own; the CoMapeo type is theirs, not reused). The
   published service name is the device's peer ID in hex — the service
   name *is* the peer name, so a resolved service identifies the peer
   with no extra lookup. Port is the Noise TCP server port from item 4.
2. **Foreground-only.** Publish + browse run only while the app is
   foregrounded. On backgrounding: stop advertising (unpublish) and stop
   browsing. Discovery state is exposed as an observable so the UI can
   show "discovering on Wi-Fi" honestly.
3. **Restart on network change.** Wi-Fi state is polled every 2 s
   (same interval as the source design). If the SSID or the device IP
   changes, tear down publish/browse and start them again against the
   new network. If the device leaves Wi-Fi, stop discovery entirely
   until it returns.
4. **On-network test.** Presence of an assigned IP address is the
   "on a local network" test — **not** `isConnected` (which requires
   internet access and is false on an offline field hotspot, exactly
   where this matters). `0.0.0.0` means unassigned: not on a network.
5. **Bounded stop.** Stopping discovery is bounded by a 1 s timeout
   (`DISCOVERY_STOP_TIMEOUT_MS = 1000`). A stop that exceeds it is
   abandoned and logged, never allowed to block the state machine or
   the UI thread. Publish failures are logged/reported, never fatal to
   the state machine.
6. **Never close the server under live peers.** Stopping *discovery*
   (publish/browse) must never close the Noise TCP *server* (item 4)
   while peers are connected: closing it is non-cancellable and would
   wedge the state machine and drop live syncs. The server lives and
   dies with the transport's connection set, not with the discovery
   lifecycle. Discovery stop and server stop are separate operations
   with separate guards; review must confirm no code path couples them.
7. **Name-conflict strip.** NSD appends ` (1)` (etc.) to a colliding
   published name. Before connecting, strip everything from the first
   non-hex character of the resolved service name — the remainder is
   the peer ID. A name that yields no valid peer ID after stripping is
   ignored, not connected to.
8. **Resolved → connect.** On service resolved, hand the peer (ID +
   address + port) to the transport's connect path (item 4's TCP leg).
   Duplicate resolutions of the same peer are deduplicated; a peer
   already connected over any leg is not re-connected over LAN.

### 5.4 Files touched

| File | Change |
|---|---|
| `app/src/main/java/com/huntingdog/core/mesh/AndroidMeshTransport.kt` | The whole item lives here (plus its lifecycle owner): mDNS publish/browse via Android NSD (`NsdManager`), foreground/background gating, 2 s Wi-Fi poll (SSID + IP), restart-on-change, 1 s bounded stop, the never-close-server-under-live-peers guard, the name-conflict strip, resolved→connect handoff to the item-4 TCP leg, deduplication against already-connected peers. No new file is required; if the builder splits discovery into its own class, it must live in `core/mesh/` and remain owned by the transport's lifecycle. |

### 5.5 Acceptance criteria

- [ ] Two devices on the same subnet discover each other with the app
  foregrounded, no pairing step, and connect over the item-4 TCP leg.
- [ ] Backgrounding the app stops advertising and browsing within the
  1 s bound; foregrounding resumes them.
- [ ] Changing SSID or IP restarts discovery (new publish/browse cycle,
  no stale entries from the old network).
- [ ] Discovery works on a Wi-Fi network with no internet (offline
  hotspot): IP-presence test passes where `isConnected` would fail.
- [ ] Stopping discovery while peers are connected does not close the
  TCP server and does not drop live syncs.
- [ ] A stop that hangs is abandoned at 1 s and logged; the app stays
  responsive.
- [ ] A colliding service name (`<peerId> (1)`) connects to the right
  peer; a name yielding no valid peer ID is ignored.
- [ ] No discovery traffic (publish/browse) occurs while backgrounded
  (verified by packet observation or NSD state assertions in test).

### 5.6 Test plan

- **Unit (fake NSD + fake Wi-Fi):** lifecycle state machine — foreground
  → publish/browse on; background → off within 1 s; SSID change →
  restart; IP `0.0.0.0` → off; IP assigned → on; stop timeout →
  abandoned + logged; name-strip table (`"<hex> (1)"` → `"<hex>"`,
  garbage → ignored).
- **Unit:** never-close-server guard — stop discovery with a live peer
  connected; assert the TCP server is still listening and the sync
  continues.
- **Integration (two devices, same subnet):** discover + connect +
  sync; then move one device to a different SSID and confirm the stale
  entry disappears and no connection is attempted to the old address.
- **Integration (offline hotspot):** phone hotspot with no internet;
  confirm discovery + sync still work.
- **Manual:** background the app mid-sync; confirm the sync completes
  (server kept alive) while advertising stops.

---

## 6. Build order, non-goals, open decisions

### Build order

1. Items 1 + 2 together (`QrPinPackCodec.kt` first, then the transport
   session in `AndroidMeshTransport.kt` + packet types in
   `MantlePacketCodec.kt`). Item 2's classifier is the precondition for
   item 1's QR format and item 3's pairing format.
2. Item 3 (mailbox), on top of items 1–2.
3. Item 4 (per-peer sync state + Noise TCP leg), on top of items 1–2.
4. Item 5 (mDNS discovery), on top of item 4 — it has no meaning without
   the TCP leg to connect to.

### Non-goals (explicitly out of this spec)

- Transport key rotation and reorder windows (Briar pattern 6D) — named
  as future hardening, not designed here.
- Mesh-route visualization / traceroute (Meshtastic pattern 1D) — a
  separate spec.
- Any server, relay, cloud mailbox, or account. The mailbox host is a
  peer device (§3.3 step 1).
- Changes to the legacy `HDM1.` / `HDTRUST1.` formats (frozen, §2.3
  step 5).
- UI design beyond the error strings and status values named in the
  acceptance criteria; the builder proposes UI in the build PR.

### Open decisions for Glenn (do not guess)

1. **Mailbox hosting:** may every device host a mailbox, or is hosting a
   per-device opt-in role with a visible toggle? Spec assumes opt-in;
   Glenn's call before the item-3 build.
2. **Noise protocol name / prologue** for the item-4 TCP leg (spec
   requires Noise XX with mutual static-key auth; the exact protocol
   string is the builder's to record in the build PR).
3. **Mailbox retention numbers** (`MAX_BATCHES = 50`,
   `MAX_MAILBOX_BYTES = 64 MiB`) are defaults; Glenn may tune them.
4. **Single-scan trust strength:** the spec marks single-scan trust
   `oneWayVerified = true` and requires the UI to say so; whether
   single-scan trust may grant the full `TRUSTED_MESH` pin visibility
   or only a restricted subset is Glenn's call before the item-1 build.

## 7. Sources consulted (no source pasted)

- Briar, `bramble-core`, patterns 6A–6D — `KeyAgreementProtocol.java`
  (186 lines), `PayloadEncoderImpl.java` (50), `PayloadParserImpl.java`
  (87), `QrCodeClassifierImpl.java` (42), `MailboxManagerImpl.java`
  (180), `MailboxOutgoingSession.java` (125); tag `release-1.5.24`,
  last activity 2026-12-03. GPL-3.0-or-later, ideas-only.
- CoMapeo core (`digidem/comapeo-core`, `main` `e49475d`, package
  8.0.1) — `src/sync/sync-api.js` (878 lines), `src/discovery/
  local-discovery.js` (336 lines), `src/invite/invite-urls.js`,
  `src/invite/invite-state-machine.js`; `LICENSE.md` MIT, read in full.
  Design reusable; code is JavaScript, port designs only.
- CoMapeo mobile shell (`digidem/comapeo-mobile`, `develop` `2b8493e`,
  v14.2, 3 Dec 2026) — `src/contexts/LocalDiscoveryContext.tsx`
  (452 lines), `src/hooks/useLocalPeers.ts` (94 lines); GPL-3.0,
  ideas-only.
- Pass-2 report and worker notes: `rea-pass-2-2026-12-07.md`,
  `pass2-workers/briar-plus.md`, `pass2-workers/comapeo-qfield.md`.
- HuntingDog base verified live via the GitHub API at
  `5789185a01217e956a053bdd0175a1fc16a999c1`: `QrPinPackCodec.kt`
  (96 lines, `HDM1.` / `HDTRUST1.` text formats, no format/version
  byte); `docs/rea/` does not exist at base — this spec creates
  `docs/rea/specs/`.
