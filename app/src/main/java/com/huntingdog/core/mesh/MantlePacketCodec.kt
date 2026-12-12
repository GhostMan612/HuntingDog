// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import com.huntingdog.core.entitlement.EntitlementSnapshot
import com.huntingdog.core.entitlement.ProFeature
import com.huntingdog.data.vault.GeofenceModel
import com.huntingdog.data.vault.PinGeofence
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultPolicy
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.round

enum class MantlePacketType { PIN_SHARE, TEXT_MSG, SOS_BEACON, STAND_STATUS, PIN_DELETE }

sealed interface MantlePayload {
    val type: MantlePacketType
}

data class PinSharePayload(val pins: List<VaultPin>) : MantlePayload {
    override val type: MantlePacketType = MantlePacketType.PIN_SHARE
}

data class TextMessagePayload(val text: String) : MantlePayload {
    override val type: MantlePacketType = MantlePacketType.TEXT_MSG
}

data class SosBeaconPayload(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val message: String = "SOS",
    val atUtc: Long
) : MantlePayload {
    override val type: MantlePacketType = MantlePacketType.SOS_BEACON
}

data class StandStatusPayload(val status: String, val expiresAtUtc: Long) : MantlePayload {
    override val type: MantlePacketType = MantlePacketType.STAND_STATUS
}

/**
 * Local-only delete marker (Plan D, A-P2-15). The type exists in the payload
 * vocabulary so a delete can be named, encoded and recognised — but it is
 * NEVER sent and NEVER accepted on the wire in this build: [decodePayload]
 * rejects PIN_DELETE, the mesh_ledger CHECK constraint has no PIN_DELETE
 * arm, and [MantleMeshService] exposes no create/send path for it. Wire
 * propagation of deletes awaits Glenn's CRDT-scope decision (A-P2-16: full
 * HLC/LWW/op-log sync engine vs keep WO-006 as one-shot shares). Until then
 * a delete is local only: the row is tombstoned in this vault and a re-share
 * of the same pin id is dropped on import (see VaultDao.saveReceivedPacket).
 */
data class PinDeletePayload(val pinId: String, val deletedAtUtc: Long) : MantlePayload {
    override val type: MantlePacketType = MantlePacketType.PIN_DELETE
}

data class MantleEnvelopeHeader(
    val version: Int,
    val packetId: String,
    val senderPeerId: String,
    val recipientPeerId: String,
    val packetType: MantlePacketType,
    val createdAtUtc: Long
)

internal data class MantleEnvelope(
    val header: MantleEnvelopeHeader,
    val nonce: ByteArray,
    val ciphertext: ByteArray,
    val signature: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MantleEnvelope) return false
        return header == other.header && nonce.contentEquals(other.nonce) &&
            ciphertext.contentEquals(other.ciphertext) && signature.contentEquals(other.signature)
    }
    override fun hashCode(): Int {
        var result = header.hashCode()
        result = 31 * result + nonce.contentHashCode()
        result = 31 * result + ciphertext.contentHashCode()
        result = 31 * result + signature.contentHashCode()
        return result
    }
}

data class DecodedMantlePacket(val header: MantleEnvelopeHeader, val payload: MantlePayload)

// Plan E (A-P3-15): `MantleAccessPolicy.canReceive()` was deleted here. It
// always returned true, had zero callers, and §9 of
// docs/RELEASE_AUDIT_v0_1_0.md falsely claimed WO-009 had deleted it. Receiving
// is ungated by design (Free can receive and verify packets); only sending
// requires the Pro feature. See the §9 Plan E correction note in that doc for
// the zero-ref grep table re-run at 3602a6e.
object MantleAccessPolicy {
    fun canSend(snapshot: EntitlementSnapshot): Boolean =
        snapshot.hasAccess(ProFeature.SOVEREIGN_MANTLE_MESH_SYNC)
}

object MantlePacketCodec {
    const val VERSION = 1
    const val MAX_PACKET_BYTES = CanonicalCbor.MAX_PACKET_BYTES

    fun encodePinShare(
        pins: List<VaultPin>,
        sender: MeshIdentity,
        recipient: PeerTrust,
        packetId: String = UUID.randomUUID().toString(),
        createdAtUtc: Long = System.currentTimeMillis(),
        nonce: ByteArray = randomNonce()
    ): ByteArray {
        val exported = VaultPolicy.meshExport(pins)
        require(exported.size == pins.size && exported == pins) {
            "PIN_SHARE may contain only TRUSTED_MESH or EXPORTABLE pins; secret and private pins are rejected"
        }
        return encode(PinSharePayload(pins), sender, recipient, packetId, createdAtUtc, nonce)
    }

    fun encode(
        payload: MantlePayload,
        sender: MeshIdentity,
        recipient: PeerTrust,
        packetId: String = UUID.randomUUID().toString(),
        createdAtUtc: Long = System.currentTimeMillis(),
        nonce: ByteArray = randomNonce()
    ): ByteArray {
        require(nonce.size == 12) { "AES-GCM nonce must be 12 bytes" }
        require(createdAtUtc >= 0)
        val canonicalPacketId = canonicalPacketId(packetId)
        val header = MantleEnvelopeHeader(
            VERSION,
            canonicalPacketId,
            sender.peerId,
            recipient.peerId,
            payload.type,
            createdAtUtc
        )
        val plaintext = encodePayload(payload)
        val key = deriveKey(sender.agree(recipient.x25519PublicKey), header)
        // P3-d: the derived key is zeroed in finally, mirroring decode().
        // Previously fill(0) ran only on the success path, so a cipher
        // failure inside aesEncrypt left the key in memory.
        val ciphertext = try {
            aesEncrypt(key, nonce, aad(header), plaintext)
        } finally {
            key.fill(0)
        }
        val signature = sender.sign(signingInput(header, nonce, ciphertext))
        val envelope = MantleEnvelope(header, nonce.copyOf(), ciphertext, signature)
        return encodeEnvelope(envelope).also { require(it.size <= MAX_PACKET_BYTES) { "Mesh packet exceeds 64 KiB" } }
    }

    // A-P3-29: the replay guard defaults ON (fail-closed). The old default
    // `{ false }` silently accepted replays for any caller that forgot the
    // check; the production receive path (MeshPacketGateway.receive) and the
    // ledger read-back both already pass an explicit check, so only a caller
    // with genuinely no ledger to consult may pass `{ false }`.
    fun decode(
        bytes: ByteArray,
        recipient: MeshIdentity,
        trustedPeers: Map<String, PeerTrust>,
        isReplay: (String) -> Boolean = { true }
    ): DecodedMantlePacket {
        val envelope = decodeEnvelope(bytes)
        val header = envelope.header
        require(header.recipientPeerId == recipient.peerId) { "Mesh packet is addressed to another peer" }
        val sender = trustedPeers[header.senderPeerId]
            ?: throw IllegalArgumentException("Mesh packet sender is not a paired peer")
        require(MeshKeyMaterial.verify(sender.ed25519PublicKey, signingInput(header, envelope.nonce, envelope.ciphertext), envelope.signature)) {
            "Mesh packet signature is invalid"
        }
        require(!isReplay(header.packetId)) { "Mesh packet replay rejected" }
        val key = deriveKey(recipient.agree(sender.x25519PublicKey), header)
        val plaintext = try {
            aesDecrypt(key, envelope.nonce, aad(header), envelope.ciphertext)
        } finally {
            key.fill(0)
        }
        return DecodedMantlePacket(header, decodePayload(header.packetType, plaintext))
    }

    internal fun decodeHeader(bytes: ByteArray): MantleEnvelope = decodeEnvelope(bytes)

    internal fun encodePayload(payload: MantlePayload): ByteArray {
        val encoded = when (payload) {
            is PinSharePayload -> {
                val exported = VaultPolicy.meshExport(payload.pins)
                require(exported == payload.pins) { "PIN_SHARE contains a secret or private pin" }
                require(payload.pins.all { it.id.isNotBlank() } && payload.pins.map { it.id }.distinct().size == payload.pins.size)
                CborMap(listOf(
                    "t" to CborText("pin_share"),
                    "pins" to CborArray(payload.pins.map(::encodePin))
                ))
            }
            is TextMessagePayload -> {
                require(payload.text.isNotBlank() && payload.text.toByteArray(Charsets.UTF_8).size <= 8192)
                CborMap(listOf("t" to CborText("text_msg"), "text" to CborText(payload.text)))
            }
            is SosBeaconPayload -> {
                require((payload.latitude == null) == (payload.longitude == null)) { "SOS coordinates must be both present or both absent" }
                require(payload.atUtc >= 0 && payload.message.length <= 512)
                if (payload.latitude != null) {
                    require(payload.latitude.isFinite() && payload.latitude in -90.0..90.0)
                    require(payload.longitude!!.isFinite() && payload.longitude in -180.0..180.0)
                }
                CborMap(listOf<Pair<String, CborValue>>(
                    "t" to CborText("sos_beacon"),
                    "lat" to (payload.latitude?.let { CanonicalCbor.signed(scale(it, 10_000_000)) } ?: CborNull),
                    "lon" to (payload.longitude?.let { CanonicalCbor.signed(scale(it, 10_000_000)) } ?: CborNull),
                    "message" to CborText(payload.message),
                    "at" to CanonicalCbor.signed(payload.atUtc)
                ))
            }
            is StandStatusPayload -> {
                require(payload.status in STAND_STATUSES) { "Unsupported stand status" }
                require(payload.expiresAtUtc >= 0)
                CborMap(listOf(
                    "t" to CborText("stand_status"),
                    "status" to CborText(payload.status),
                    "expires" to CanonicalCbor.signed(payload.expiresAtUtc)
                ))
            }
            is PinDeletePayload -> {
                require(payload.pinId.isNotBlank() && payload.pinId.length <= 128)
                require(payload.deletedAtUtc >= 0)
                CborMap(listOf(
                    "t" to CborText("pin_delete"),
                    "pin" to CborText(payload.pinId),
                    "at" to CanonicalCbor.signed(payload.deletedAtUtc)
                ))
            }
        }
        return CanonicalCbor.encode(encoded).also { require(it.size <= MAX_PACKET_BYTES) }
    }

    internal fun decodePayload(type: MantlePacketType, bytes: ByteArray): MantlePayload {
        val map = CanonicalCbor.asMap(CanonicalCbor.decode(bytes))
        return when (type) {
            MantlePacketType.PIN_SHARE -> {
                requireExactKeys(map, setOf("t", "pins"))
                require(CanonicalCbor.asText(map.getValue("t")) == "pin_share")
                val pins = CanonicalCbor.asArray(map.getValue("pins")).map(::decodePin)
                // Geofence (REA wave 2, item 02): the (0,0) guard — a received
                // (0,0) pin is dropped before it reaches the vault; the rest
                // of the share still decodes.
                val kept = GeofenceModel.dropNullIsland(pins)
                require(kept.map { it.id }.distinct().size == kept.size) { "Duplicate pin in PIN_SHARE" }
                PinSharePayload(kept)
            }
            MantlePacketType.TEXT_MSG -> {
                requireExactKeys(map, setOf("t", "text"))
                require(CanonicalCbor.asText(map.getValue("t")) == "text_msg")
                val text = CanonicalCbor.asText(map.getValue("text"))
                require(text.isNotBlank() && text.toByteArray(Charsets.UTF_8).size <= 8192)
                TextMessagePayload(text)
            }
            MantlePacketType.SOS_BEACON -> {
                requireExactKeys(map, setOf("t", "lat", "lon", "message", "at"))
                require(CanonicalCbor.asText(map.getValue("t")) == "sos_beacon")
                val lat = nullableScaled(map.getValue("lat"), 10_000_000)
                val lon = nullableScaled(map.getValue("lon"), 10_000_000)
                require((lat == null) == (lon == null))
                if (lat != null) {
                    require(lat in -90.0..90.0 && lon!! in -180.0..180.0)
                }
                val message = CanonicalCbor.asText(map.getValue("message"))
                val at = CanonicalCbor.asLong(map.getValue("at"))
                require(message.length <= 512 && at >= 0)
                SosBeaconPayload(lat, lon, message, at)
            }
            MantlePacketType.STAND_STATUS -> {
                requireExactKeys(map, setOf("t", "status", "expires"))
                require(CanonicalCbor.asText(map.getValue("t")) == "stand_status")
                val status = CanonicalCbor.asText(map.getValue("status"))
                val expires = CanonicalCbor.asLong(map.getValue("expires"))
                require(status in STAND_STATUSES && expires >= 0)
                StandStatusPayload(status, expires)
            }
            MantlePacketType.PIN_DELETE -> {
                // Local marker only: a PIN_DELETE arriving on the wire is
                // rejected, not applied. Propagation awaits the CRDT-scope
                // decision (A-P2-16). Fail closed rather than recording a
                // delete no peer asked this build to honour.
                throw IllegalArgumentException("PIN_DELETE is a local-only marker; wire propagation awaits the CRDT-scope decision")
            }
        }
    }

    internal fun encodeEnvelope(envelope: MantleEnvelope): ByteArray {
        val header = envelope.header
        return CanonicalCbor.encode(CborMap(listOf(
            "v" to CanonicalCbor.unsigned(header.version.toLong()),
            "id" to CborText(header.packetId),
            "from" to CborText(header.senderPeerId),
            "to" to CborText(header.recipientPeerId),
            "type" to CborText(header.packetType.name),
            "at" to CanonicalCbor.signed(header.createdAtUtc),
            "nonce" to CborBytes(envelope.nonce),
            "ct" to CborBytes(envelope.ciphertext),
            "sig" to CborBytes(envelope.signature)
        )))
    }

    internal fun decodeEnvelope(bytes: ByteArray): MantleEnvelope {
        require(bytes.size in 1..MAX_PACKET_BYTES) { "Mesh packet is empty or oversized" }
        val map = CanonicalCbor.asMap(CanonicalCbor.decode(bytes))
        requireExactKeys(map, setOf("v", "id", "from", "to", "type", "at", "nonce", "ct", "sig"))
        val version = CanonicalCbor.asLong(map.getValue("v"))
        require(version == VERSION.toLong()) { "Unsupported mesh packet version" }
        val type = runCatching {
            MantlePacketType.valueOf(CanonicalCbor.asText(map.getValue("type")))
        }.getOrElse { throw IllegalArgumentException("Unsupported mesh packet type") }
        val sender = CanonicalCbor.asText(map.getValue("from"))
        val recipient = CanonicalCbor.asText(map.getValue("to"))
        requirePeerId(sender)
        requirePeerId(recipient)
        val created = CanonicalCbor.asLong(map.getValue("at"))
        require(created >= 0)
        val nonce = CanonicalCbor.asBytes(map.getValue("nonce"))
        val ciphertext = CanonicalCbor.asBytes(map.getValue("ct"))
        val signature = CanonicalCbor.asBytes(map.getValue("sig"))
        require(nonce.size == 12 && ciphertext.isNotEmpty() && signature.size == 64) { "Invalid encrypted mesh envelope" }
        val header = MantleEnvelopeHeader(
            VERSION,
            canonicalPacketId(CanonicalCbor.asText(map.getValue("id"))),
            sender,
            recipient,
            type,
            created
        )
        return MantleEnvelope(header, nonce, ciphertext, signature)
    }

    private fun encodePin(pin: VaultPin): CborValue {
        // Use the normalized pin: forStorage coerces a shape-less geofence
        // to null, so the "geofence" key below is written only when a real
        // geofence survives (spec section 4.4 — absent serializes absent).
        val stored = VaultPolicy.forStorage(pin)
        require(stored.type != PinType.SECRET_FISHING_SPOT && stored.visibility != PinVisibility.PRIVATE_VAULT)
        require(stored.id.isNotBlank() && stored.id.length <= 128 && stored.title.isNotBlank() && stored.title.length <= 256)
        require(stored.notes.length <= 4096)
        val pairs = mutableListOf<Pair<String, CborValue>>(
            "id" to CborText(stored.id),
            "type" to CborText(stored.type.name),
            "title" to CborText(stored.title),
            "lat" to CanonicalCbor.signed(scale(stored.lat, 10_000_000)),
            "lon" to CanonicalCbor.signed(scale(stored.lon, 10_000_000)),
            "alt" to (stored.altitudeM?.let { CanonicalCbor.signed(scale(it, 1_000)) } ?: CborNull),
            "bearing" to (stored.facingBearingDeg?.let { CanonicalCbor.signed(scale(it, 100)) } ?: CborNull),
            "vis" to CborText(stored.visibility.name),
            "trap_hours" to (stored.trapCheckIntervalHours?.let { CanonicalCbor.unsigned(it.toLong()) } ?: CborNull),
            "last_checked" to (stored.lastCheckedUtc?.let(CanonicalCbor::signed) ?: CborNull),
            "notes" to CborText(stored.notes),
            "created" to CanonicalCbor.signed(stored.createdAtUtc),
            "updated" to CanonicalCbor.signed(stored.updatedAtUtc)
        )
        // Geofence (REA wave 2, item 02): rides along in the existing
        // PIN_SHARE payload — no new packet type, no new envelope field.
        // The key is present only when the pin has a geofence, so old
        // clients still decode ungeofenced shares, and VERSION stays 1
        // (see the wire-version note in the PR body).
        stored.geofence?.let { pairs += "geofence" to encodeGeofence(it) }
        return CborMap(pairs)
    }

    /**
     * Geofence wire form (REA wave 2, item 02). A map with optional keys:
     * "r" = circle radius in whole metres (unsigned int); "box" = four
     * scaled integers [south, west, north, east] in 1e-7 degrees, the same
     * scale as lat/lon; "enter"/"exit" = unsigned 1 when the notify flag
     * is on, omitted when off (default off). CanonicalCbor has no boolean
     * type, so flags travel as 0/1. Box bounds are stored normalized
     * (south <= north, west <= east).
     */
    private fun encodeGeofence(geofence: PinGeofence): CborValue {
        val normalized = GeofenceModel.normalizeStored(geofence)
            ?: throw IllegalArgumentException("Cannot encode a geofence with no shape")
        val pairs = mutableListOf<Pair<String, CborValue>>()
        normalized.circleRadiusM?.let { pairs += "r" to CanonicalCbor.unsigned(it.toLong()) }
        if (normalized.boxSouth != null && normalized.boxWest != null &&
            normalized.boxNorth != null && normalized.boxEast != null
        ) {
            pairs += "box" to CborArray(listOf(
                CanonicalCbor.signed(scale(normalized.boxSouth, 10_000_000)),
                CanonicalCbor.signed(scale(normalized.boxWest, 10_000_000)),
                CanonicalCbor.signed(scale(normalized.boxNorth, 10_000_000)),
                CanonicalCbor.signed(scale(normalized.boxEast, 10_000_000))
            ))
        }
        if (normalized.notifyEnter) pairs += "enter" to CanonicalCbor.unsigned(1)
        if (normalized.notifyExit) pairs += "exit" to CanonicalCbor.unsigned(1)
        return CborMap(pairs)
    }

    private fun decodeGeofence(value: CborValue): PinGeofence? {
        val map = CanonicalCbor.asMap(value)
        require(map.keys.all { it in setOf("r", "box", "enter", "exit") }) { "Unexpected geofence fields" }
        val radius = map["r"]?.let {
            val raw = CanonicalCbor.asLong(it)
            require(raw >= 0 && raw <= Int.MAX_VALUE) { "Geofence radius out of range" }
            raw.toInt()
        }
        val boxBounds = map["box"]?.let { raw ->
            val parts = CanonicalCbor.asArray(raw)
            require(parts.size == 4) { "Geofence box must have four bounds" }
            parts.map { scaled(it, 10_000_000) }
        }
        val notifyEnter = map["enter"]?.let { flag(it) } ?: false
        val notifyExit = map["exit"]?.let { flag(it) } ?: false
        // Shape-presence, corner normalization and the all-zero-box rule
        // all run in the single decode source — this function only
        // translates wire integers to stored fields.
        return GeofenceModel.normalizeStored(
            PinGeofence(
                circleRadiusM = radius,
                boxSouth = boxBounds?.get(0),
                boxWest = boxBounds?.get(1),
                boxNorth = boxBounds?.get(2),
                boxEast = boxBounds?.get(3),
                notifyEnter = notifyEnter,
                notifyExit = notifyExit
            )
        )
    }

    private fun flag(value: CborValue): Boolean {
        val raw = CanonicalCbor.asLong(value)
        require(raw == 0L || raw == 1L) { "Geofence notify flag must be 0 or 1" }
        return raw == 1L
    }

    private fun decodePin(value: CborValue): VaultPin {
        val map = CanonicalCbor.asMap(value)
        // The pin map is strict, with one optional key: "geofence" is
        // present only when the sender's pin has a geofence, and absent
        // otherwise — so a v1 payload without geofences decodes exactly as
        // before, and VERSION stays 1. (An old client still running the
        // exact-keys check rejects a geofenced share outright, which is
        // fail-closed: a fence is never silently dropped.)
        require(map.keys.containsAll(PIN_KEYS) && map.keys.all { it in PIN_KEYS || it == "geofence" }) {
            "Unexpected CBOR fields"
        }
        val type = runCatching { PinType.valueOf(CanonicalCbor.asText(map.getValue("type"))) }
            .getOrElse { throw IllegalArgumentException("Unsupported pin type") }
        val visibility = runCatching { PinVisibility.valueOf(CanonicalCbor.asText(map.getValue("vis"))) }
            .getOrElse { throw IllegalArgumentException("Unsupported pin visibility") }
        require(type != PinType.SECRET_FISHING_SPOT) { "Secret fishing spots must never enter mesh packets" }
        require(visibility != PinVisibility.PRIVATE_VAULT) { "Private pins must never enter mesh packets" }
        val pin = VaultPin(
            id = CanonicalCbor.asText(map.getValue("id")),
            type = type,
            title = CanonicalCbor.asText(map.getValue("title")),
            lat = scaled(map.getValue("lat"), 10_000_000),
            lon = scaled(map.getValue("lon"), 10_000_000),
            altitudeM = nullableScaled(map.getValue("alt"), 1_000),
            facingBearingDeg = nullableScaled(map.getValue("bearing"), 100),
            visibility = visibility,
            trapCheckIntervalHours = nullableLong(map.getValue("trap_hours"))?.let {
                require(it in 1..720)
                it.toInt()
            },
            lastCheckedUtc = nullableLong(map.getValue("last_checked")),
            notes = CanonicalCbor.asText(map.getValue("notes")),
            createdAtUtc = CanonicalCbor.asLong(map.getValue("created")),
            updatedAtUtc = CanonicalCbor.asLong(map.getValue("updated")),
            // Geofence (REA wave 2, item 02): absent key means no geofence;
            // a present key decodes through the single decode source, so a
            // shape-less or all-zero geofence normalizes to null here.
            geofence = map["geofence"]?.let(::decodeGeofence)
        )
        require(pin.id.isNotBlank() && pin.id.length <= 128 && pin.title.isNotBlank() && pin.title.length <= 256)
        require(pin.notes.length <= 4096)
        return VaultPolicy.forStorage(pin)
    }

    private fun aad(header: MantleEnvelopeHeader): ByteArray = CanonicalCbor.encode(CborMap(listOf(
        "v" to CanonicalCbor.unsigned(header.version.toLong()),
        "id" to CborText(header.packetId),
        "from" to CborText(header.senderPeerId),
        "to" to CborText(header.recipientPeerId),
        "type" to CborText(header.packetType.name),
        "at" to CanonicalCbor.signed(header.createdAtUtc)
    )))

    private fun signingInput(header: MantleEnvelopeHeader, nonce: ByteArray, ciphertext: ByteArray): ByteArray =
        CanonicalCbor.encode(CborMap(listOf(
            "v" to CanonicalCbor.unsigned(header.version.toLong()),
            "id" to CborText(header.packetId),
            "from" to CborText(header.senderPeerId),
            "to" to CborText(header.recipientPeerId),
            "type" to CborText(header.packetType.name),
            "at" to CanonicalCbor.signed(header.createdAtUtc),
            "nonce" to CborBytes(nonce),
            "ct" to CborBytes(ciphertext)
        )))

    private fun deriveKey(sharedSecret: ByteArray, header: MantleEnvelopeHeader): ByteArray {
        // P3-d: the X25519 shared secret is zeroed in finally, on the success
        // path and on every failure path (e.g. a malformed header). This
        // covers both call sites (encode and decode) at once; the secret
        // originates in MeshKeyMaterial.agree() and is retained nowhere else.
        try {
            val packetId = MeshKeyMaterial.unhex(header.packetId.replace("-", ""))
            val saltDigest = MessageDigest.getInstance("SHA-256").apply {
                update("huntingdog.mantle.v1".toByteArray(Charsets.UTF_8))
                update(packetId)
                update(MeshKeyMaterial.unhex(header.senderPeerId))
                update(MeshKeyMaterial.unhex(header.recipientPeerId))
                update(header.packetType.ordinal.toByte())
            }.digest()
            val prk = hmacSha256(saltDigest, sharedSecret)
            val info = "HuntingDog Mantle AES-256-GCM v1".toByteArray(Charsets.UTF_8)
            val okm = hmacSha256(prk, info + 1.toByte())
            prk.fill(0)
            return okm
        } finally {
            sharedSecret.fill(0)
        }
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(key, "HmacSHA256"))
        }.doFinal(data)

    private fun aesEncrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(aad)
        }
        return cipher.doFinal(plaintext)
    }

    private fun aesDecrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(aad)
        }
        return cipher.doFinal(ciphertext)
    }

    private fun canonicalPacketId(value: String): String {
        val parsed = runCatching { UUID.fromString(value) }
            .getOrElse { throw IllegalArgumentException("Invalid packet ID") }
        require(parsed.toString() == value) { "Packet ID must be canonical lowercase UUID text" }
        return value
    }

    private fun requirePeerId(value: String) {
        require(value.matches(Regex("[0-9a-f]{32}"))) { "Invalid peer ID" }
    }

    private fun requireExactKeys(map: Map<String, CborValue>, expected: Set<String>) {
        require(map.keys == expected) { "Unexpected CBOR fields" }
    }

    private fun nullableLong(value: CborValue): Long? =
        if (value == CborNull) null else CanonicalCbor.asLong(value)

    private fun scaled(value: CborValue, factor: Int): Double =
        CanonicalCbor.asLong(value).toDouble() / factor

    private fun nullableScaled(value: CborValue, factor: Int): Double? =
        nullableLong(value)?.toDouble()?.div(factor)

    private fun scale(value: Double, factor: Int): Long {
        require(value.isFinite())
        return round(value * factor).toLong()
    }


    private fun randomNonce(): ByteArray = ByteArray(12).also { SecureRandom().nextBytes(it) }

    private val STAND_STATUSES = setOf("OCCUPIED", "VACANT", "EN_ROUTE", "LEFT_STAND")

    // Required pin-map keys (decodePin). "geofence" is the single optional
    // key — see decodePin.
    private val PIN_KEYS = setOf(
        "id", "type", "title", "lat", "lon", "alt", "bearing", "vis",
        "trap_hours", "last_checked", "notes", "created", "updated"
    )
}

class MantleMeshService(
    private val identity: () -> MeshIdentity,
    private val entitlement: () -> EntitlementSnapshot,
    private val peers: suspend () -> List<PeerTrust>,
    private val hasLedger: suspend (String) -> Boolean,
    private val recordReceived: suspend (DecodedMantlePacket, ByteArray, String) -> Boolean
) {
    fun canSend(): Boolean = MantleAccessPolicy.canSend(entitlement())

    fun create(payload: MantlePayload, recipient: PeerTrust): ByteArray {
        requireSend()
        return MantlePacketCodec.encode(payload, identity(), recipient)
    }

    fun createPinShare(pins: List<VaultPin>, recipient: PeerTrust): ByteArray {
        requireSend()
        return MantlePacketCodec.encodePinShare(pins, identity(), recipient)
    }

    suspend fun receive(bytes: ByteArray): DecodedMantlePacket {
        val trusted = peers().associateBy { it.peerId }
        val envelope = MantlePacketCodec.decodeHeader(bytes)
        val alreadyRecorded = hasLedger(envelope.header.packetId)
        val decoded = MantlePacketCodec.decode(bytes, identity(), trusted) { alreadyRecorded }
        val recorded = recordReceived(decoded, bytes, MeshKeyMaterial.hex(envelope.signature))
        check(recorded) { "Mesh packet replay rejected" }
        return decoded
    }

    private fun requireSend() {
        check(MantleAccessPolicy.canSend(entitlement())) {
            "Sovereign Mantle sending requires Pro or an active eligible trial. Free can receive and verify packets only."
        }
    }
}
