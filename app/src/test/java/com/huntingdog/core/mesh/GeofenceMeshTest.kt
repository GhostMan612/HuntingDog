// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import com.huntingdog.data.vault.PinGeofence
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import org.junit.Assert.*
import org.junit.Test

/**
 * Geofence mesh + QR tests (REA wave 2, item 02; spec
 * docs/rea/specs/geofence-model.md sections 5.2, 5.3 and 8). Pure JVM,
 * no device needed. Proves the geofence rides the existing PIN_SHARE
 * payload and QR packs, the (0,0) guard drops on both decode paths, the
 * export gate still holds for geofenced private pins, and the wire
 * version stays at 1.
 */
class GeofenceMeshTest {
    private val sender = MeshIdentity.fromSeeds("Sender", seed(3), seed(40))
    private val recipient = MeshIdentity.fromSeeds("Recipient", seed(90), seed(140))
    private val trusted = mapOf(sender.peerId to sender.trust)
    private val packetId = "123e4567-e89b-12d3-a456-426614174000"
    private val nonce = ByteArray(12) { it.toByte() }

    private val fence = PinGeofence(
        circleRadiusM = 250,
        boxSouth = 45.9, boxWest = -94.6, boxNorth = 46.1, boxEast = -94.4,
        notifyEnter = true, notifyExit = false
    )

    private fun pin(
        id: String = "pin-1",
        lat: Double = 46.0,
        lon: Double = -94.5,
        type: PinType = PinType.TRAIL_CAM,
        visibility: PinVisibility = PinVisibility.TRUSTED_MESH,
        geofence: PinGeofence? = fence
    ) = VaultPin(
        id = id,
        type = type,
        title = "Partner camera",
        lat = lat,
        lon = lon,
        altitudeM = 300.25,
        facingBearingDeg = 90.5,
        visibility = visibility,
        notes = "North side",
        geofence = geofence,
        createdAtUtc = 10,
        updatedAtUtc = 11
    )

    private fun encode(payload: MantlePayload): ByteArray =
        MantlePacketCodec.encode(payload, sender, recipient.trust, packetId, 1234, nonce)

    private fun decode(bytes: ByteArray): DecodedMantlePacket =
        MantlePacketCodec.decode(bytes, recipient, trusted) { false }

    private fun seed(start: Int): ByteArray = ByteArray(32) { index -> (start + index).toByte() }

    @Test fun geofencedTrustedMeshPinRoundTripsOverPinShare() {
        val payload = PinSharePayload(listOf(pin()))
        val decoded = decode(encode(payload)).payload as PinSharePayload
        assertEquals(listOf(pin()), decoded.pins)
        assertEquals(fence, decoded.pins.single().geofence)
    }

    @Test fun geofencedExportablePinRoundTripsOverPinShare() {
        val payload = PinSharePayload(listOf(pin(visibility = PinVisibility.EXPORTABLE)))
        val decoded = decode(encode(payload)).payload as PinSharePayload
        assertEquals(fence, decoded.pins.single().geofence)
    }

    @Test fun geofencedPrivatePinIsStillRejectedByEncodePinShare() {
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.encodePinShare(
                listOf(pin(visibility = PinVisibility.PRIVATE_VAULT)),
                sender, recipient.trust, packetId, 1, nonce
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.encodePinShare(
                listOf(pin(type = PinType.SECRET_FISHING_SPOT, visibility = PinVisibility.TRUSTED_MESH)),
                sender, recipient.trust, packetId, 1, nonce
            )
        }
    }

    @Test fun nullIslandPinIsDroppedOnMeshDecodeAndRestOfShareSurvives() {
        val payload = PinSharePayload(listOf(
            pin(id = "null-island", lat = 0.0, lon = 0.0),
            pin(id = "good")
        ))
        val decoded = decode(encode(payload)).payload as PinSharePayload
        assertEquals(listOf("good"), decoded.pins.map { it.id })
        assertEquals(fence, decoded.pins.single().geofence)
    }

    @Test fun ungeofencedPinRoundTripsWithNullGeofence() {
        val payload = PinSharePayload(listOf(pin(geofence = null)))
        val decoded = decode(encode(payload)).payload as PinSharePayload
        assertNull(decoded.pins.single().geofence)
    }

    @Test fun wireVersionStaysAtOne() {
        // Adding the optional geofence field is backward-compatible only
        // because old decoders tolerate it by omission: an ungeofenced
        // share encodes with no "geofence" key at all, so a v1 client
        // decodes it exactly as before. A geofenced share is rejected by
        // an old client's exact-keys check — fail-closed, never a silent
        // fence loss. No version bump.
        assertEquals(1, MantlePacketCodec.VERSION)
        val decoded = decode(encode(PinSharePayload(listOf(pin(geofence = null)))))
        assertEquals(MantlePacketType.PIN_SHARE, decoded.header.packetType)
    }

    @Test fun geofenceWithTransposedBoxNormalizesAcrossTheWire() {
        val transposed = PinGeofence(boxSouth = 46.1, boxWest = -94.4, boxNorth = 45.9, boxEast = -94.6)
        val decoded = decode(encode(PinSharePayload(listOf(pin(geofence = transposed))))).payload as PinSharePayload
        assertEquals(
            PinGeofence(boxSouth = 45.9, boxWest = -94.6, boxNorth = 46.1, boxEast = -94.4),
            decoded.pins.single().geofence
        )
    }

    @Test fun shapelessGeofenceNormalizesToNullAcrossTheWire() {
        val shapeless = PinGeofence(circleRadiusM = 0)
        val decoded = decode(encode(PinSharePayload(listOf(pin(geofence = shapeless))))).payload as PinSharePayload
        assertNull(decoded.pins.single().geofence)
    }

    @Test fun geofencedPinRoundTripsThroughQrPackAndStaysUnderCap() {
        val pins = (1..100).map { index ->
            pin(id = "qr-pin-$index", geofence = fence)
        }
        val envelope = MantlePacketCodec.encodePinShare(pins, sender, recipient.trust, packetId, 1, nonce)
        val text = QrPinPackCodec.encodeText(envelope)
        assertTrue(text.startsWith(QrPinPackCodec.PREFIX))
        assertTrue("QR pack of 100 geofenced pins must stay under MAX_TEXT_CHARS", text.length <= QrPinPackCodec.MAX_TEXT_CHARS)
        val decoded = decode(QrPinPackCodec.decodeText(text)).payload as PinSharePayload
        assertEquals(100, decoded.pins.size)
        assertTrue(decoded.pins.all { it.geofence == fence })
    }

    @Test fun qrPerPinGeofenceOverheadIsSmall() {
        // One plain pin vs one geofenced pin through the same envelope
        // path: the geofence adds only its CBOR map (radius + box +
        // flags), a few dozen bytes, which Base64URL expands by 4/3.
        // The bound is deliberately loose — it guards against a blow-up
        // (e.g. a duplicated field), not a byte-exact size.
        val plain = QrPinPackCodec.encodeText(
            MantlePacketCodec.encodePinShare(listOf(pin(geofence = null)), sender, recipient.trust, packetId, 1, nonce)
        )
        val fenced = QrPinPackCodec.encodeText(
            MantlePacketCodec.encodePinShare(listOf(pin()), sender, recipient.trust, packetId, 1, nonce)
        )
        val overheadChars = fenced.length - plain.length
        assertTrue("Geofence overhead must be positive", overheadChars > 0)
        assertTrue("Geofence overhead must stay small, was $overheadChars chars", overheadChars < 512)
    }

    @Test fun nullIslandPinIsDroppedOnQrDecodeAndRestOfPackSurvives() {
        val envelope = MantlePacketCodec.encodePinShare(
            listOf(pin(id = "null-island", lat = 0.0, lon = 0.0), pin(id = "good")),
            sender, recipient.trust, packetId, 1, nonce
        )
        val text = QrPinPackCodec.encodeText(envelope)
        val decoded = decode(QrPinPackCodec.decodeText(text)).payload as PinSharePayload
        assertEquals(listOf("good"), decoded.pins.map { it.id })
        assertEquals(fence, decoded.pins.single().geofence)
    }
}
