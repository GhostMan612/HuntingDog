// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

data class KeySecurityInfo(val level: String, val rawSecurityLevel: Int?, val strongBoxAdvertised: Boolean)

object KeySecurityProbe {
    fun existingKey(context: Context, alias: String): KeySecurityInfo {
        val advertised = Build.VERSION.SDK_INT >= 28 &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(alias, null) as? SecretKey ?: return KeySecurityInfo("UNAVAILABLE", null, advertised)
        return describe(key, advertised)
    }

    fun strongBoxProbe(context: Context): String {
        if (Build.VERSION.SDK_INT < 28 || !context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)) {
            return "NOT_ADVERTISED"
        }
        val alias = "${context.packageName}.qa.strongbox.${UUID.randomUUID()}"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return try {
            val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).setIsStrongBoxBacked(true).build())
                generateKey()
            }
            describe(key, true).level
        } catch (failure: Exception) {
            "UNAVAILABLE:${failure.javaClass.simpleName}"
        } finally { if (store.containsAlias(alias)) store.deleteEntry(alias) }
    }

    private fun describe(key: SecretKey, advertised: Boolean): KeySecurityInfo {
        val info = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT < 31) {
            return KeySecurityInfo(if (info.isInsideSecureHardware) "HARDWARE_UNSPECIFIED" else "SOFTWARE", null, advertised)
        }
        val raw = info.securityLevel
        val level = when (raw) {
            KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT"
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
            KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> "UNKNOWN_SECURE"
            else -> "UNKNOWN($raw)"
        }
        return KeySecurityInfo(level, raw, advertised)
    }
}
