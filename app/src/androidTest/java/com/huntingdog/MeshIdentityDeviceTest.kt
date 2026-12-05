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
}
