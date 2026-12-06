// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.huntingdog.core.sensors.KeySecurityInfo
import com.huntingdog.core.sensors.KeySecurityProbe
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class VaultKeyStore(private val context: Context, private val databaseName: String) {
    init {
        require(Regex("[a-zA-Z0-9_.-]+").matches(databaseName))
    }

    private val alias = "${context.packageName}.vault.$databaseName.v1"
    private val wrapped = AtomicFile(File(context.noBackupFilesDir, "$databaseName.key"))

    fun securityInfo(): KeySecurityInfo = KeySecurityProbe.existingKey(context, alias)

    fun loadOrCreate(): ByteArray = synchronized(lock) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (wrapped.baseFile.exists() || File(wrapped.baseFile.path + ".bak").exists()) {
            val secret = store.getKey(alias, null) as? SecretKey
                ?: error("Vault wrapping key is unavailable; no data was reset")
            // A-P3-1: validity-based .bak fallback, same shape as P1#2 in
            // AndroidMeshIdentityStore. AtomicFile.openRead() falls back to
            // .bak only when the base is ABSENT; a present-but-torn .key base
            // (crash during the one-time first-creation write) used to throw
            // out of the envelope check / GCM decrypt with an intact .bak
            // never consulted. That was a whole-vault lockout: unlike the
            // mesh identity there is no regeneration path, and the guard
            // below blocks the create path whenever a vault DB exists. Any
            // envelope size/version failure or GCM decrypt failure now
            // retries from <name>.key.bak, and a successful recovery
            // re-writes the base via the startWrite/finishWrite path.
            var password: ByteArray
            var recoveredFromBackup = false
            try {
                password = unwrap(secret, wrapped.openRead().use { it.readBytes() })
            } catch (baseFailure: Exception) {
                val backupFile = File(wrapped.baseFile.path + ".bak")
                if (!backupFile.exists()) throw baseFailure
                password = unwrap(secret, backupFile.readBytes())
                recoveredFromBackup = true
            }
            if (recoveredFromBackup) {
                try {
                    writeWrapped(wrap(secret, password))
                } catch (failure: Exception) {
                    password.fill(0)
                    throw failure
                }
            }
            return@synchronized password
        }
        check(!context.getDatabasePath(databaseName).exists()) {
            "Existing vault has no wrapped key; recovery required, no data was reset"
        }
        val secret = (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).run {
            init(KeyGenParameterSpec.Builder(
                alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
        val password = ByteArray(32).also { SecureRandom().nextBytes(it) }
        try {
            val envelope = wrap(secret, password)
            writeWrapped(envelope)
            password
        } catch (failure: Exception) {
            password.fill(0)
            throw failure
        }
    }

    /** Validates the envelope header and GCM-decrypts it. Throws on a torn base. */
    private fun unwrap(secret: SecretKey, envelope: ByteArray): ByteArray {
        require(envelope.size == 1 + 12 + 32 + 16 && envelope[0] == 1.toByte()) {
            "Invalid vault key envelope; no data was reset"
        }
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, envelope.copyOfRange(1, 13)))
            updateAAD(alias.toByteArray(Charsets.UTF_8))
            doFinal(envelope.copyOfRange(13, envelope.size))
        }
    }

    /** Builds the versioned envelope: 1 || IV (12) || GCM ciphertext (32 + 16 tag). */
    private fun wrap(secret: SecretKey, password: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, secret)
            updateAAD(alias.toByteArray(Charsets.UTF_8))
        }
        return byteArrayOf(1) + cipher.iv + cipher.doFinal(password)
    }

    private fun writeWrapped(envelope: ByteArray) {
        val output = wrapped.startWrite()
        try {
            output.write(envelope)
            wrapped.finishWrite(output)
        } catch (failure: Exception) {
            wrapped.failWrite(output)
            throw failure
        }
    }

    companion object {
        private val lock = Any()
    }
}
