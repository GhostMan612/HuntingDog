// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VaultTransferCodecTest {
    private fun samplePayload() = VaultTransferPayload(
        formatVersion = VaultTransferCodec.FORMAT_VERSION,
        exportedAtUtc = 1_700_000_000_000L,
        sourceEdition = "free",
        itemCounts = mapOf("pins" to 2, "tracks" to 1, "journal" to 1),
        pins = listOf(
            TransferPin(
                id = "pin-secret",
                type = "SECRET_FISHING_SPOT",
                title = "Secret-Harbor-XYZ",
                lat = 46.8,
                lon = -92.1,
                visibility = "PRIVATE_VAULT",
                createdAtUtc = 10L,
                updatedAtUtc = 20L
            ),
            TransferPin(
                id = "pin-stand",
                type = "STAND_BLIND",
                title = "North Stand",
                lat = 46.9,
                lon = -92.2,
                visibility = "TRUSTED_MESH",
                createdAtUtc = 30L,
                updatedAtUtc = 40L
            )
        ),
        tracks = listOf(
            TransferTrack(
                id = "track-1",
                name = "Morning Loop",
                points = listOf(TransferPoint(46.8, -92.1, 300.0, 15L)),
                startedAtUtc = 15L,
                visibility = "PRIVATE_VAULT"
            )
        ),
        journal = listOf(
            TransferJournal(
                id = "entry-1",
                title = "Wind check",
                body = "Northwest wind at daybreak.",
                createdAtUtc = 25L
            )
        ),
        persona = TransferPersona("soul text", "intent text", "memory text")
    )

    @Test fun roundTripPreservesPayloadIncludingSecretPin() {
        val payload = samplePayload()
        val envelope = VaultTransferCodec.encrypt(
            "correct horse battery".toCharArray(),
            VaultTransferCodec.encodePayload(payload),
            iterations = 210_000
        )
        val decoded = VaultTransferCodec.decrypt(
            "correct horse battery".toCharArray(), envelope
        ).getOrThrow()
        assertEquals(payload, decoded)
    }

    @Test fun rawEnvelopeContainsNoPlaintextSecrets() {
        val envelope = VaultTransferCodec.encrypt(
            "correct horse battery".toCharArray(),
            VaultTransferCodec.encodePayload(samplePayload())
        )
        val asText = envelope.toString(Charsets.ISO_8859_1)
        assertFalse(asText.contains("Secret-Harbor-XYZ"))
        assertFalse(asText.contains("Northwest wind"))
        assertFalse(asText.contains("soul text"))
    }

    @Test fun wrongPassphraseFailsCleanly() {
        val envelope = VaultTransferCodec.encrypt(
            "correct horse battery".toCharArray(),
            VaultTransferCodec.encodePayload(samplePayload())
        )
        val result = VaultTransferCodec.decrypt("wrong horse battery!".toCharArray(), envelope)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is VaultTransferException.CorruptEnvelope)
    }

    @Test fun singleBitFlipsInHeaderAndCiphertextFail() {
        val envelope = VaultTransferCodec.encrypt(
            "correct horse battery".toCharArray(),
            VaultTransferCodec.encodePayload(samplePayload())
        )
        val positions = listOf(0, 6, 12, 20, envelope.size - 1, envelope.size / 2)
        for (position in positions) {
            val mutated = envelope.copyOf()
            mutated[position] = (mutated[position].toInt() xor 0x01).toByte()
            val result = VaultTransferCodec.decrypt("correct horse battery".toCharArray(), mutated)
            assertTrue("flip at $position must fail", result.isFailure)
        }
    }

    @Test fun shortPassphraseRejectedBeforeCrypto() {
        assertFalse(VaultTransferCodec.validatePassphrase("short".toCharArray()))
        assertFalse(VaultTransferCodec.validatePassphrase("            ".toCharArray()))
        assertTrue(VaultTransferCodec.validatePassphrase("twelve chars!".toCharArray()))
        try {
            VaultTransferCodec.encrypt("short".toCharArray(), "{}")
            fail("short passphrase must be rejected")
        } catch (_: VaultTransferException.InvalidPassphrase) {
            // expected
        }
        val envelope = VaultTransferCodec.encrypt(
            "correct horse battery".toCharArray(),
            VaultTransferCodec.encodePayload(samplePayload())
        )
        val result = VaultTransferCodec.decrypt("short".toCharArray(), envelope)
        assertTrue(result.exceptionOrNull() is VaultTransferException.InvalidPassphrase)
    }

    @Test fun oversizedEnvelopeRejectedBeforeDecrypt() {
        val envelope = VaultTransferCodec.encrypt(
            "correct horse battery".toCharArray(),
            VaultTransferCodec.encodePayload(samplePayload())
        )
        val result = VaultTransferCodec.decrypt(
            "correct horse battery".toCharArray(), envelope, maxBytes = 16
        )
        assertTrue(result.exceptionOrNull() is VaultTransferException.Oversized)
    }
}
