# Mesh forward secrecy: accepted risk + queued Mantle fix

- **Status:** DECISION — accepted risk, fix QUEUED (not commissioned now)
- **Decided by:** Glenn, 9 Dec 2026 ~06:54 CST
- **Verified against:** HuntingDog main `c8ea8f06` (code read only; no app run, no CI run)
- **Scope:** `app/src/main/java/com/huntingdog/core/mesh/` — the Mantle mesh packet path

## Decision

Glenn chose **"Accept + document for now, queue the Mantle fix"** over
commissioning the Mantle change now.

That means:

1. The risk below is **accepted as it stands** until the queued fix lands.
2. The fix is **queued for the Sovereign Mantle agent (Opus)** — it is not
   commissioned now, and no Mantle work is authorized by this document.
3. **HuntingDog must not implement the fix locally.** The mesh wire protocol
   lives in Mantle; a HuntingDog-side reimplementation would fork the protocol
   and break interop with every other Mantle peer.

This PR is docs-only. No HuntingDog code changes.

## Finding (verified live on main `c8ea8f06`)

### The key is static-static ECDH on the long-term identity seed

- `MeshIdentity` holds two long-term 32-byte seeds, `ed25519Seed` and
  `x25519Seed`, generated once at first run and stored; there is no rotation,
  rekey, or regeneration path
  (`app/src/main/java/com/huntingdog/core/mesh/MeshIdentityStore.kt:74-85`,
  `:91-128`, `:218-226` — `generate()`, `create()`, `loadOrCreate()`).
- Packet encryption derives its key from the long-term X25519 seed on both
  sides:
  - Encode: `deriveKey(sender.agree(recipient.x25519PublicKey), header)`
    (`app/src/main/java/com/huntingdog/core/mesh/MantlePacketCodec.kt:145`).
  - Decode: `deriveKey(recipient.agree(sender.x25519PublicKey), header)`
    (`MantlePacketCodec.kt:179`).
  - `agree()` is `X25519Agreement` initialised with the long-term private
    seed (`MeshIdentityStore.kt:194-199`). These are the only two `agree()`
    call sites in the repo's mesh path.
- `deriveKey()` (`MantlePacketCodec.kt:411-440`) is HKDF-style: the salt is
  `SHA-256("huntingdog.mantle.v1" || packetId || senderPeerId ||
  recipientPeerId || packetType)`, and the output key is
  `HMAC(PRK, "HuntingDog Mantle AES-256-GCM v1" || 0x01)`.

### Why the per-packet salt does not save it

The derived key *does* differ per packet, because `packetId` (a random UUID)
is hashed into the salt. But every salt input other than the shared secret is
a **public header field** — `packetId`, both peer IDs, and the packet type are
transmitted in cleartext in the envelope. So an attacker who (a) captures
mesh traffic and (b) later compromises one peer's long-term identity seed can
recompute the shared secret once, then re-derive **every past packet key**
from the cleartext headers. That is the forward-secrecy failure: compromise
of the long-term key retroactively decrypts all captured traffic between that
pair.

### What was checked and not found

- A repo-wide grep of the mesh package (8 files:
  `MantlePacketCodec.kt`, `MeshIdentityStore.kt`, `MantleMeshTransport.kt`,
  `AndroidMeshTransport.kt`, `MeshInvite.kt`, `PendingMeshPack.kt`,
  `QrPinPackCodec.kt`, `CanonicalCbor.kt`, `MeshPermissionPolicy.kt`)
  returns **zero** occurrences of `ephemeral`, `rekey`, `rotate`,
  `handshake`, or `session`. There is no session, handshake, ephemeral-key,
  or rekey mechanism anywhere in the mesh package.
- `AndroidMeshTransport` does no cryptography of its own: it moves
  already-encrypted `SignedMeshPacket`s (`sendEncrypted`,
  `AndroidMeshTransport.kt:577`). The BLE "advertised key" is a peer-binding
  key for transport addressing, not a packet key. `MantlePacketCodec` is the
  only packet-encryption path.

## Risk as accepted

- **What is at risk:** confidentiality of past captured mesh traffic if a
  peer's long-term identity seed is later compromised. Everything routed
  through `MantlePacketCodec.encode()` is in scope — pin shares, text
  messages, SOS beacons, stand status, pin deletes (see `encodePayload()`).
- **What is NOT affected by this finding:**
  - Authentication: Ed25519 signatures still authenticate packets; forging
    requires the signing seed, which is a separate compromise from the
    encryption seed only in the sense that both seeds live in the same
    identity — a full identity compromise forges too, but this finding is
    about retroactive *decryption*, not forgery.
  - Per-packet AES-GCM nonces still prevent key/nonce reuse while the keys
    are uncompromised; the replay guard is unaffected.
  - Vault-at-rest encryption is unaffected (different keys, different path).
  - BLE advertised-key peer binding is unaffected.
- **Exposure notes:** mesh traffic is short-range (BLE / Wi-Fi Direct /
  LoRa / QR), so capture requires proximity or a compromised relay peer.
  That bounds the exposure; it does not remove it.

## Fix design (queued — for the Mantle agent, not this repo)

The proper fix is **ephemeral X25519 per session/handshake, signed by the
Ed25519 identity key**:

1. Each session/handshake generates a fresh ephemeral X25519 keypair.
2. The ephemeral public key is signed with the sender's long-term Ed25519
   identity key, so the peer can authenticate it as coming from the paired
   identity.
3. The session key is derived from ephemeral–ephemeral agreement (both sides
   contribute fresh ephemeral keys), so the long-term keys are used only for
   authentication and never for encryption.
4. Session keys are rotated/rekeyed on a schedule the Mantle agent defines;
   old session keys are zeroed on rotation (the codebase already zeroes
   derived keys and shared secrets — see the P3-d comments in
   `MantlePacketCodec.kt` — and the fix should keep that discipline).
5. This needs a wire change: a handshake packet type and an envelope version
   bump (current `VERSION = 1`), plus an upgrade/interop path for v1 peers.

**Open design question for the Mantle agent (not decided here):** the
`QR_OFFLINE` bearer cannot do an interactive handshake. The fix needs a
pre-key or one-way ephemeral design for offline/QR exchange, or an explicit
decision that QR-exchanged packets keep the v1 scheme with the risk
documented.

## Queue

- **Owner:** Sovereign Mantle agent (Opus). Mantle is Opus-only under a
  standing boundary; this document does not authorize, commission, or
  schedule Mantle work, and no Mantle repo was touched to produce it.
- **State:** QUEUED. Glenn's decision was to accept + document for now.
  Commissioning the Mantle change is a separate decision, owed by Glenn.
- **HuntingDog side:** nothing to do except keep this document current. If
  the Mantle fix lands, HuntingDog adopts the new wire version through the
  normal Mantle update path; no local crypto work.

## Acceptance criteria for the queued fix (for the Mantle agent)

1. Compromise of a long-term identity key after the fix must not decrypt
   traffic captured before the compromise.
2. Handshake/ephemeral public keys are signed by the long-term Ed25519
   identity key; unsigned ephemeral keys are rejected.
3. Envelope version bump with a defined upgrade/interop path for v1 peers.
4. QR/offline bearer handling is specified (pre-key, one-way ephemeral, or
   explicit documented exception).
5. Session-key zeroing on rotation, matching the existing P3-d discipline.

## Verification notes / untested

- Verified by reading the code on main `c8ea8f06` only. No app run, no
  device run, no CI run was performed for this document.
- The payload-type list in "Risk as accepted" comes from `encodePayload()`
  in `MantlePacketCodec.kt`; the full set of callers routing through
  `MantlePacketCodec.encode()` was not exhaustively enumerated.
- The exposure assessment (proximity-bounded capture) is reasoning from the
  bearer set, not a measured threat model.
