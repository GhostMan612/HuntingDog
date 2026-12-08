// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class MantlePacketCodecTest {
    private val sender = MeshIdentity.fromSeeds("Sender", seed(3), seed(40))
    private val recipient = MeshIdentity.fromSeeds("Recipient", seed(90), seed(140))
    private val trusted = mapOf(sender.peerId to sender.trust)
    private val packetId = "123e4567-e89b-12d3-a456-426614174000"
    private val nonce = ByteArray(12) { it.toByte() }

    private fun pin(
        id: String = "pin-1",
        type: PinType = PinType.TRAIL_CAM,
        visibility: PinVisibility = PinVisibility.TRUSTED_MESH
    ) = VaultPin(
        id = id,
        type = type,
        title = "Partner camera",
        lat = 46.0,
        lon = -94.5,
        altitudeM = 300.25,
        facingBearingDeg = 90.5,
        visibility = visibility,
        notes = "North side",
        createdAtUtc = 10,
        updatedAtUtc = 11
    )

    @Test fun pinShareRoundTripsThroughSignedEncryptedCbor() {
        val payload = PinSharePayload(listOf(pin()))
        val decoded = MantlePacketCodec.decode(encode(payload), recipient, trusted) { false }
        assertEquals(payload, decoded.payload)
        assertEquals(MantlePacketType.PIN_SHARE, decoded.header.packetType)
        assertEquals(sender.peerId, decoded.header.senderPeerId)
        assertEquals(recipient.peerId, decoded.header.recipientPeerId)
    }

    @Test fun textSosAndStandStatusRoundTrip() {
        assertEquals(
            TextMessagePayload("Stand is quiet"),
            MantlePacketCodec.decode(encode(TextMessagePayload("Stand is quiet")), recipient, trusted) { false }.payload
        )
        assertEquals(
            SosBeaconPayload(46.0, -94.5, "Need help", 42),
            MantlePacketCodec.decode(
                encode(SosBeaconPayload(46.0, -94.5, "Need help", 42)), recipient, trusted
            ) { false }.payload
        )
        assertEquals(
            SosBeaconPayload(null, null, "SOS", 43),
            MantlePacketCodec.decode(
                encode(SosBeaconPayload(null, null, "SOS", 43)), recipient, trusted
            ) { false }.payload
        )
        assertEquals(
            StandStatusPayload("OCCUPIED", 1000),
            MantlePacketCodec.decode(
                encode(StandStatusPayload("OCCUPIED", 1000)), recipient, trusted
            ) { false }.payload
        )
    }

    // Plan D, A-P2-15: PIN_DELETE exists in the payload vocabulary as a
    // local-only marker. It encodes with the pin_delete tag, its header
    // round-trips, but a signed PIN_DELETE packet is rejected on decode —
    // wire propagation awaits the CRDT-scope decision (A-P2-16).
    @Test fun pinDeletePayloadEncodesWithLocalMarkerVocabulary() {
        val encoded = MantlePacketCodec.encodePayload(PinDeletePayload("pin-1", 42))
        val map = CanonicalCbor.asMap(CanonicalCbor.decode(encoded))
        assertEquals("pin_delete", CanonicalCbor.asText(map.getValue("t")))
        assertEquals("pin-1", CanonicalCbor.asText(map.getValue("pin")))
        assertEquals(42L, CanonicalCbor.asLong(map.getValue("at")))
    }

    @Test fun pinDeleteHeaderRoundTripsButPayloadIsRejectedOnDecode() {
        val bytes = encode(PinDeletePayload("pin-1", 42))
        assertEquals(MantlePacketType.PIN_DELETE, MantlePacketCodec.decodeHeader(bytes).header.packetType)
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.decode(bytes, recipient, trusted)
        }
    }

    @Test fun pinDeletePayloadValidationRejectsBadIds() {
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.encodePayload(PinDeletePayload("", 42))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.encodePayload(PinDeletePayload("pin-1", -1))
        }
    }

    @Test fun tamperedCiphertextIsRejected() {
        val tampered = mutateEnvelope(encode(TextMessagePayload("private"))) { pairs ->
            pairs.map { (key, value) ->
                if (key == "ct") {
                    val bytes = CanonicalCbor.asBytes(value)
                    bytes[0] = (bytes[0].toInt() xor 1).toByte()
                    key to CborBytes(bytes)
                } else key to value
            }
        }
        assertThrows(Exception::class.java) { MantlePacketCodec.decode(tampered, recipient, trusted) { false } }
    }

    @Test fun tamperedAadHeaderIsRejectedBySignature() {
        val tampered = mutateEnvelope(encode(TextMessagePayload("private"))) { pairs ->
            pairs.map { (key, value) ->
                if (key == "at") key to CanonicalCbor.signed(CanonicalCbor.asLong(value) + 1) else key to value
            }
        }
        assertThrows(Exception::class.java) { MantlePacketCodec.decode(tampered, recipient, trusted) { false } }
    }

    @Test fun wrongSenderAndUnknownSenderAreRejected() {
        val wrongSender = mutateEnvelope(encode(TextMessagePayload("private"))) { pairs ->
            pairs.map { (key, value) ->
                if (key == "from") key to CborText(recipient.peerId) else key to value
            }
        }
        assertThrows(Exception::class.java) { MantlePacketCodec.decode(wrongSender, recipient, trusted) { false } }
        assertThrows(Exception::class.java) {
            MantlePacketCodec.decode(encode(TextMessagePayload("private")), recipient, emptyMap()) { false }
        }
    }

    @Test fun replayAndWrongRecipientAreRejected() {
        val bytes = encode(TextMessagePayload("once"))
        MantlePacketCodec.decode(bytes, recipient, trusted) { false }
        assertThrows(Exception::class.java) {
            MantlePacketCodec.decode(bytes, recipient, trusted) { true }
        }
        val stranger = MeshIdentity.fromSeeds("Stranger", seed(170), seed(210))
        assertThrows(Exception::class.java) { MantlePacketCodec.decode(bytes, stranger, trusted) }
    }

    // A-P3-29: the replay guard defaults ON. A caller that forgets the
    // replay check gets rejection, not silent acceptance.
    @Test fun decodeWithoutReplayCheckIsRejectedByDefault() {
        assertThrows(Exception::class.java) {
            MantlePacketCodec.decode(encode(TextMessagePayload("once")), recipient, trusted)
        }
    }

    @Test fun oversizedPayloadsAndPacketsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            encode(TextMessagePayload("x".repeat(8193)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.decode(ByteArray(MantlePacketCodec.MAX_PACKET_BYTES + 1), recipient, trusted)
        }
    }

    @Test fun secretAndPrivatePinsCanNeverBeOutboundPinShares() {
        for (bad in listOf(
            pin(type = PinType.SECRET_FISHING_SPOT, visibility = PinVisibility.TRUSTED_MESH),
            pin(type = PinType.SECRET_FISHING_SPOT, visibility = PinVisibility.EXPORTABLE),
            pin(visibility = PinVisibility.PRIVATE_VAULT),
            pin(visibility = PinVisibility.PRIVATE_VAULT, type = PinType.CAMP)
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                MantlePacketCodec.encodePinShare(listOf(bad), sender, recipient.trust, packetId, 1, nonce)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.encodePinShare(
                listOf(pin(), pin(id = "bad", visibility = PinVisibility.PRIVATE_VAULT)),
                sender, recipient.trust, packetId, 1, nonce
            )
        }
    }

    @Test fun malformedCoordinatesAreRejectedAtPayloadBoundary() {
        val payload = CanonicalCbor.encode(CborMap(listOf(
            "t" to CborText("sos_beacon"),
            "lat" to CanonicalCbor.signed(910_000_000),
            "lon" to CanonicalCbor.signed(0),
            "message" to CborText("SOS"),
            "at" to CanonicalCbor.unsigned(1)
        )))
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.decodePayload(MantlePacketType.SOS_BEACON, payload)
        }
    }

    @Test fun nonCanonicalAndTruncatedCborAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            CanonicalCbor.decode(byteArrayOf(0x18, 0x01)) // unsigned argument encoded non-canonically
        }
        assertThrows(IllegalArgumentException::class.java) {
            CanonicalCbor.decode(byteArrayOf(0x82.toByte(), 0x01)) // truncated array
        }
        assertThrows(IllegalArgumentException::class.java) {
            CanonicalCbor.decode(byteArrayOf(0x9F.toByte())) // indefinite array
        }
    }

    private fun encode(payload: MantlePayload): ByteArray =
        MantlePacketCodec.encode(payload, sender, recipient.trust, packetId, 1234, nonce)

    private fun mutateEnvelope(bytes: ByteArray, mutate: (List<Pair<String, CborValue>>) -> List<Pair<String, CborValue>>): ByteArray {
        val typedPairs = (CanonicalCbor.decode(bytes) as CborMap).pairs
        return CanonicalCbor.encode(CborMap(mutate(typedPairs)))
    }

    private fun seed(start: Int): ByteArray = ByteArray(32) { index -> (start + index).toByte() }

    @Test fun packetIdsMustBeCanonicalUuidText() {
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.encode(
                TextMessagePayload("x"), sender, recipient.trust,
                UUID.randomUUID().toString().uppercase(), 1, nonce
            )
        }
    }
}
