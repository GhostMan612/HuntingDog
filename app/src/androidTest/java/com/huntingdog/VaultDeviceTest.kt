// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.content.pm.ApplicationInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.data.atlas.AndroidAtlas
import com.huntingdog.data.vault.*
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VaultDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun name() = "instrumentation_${UUID.randomUUID()}.db"

    @Test fun wrongKeyAndPlainSqliteCannotReadOrDestroyVault() = runBlocking {
        val name = name()
        VaultDatabase.open(context, name).useVault {
            it.dao().insertJournal(JournalEntry("sentinel", "Private", "encrypted-body", 1))
        }
        val file = context.getDatabasePath(name)
        val original = file.readBytes()
        assertTrue(original.isNotEmpty())
        assertFalse(original.take(16).toByteArray().contentEquals("SQLite format 3\u0000".toByteArray()))
        val wrongKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        assertThrows(Exception::class.java) {
            VaultDatabase.open(context, name, wrongKey).useVault { it.openHelper.writableDatabase }
        }
        assertArrayEquals(original, file.readBytes())
        assertThrows(Exception::class.java) {
            android.database.sqlite.SQLiteDatabase.openDatabase(
                file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            ).use { plain -> plain.rawQuery("SELECT * FROM field_journal_entries", null).use { it.moveToFirst() } }
        }
        VaultDatabase.open(context, name).useVault { assertEquals("encrypted-body", it.dao().journal().single().body) }
    }

    @Test fun keystoreReopensWrappedKeyAndRejectsTamperingWithoutReset() {
        val name = name()
        val first = VaultKeyStore(context, name).loadOrCreate()
        assertEquals(32, first.size)
        assertArrayEquals(first, VaultKeyStore(context, name).loadOrCreate())
        val file = File(context.noBackupFilesDir, "$name.key")
        val original = file.readBytes()
        val altered = original.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        file.writeBytes(altered)
        assertThrows(Exception::class.java) { VaultKeyStore(context, name).loadOrCreate() }
        assertArrayEquals(altered, file.readBytes())
        file.writeBytes(original)
        assertArrayEquals(first, VaultKeyStore(context, name).loadOrCreate())
        first.fill(0)
    }

    @Test fun secretSpotsCannotReachMeshUnderAnyCallerVisibility() = runBlocking {
        VaultDatabase.open(context, name()).useVault { db ->
            val repository = VaultRepository(db.dao())
            for (visibility in PinVisibility.entries) {
                repository.addPin(VaultPin(
                    id = visibility.name, type = PinType.SECRET_FISHING_SPOT, title = "Secret",
                    lat = 45.0, lon = -93.0, visibility = visibility, createdAtUtc = 1, updatedAtUtc = 1
                ))
            }
            assertTrue(db.dao().pins().all { it.visibility == PinVisibility.PRIVATE_VAULT })
            assertTrue(repository.meshExport().isEmpty())
            assertThrows(Exception::class.java) {
                db.openHelper.writableDatabase.execSQL("UPDATE tactical_pins SET visibility='TRUSTED_MESH'")
            }
            assertEquals(3, db.dao().pins().size)
        }
    }

    @Test fun mediaProcessingIsRejectedRatherThanClaimed() = runBlocking {
        VaultDatabase.open(context, name()).useVault { db ->
            val repository = VaultRepository(db.dao())
            val attempts = listOf(
                JournalEntry("media", "Media", "body", 1, mediaRelPath = "photo.jpg"),
                JournalEntry("flag", "Flag", "body", 1, exifStripped = true),
            )
            for (entry in attempts) {
                try {
                    repository.addJournal(entry)
                    fail("Unsupported media/EXIF claim was accepted")
                } catch (_: IllegalArgumentException) {
                    // Expected: unsupported media claims are never stored.
                }
            }
            assertTrue(db.dao().journal().isEmpty())
        }
    }

    @Test fun androidAtlasSupportsFts5() {
        AndroidAtlas.open(context).use {
            assertEquals(7, it.regulations().size)
            assertEquals(2, it.publicLands().size)
            assertEquals(14, it.survivalGuides().size)
            for (term in listOf("tourniquet", "purification")) {
                assertEquals(1, it.survivalGuides(term).size)
            }
            assertTrue(it.survivalGuides("hypothermia").map { guide -> guide.id }.contains("surv-hypothermia"))
            assertTrue(it.regulations().all { rule -> rule.statusLabel == "Verify with MN DNR" })
        }
    }

    @Test fun applicationDisablesBackup() {
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    @Test fun missingWrappedKeyNeverSilentlyCreatesANewVaultKey() = runBlocking {
        val name = name()
        VaultDatabase.open(context, name).useVault {
            it.dao().insertJournal(JournalEntry("keep", "Private", "retain original", 1))
        }
        val keyFile = File(context.noBackupFilesDir, "$name.key")
        val savedEnvelope = keyFile.readBytes()
        val originalDatabase = context.getDatabasePath(name).readBytes()
        assertTrue(keyFile.delete()) // This is this test's randomly named fixture only.
        assertThrows(IllegalStateException::class.java) { VaultKeyStore(context, name).loadOrCreate() }
        assertFalse(keyFile.exists())
        assertArrayEquals(originalDatabase, context.getDatabasePath(name).readBytes())
        keyFile.writeBytes(savedEnvelope)
        VaultDatabase.open(context, name).useVault {
            assertEquals("retain original", it.dao().journal().single().body)
        }
    }
}
