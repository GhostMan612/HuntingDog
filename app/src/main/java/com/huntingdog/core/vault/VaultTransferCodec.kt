// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.vault

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class TransferPin(
    val id: String,
    val type: String,
    val title: String,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null,
    val facingBearingDeg: Double? = null,
    val visibility: String,
    val trapCheckIntervalHours: Int? = null,
    val lastCheckedUtc: Long? = null,
    val notes: String = "",
    val createdAtUtc: Long,
    val updatedAtUtc: Long,
    /**
     * Optional geofence zone (field audit HD-11). Null in archives from
     * older apps, which is why an import keeps the destination's zone
     * instead of erasing it. Older readers ignore the field
     * (ignoreUnknownKeys).
     */
    val geofence: TransferGeofence? = null
)

@Serializable
data class TransferGeofence(
    val circleRadiusM: Int? = null,
    val boxSouth: Double? = null,
    val boxWest: Double? = null,
    val boxNorth: Double? = null,
    val boxEast: Double? = null,
    val notifyEnter: Boolean = false,
    val notifyExit: Boolean = false
)

@Serializable
data class TransferPoint(
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null,
    val atUtc: Long? = null
)

@Serializable
data class TransferTrack(
    val id: String,
    val name: String,
    val points: List<TransferPoint>,
    val startedAtUtc: Long,
    val endedAtUtc: Long? = null,
    val visibility: String
)

@Serializable
data class TransferJournal(
    val id: String,
    val title: String,
    val body: String,
    val createdAtUtc: Long,
    val pinId: String? = null,
    val voiceTranscript: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val barometerHpa: Double? = null,
    val windDirDeg: Double? = null,
    val windSpeedMps: Double? = null,
    val tempC: Double? = null,
    val moonPhase: String? = null,
    val mediaRelPath: String? = null,
    val exifStripped: Boolean = false
)

@Serializable
data class TransferPersona(
    val soul: String,
    val intent: String,
    val memory: String
)

@Serializable
data class VaultTransferPayload(
    val formatVersion: Int,
    val exportedAtUtc: Long,
    val sourceEdition: String,
    val itemCounts: Map<String, Int>,
    val pins: List<TransferPin> = emptyList(),
    val tracks: List<TransferTrack> = emptyList(),
    val journal: List<TransferJournal> = emptyList(),
    val persona: TransferPersona? = null
)

sealed class VaultTransferException(message: String) : Exception(message) {
    class InvalidPassphrase(message: String = "Passphrase must be at least 12 characters and not blank.") :
        VaultTransferException(message)

    class Oversized(message: String = "Transfer file exceeds the maximum allowed size.") :
        VaultTransferException(message)

    class UnsupportedVersion(message: String = "Unsupported vault transfer format or version.") :
        VaultTransferException(message)

    class CorruptEnvelope(
        message: String = "Vault transfer verification failed. The file may be corrupt or the passphrase is wrong."
    ) : VaultTransferException(message)
}

object VaultTransferCodec {
    const val FORMAT_VERSION = 1
    const val KDF_ID_PBKDF2_HMAC_SHA256 = 1
    const val DEFAULT_ITERATIONS = 210_000
    const val MIN_ITERATIONS = 100_000
    const val MAX_ITERATIONS = 5_000_000
    const val MAX_ENVELOPE_BYTES = 32 * 1024 * 1024
    const val MIN_PASSPHRASE_LENGTH = 12

    private val MAGIC = byteArrayOf(0x48, 0x44, 0x56, 0x54)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun validatePassphrase(passphrase: CharArray): Boolean =
        passphrase.size >= MIN_PASSPHRASE_LENGTH && passphrase.any { !it.isWhitespace() }

    fun encodePayload(payload: VaultTransferPayload): String = json.encodeToString(payload)

    fun decodePayload(jsonText: String): Result<VaultTransferPayload> = runCatching {
        val payload = json.decodeFromString<VaultTransferPayload>(jsonText)
        if (payload.formatVersion != FORMAT_VERSION) {
            throw VaultTransferException.UnsupportedVersion(
                "Unsupported vault transfer payload version ${payload.formatVersion}."
            )
        }
        payload
    }

    fun encrypt(
        passphrase: CharArray,
        payloadJson: String,
        iterations: Int = DEFAULT_ITERATIONS,
        random: SecureRandom = SecureRandom()
    ): ByteArray {
        if (!validatePassphrase(passphrase)) {
            throw VaultTransferException.InvalidPassphrase()
        }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Iteration count out of range" }
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val header = buildHeader(iterations, salt, iv)
        val key = deriveKey(passphrase, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(header)
            val ciphertext = cipher.doFinal(payloadJson.toByteArray(Charsets.UTF_8))
            return header + ciphertext
        } finally {
            key.encoded.fill(0)
        }
    }

    fun decrypt(
        passphrase: CharArray,
        envelope: ByteArray,
        maxBytes: Int = MAX_ENVELOPE_BYTES
    ): Result<VaultTransferPayload> {
        if (!validatePassphrase(passphrase)) {
            return Result.failure(VaultTransferException.InvalidPassphrase())
        }
        if (envelope.size > maxBytes) {
            return Result.failure(VaultTransferException.Oversized())
        }
        return runCatching {
            val parsed = parseHeader(envelope)
            val key = deriveKey(passphrase, parsed.salt, parsed.iterations)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, parsed.iv))
                cipher.updateAAD(envelope.copyOfRange(0, parsed.headerSize))
                val plaintext = cipher.doFinal(
                    envelope.copyOfRange(parsed.headerSize, envelope.size)
                )
                decodePayload(plaintext.toString(Charsets.UTF_8)).getOrThrow()
            } catch (failure: VaultTransferException) {
                throw failure
            } catch (_: Exception) {
                throw VaultTransferException.CorruptEnvelope()
            } finally {
                key.encoded.fill(0)
            }
        }
    }

    private data class ParsedHeader(
        val iterations: Int,
        val salt: ByteArray,
        val iv: ByteArray,
        val headerSize: Int
    )

    private fun buildHeader(iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray {
        val buffer = ByteBuffer.allocate(4 + 1 + 1 + 4 + 1 + salt.size + 1 + iv.size)
        buffer.put(MAGIC)
        buffer.put(FORMAT_VERSION.toByte())
        buffer.put(KDF_ID_PBKDF2_HMAC_SHA256.toByte())
        buffer.putInt(iterations)
        buffer.put(salt.size.toByte())
        buffer.put(salt)
        buffer.put(iv.size.toByte())
        buffer.put(iv)
        return buffer.array()
    }

    private fun parseHeader(envelope: ByteArray): ParsedHeader {
        if (envelope.size < 4 + 1 + 1 + 4 + 1 + 1) {
            throw VaultTransferException.CorruptEnvelope("Vault transfer file is too short.")
        }
        if (!envelope.copyOfRange(0, 4).contentEquals(MAGIC)) {
            throw VaultTransferException.CorruptEnvelope("Not a Hunting Dog vault transfer file.")
        }
        val version = envelope[4].toInt()
        if (version != FORMAT_VERSION) {
            throw VaultTransferException.UnsupportedVersion(
                "Unsupported vault transfer version $version."
            )
        }
        val kdfId = envelope[5].toInt()
        if (kdfId != KDF_ID_PBKDF2_HMAC_SHA256) {
            throw VaultTransferException.UnsupportedVersion("Unsupported vault transfer KDF $kdfId.")
        }
        val buffer = ByteBuffer.wrap(envelope)
        buffer.position(6)
        val iterations = buffer.int
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw VaultTransferException.CorruptEnvelope("Vault transfer iteration count is invalid.")
        }
        var offset = 10
        if (envelope.size < offset + 1) throw VaultTransferException.CorruptEnvelope()
        val saltLength = envelope[offset].toInt() and 0xFF
        offset++
        if (saltLength !in 8..64 || envelope.size < offset + saltLength + 1) {
            throw VaultTransferException.CorruptEnvelope()
        }
        val salt = envelope.copyOfRange(offset, offset + saltLength)
        offset += saltLength
        val ivLength = envelope[offset].toInt() and 0xFF
        offset++
        if (ivLength != GCM_IV_BYTES || envelope.size < offset + ivLength) {
            throw VaultTransferException.CorruptEnvelope()
        }
        val iv = envelope.copyOfRange(offset, offset + ivLength)
        offset += ivLength
        return ParsedHeader(iterations, salt, iv, offset)
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
}
