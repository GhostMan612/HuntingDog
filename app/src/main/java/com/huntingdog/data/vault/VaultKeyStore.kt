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
            val envelope = wrapped.openRead().use { it.readBytes() }
            require(envelope.size == 1 + 12 + 32 + 16 && envelope[0] == 1.toByte()) {
                "Invalid vault key envelope; no data was reset"
            }
            return@synchronized Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, envelope.copyOfRange(1, 13)))
                updateAAD(alias.toByteArray(Charsets.UTF_8))
                doFinal(envelope.copyOfRange(13, envelope.size))
            }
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
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, secret)
                updateAAD(alias.toByteArray(Charsets.UTF_8))
            }
            val envelope = byteArrayOf(1) + cipher.iv + cipher.doFinal(password)
            val output = wrapped.startWrite()
            try {
                output.write(envelope)
                wrapped.finishWrite(output)
            } catch (failure: Exception) {
                wrapped.failWrite(output)
                throw failure
            }
            password
        } catch (failure: Exception) {
            password.fill(0)
            throw failure
        }
    }

    companion object {
        private val lock = Any()
    }
}
