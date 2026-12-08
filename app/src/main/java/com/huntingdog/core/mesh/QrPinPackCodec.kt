// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import java.util.Base64

object MantleTrustCardCodec {
    private const val PREFIX = "HDTRUST1."

    fun encode(peer: PeerTrust): String {
        val payload = CanonicalCbor.encode(CborMap(listOf(
            "v" to CanonicalCbor.unsigned(1),
            "peer" to CborText(peer.peerId),
            "name" to CborText(peer.displayName),
            "ed" to CborBytes(peer.ed25519PublicKey),
            "x" to CborBytes(peer.x25519PublicKey),
            "fp" to CborText(peer.fingerprint)
        )))
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
    }

    fun decode(text: String): PeerTrust {
        val clean = text.trim()
        require(clean.startsWith(PREFIX)) { "Expected a Hunting Dog peer trust card" }
        require(clean.length <= 4096) { "Peer trust card is oversized" }
        val payload = decodeBase64Url(clean.removePrefix(PREFIX))
        val map = CanonicalCbor.asMap(CanonicalCbor.decode(payload))
        require(map.keys == setOf("v", "peer", "name", "ed", "x", "fp")) { "Unexpected peer trust card fields" }
        require(CanonicalCbor.asLong(map.getValue("v")) == 1L)
        val ed = CanonicalCbor.asBytes(map.getValue("ed"))
        val x = CanonicalCbor.asBytes(map.getValue("x"))
        val peer = PeerTrust(
            CanonicalCbor.asText(map.getValue("peer")),
            CanonicalCbor.asText(map.getValue("name")),
            ed,
            x
        )
        require(CanonicalCbor.asText(map.getValue("fp")) == peer.fingerprint) { "Peer fingerprint mismatch" }
        return peer
    }

    private fun decodeBase64Url(value: String): ByteArray {
        require(value.isNotEmpty() && value.none(Char::isWhitespace)) { "Invalid peer trust card encoding" }
        val padded = value + "=".repeat((4 - value.length % 4) % 4)
        return try {
            Base64.getUrlDecoder().decode(padded)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid peer trust card encoding")
        }
    }
}

object QrPinPackCodec {
    const val PREFIX = "HDM1."
    const val MAX_TEXT_CHARS = 90_000

    fun encode(envelopeBytes: ByteArray, bearer: MeshBearer = MeshBearer.QR_OFFLINE): SignedMeshPacket {
        val envelope = MantlePacketCodec.decodeHeader(envelopeBytes)
        return SignedMeshPacket(
            packetId = envelope.header.packetId,
            senderPeerId = envelope.header.senderPeerId,
            packetType = envelope.header.packetType.name,
            cborPayload = envelopeBytes.copyOf(),
            signatureHex = MeshKeyMaterial.hex(envelope.signature),
            bearer = bearer
        )
    }

    fun encodeText(envelopeBytes: ByteArray): String {
        MantlePacketCodec.decodeHeader(envelopeBytes)
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(envelopeBytes)
    }

    fun encodePacket(packet: SignedMeshPacket): String = encodeText(packet.cborPayload)

    fun decodeText(text: String): ByteArray {
        val clean = text.trim()
        require(clean.startsWith(PREFIX)) { "Expected a Hunting Dog mesh QR pack" }
        require(clean.length <= MAX_TEXT_CHARS) { "Mesh QR pack is oversized" }
        require(clean.none(Char::isWhitespace)) { "Mesh QR pack contains whitespace" }
        val encoded = clean.removePrefix(PREFIX)
        require(encoded.isNotEmpty())
        val padded = encoded + "=".repeat((4 - encoded.length % 4) % 4)
        val bytes = try {
            Base64.getUrlDecoder().decode(padded)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid mesh QR pack encoding")
        }
        MantlePacketCodec.decodeHeader(bytes)
        return bytes
    }

    fun decodePacket(text: String, bearer: MeshBearer = MeshBearer.QR_OFFLINE): SignedMeshPacket =
        encode(decodeText(text), bearer)

    /**
     * QR invite support (REA auto-copy C5): a QR carries a fragment-secret
     * invite link ([MeshInvite]) instead of a raw blob. The invite design
     * is ported from @comapeo/core (MIT); see [MeshInvite] for attribution.
     * The secret parameters live after the `#`, so they are never sent to
     * any server when the link is opened.
     */
    fun encodeInviteText(invite: MeshInvitePayload, baseUrl: String = MeshInvite.DEFAULT_INVITE_PAGE): String =
        MeshInvite.buildInviteUrl(invite, baseUrl)

    fun decodeInviteText(text: String, nowMillis: Long = System.currentTimeMillis()): MeshInvitePayload =
        MeshInvite.parseInviteUrl(text, nowMillis)

    /** True when [text] parses as an invite link (fragment-secret URL),
     * regardless of expiry — expiry is checked by [decodeInviteText]. */
    fun isInviteText(text: String): Boolean =
        runCatching { MeshInvite.parseInviteUrl(text.trim(), enforceExpiry = false) }.isSuccess
}
