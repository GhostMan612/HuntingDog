// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.mesh.AndroidMeshIdentityStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MeshIdentityDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun backupOnlyIdentityIsRecoveredWithoutRotation() {
        val directory = context.noBackupFilesDir
        val base = File(directory, "mesh_identity.json")
        val backup = File(directory, "mesh_identity.json.bak")
        val originalBase = if (base.exists()) base.readBytes() else null
        val originalBackup = if (backup.exists()) backup.readBytes() else null
        try {
            base.delete()
            backup.delete()
            val created = AndroidMeshIdentityStore(context).loadOrCreate("Recovery Test")
            assertTrue(base.exists())
            assertTrue(base.renameTo(backup))
            assertFalse(base.exists())
            assertTrue(backup.exists())
            val recovered = AndroidMeshIdentityStore(context).loadOrCreate("Recovery Test")
            assertEquals(created.peerId, recovered.peerId)
            assertEquals(created.ed25519PublicKey.toList(), recovered.ed25519PublicKey.toList())
            assertEquals(created.x25519PublicKey.toList(), recovered.x25519PublicKey.toList())
        } finally {
            base.delete()
            backup.delete()
            if (originalBase != null) base.writeBytes(originalBase)
            if (originalBackup != null) backup.writeBytes(originalBackup)
        }
    }

    /**
     * P1#2: a present-but-torn base must fall back to the intact .bak on
     * validity failure, not only on absence. Each corruption (truncated to
     * ~half, emptied, random bytes) is applied to the base while the .bak
     * holds the previous good copy; the same peerId must come back, and the
     * base must be re-materialised afterwards (proven by deleting the .bak
     * and loading from the base alone).
     */
    @Test fun tornBaseWithIntactBackupRecoversSamePeerIdAndRematerialisesBase() {
        val directory = context.noBackupFilesDir
        val base = File(directory, "mesh_identity.json")
        val backup = File(directory, "mesh_identity.json.bak")
        val originalBase = if (base.exists()) base.readBytes() else null
        val originalBackup = if (backup.exists()) backup.readBytes() else null
        try {
            base.delete()
            backup.delete()
            val created = AndroidMeshIdentityStore(context).loadOrCreate("Recovery Test")
            assertTrue(base.exists())
            // The .bak holds the previous good copy, as AtomicFile leaves it
            // after a rewrite: copy the good base aside, then corrupt the base.
            base.copyTo(backup, overwrite = true)
            val goodBase = base.readBytes()
            val corruptions = listOf<(File) -> Unit>(
                { file -> file.writeBytes(goodBase.copyOf(goodBase.size / 2)) },
                { file -> file.writeBytes(ByteArray(0)) },
                { file -> file.writeBytes(ByteArray(goodBase.size) { (it * 31 + 7).toByte() }) }
            )
            for (corrupt in corruptions) {
                corrupt(base)
                val recovered = AndroidMeshIdentityStore(context).loadOrCreate("Recovery Test")
                assertEquals(created.peerId, recovered.peerId)
                assertEquals(created.ed25519PublicKey.toList(), recovered.ed25519PublicKey.toList())
                assertEquals(created.x25519PublicKey.toList(), recovered.x25519PublicKey.toList())
                // Base re-materialised: the .bak is no longer the only copy.
                assertTrue(base.exists())
                backup.delete()
                val fromBaseAlone = AndroidMeshIdentityStore(context).loadOrCreate("Recovery Test")
                assertEquals(created.peerId, fromBaseAlone.peerId)
                // Restore the intact .bak for the next corruption round.
                base.copyTo(backup, overwrite = true)
            }
        } finally {
            base.delete()
            backup.delete()
            if (originalBase != null) base.writeBytes(originalBase)
            if (originalBackup != null) backup.writeBytes(originalBackup)
        }
    }

    /**
     * P1#2 negative: when both the base and the .bak are torn, load must
     * still fail loudly instead of silently minting a fresh identity (which
     * would orphan the peer's pairings).
     */
    @Test fun tornBaseAndTornBackupStillFailsInsteadOfRotating() {
        val directory = context.noBackupFilesDir
        val base = File(directory, "mesh_identity.json")
        val backup = File(directory, "mesh_identity.json.bak")
        val originalBase = if (base.exists()) base.readBytes() else null
        val originalBackup = if (backup.exists()) backup.readBytes() else null
        try {
            base.delete()
            backup.delete()
            AndroidMeshIdentityStore(context).loadOrCreate("Recovery Test")
            base.copyTo(backup, overwrite = true)
            base.writeBytes(ByteArray(8) { 0x41 })
            backup.writeBytes(ByteArray(8) { 0x42 })
            var failed = false
            try {
                AndroidMeshIdentityStore(context).loadOrCreate("Recovery Test")
            } catch (_: Exception) {
                failed = true
            }
            assertTrue(failed)
        } finally {
            base.delete()
            backup.delete()
            if (originalBase != null) base.writeBytes(originalBase)
            if (originalBackup != null) backup.writeBytes(originalBackup)
        }
    }
}
