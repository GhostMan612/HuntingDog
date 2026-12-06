// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

data class PeerTrust(
    val peerId: String,
    val displayName: String,
    val ed25519PublicKey: ByteArray,
    val x25519PublicKey: ByteArray
) {
    init {
        require(ed25519PublicKey.size == 32 && x25519PublicKey.size == 32) { "Peer public keys must be 32 bytes" }
        require(peerId == MeshKeyMaterial.peerIdFor(ed25519PublicKey, x25519PublicKey)) {
            "Peer ID does not match public keys"
        }
        require(displayName.isNotBlank() && displayName.length <= 64 && displayName.none(Char::isISOControl)) {
            "Invalid peer display name"
        }
    }

    val fingerprint: String get() = MeshKeyMaterial.fingerprintFor(ed25519PublicKey, x25519PublicKey)
    val ed25519PublicKeyHex: String get() = MeshKeyMaterial.hex(ed25519PublicKey)
    val x25519PublicKeyHex: String get() = MeshKeyMaterial.hex(x25519PublicKey)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PeerTrust) return false
        return peerId == other.peerId && displayName == other.displayName &&
            ed25519PublicKey.contentEquals(other.ed25519PublicKey) &&
            x25519PublicKey.contentEquals(other.x25519PublicKey)
    }

    override fun hashCode(): Int {
        var result = peerId.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + ed25519PublicKey.contentHashCode()
        result = 31 * result + x25519PublicKey.contentHashCode()
        return result
    }

    override fun toString(): String = "PeerTrust(peerId=$peerId, displayName=$displayName, fingerprint=$fingerprint)"
}

class MeshIdentity private constructor(
    val displayName: String,
    private val ed25519Seed: ByteArray,
    private val x25519Seed: ByteArray,
    val ed25519PublicKey: ByteArray,
    val x25519PublicKey: ByteArray
) {
    val peerId: String get() = MeshKeyMaterial.peerIdFor(ed25519PublicKey, x25519PublicKey)
    val fingerprint: String get() = MeshKeyMaterial.fingerprintFor(ed25519PublicKey, x25519PublicKey)
    val trust: PeerTrust get() = PeerTrust(peerId, displayName, ed25519PublicKey.copyOf(), x25519PublicKey.copyOf())

    fun sign(message: ByteArray): ByteArray = MeshKeyMaterial.sign(ed25519Seed, message)
    fun agree(peerPublicKey: ByteArray): ByteArray = MeshKeyMaterial.agree(x25519Seed, peerPublicKey)
    internal fun seedBytesForStorage(): ByteArray = ed25519Seed + x25519Seed

    override fun toString(): String =
        "MeshIdentity(peerId=$peerId, displayName=$displayName, fingerprint=$fingerprint, privateKeys=[REDACTED])"

    companion object {
        fun generate(displayName: String): MeshIdentity {
            val clean = cleanDisplayName(displayName)
            val random = SecureRandom()
            val edPair = Ed25519KeyGenerationParameters(random).let {
                org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator().apply { init(it) }.generateKeyPair()
            }
            val xPair = X25519KeyPairGenerator().apply {
                init(X25519KeyGenerationParameters(random))
            }.generateKeyPair()
            val edPrivate = edPair.private as org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
            val xPrivate = xPair.private as X25519PrivateKeyParameters
            // P3-d: zero the transient getEncoded() originals. Only the copies
            // are retained; the originals must not linger in memory.
            val edEncoded = edPrivate.getEncoded()
            val xEncoded = xPrivate.getEncoded()
            try {
                return create(
                    clean,
                    edEncoded.copyOf(),
                    xEncoded.copyOf()
                )
            } finally {
                edEncoded.fill(0)
                xEncoded.fill(0)
            }
        }

        fun fromSeeds(displayName: String, ed25519Seed: ByteArray, x25519Seed: ByteArray): MeshIdentity =
            create(cleanDisplayName(displayName), ed25519Seed.copyOf(), x25519Seed.copyOf())

        private fun create(displayName: String, ed25519Seed: ByteArray, x25519Seed: ByteArray): MeshIdentity {
            require(ed25519Seed.size == 32 && x25519Seed.size == 32) { "Mesh private seeds must be 32 bytes" }
            return MeshIdentity(
                displayName,
                ed25519Seed,
                x25519Seed,
                MeshKeyMaterial.ed25519Public(ed25519Seed),
                MeshKeyMaterial.x25519Public(x25519Seed)
            )
        }

        fun cleanDisplayName(value: String): String {
            val clean = value.trim().replace(Regex("\\p{Cntrl}"), " ")
            require(clean.isNotEmpty() && clean.length <= 64) { "Display name must be 1..64 characters" }
            return clean
        }
    }
}

internal object MeshKeyMaterial {
    fun peerIdFor(ed25519PublicKey: ByteArray, x25519PublicKey: ByteArray): String {
        require(ed25519PublicKey.size == 32 && x25519PublicKey.size == 32)
        val digest = MessageDigest.getInstance("SHA-256").apply {
            update(ed25519PublicKey)
            update(x25519PublicKey)
        }.digest()
        return hex(digest.copyOf(16))
    }

    fun fingerprintFor(ed25519PublicKey: ByteArray, x25519PublicKey: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").apply {
            update(ed25519PublicKey)
            update(x25519PublicKey)
        }.digest()
        return hex(digest).uppercase().chunked(4).joinToString("-")
    }

    fun ed25519Public(seed: ByteArray): ByteArray {
        require(seed.size == 32)
        return Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
    }

    fun x25519Public(seed: ByteArray): ByteArray {
        require(seed.size == 32)
        return X25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
    }

    fun sign(seed: ByteArray, message: ByteArray): ByteArray {
        require(seed.size == 32)
        val signer = Ed25519Signer().apply {
            init(true, Ed25519PrivateKeyParameters(seed, 0))
            update(message, 0, message.size)
        }
        val signature = signer.generateSignature()
        check(signature.size == 64)
        return signature
    }

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        return try {
            val signer = Ed25519Signer().apply {
                init(false, Ed25519PublicKeyParameters(publicKey, 0))
                update(message, 0, message.size)
            }
            signer.verifySignature(signature)
        } catch (_: Exception) {
            false
        }
    }

    fun agree(privateSeed: ByteArray, peerPublic: ByteArray): ByteArray {
        require(privateSeed.size == 32 && peerPublic.size == 32)
        val agreement = X25519Agreement().apply {
            init(X25519PrivateKeyParameters(privateSeed, 0))
        }
        val secret = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(X25519PublicKeyParameters(peerPublic, 0), secret, 0)
        check(secret.any { it != 0.toByte() }) { "Invalid X25519 peer public key" }
        return secret
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun unhex(value: String): ByteArray {
        require(value.length >= 2 && value.length % 2 == 0 && value.matches(Regex("[0-9a-fA-F]+"))) {
            "Expected even-length hexadecimal"
        }
        return ByteArray(value.length / 2) { index ->
            val high = Character.digit(value[index * 2], 16)
            val low = Character.digit(value[index * 2 + 1], 16)
            ((high shl 4) or low).toByte()
        }
    }
}

interface MeshIdentityStore {
    fun loadOrCreate(displayName: String): MeshIdentity
}

class AndroidMeshIdentityStore(context: Context) : MeshIdentityStore {
    private val application = context.applicationContext
    private val file = AtomicFile(File(application.noBackupFilesDir, "mesh_identity.json"))

    @Synchronized
    override fun loadOrCreate(displayName: String): MeshIdentity {
        val clean = MeshIdentity.cleanDisplayName(displayName)
        val backup = file.baseFile.parentFile?.let { File(it, file.baseFile.name + ".bak") }
        if (!file.baseFile.exists() && backup?.exists() != true) {
            val identity = MeshIdentity.generate(clean)
            val seeds = identity.seedBytesForStorage()
            try {
                val stored = StoredMeshIdentity(
                    version = 2,
                    displayName = identity.displayName,
                    ed25519PublicKey = encode(identity.ed25519PublicKey),
                    x25519PublicKey = encode(identity.x25519PublicKey),
                    sealedSeeds = encode(encrypt(seeds, useAad = true))
                )
                writeStored(stored)
            } finally {
                seeds.fill(0)
            }
            return identity
        }
        // P1#2: validity-based .bak fallback. AtomicFile.openRead() falls back
        // to .bak only when the base is ABSENT; a present-but-torn base (crash
        // mid-write) used to throw out of the parse/decrypt/require sequence
        // below with an intact .bak never consulted. Any failure of the base
        // now retries from the .bak file directly (AtomicFile exposes no API
        // for this, so the File computed above is opened explicitly). A
        // successful .bak recovery immediately re-materialises the base, so
        // the .bak is never the only good copy. The same fallback covers the
        // v1->v2 upgrade rewrite inside loadStored: a crash there strands a
        // torn v2 base with a good v1 .bak, and the next load recovers it and
        // re-runs the upgrade.
        val baseExisted = file.baseFile.exists()
        var recoveredFromBackup = !baseExisted
        val (identity, upgradeWroteBase) = try {
            loadStored(readStored())
        } catch (baseFailure: Exception) {
            val backupFile = backup?.takeIf { it.exists() } ?: throw baseFailure
            try {
                loadStored(backupFile.readBytes())
            } catch (backupFailure: Exception) {
                backupFailure.addSuppressed(baseFailure)
                throw backupFailure
            }.also { recoveredFromBackup = true }
        }
        if (recoveredFromBackup && !upgradeWroteBase) {
            rematerialise(identity)
        }
        return identity
    }

    /**
     * Parses, decrypts and validates one stored identity blob.
     * Returns the identity plus whether the v1->v2 upgrade rewrite already
     * wrote the base (in which case the caller must not write it again).
     * Throws on JSON parse failure, decrypt failure, a bad seed length, or a
     * public-key mismatch, so the caller can fall back to the .bak copy.
     */
    private fun loadStored(bytes: ByteArray): Pair<MeshIdentity, Boolean> {
        val stored = Json.decodeFromString<StoredMeshIdentity>(bytes.decodeToString())
        require(stored.version == 1 || stored.version == 2) { "Unsupported mesh identity version" }
        val seeds = decrypt(decode(stored.sealedSeeds), useAad = stored.version == 2)
        try {
            require(seeds.size == 64) { "Corrupt mesh identity" }
            val identity = MeshIdentity.fromSeeds(
                stored.displayName,
                seeds.copyOfRange(0, 32),
                seeds.copyOfRange(32, 64)
            )
            require(encode(identity.ed25519PublicKey) == stored.ed25519PublicKey)
            require(encode(identity.x25519PublicKey) == stored.x25519PublicKey)
            if (stored.version == 1) {
                writeStored(
                    stored.copy(
                        version = 2,
                        sealedSeeds = encode(encrypt(seeds, useAad = true))
                    )
                )
                return identity to true
            }
            return identity to false
        } finally {
            seeds.fill(0)
        }
    }

    /** Re-writes the base file from a recovered identity (v2, AAD-bound). */
    private fun rematerialise(identity: MeshIdentity) {
        val seeds = identity.seedBytesForStorage()
        try {
            writeStored(
                StoredMeshIdentity(
                    version = 2,
                    displayName = identity.displayName,
                    ed25519PublicKey = encode(identity.ed25519PublicKey),
                    x25519PublicKey = encode(identity.x25519PublicKey),
                    sealedSeeds = encode(encrypt(seeds, useAad = true))
                )
            )
        } finally {
            seeds.fill(0)
        }
    }

    private fun readStored(): ByteArray = file.openRead().use { it.readBytes() }

    private fun writeStored(stored: StoredMeshIdentity) {
        val bytes = Json.encodeToString(stored).encodeToByteArray()
        val output = file.startWrite()
        try {
            output.write(bytes)
            output.flush()
            file.finishWrite(output)
        } catch (failure: Exception) {
            runCatching { file.failWrite(output) }
            throw failure
        }
    }

    private fun encrypt(plaintext: ByteArray, useAad: Boolean): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key())
            if (useAad) updateAAD(ALIAS.toByteArray(Charsets.UTF_8))
        }
        return cipher.iv + cipher.doFinal(plaintext)
    }

    private fun decrypt(sealed: ByteArray, useAad: Boolean): ByteArray {
        require(sealed.size > 12) { "Corrupt mesh identity" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed.copyOf(12)))
            if (useAad) updateAAD(ALIAS.toByteArray(Charsets.UTF_8))
        }
        return cipher.doFinal(sealed.copyOfRange(12, sealed.size))
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encode(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)
    private fun decode(value: String): ByteArray = java.util.Base64.getDecoder().decode(value)

    @Serializable
    private data class StoredMeshIdentity(
        val version: Int,
        val displayName: String,
        val ed25519PublicKey: String,
        val x25519PublicKey: String,
        val sealedSeeds: String
    )

    private companion object {
        const val ALIAS = "com.huntingdog.mesh.identity.v1"
    }
}
