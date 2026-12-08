// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationTargetException

/**
 * P3-d JVM tests: the X25519 shared secret passed to deriveKey() must be
 * zeroed on every path, not only on success. deriveKey() is private, so
 * these tests reach it by reflection; the zeroing it performs covers both
 * call sites (encode and decode) at once, and the only other agree() caller
 * is MeshIdentity.agree() itself, whose return is never retained elsewhere.
 *
 * Not covered here, by construction: the derived key inside encode() and
 * the transient getEncoded() originals inside MeshIdentity.generate() are
 * method locals, unobservable from any test. Their zeroing (try/finally in
 * encode(), finally in generate()) is verified by code inspection against
 * the decode() path, which already had the finally shape; the round-trip
 * test below pins that the change did not alter encode/decode behaviour.
 */
class MantleKeyZeroingTest {
    private val sender = MeshIdentity.fromSeeds("Sender", seed(3), seed(40))
    private val recipient = MeshIdentity.fromSeeds("Recipient", seed(90), seed(140))
    private val trusted = mapOf(sender.peerId to sender.trust)
    private val packetId = "123e4567-e89b-12d3-a456-426614174000"
    private val nonce = ByteArray(12) { it.toByte() }

    private fun header(packetId: String) = MantleEnvelopeHeader(
        MantlePacketCodec.VERSION,
        packetId,
        sender.peerId,
        recipient.peerId,
        MantlePacketType.TEXT_MSG,
        1234
    )

    private fun deriveKey(secret: ByteArray, header: MantleEnvelopeHeader): ByteArray {
        val method = MantlePacketCodec::class.java.getDeclaredMethod(
            "deriveKey", ByteArray::class.java, MantleEnvelopeHeader::class.java
        )
        method.isAccessible = true
        // Method.invoke() wraps any exception deriveKey() throws in
        // InvocationTargetException, so without unwrapping, assertThrows
        // sees InvocationTargetException instead of the IllegalArgumentException
        // deriveKey() actually threw (run #83: AssertionError at :58).
        // Unwrap to the real cause; deriveKey()'s finally still zeroes the
        // secret before the exception propagates out of invoke().
        return try {
            method.invoke(MantlePacketCodec, secret, header) as ByteArray
        } catch (e: InvocationTargetException) {
            throw e.cause ?: e
        }
    }

    @Test fun deriveKeyZeroesSharedSecretOnSuccess() {
        val secret = ByteArray(32) { (it + 1).toByte() }
        val derived = deriveKey(secret, header(packetId))
        assertEquals(32, derived.size)
        assertTrue(secret.all { it == 0.toByte() })
    }

    @Test fun deriveKeyZeroesSharedSecretWhenHeaderIsInvalid() {
        val secret = ByteArray(32) { (it + 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            deriveKey(secret, header("not-a-uuid"))
        }
        assertTrue(secret.all { it == 0.toByte() })
    }

    @Test fun encodeDecodeRoundTripStillWorksAfterZeroingChange() {
        val encoded = MantlePacketCodec.encode(
            TextMessagePayload("zeroing must not change the wire format"),
            sender, recipient.trust, packetId, 1234, nonce
        )
        val decoded = MantlePacketCodec.decode(encoded, recipient, trusted) { false }
        assertEquals(
            TextMessagePayload("zeroing must not change the wire format"),
            decoded.payload
        )
    }

    private fun seed(start: Int): ByteArray = ByteArray(32) { index -> (start + index).toByte() }
}
