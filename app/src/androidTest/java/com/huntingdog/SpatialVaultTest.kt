// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.entitlement.*
import com.huntingdog.data.map.SpatialExchangeCodec
import com.huntingdog.data.vault.*
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpatialVaultTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun pin(id: String) = VaultPin(id, PinType.TRAP, "Trap", 45.0, -93.0,
        trapCheckIntervalHours = 24, lastCheckedUtc = 1, createdAtUtc = 1, updatedAtUtc = 1)

    @Test fun encryptedPinEditsAndTrackIoSurviveReopen() = runBlocking {
        val name = "spatial_${UUID.randomUUID()}.db"
        val track = BreadcrumbTrack("track", "Private track", listOf(TrackPoint(45.0, -93.0), TrackPoint(45.1, -93.1)), 1)
        val edited = pin("trap").copy(title = "Checked trap", updatedAtUtc = 2, facingBearingDeg = 180.0)
        VaultDatabase.open(context, name).useVault { db ->
            val repository = VaultRepository(db.dao())
            repository.addPin(pin("trap"))
            repository.editPin(edited)
            val parsed = SpatialExchangeCodec.importGpx(SpatialExchangeCodec.exportGpx(emptyList(), true, listOf(track)))
            repository.importSpatial(parsed.pins, parsed.tracks)
        }
        val bytes = context.getDatabasePath(name).readBytes()
        assertFalse(bytes.take(16).toByteArray().contentEquals("SQLite format 3\u0000".toByteArray()))
        VaultDatabase.open(context, name).useVault { db ->
            assertEquals(edited, db.dao().pins().single())
            assertEquals(listOf(track), db.dao().observeTracks().first())
            val export = SpatialExchangeCodec.exportGeoJson(db.dao().pins(), tracks = db.dao().observeTracks().first())
            assertTrue(SpatialExchangeCodec.importGeoJson(export).pins.isEmpty())
            assertTrue(SpatialExchangeCodec.importGeoJson(export).tracks.isEmpty())
        }
    }

    @Test fun pinCapIsAtomicAndProCanExceedIt() = runBlocking {
        VaultDatabase.open(context, "cap_${UUID.randomUUID()}.db").useVault { db ->
            val repository = VaultRepository(db.dao())
            repeat(25) { repository.addPin(pin("$it")) }
            try { repository.addPin(pin("overflow")); fail("Free pin limit bypassed") } catch (_: IllegalArgumentException) { }
            repository.editPin(pin("0").copy(title = "Edit at capacity"))
            try {
                repository.importSpatial(listOf(pin("import")), emptyList())
                fail("Import bypassed free pin limit")
            } catch (_: IllegalArgumentException) { }
            assertEquals(25, db.dao().pinCount())
            VaultRepository(db.dao()) { EntitlementSnapshot(EntitlementTier.LIFETIME_PRO) }.addPin(pin("pro"))
            assertEquals(26, db.dao().pinCount())
        }
    }

    @Test fun editingCannotRetypeASecretSpot() = runBlocking {
        VaultDatabase.open(context, "secret_edit_${UUID.randomUUID()}.db").useVault { db ->
            val repository = VaultRepository(db.dao())
            repository.addPin(pin("secret").copy(type = PinType.SECRET_FISHING_SPOT))
            try {
                repository.editPin(pin("secret").copy(type = PinType.CAMP, visibility = PinVisibility.EXPORTABLE))
                fail("Secret was reclassified")
            } catch (_: Exception) { }
            assertEquals(PinType.SECRET_FISHING_SPOT, db.dao().pins().single().type)
            assertTrue(repository.meshExport().isEmpty())
        }
    }

    @Test fun reopenedVaultWithoutTriggersRegainsSecretGuards() = runBlocking {
        val name = "trigger_restore_${UUID.randomUUID()}.db"
        val secret = pin("guarded").copy(type = PinType.SECRET_FISHING_SPOT)
        VaultDatabase.open(context, name).useVault { db ->
            db.dao().insertPin(secret)
            listOf("secret_spot_insert_guard", "secret_spot_update_guard", "secret_spot_retype_guard").forEach { trigger ->
                db.openHelper.writableDatabase.execSQL("DROP TRIGGER IF EXISTS $trigger")
            }
        }
        VaultDatabase.open(context, name).useVault { db ->
            try {
                db.dao().insertPin(secret.copy(id = "smuggled", visibility = PinVisibility.EXPORTABLE))
                fail("Insert guard was not restored on open")
            } catch (_: Exception) { }
            try {
                db.dao().updatePin(secret.copy(type = PinType.CAMP, visibility = PinVisibility.EXPORTABLE))
                fail("Retype guard was not restored on open")
            } catch (_: Exception) { }
            assertEquals(listOf(secret), db.dao().pins())
        }
    }

    @Test fun versionOneMigrationRetainsPinsJournalAndSecretGuards() = runBlocking {
        val name = "migration_${UUID.randomUUID()}.db"
        VaultDatabase.open(context, name).useVault { db ->
            db.dao().insertPin(pin("retained").copy(type = PinType.SECRET_FISHING_SPOT))
            db.dao().insertJournal(JournalEntry("entry", "Retained", "Private content", 1))
            db.openHelper.writableDatabase.execSQL("DROP TABLE breadcrumb_tracks")
            // v1 had no tombstone columns (Plan D, vault v5); a genuine v1
            // forge drops them so Migration(4,5) can add them back.
            db.openHelper.writableDatabase.execSQL("ALTER TABLE tactical_pins DROP COLUMN deleted")
            db.openHelper.writableDatabase.execSQL("ALTER TABLE tactical_pins DROP COLUMN deleted_at_utc")
            db.openHelper.writableDatabase.execSQL("PRAGMA user_version=1")
            db.openHelper.writableDatabase.execSQL("UPDATE room_master_table SET identity_hash='df168f7f1061db8ca7a872767377fd2e' WHERE id=42")
        }
        VaultDatabase.open(context, name).useVault { db ->
            assertEquals("retained", db.dao().pins().single().id)
            assertEquals("Private content", db.dao().journal().single().body)
            assertTrue(db.dao().observeTracks().first().isEmpty())
            try {
                db.openHelper.writableDatabase.execSQL("UPDATE tactical_pins SET visibility='EXPORTABLE'")
                fail("Migration removed secret visibility guard")
            } catch (_: Exception) { }
            assertEquals(PinVisibility.PRIVATE_VAULT, db.dao().pins().single().visibility)
        }
    }

    // Plan D, A-P2-15: delete tombstones the row instead of hard-deleting it.
    // The row is retained in the table, but the UI flow, mesh export and
    // GPX export no longer see it.
    @Test fun deletePinTombstonesInsteadOfDeleting() = runBlocking {
        val name = "tombstone_${UUID.randomUUID()}.db"
        val shared = VaultPin("shared", PinType.CAMP, "Shared camp", 46.0, -94.5,
            visibility = PinVisibility.TRUSTED_MESH, createdAtUtc = 1, updatedAtUtc = 1)
        val live = VaultPin("live", PinType.CAMP, "Live trap", 45.0, -93.0,
            createdAtUtc = 1, updatedAtUtc = 1)
        VaultDatabase.open(context, name).useVault { db ->
            val repository = VaultRepository(db.dao())
            repository.addPin(shared)
            repository.addPin(live)
            repository.deletePin("shared")
            val stored = db.dao().pins()
            assertEquals(2, stored.size)
            val tombstoned = stored.single { it.id == "shared" }
            assertTrue(tombstoned.deleted)
            assertNotNull(tombstoned.deletedAtUtc)
            assertEquals(listOf("live"), db.dao().observePins().first().map { it.id })
            assertTrue(repository.meshExport().isEmpty())
            assertTrue(db.dao().meshCandidates().isEmpty())
            val export = SpatialExchangeCodec.exportGpx(db.dao().observePins().first(), true, emptyList())
            assertTrue(export.contains("Live trap"))
            assertFalse(export.contains("Shared camp"))
        }
    }

    // Plan D, A-P2-15: Migration(4,5) adds the tombstone columns; existing
    // pins read back live (deleted = 0) and the tombstone works afterwards.
    @Test fun versionFourMigrationToFiveAddsTombstoneColumns() = runBlocking {
        val name = "migration45_${UUID.randomUUID()}.db"
        VaultDatabase.open(context, name).useVault { db ->
            db.dao().insertPin(pin("retained"))
            db.openHelper.writableDatabase.execSQL("ALTER TABLE tactical_pins DROP COLUMN deleted")
            db.openHelper.writableDatabase.execSQL("ALTER TABLE tactical_pins DROP COLUMN deleted_at_utc")
            db.openHelper.writableDatabase.execSQL("PRAGMA user_version=4")
            db.openHelper.writableDatabase.execSQL(
                "UPDATE room_master_table SET identity_hash='03d9e36633e15ae02bfac5336668da85' WHERE id=42"
            )
        }
        VaultDatabase.open(context, name).useVault { db ->
            val retained = db.dao().pins().single()
            assertEquals("retained", retained.id)
            assertFalse(retained.deleted)
            assertNull(retained.deletedAtUtc)
            VaultRepository(db.dao()).deletePin("retained")
            assertTrue(db.dao().pins().single().deleted)
            assertTrue(db.dao().observePins().first().isEmpty())
        }
    }
}
