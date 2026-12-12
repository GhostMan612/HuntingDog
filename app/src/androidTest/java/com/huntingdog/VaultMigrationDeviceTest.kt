// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.recon.ReconMissionPlan
import com.huntingdog.core.recon.ReconWaypoint
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultKeyStore
import com.huntingdog.data.vault.VaultRepository
import java.io.File
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P3-c / NEW-V4-T1: genuine migration tests.
 *
 * The old tests forged a "v1"/"v2"/"v3" database by opening a CURRENT-version
 * DB, dropping a table, setting PRAGMA user_version and forging
 * room_master_table.identity_hash. The secret-guard triggers were already
 * present in the file before the "migration" ran, so those tests proved only
 * that a v4 file with pre-existing triggers survives a reopen — they could
 * never prove Migration(1, 2) (or (2, 3), (3, 4)) installs anything.
 *
 * These tests build a genuine old-version database instead: the exact
 * CREATE TABLE / CREATE INDEX statements from the checked-in Room schema
 * JSONs (app/schemas/.../VaultDatabase/{1,2,3}.json), the genuine identity
 * hash from the same JSON, SQLCipher-encrypted with the real vault key, and
 * nothing else. VaultDatabase.open() then runs the real migrations. The
 * assertions prove the migration created the new tables (breadcrumb_tracks
 * / mesh tables / drone_missions did not exist before the open) and
 * installed the secret-guard triggers, and that pins/journal/ledger data
 * survived.
 *
 * Fidelity note: the schema JSONs' CREATE statements are reproduced verbatim
 * here (with ${TABLE_NAME} replaced by the real table name) because the
 * JSONs are not packaged into the test APK; if a future schema change moves
 * a column, the matching test fails loudly instead of silently testing a
 * different shape.
 */
@RunWith(AndroidJUnit4::class)
class VaultMigrationDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    // Genuine identity hashes, copied from the schema JSONs.
    private val hashV1 = "df168f7f1061db8ca7a872767377fd2e"
    private val hashV2 = "6a101cb48601ea5ee99dd1cdf52ec4fa"
    private val hashV3 = "8f7cf51277fb169f0b176ad4599711ec"
    private val hashV4 = "03d9e36633e15ae02bfac5336668da85"

    private val pinsV1Sql = listOf(
        """CREATE TABLE IF NOT EXISTS `tactical_pins` (`pin_id` TEXT NOT NULL, `pin_type` TEXT NOT NULL, `title` TEXT NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL, `altitude_m` REAL, `facing_bearing_deg` REAL, `visibility` TEXT NOT NULL, `trap_check_interval_hours` INTEGER, `last_checked_utc` INTEGER, `notes` TEXT NOT NULL, `created_at_utc` INTEGER NOT NULL, `updated_at_utc` INTEGER NOT NULL, PRIMARY KEY(`pin_id`))""",
        """CREATE TABLE IF NOT EXISTS `field_journal_entries` (`entry_id` TEXT NOT NULL, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `created_at_utc` INTEGER NOT NULL, `pin_id` TEXT, `voice_transcript` TEXT, `lat` REAL, `lon` REAL, `barometer_hpa` REAL, `wind_dir_deg` REAL, `wind_speed_mps` REAL, `temp_c` REAL, `moon_phase` TEXT, `media_rel_path` TEXT, `exif_stripped` INTEGER NOT NULL, PRIMARY KEY(`entry_id`), FOREIGN KEY(`pin_id`) REFERENCES `tactical_pins`(`pin_id`) ON UPDATE NO ACTION ON DELETE SET NULL )""",
        "CREATE INDEX IF NOT EXISTS `idx_pins_type_vis` ON `tactical_pins` (`pin_type`, `visibility`)",
        "CREATE INDEX IF NOT EXISTS `index_field_journal_entries_pin_id` ON `field_journal_entries` (`pin_id`)",
        "CREATE INDEX IF NOT EXISTS `idx_journal_created` ON `field_journal_entries` (`created_at_utc`)"
    )

    private val tracksV2Sql = listOf(
        """CREATE TABLE IF NOT EXISTS `breadcrumb_tracks` (`track_id` TEXT NOT NULL, `name` TEXT NOT NULL, `points_json` TEXT NOT NULL, `started_at_utc` INTEGER NOT NULL, `ended_at_utc` INTEGER, `visibility` TEXT NOT NULL, PRIMARY KEY(`track_id`))"""
    )

    private val meshV3Sql = listOf(
        """CREATE TABLE IF NOT EXISTS `mesh_peers` (`peer_id` TEXT NOT NULL, `display_name` TEXT NOT NULL, `ed25519_pubkey_hex` TEXT NOT NULL, `x25519_pubkey_hex` TEXT NOT NULL, `last_seen_utc` INTEGER, `trust_level` TEXT NOT NULL, PRIMARY KEY(`peer_id`))""",
        """CREATE TABLE IF NOT EXISTS `mesh_ledger` (`packet_id` TEXT NOT NULL, `sender_peer_id` TEXT NOT NULL, `packet_type` TEXT NOT NULL, `cbor_payload` BLOB NOT NULL, `signature_hex` TEXT NOT NULL, `received_at_utc` INTEGER NOT NULL, PRIMARY KEY(`packet_id`))""",
        "CREATE UNIQUE INDEX IF NOT EXISTS `idx_mesh_peers_ed25519` ON `mesh_peers` (`ed25519_pubkey_hex`)",
        "CREATE INDEX IF NOT EXISTS `idx_mesh_received` ON `mesh_ledger` (`received_at_utc`)"
    )

    private val droneV4Sql = listOf(
        """CREATE TABLE IF NOT EXISTS `drone_missions` (`mission_id` TEXT NOT NULL, `name` TEXT NOT NULL, `adapter_type` TEXT NOT NULL, `home_lat` REAL NOT NULL, `home_lon` REAL NOT NULL, `waypoints_json` TEXT NOT NULL, `rth_altitude_m` REAL NOT NULL, `vlos_confirmed` INTEGER NOT NULL, `dnr_compliance_ack` INTEGER NOT NULL, `status` TEXT NOT NULL, `captured_media_json` TEXT NOT NULL DEFAULT '[]', `created_at_utc` INTEGER NOT NULL, PRIMARY KEY(`mission_id`))"""
    )

    @Test fun genuineVersionOneMigrationRetainsPinsJournalAndInstallsSecretGuards() = runBlocking {
        val name = "mig_v1_${UUID.randomUUID()}.db"
        withVersionedDb(name, 1, hashV1, pinsV1Sql) { db ->
            insertPin(db, "retained", "SECRET_FISHING_SPOT", "PRIVATE_VAULT")
            db.execSQL(
                "INSERT INTO field_journal_entries (entry_id, title, body, created_at_utc, exif_stripped) VALUES (?, ?, ?, ?, ?)",
                arrayOf("entry", "Retained", "Private content", 1, 0)
            )
        }
        VaultDatabase.open(context, name).useVault { db ->
            assertEquals("retained", db.dao().pins().single().id)
            assertEquals("Private content", db.dao().journal().single().body)
            // breadcrumb_tracks did not exist before the open: Migration(1, 2)
            // is the only thing that could have created it.
            assertTrue(db.dao().observeTracks().first().isEmpty())
            assertSecretGuardsInstalled(db)
            assertSecretGuardFires(db)
            assertEquals("retained", db.dao().pins().single().id)
        }
        deleteDbAndKey(name)
    }

    @Test fun genuineVersionTwoMigrationRetainsTracksAndCreatesMeshTables() = runBlocking {
        val name = "mig_v2_${UUID.randomUUID()}.db"
        withVersionedDb(name, 2, hashV2, pinsV1Sql + tracksV2Sql) { db ->
            insertPin(db, "retained", "SECRET_FISHING_SPOT", "PRIVATE_VAULT")
            db.execSQL(
                "INSERT INTO field_journal_entries (entry_id, title, body, created_at_utc, exif_stripped) VALUES (?, ?, ?, ?, ?)",
                arrayOf("entry", "Retained", "Private content", 1, 0)
            )
            db.execSQL(
                "INSERT INTO breadcrumb_tracks (track_id, name, points_json, started_at_utc, visibility) VALUES (?, ?, ?, ?, ?)",
                arrayOf("track", "Private track", "[]", 1, "PRIVATE_VAULT")
            )
        }
        VaultDatabase.open(context, name).useVault { db ->
            assertEquals("retained", db.dao().pins().single().id)
            assertEquals("Private content", db.dao().journal().single().body)
            assertEquals("track", db.dao().observeTracks().first().single().id)
            // mesh_peers / mesh_ledger did not exist before the open:
            // Migration(2, 3) is the only thing that could have created them.
            assertTrue(db.dao().peers().isEmpty())
            assertTrue(db.dao().ledger().isEmpty())
            assertSecretGuardsInstalled(db)
            assertSecretGuardFires(db)
        }
        deleteDbAndKey(name)
    }

    @Test fun genuineVersionThreeMigrationPreservesPinsJournalLedgerAndSecretGuards() = runBlocking {
        val name = "mig_v3_${UUID.randomUUID()}.db"
        val ledgerPacketId = UUID.randomUUID().toString()
        withVersionedDb(name, 3, hashV3, pinsV1Sql + tracksV2Sql + meshV3Sql) { db ->
            insertPin(db, "recon-secret", "SECRET_FISHING_SPOT", "PRIVATE_VAULT")
            db.execSQL(
                "INSERT INTO field_journal_entries (entry_id, title, body, created_at_utc, exif_stripped) VALUES (?, ?, ?, ?, ?)",
                arrayOf("recon-entry", "Retained", "encrypted sentinel", 1, 0)
            )
            db.execSQL(
                "INSERT INTO mesh_ledger (packet_id, sender_peer_id, packet_type, cbor_payload, signature_hex, received_at_utc) VALUES (?, ?, ?, ?, ?, ?)",
                arrayOf(ledgerPacketId, "b".repeat(32), "TEXT_MSG", byteArrayOf(1, 2, 3), "ab", 1000)
            )
        }
        VaultDatabase.open(context, name).useVault { db ->
            val repository = VaultRepository(db.dao())
            assertEquals("recon-secret", db.dao().pins().single().id)
            assertEquals("encrypted sentinel", db.dao().journal().single().body)
            assertEquals(listOf(ledgerPacketId), repository.ledgerEntries().map { it.packetId })
            // drone_missions did not exist before the open: Migration(3, 4)
            // is the only thing that could have created it.
            assertTrue(db.dao().droneMissions().isEmpty())
            repository.saveDroneMission(samplePlan())
            assertEquals(1, db.dao().droneMissions().size)
            assertSecretGuardsInstalled(db)
            assertSecretGuardFires(db)
            assertEquals("recon-secret", db.dao().pins().single().id)
        }
        deleteDbAndKey(name)
    }

    @Test fun genuineVersionFourMigrationAddsGeofenceColumnAndRetainsPins() = runBlocking {
        // REA auto-copy wave 2, item 02 (geofence build, spec
        // docs/rea/specs/geofence-model.md section 5.1): a genuine v4
        // database opened through VaultDatabase.open() runs the real
        // Migration(4, 5) then Migration(5, 6). A genuine v5 database
        // cannot be forged yet — 5.json was never exported (no Android
        // toolchain on the authoring VM), so the genuine v5 identity hash
        // is unknown; starting from v4 exercises the (5, 6) step itself
        // without forging a hash. See ProductionVaultSchemaTest.
        val name = "mig_v4_${UUID.randomUUID()}.db"
        withVersionedDb(name, 4, hashV4, pinsV1Sql + tracksV2Sql + meshV3Sql + droneV4Sql) { db ->
            insertPin(db, "retained", "CAMP", "TRUSTED_MESH")
            insertPin(db, "secret-retained", "SECRET_FISHING_SPOT", "PRIVATE_VAULT")
        }
        VaultDatabase.open(context, name).useVault { db ->
            val pins = db.dao().pins()
            assertEquals(setOf("retained", "secret-retained"), pins.map { it.id }.toSet())
            // Every pre-existing pin reads back with no geofence.
            assertTrue(pins.all { it.geofence == null })
            // The geofence_json column exists (Migration 5, 6 ran) and a
            // geofence survives a save -> reload round-trip through it.
            val retained = pins.first { it.id == "retained" }
            val geofenced = retained.copy(
                geofence = com.huntingdog.data.vault.PinGeofence(circleRadiusM = 250)
            )
            db.dao().updatePin(com.huntingdog.data.vault.VaultPolicy.forStorage(geofenced))
            assertEquals(250, db.dao().pins().first { it.id == "retained" }.geofence?.circleRadiusM)
            // delta_journal did not exist before the open: Migration(4, 5)
            // is the only thing that could have created it.
            assertTrue(db.deltaJournalDao().all().isEmpty())
            assertSecretGuardsInstalled(db)
            // The secret-spot guard still fires after both migrations.
            // (assertSecretGuardFires assumes a single secret pin, so the
            // targeted check is inline here.)
            try {
                db.openHelper.writableDatabase.execSQL(
                    "UPDATE tactical_pins SET visibility='EXPORTABLE' WHERE pin_id='secret-retained'"
                )
                throw AssertionError("Migration removed secret visibility guard")
            } catch (_: Exception) {
            }
            assertEquals(
                PinVisibility.PRIVATE_VAULT,
                db.dao().pins().first { it.id == "secret-retained" }.visibility
            )
        }
        deleteDbAndKey(name)
    }

    private fun insertPin(db: SupportSQLiteDatabase, id: String, type: String, visibility: String) {
        db.execSQL(
            "INSERT INTO tactical_pins (pin_id, pin_type, title, lat, lon, visibility, notes, created_at_utc, updated_at_utc) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf(id, type, "Secret retained", 45.0, -93.0, visibility, "", 1, 1)
        )
    }

    private fun assertSecretGuardsInstalled(db: VaultDatabase) {
        val count = db.openHelper.writableDatabase.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name IN " +
                "('secret_spot_insert_guard', 'secret_spot_update_guard', 'secret_spot_retype_guard')"
        ).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }
        assertEquals(3, count)
    }

    private suspend fun assertSecretGuardFires(db: VaultDatabase) {
        try {
            db.openHelper.writableDatabase.execSQL("UPDATE tactical_pins SET visibility='EXPORTABLE'")
            throw AssertionError("Migration removed secret visibility guard")
        } catch (_: Exception) {
        }
        assertEquals(PinVisibility.PRIVATE_VAULT, db.dao().pins().single().visibility)
    }

    /**
     * Builds a genuine old-version vault DB: SQLCipher-encrypted with the
     * real vault key, the schema JSONs' CREATE statements, the genuine
     * identity hash, and the seeded rows — then closes it, so the next
     * VaultDatabase.open() runs the real migrations against it.
     */
    private fun withVersionedDb(
        name: String,
        version: Int,
        identityHash: String,
        createSql: List<String>,
        seed: (SupportSQLiteDatabase) -> Unit
    ) {
        System.loadLibrary("sqlcipher")
        val password = VaultKeyStore(context, name).loadOrCreate()
        try {
            val factory = SupportOpenHelperFactory(password)
            val helper = factory.create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(name)
                    .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            createSql.forEach { db.execSQL(it) }
                            db.execSQL(
                                "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)"
                            )
                            db.execSQL(
                                "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, ?)",
                                arrayOf(identityHash)
                            )
                            seed(db)
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int
                        ) = Unit
                    })
                    .build()
            )
            helper.writableDatabase.close()
            helper.close()
        } finally {
            password.fill(0)
        }
    }

    private fun deleteDbAndKey(name: String) {
        context.getDatabasePath(name).delete()
        File(context.noBackupFilesDir, "$name.key").delete()
        File(context.noBackupFilesDir, "$name.key.bak").delete()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .deleteEntry("${context.packageName}.vault.$name.v1")
        }
    }

    private fun samplePlan(id: String = "recon-device") = ReconMissionPlan(
        id = id,
        name = "Trail inspection",
        homeLat = 46.0,
        homeLon = -94.5,
        waypoints = listOf(
            ReconWaypoint(46.0, -94.5, 60.0, capturePhoto = true, hoverSeconds = 3),
            ReconWaypoint(46.001, -94.5, 80.0, capturePhoto = false, hoverSeconds = 0)
        ),
        rthAltitudeM = 60.0,
        vlosConfirmed = true,
        lawfulNonHuntingConfirmed = true,
        createdAtUtc = 1_700_000_000_000L
    )
}
