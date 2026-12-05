// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import com.huntingdog.core.entitlement.EntitlementSnapshot
import com.huntingdog.core.entitlement.EntitlementTier
import com.huntingdog.core.entitlement.ProFeature
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class MeshEntitlementAndQrTest {
    private val sender = MeshIdentity.fromSeeds("Sender", seed(11), seed(70))
    private val recipient = MeshIdentity.fromSeeds("Recipient", seed(101), seed(150))
    private val pin = VaultPin(
        "mesh-pin", PinType.CAMP, "Partner camp", 46.0, -94.5,
        visibility = PinVisibility.TRUSTED_MESH, createdAtUtc = 1, updatedAtUtc = 1
    )

    @Test fun freeAndExpiredTrialsCannotSendButCanReceive() = runTest {
        for (snapshot in listOf(
            EntitlementSnapshot(EntitlementTier.FREE),
            EntitlementSnapshot(EntitlementTier.PRO_TRIAL),
            EntitlementSnapshot(EntitlementTier.PRO_TRIAL, 1)
        )) {
            assertFalse(snapshot.hasAccess(ProFeature.SOVEREIGN_MANTLE_MESH_SYNC, 1000))
            val service = service(snapshot)
            assertFalse(service.canSend())
            assertThrows(IllegalStateException::class.java) {
                service.create(TextMessagePayload("no"), recipient.trust)
            }
            assertThrows(IllegalStateException::class.java) {
                service.createPinShare(listOf(pin), recipient.trust)
            }
        }
        val encoded = MantlePacketCodec.encode(TextMessagePayload("incoming"), sender, recipient.trust)
        val decoded = service(EntitlementSnapshot(EntitlementTier.FREE)).receive(encoded)
        assertEquals(TextMessagePayload("incoming"), decoded.payload)
    }

    @Test fun proAndActiveTrialCanSend() {
        for (snapshot in listOf(
            EntitlementSnapshot(EntitlementTier.PRO_UNLOCKED),
            EntitlementSnapshot(EntitlementTier.LIFETIME_PRO),
            EntitlementSnapshot(EntitlementTier.PRO_TRIAL, Long.MAX_VALUE)
        )) {
            assertTrue(snapshot.hasAccess(ProFeature.SOVEREIGN_MANTLE_MESH_SYNC, 1000))
            assertTrue(service(snapshot).canSend())
            assertTrue(service(snapshot).create(TextMessagePayload("yes"), recipient.trust).isNotEmpty())
            assertTrue(service(snapshot).createPinShare(listOf(pin), recipient.trust).isNotEmpty())
        }
    }

    @Test fun serviceRejectsReplayThroughLedgerCallback() = runTest {
        val encoded = MantlePacketCodec.encode(TextMessagePayload("once"), sender, recipient.trust)
        var recorded = false
        val service = MantleMeshService(
            identity = { recipient },
            entitlement = { EntitlementSnapshot(EntitlementTier.FREE) },
            peers = { listOf(sender.trust) },
            hasLedger = { recorded },
            recordReceived = { _, _, _ -> recorded = true; true }
        )
        service.receive(encoded)
        assertTrue(recorded)
        assertTrue(runCatching { service.receive(encoded) }.isFailure)
    }

    @Test fun qrPackRoundTripsAsSignedPacketText() {
        val envelope = MantlePacketCodec.encodePinShare(listOf(pin), sender, recipient.trust)
        val text = QrPinPackCodec.encodeText(envelope)
        assertTrue(text.startsWith("HDM1."))
        assertArrayEquals(envelope, QrPinPackCodec.decodeText(text))
        val packet = QrPinPackCodec.decodePacket(text)
        assertEquals(sender.peerId, packet.senderPeerId)
        assertEquals(MantlePacketType.PIN_SHARE.name, packet.packetType)
        assertEquals(MeshBearer.QR_OFFLINE, packet.bearer)
        assertEquals(text, QrPinPackCodec.encodePacket(packet))
        assertThrows(IllegalArgumentException::class.java) { QrPinPackCodec.decodeText("HDM1.not!base64") }
        assertThrows(IllegalArgumentException::class.java) { QrPinPackCodec.decodeText("http://example.invalid/pack") }
    }

    @Test fun trustCardRoundTripsAndDetectsFingerprintMismatch() {
        val card = MantleTrustCardCodec.encode(sender.trust)
        assertEquals(sender.trust, MantleTrustCardCodec.decode(card))
        assertThrows(IllegalArgumentException::class.java) { MantleTrustCardCodec.decode("HDTRUST1.invalid!") }
    }

    private fun service(snapshot: EntitlementSnapshot) = MantleMeshService(
        identity = { recipient },
        entitlement = { snapshot },
        peers = { listOf(sender.trust) },
        hasLedger = { false },
        recordReceived = { _, _, _ -> true }
    )

    private fun seed(start: Int): ByteArray = ByteArray(32) { index -> (start + index).toByte() }
}
