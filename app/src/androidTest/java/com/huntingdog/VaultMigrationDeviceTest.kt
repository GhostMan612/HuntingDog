// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.recon.ReconMissionPlan
import com.huntingdog.core.recon.ReconWaypoint
import com.huntingdog.data.vault.MapOverlayEntity
import com.huntingdog.data.vault.MapPresetEntity
import com.huntingdog.data.vault.MapPresetLayerEntity
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.RecordingSessionStatus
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
 *
 * HD-45 adds the same genuine-fixture treatment for populated v6, v7 and
 * v8 sources upgrading to the current v9: live + secret + tombstoned
 * pins, pin-linked and unlinked journal entries, a track, mesh peer and
 * ledger rows, a drone mission and a delta-journal row at every source
 * version, plus a full recording session (segment, fixes, waypoint) at
 * v7/v8 and a stored geofence (circle + WSEN box + notify flags) at v8.
 * After the upgrade the tests verify row counts and key field values,
 * tombstone retention, journal links, zone geometry, session contents,
 * foreign-key integrity, and that the v9 preset tables accept and
 * retain a preset across a close/reopen. Empty-database migration tests
 * lie; these fixtures are populated on purpose.
 */
@RunWith(AndroidJUnit4::class)
class VaultMigrationDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    // Genuine identity hashes, copied from the schema JSONs.
    private val hashV1 = "df168f7f1061db8ca7a872767377fd2e"
    private val hashV2 = "6a101cb48601ea5ee99dd1cdf52ec4fa"
    private val hashV3 = "8f7cf51277fb169f0b176ad4599711ec"
    private val hashV4 = "03d9e36633e15ae02bfac5336668da85"
    private val hashV6 = "21adb71c04c73d0b73b6f21e7f653fca"
    private val hashV7 = "70fbdd4f58cc7441cf46dabe64d00068"
    private val hashV8 = "ce5753d39cb379705db0ed12521f437c"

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

    private val pinsV6Sql = listOf(
        """CREATE TABLE IF NOT EXISTS `tactical_pins` (`pin_id` TEXT NOT NULL, `pin_type` TEXT NOT NULL, `title` TEXT NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL, `altitude_m` REAL, `facing_bearing_deg` REAL, `visibility` TEXT NOT NULL, `trap_check_interval_hours` INTEGER, `last_checked_utc` INTEGER, `notes` TEXT NOT NULL, `created_at_utc` INTEGER NOT NULL, `updated_at_utc` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `deleted_at_utc` INTEGER, PRIMARY KEY(`pin_id`))""",
        """CREATE INDEX IF NOT EXISTS `idx_pins_type_vis` ON `tactical_pins` (`pin_type`, `visibility`)"""
    )

    private val pinsV8Sql = listOf(
        """CREATE TABLE IF NOT EXISTS `tactical_pins` (`pin_id` TEXT NOT NULL, `pin_type` TEXT NOT NULL, `title` TEXT NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL, `altitude_m` REAL, `facing_bearing_deg` REAL, `visibility` TEXT NOT NULL, `trap_check_interval_hours` INTEGER, `last_checked_utc` INTEGER, `notes` TEXT NOT NULL, `created_at_utc` INTEGER NOT NULL, `updated_at_utc` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `deleted_at_utc` INTEGER, `geofence_json` TEXT, PRIMARY KEY(`pin_id`))""",
        """CREATE INDEX IF NOT EXISTS `idx_pins_type_vis` ON `tactical_pins` (`pin_type`, `visibility`)"""
    )

    private val journalSql = listOf(
        """CREATE TABLE IF NOT EXISTS `field_journal_entries` (`entry_id` TEXT NOT NULL, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `created_at_utc` INTEGER NOT NULL, `pin_id` TEXT, `voice_transcript` TEXT, `lat` REAL, `lon` REAL, `barometer_hpa` REAL, `wind_dir_deg` REAL, `wind_speed_mps` REAL, `temp_c` REAL, `moon_phase` TEXT, `media_rel_path` TEXT, `exif_stripped` INTEGER NOT NULL, PRIMARY KEY(`entry_id`), FOREIGN KEY(`pin_id`) REFERENCES `tactical_pins`(`pin_id`) ON UPDATE NO ACTION ON DELETE SET NULL )""",
        """CREATE INDEX IF NOT EXISTS `index_field_journal_entries_pin_id` ON `field_journal_entries` (`pin_id`)""",
        """CREATE INDEX IF NOT EXISTS `idx_journal_created` ON `field_journal_entries` (`created_at_utc`)"""
    )

    private val deltaJournalV6Sql = listOf(
        """CREATE TABLE IF NOT EXISTS `delta_journal` (`delta_uuid` TEXT NOT NULL, `journal_id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `method` TEXT NOT NULL, `local_layer_id` TEXT NOT NULL, `source_layer_id` TEXT NOT NULL, `local_pk` TEXT NOT NULL, `source_pk` TEXT NOT NULL, `delta_json` TEXT NOT NULL, `sequence` INTEGER NOT NULL, `created_at_utc` INTEGER NOT NULL, PRIMARY KEY(`delta_uuid`))""",
        """CREATE INDEX IF NOT EXISTS `idx_delta_journal_id` ON `delta_journal` (`journal_id`, `sequence`)""",
        """CREATE INDEX IF NOT EXISTS `idx_delta_journal_feature` ON `delta_journal` (`local_layer_id`, `local_pk`)"""
    )

    private val recordingV7Sql = listOf(
        """CREATE TABLE IF NOT EXISTS `recording_sessions` (`session_id` TEXT NOT NULL, `name` TEXT NOT NULL, `status` TEXT NOT NULL, `started_at_utc` INTEGER NOT NULL, `ended_at_utc` INTEGER, `created_at_utc` INTEGER NOT NULL, `updated_at_utc` INTEGER NOT NULL, PRIMARY KEY(`session_id`))""",
        """CREATE TABLE IF NOT EXISTS `recording_segments` (`segment_id` TEXT NOT NULL, `session_id` TEXT NOT NULL, `segment_index` INTEGER NOT NULL, `started_at_utc` INTEGER NOT NULL, `ended_at_utc` INTEGER, PRIMARY KEY(`segment_id`), FOREIGN KEY(`session_id`) REFERENCES `recording_sessions`(`session_id`) ON UPDATE NO ACTION ON DELETE CASCADE )""",
        """CREATE UNIQUE INDEX IF NOT EXISTS `idx_recording_segments_session` ON `recording_segments` (`session_id`, `segment_index`)""",
        """CREATE TABLE IF NOT EXISTS `recording_fixes` (`fix_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `session_id` TEXT NOT NULL, `segment_id` TEXT NOT NULL, `sequence` INTEGER NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL, `altitude_m` REAL, `accuracy_m` REAL, `heading_deg` REAL, `at_utc` INTEGER NOT NULL, `elapsed_nanos` INTEGER NOT NULL, FOREIGN KEY(`session_id`) REFERENCES `recording_sessions`(`session_id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`segment_id`) REFERENCES `recording_segments`(`segment_id`) ON UPDATE NO ACTION ON DELETE CASCADE )""",
        """CREATE INDEX IF NOT EXISTS `idx_recording_fixes_session` ON `recording_fixes` (`session_id`)""",
        """CREATE INDEX IF NOT EXISTS `idx_recording_fixes_segment` ON `recording_fixes` (`segment_id`, `sequence`)""",
        """CREATE TABLE IF NOT EXISTS `recording_waypoints` (`waypoint_id` TEXT NOT NULL, `session_id` TEXT NOT NULL, `segment_id` TEXT, `lat` REAL NOT NULL, `lon` REAL NOT NULL, `altitude_m` REAL, `title` TEXT NOT NULL, `notes` TEXT NOT NULL, `at_utc` INTEGER NOT NULL, PRIMARY KEY(`waypoint_id`), FOREIGN KEY(`session_id`) REFERENCES `recording_sessions`(`session_id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`segment_id`) REFERENCES `recording_segments`(`segment_id`) ON UPDATE NO ACTION ON DELETE CASCADE )""",
        """CREATE INDEX IF NOT EXISTS `idx_recording_waypoints_session` ON `recording_waypoints` (`session_id`)""",
        """CREATE INDEX IF NOT EXISTS `idx_recording_waypoints_segment` ON `recording_waypoints` (`segment_id`)"""
    )

    // HD-45: full genuine schemas for the populated 6/7/8 fixtures,
    // composed from the verbatim per-table statements above (6.json /
    // 7.json / 8.json). v6 -> v7 adds the recording tables, v7 -> v8
    // adds tactical_pins.geofence_json, v8 -> v9 adds the map preset
    // tables; nothing else differs between these snapshots.
    private val schemaV6Sql =
        pinsV6Sql + journalSql + tracksV2Sql + meshV3Sql + droneV4Sql + deltaJournalV6Sql
    private val schemaV7Sql = schemaV6Sql + recordingV7Sql
    private val schemaV8Sql =
        pinsV8Sql + journalSql + tracksV2Sql + meshV3Sql + droneV4Sql +
            deltaJournalV6Sql + recordingV7Sql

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

    // HD-45: populated v6/v7/v8 fixtures upgrading through the real
    // migration chain to the current schema (v9). Each source is seeded
    // with representative rows in every table that version has, then
    // opened, asserted, closed and reopened so survival is proven after
    // reopen, not just in the migrating process.

    @Test fun populatedVersionSixMigrationRetainsDataThroughCurrentSchema() = runBlocking {
        // 6 -> 7 creates the recording tables, 7 -> 8 adds geofence_json,
        // 8 -> 9 creates the preset tables; all seeded v6 rows must ride
        // through every hop.
        populatedUpgradeToCurrent(version = 6, identityHash = hashV6, createSql = schemaV6Sql)
    }

    @Test fun populatedVersionSevenMigrationRetainsDataAndSessionsThroughCurrentSchema() =
        runBlocking {
            populatedUpgradeToCurrent(version = 7, identityHash = hashV7, createSql = schemaV7Sql)
        }

    @Test fun populatedVersionEightMigrationRetainsGeofenceAndDataThroughCurrentSchema() =
        runBlocking {
            populatedUpgradeToCurrent(version = 8, identityHash = hashV8, createSql = schemaV8Sql)
        }

    private suspend fun populatedUpgradeToCurrent(
        version: Int,
        identityHash: String,
        createSql: List<String>
    ) {
        val name = "mig_v${version}_populated_${UUID.randomUUID()}.db"
        try {
            withVersionedDb(name, version, identityHash, createSql) { db ->
                seedPopulated(db, version)
            }
            VaultDatabase.open(context, name).useVault { db ->
                assertPopulatedSurvived(db, version)
                // The v9 preset tables did not exist in any source
                // version: Migration(8, 9) is the only thing that could
                // have created them. They must start empty and accept a
                // preset with ordered layers plus an overlay row.
                assertTrue(db.mapPresetDao().presets().isEmpty())
                assertTrue(db.mapPresetDao().overlays().isEmpty())
                db.mapPresetDao().insertPreset(
                    MapPresetEntity(
                        id = "preset-v$version",
                        name = "HD-45 preset",
                        version = 3,
                        createdAtUtc = 1_700_000_100_000L,
                        updatedAtUtc = 1_700_000_200_000L
                    )
                )
                db.mapPresetDao().insertLayers(
                    listOf(
                        MapPresetLayerEntity(
                            id = "layer-bottom-v$version",
                            presetId = "preset-v$version",
                            sourceId = "base-topo",
                            opacity = 0.75,
                            order = 0
                        ),
                        MapPresetLayerEntity(
                            id = "layer-top-v$version",
                            presetId = "preset-v$version",
                            sourceId = "parcel-overlay",
                            opacity = 0.5,
                            order = 1
                        )
                    )
                )
                db.mapPresetDao().upsertOverlay(
                    MapOverlayEntity(
                        id = "parcel-overlay",
                        opacity = 0.6,
                        createdAtUtc = 1_700_000_100_000L,
                        updatedAtUtc = 1_700_000_200_000L
                    )
                )
            }
            // Reopen: migrated rows and the preset written after the
            // upgrade must both survive a fresh process-style open.
            VaultDatabase.open(context, name).useVault { db ->
                assertPopulatedSurvived(db, version)
                val preset = db.mapPresetDao().presetById("preset-v$version")
                assertEquals("HD-45 preset", preset?.name)
                assertEquals(3L, preset?.version)
                val layers = db.mapPresetDao().layersForPreset("preset-v$version")
                assertEquals(
                    listOf("base-topo", "parcel-overlay"),
                    layers.map { it.sourceId }
                )
                assertEquals(0.75, layers[0].opacity, 0.0)
                assertEquals(0.5, layers[1].opacity, 0.0)
                assertEquals(0.6, db.mapPresetDao().overlayById("parcel-overlay")?.opacity)
            }
        } finally {
            deleteDbAndKey(name)
        }
    }

    /**
     * Seeds every table the source version has. The geofence column only
     * exists at v8 and the recording tables only at v7+, so those rows are
     * seeded only where the genuine schema has them.
     */
    private fun seedPopulated(db: SupportSQLiteDatabase, version: Int) {
        val geofenceJson = if (version >= 8) {
            """{"circleRadiusM":250,"boxSouth":45.4,"boxWest":-93.4,""" +
                """"boxNorth":45.6,"boxEast":-93.1,"notifyEnter":true,"notifyExit":false}"""
        } else {
            null
        }
        insertPopulatedPin(
            db, version,
            id = "live-pin-v$version", type = "CAMP", title = "Live camp",
            lat = 45.5, lon = -93.25, visibility = "TRUSTED_MESH",
            notes = "live notes", deleted = 0, deletedAtUtc = null,
            geofenceJson = geofenceJson
        )
        insertPopulatedPin(
            db, version,
            id = "secret-pin-v$version", type = "SECRET_FISHING_SPOT", title = "Secret spot",
            lat = 46.25, lon = -94.5, visibility = "PRIVATE_VAULT",
            notes = "secret notes", deleted = 0, deletedAtUtc = null,
            geofenceJson = null
        )
        insertPopulatedPin(
            db, version,
            id = "deleted-pin-v$version", type = "STAND_BLIND", title = "Deleted stand",
            lat = 45.75, lon = -93.75, visibility = "PRIVATE_VAULT",
            notes = "tombstone notes", deleted = 1, deletedAtUtc = 1_700_000_300_000L,
            geofenceJson = null
        )
        // Journal: one entry linked to the live pin, one unlinked.
        db.execSQL(
            "INSERT INTO field_journal_entries (entry_id, title, body, created_at_utc, pin_id, lat, lon, exif_stripped) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf(
                "linked-entry-v$version", "Linked", "Linked body",
                1_700_000_010_000L, "live-pin-v$version", 45.5, -93.25, 1
            )
        )
        db.execSQL(
            "INSERT INTO field_journal_entries (entry_id, title, body, created_at_utc, exif_stripped) VALUES (?, ?, ?, ?, ?)",
            arrayOf("unlinked-entry-v$version", "Unlinked", "Unlinked body", 1_700_000_020_000L, 0)
        )
        db.execSQL(
            "INSERT INTO breadcrumb_tracks (track_id, name, points_json, started_at_utc, ended_at_utc, visibility) VALUES (?, ?, ?, ?, ?, ?)",
            arrayOf(
                "track-v$version", "Morning track",
                """[{"lat":45.5,"lon":-93.25,"altitudeM":300.0,"atUtc":1700000030000},""" +
                    """{"lat":45.51,"lon":-93.24,"altitudeM":305.0,"atUtc":1700000060000}]""",
                1_700_000_030_000L, 1_700_000_060_000L, "PRIVATE_VAULT"
            )
        )
        db.execSQL(
            "INSERT INTO mesh_peers (peer_id, display_name, ed25519_pubkey_hex, x25519_pubkey_hex, last_seen_utc, trust_level) VALUES (?, ?, ?, ?, ?, ?)",
            arrayOf(
                "peer-v$version", "Trail peer", "a".repeat(64), "b".repeat(64),
                1_700_000_040_000L, "VERIFIED"
            )
        )
        db.execSQL(
            "INSERT INTO mesh_ledger (packet_id, sender_peer_id, packet_type, cbor_payload, signature_hex, received_at_utc) VALUES (?, ?, ?, ?, ?, ?)",
            arrayOf(
                "packet-v$version", "peer-v$version", "TEXT_MSG",
                byteArrayOf(4, 5, 6), "cd".repeat(32), 1_700_000_050_000L
            )
        )
        db.execSQL(
            "INSERT INTO drone_missions (mission_id, name, adapter_type, home_lat, home_lon, waypoints_json, rth_altitude_m, vlos_confirmed, dnr_compliance_ack, status, captured_media_json, created_at_utc) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf(
                "mission-v$version", "Creek survey", "DJI_WPML", 46.0, -94.5,
                """[{"lat":46.0,"lon":-94.5}]""", 60.0, 1, 1, "PLANNED",
                """["media/a.jpg"]""", 1_700_000_070_000L
            )
        )
        db.execSQL(
            "INSERT INTO delta_journal (delta_uuid, journal_id, project_id, method, local_layer_id, source_layer_id, local_pk, source_pk, delta_json, sequence, created_at_utc) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf(
                "delta-v$version", "journal-v$version", "project-v$version", "create",
                "pins", "pins", "live-pin-v$version", "live-pin-v$version",
                """{"title":"Live camp"}""", 7L, 1_700_000_080_000L
            )
        )
        if (version >= 7) {
            db.execSQL(
                "INSERT INTO recording_sessions (session_id, name, status, started_at_utc, ended_at_utc, created_at_utc, updated_at_utc) VALUES (?, ?, ?, ?, ?, ?, ?)",
                arrayOf(
                    "session-v$version", "Dawn recording", "FINISHED",
                    1_700_000_090_000L, 1_700_000_120_000L,
                    1_700_000_090_000L, 1_700_000_120_000L
                )
            )
            db.execSQL(
                "INSERT INTO recording_segments (segment_id, session_id, segment_index, started_at_utc, ended_at_utc) VALUES (?, ?, ?, ?, ?)",
                arrayOf(
                    "segment-v$version", "session-v$version", 0,
                    1_700_000_090_000L, 1_700_000_120_000L
                )
            )
            db.execSQL(
                "INSERT INTO recording_fixes (session_id, segment_id, sequence, lat, lon, altitude_m, accuracy_m, heading_deg, at_utc, elapsed_nanos) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf(
                    "session-v$version", "segment-v$version", 1L, 45.5, -93.25,
                    300.0, 4.5, 90.0, 1_700_000_095_000L, 5_000_000_000L
                )
            )
            db.execSQL(
                "INSERT INTO recording_fixes (session_id, segment_id, sequence, lat, lon, altitude_m, accuracy_m, heading_deg, at_utc, elapsed_nanos) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf(
                    "session-v$version", "segment-v$version", 2L, 45.51, -93.24,
                    305.0, 3.5, 95.0, 1_700_000_100_000L, 10_000_000_000L
                )
            )
            db.execSQL(
                "INSERT INTO recording_waypoints (waypoint_id, session_id, segment_id, lat, lon, altitude_m, title, notes, at_utc) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf(
                    "waypoint-v$version", "session-v$version", "segment-v$version",
                    45.505, -93.245, 302.0, "Rub line", "fresh", 1_700_000_098_000L
                )
            )
        }
    }

    private fun insertPopulatedPin(
        db: SupportSQLiteDatabase,
        version: Int,
        id: String,
        type: String,
        title: String,
        lat: Double,
        lon: Double,
        visibility: String,
        notes: String,
        deleted: Int,
        deletedAtUtc: Long?,
        geofenceJson: String?
    ) {
        if (version >= 8) {
            db.execSQL(
                "INSERT INTO tactical_pins (pin_id, pin_type, title, lat, lon, visibility, notes, created_at_utc, updated_at_utc, deleted, deleted_at_utc, geofence_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf(
                    id, type, title, lat, lon, visibility, notes,
                    1_700_000_000_000L, 1_700_000_000_000L, deleted, deletedAtUtc, geofenceJson
                )
            )
        } else {
            db.execSQL(
                "INSERT INTO tactical_pins (pin_id, pin_type, title, lat, lon, visibility, notes, created_at_utc, updated_at_utc, deleted, deleted_at_utc) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf(
                    id, type, title, lat, lon, visibility, notes,
                    1_700_000_000_000L, 1_700_000_000_000L, deleted, deletedAtUtc
                )
            )
        }
    }

    private suspend fun assertPopulatedSurvived(db: VaultDatabase, version: Int) {
        // The chain landed on the current schema with FK integrity intact.
        val userVersion = db.openHelper.writableDatabase.query("PRAGMA user_version").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }
        assertEquals(9, userVersion)
        val fkViolations = db.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use { cursor ->
            cursor.count
        }
        assertEquals(0, fkViolations)

        // Pins: live, secret and tombstone all survive; only the live two
        // are visible, and the tombstone keeps its deletion stamp.
        val pins = db.dao().pins()
        assertEquals(3, pins.size)
        val live = pins.first { it.id == "live-pin-v$version" }
        assertEquals(PinType.CAMP, live.type)
        assertEquals("Live camp", live.title)
        assertEquals(45.5, live.lat, 0.0)
        assertEquals(-93.25, live.lon, 0.0)
        assertEquals(PinVisibility.TRUSTED_MESH, live.visibility)
        assertEquals("live notes", live.notes)
        assertFalse(live.deletedFlag)
        assertNull(live.deletedAtUtc)
        val secret = pins.first { it.id == "secret-pin-v$version" }
        assertEquals(PinType.SECRET_FISHING_SPOT, secret.type)
        assertEquals(PinVisibility.PRIVATE_VAULT, secret.visibility)
        assertNull(secret.geofence)
        val tombstone = pins.first { it.id == "deleted-pin-v$version" }
        assertTrue(tombstone.deletedFlag)
        assertEquals(1_700_000_300_000L, tombstone.deletedAtUtc)
        assertEquals(listOf("deleted-pin-v$version"), db.dao().deletedPinIds())
        assertEquals(
            setOf("live-pin-v$version", "secret-pin-v$version"),
            db.dao().visiblePins().map { it.id }.toSet()
        )
        // Zone geometry: only a v8 source can carry a stored geofence;
        // v6/v7 rows read back with none after Migration(7, 8).
        if (version >= 8) {
            val geofence = live.geofence
            assertEquals(250, geofence?.circleRadiusM)
            assertEquals(45.4, geofence?.boxSouth)
            assertEquals(-93.4, geofence?.boxWest)
            assertEquals(45.6, geofence?.boxNorth)
            assertEquals(-93.1, geofence?.boxEast)
            assertEquals(true, geofence?.notifyEnter)
            assertEquals(false, geofence?.notifyExit)
        } else {
            assertNull(live.geofence)
        }

        // Journal links: the linked entry still points at the live pin.
        val journal = db.dao().journal()
        assertEquals(2, journal.size)
        val linked = journal.first { it.id == "linked-entry-v$version" }
        assertEquals("live-pin-v$version", linked.pinId)
        assertEquals("Linked body", linked.body)
        assertTrue(linked.exifStripped)
        val unlinked = journal.first { it.id == "unlinked-entry-v$version" }
        assertNull(unlinked.pinId)
        assertEquals("Unlinked body", unlinked.body)

        // Track, mesh, drone and delta rows survive with key fields.
        val track = db.dao().observeTracks().first().single()
        assertEquals("track-v$version", track.id)
        assertEquals(2, track.points.size)
        assertEquals(45.51, track.points[1].lat, 0.0)
        assertEquals(1_700_000_060_000L, track.endedAtUtc)
        val peer = db.dao().peers().single()
        assertEquals("peer-v$version", peer.peerId)
        assertEquals("a".repeat(64), peer.ed25519PubkeyHex)
        val packet = db.dao().ledger().single()
        assertEquals("packet-v$version", packet.packetId)
        assertEquals("TEXT_MSG", packet.packetType)
        assertTrue(packet.cborPayload.contentEquals(byteArrayOf(4, 5, 6)))
        val mission = db.dao().droneMissions().single()
        assertEquals("mission-v$version", mission.id)
        assertEquals("PLANNED", mission.status)
        assertEquals("""["media/a.jpg"]""", mission.capturedMediaJson)
        val delta = db.deltaJournalDao().all().single()
        assertEquals("delta-v$version", delta.uuid)
        assertEquals("create", delta.method)
        assertEquals(7L, delta.sequence)
        assertEquals("live-pin-v$version", delta.localPk)

        // Sessions: seeded at v7/v8 and must survive whole; at v6 the
        // recording tables are created empty by Migration(6, 7).
        if (version >= 7) {
            val session = db.recordingSessionDao().allSessions().single()
            assertEquals("session-v$version", session.id)
            assertEquals(RecordingSessionStatus.FINISHED, session.status)
            assertEquals(1_700_000_120_000L, session.endedAtUtc)
            val segments = db.recordingSessionDao().segmentsForSession(session.id)
            assertEquals(1, segments.size)
            assertEquals(0, segments.single().segmentIndex)
            val fixes = db.recordingSessionDao().fixesForSegment("segment-v$version")
            assertEquals(2, fixes.size)
            assertEquals(2L, fixes[1].sequence)
            assertEquals(45.51, fixes[1].lat, 0.0)
            assertEquals(3.5, fixes[1].accuracyM!!.toDouble(), 0.0)
            assertEquals(2, db.recordingSessionDao().fixCountForSession(session.id))
            val waypoint = db.recordingSessionDao().waypointsForSession(session.id).single()
            assertEquals("waypoint-v$version", waypoint.id)
            assertEquals("segment-v$version", waypoint.segmentId)
            assertEquals("Rub line", waypoint.title)
        } else {
            assertTrue(db.recordingSessionDao().allSessions().isEmpty())
        }

        // Secret guards survive the whole chain and still fire.
        assertSecretGuardsInstalled(db)
        try {
            db.openHelper.writableDatabase.execSQL(
                "UPDATE tactical_pins SET visibility='EXPORTABLE' WHERE pin_id='secret-pin-v$version'"
            )
            throw AssertionError("Migration removed secret visibility guard")
        } catch (_: Exception) {
        }
        assertEquals(
            PinVisibility.PRIVATE_VAULT,
            db.dao().pins().first { it.id == "secret-pin-v$version" }.visibility
        )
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
