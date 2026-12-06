// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.data.vault.VaultKeyStore
import java.io.File
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A-P3-1 device tests. A torn vault-key base with an intact .bak used to be
 * a whole-vault lockout: the envelope check / GCM decrypt threw, and the
 * create-path guard (a vault DB already exists) blocked regeneration.
 */
@RunWith(AndroidJUnit4::class)
class VaultKeyStoreDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun tornKeyBaseWithIntactBackupAndExistingVaultDbRecovers() {
        val name = "planb_key_${UUID.randomUUID()}.db"
        val keyFile = File(context.noBackupFilesDir, "$name.key")
        val backupFile = File(context.noBackupFilesDir, "$name.key.bak")
        val dbFile = context.getDatabasePath(name)
        val alias = "${context.packageName}.vault.$name.v1"
        var created: ByteArray? = null
        try {
            created = VaultKeyStore(context, name).loadOrCreate()
            assertTrue(keyFile.exists())
            // The .bak holds the previous good copy, as AtomicFile leaves it
            // after a rewrite.
            keyFile.copyTo(backupFile, overwrite = true)
            val goodEnvelope = keyFile.readBytes()
            // An existing vault DB: the old code's dead end — the create
            // path refuses to mint a replacement key while a DB exists.
            dbFile.parentFile?.mkdirs()
            dbFile.writeBytes(byteArrayOf(0))
            val corruptions = listOf<(File) -> Unit>(
                { file -> file.writeBytes(goodEnvelope.copyOf(goodEnvelope.size / 2)) },
                { file -> file.writeBytes(ByteArray(goodEnvelope.size) { (it * 31 + 7).toByte() }) }
            )
            for (corrupt in corruptions) {
                corrupt(keyFile)
                val recovered = VaultKeyStore(context, name).loadOrCreate()
                assertArrayEquals(created, recovered)
                recovered.fill(0)
                // Base re-materialised: the .bak is no longer the only copy.
                assertTrue(keyFile.exists())
                backupFile.delete()
                val fromBaseAlone = VaultKeyStore(context, name).loadOrCreate()
                assertArrayEquals(created, fromBaseAlone)
                fromBaseAlone.fill(0)
                // Restore the intact .bak for the next corruption round.
                keyFile.copyTo(backupFile, overwrite = true)
            }
        } finally {
            created?.fill(0)
            dbFile.delete()
            keyFile.delete()
            backupFile.delete()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
            }
        }
    }

    @Test fun tornKeyBaseAndTornBackupStillFailsInsteadOfResetting() {
        val name = "planb_key_${UUID.randomUUID()}.db"
        val keyFile = File(context.noBackupFilesDir, "$name.key")
        val backupFile = File(context.noBackupFilesDir, "$name.key.bak")
        val alias = "${context.packageName}.vault.$name.v1"
        var created: ByteArray? = null
        try {
            created = VaultKeyStore(context, name).loadOrCreate()
            keyFile.copyTo(backupFile, overwrite = true)
            keyFile.writeBytes(ByteArray(8) { 0x41 })
            backupFile.writeBytes(ByteArray(8) { 0x42 })
            var failed = false
            try {
                VaultKeyStore(context, name).loadOrCreate()
            } catch (_: Exception) {
                failed = true
            }
            assertTrue(failed)
        } finally {
            created?.fill(0)
            keyFile.delete()
            backupFile.delete()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
            }
        }
    }
}
