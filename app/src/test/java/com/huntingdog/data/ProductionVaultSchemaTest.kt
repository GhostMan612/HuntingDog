// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PRODUCTION-ROOM-SCHEMA suite (Plan B, P3-c): the companion to
 * VaultSchemaTest, which tests only the reference SQL in
 * schemas/field_vault.sql. This suite reads the checked-in Room schema JSONs
 * (app/schemas/com.huntingdog.data.vault.VaultDatabase/{1..4}.json) — the
 * actual sqlite_master SQL Room generates for the shipped entities — and
 * asserts what is (and is not) in it.
 *
 * Known gap pinned here, not hidden: the production schema contains NO
 * CHECK constraints and NO triggers. The pin_type/visibility CHECKs and the
 * secret-spot guards exist only in the reference SQL and in the raw
 * Migration(2, 3) / onCreate / onOpen SQL in VaultDatabase.kt. That means
 * VaultSchemaTest.invalidPinTypeIsRejected / invalidVisibilityIsRejected do
 * NOT cover the shipped schema, and the guards depend on the migration and
 * onOpen paths (covered on-device by VaultMigrationDeviceTest and
 * SpatialVaultTest.reopenedVaultWithoutTriggersRegainsSecretGuards).
 *
 * Closing this gap means adding the CHECKs to the Room entities, which
 * changes the schema identity hash — existing vaults would then fail Room's
 * identity check on open unless a migration carries them. That is a
 * follow-up work item (new migration + regenerated schema JSONs), not a
 * drive-by in this PR. When it lands, update
 * productionSchemaCurrentlyHasNoCheckConstraints and
 * productionSchemaCurrentlyHasNoTriggers to assert presence instead of
 * absence; do not delete them silently.
 */
class ProductionVaultSchemaTest {
    private fun schemaJson(version: Int): String {
        val file = File(repoRoot, "app/schemas/com.huntingdog.data.vault.VaultDatabase/$version.json")
        assertTrue("Missing Room schema JSON for version $version: $file", file.isFile)
        return file.readText()
    }

    private fun vaultDatabaseSource(): String {
        val file = File(repoRoot, "app/src/main/java/com/huntingdog/data/vault/VaultDatabase.kt")
        assertTrue("Missing VaultDatabase.kt: $file", file.isFile)
        return file.readText()
    }

    @Test fun schemaJsonsOneThroughFourExist() {
        for (version in 1..4) {
            assertTrue(schemaJson(version).contains("\"version\": $version"))
        }
    }

    @Test fun productionSchemaCurrentlyHasNoCheckConstraints() {
        val json = schemaJson(4)
        assertFalse("4.json gained a CHECK constraint; update this test to assert presence", json.contains("CHECK("))
    }

    @Test fun productionSchemaCurrentlyHasNoTriggers() {
        val json = schemaJson(4)
        assertFalse("4.json gained a TRIGGER; update this test to assert presence", json.contains("TRIGGER"))
    }

    @Test fun productionMeshLedgerColumnsMatchMigration() {
        val json = schemaJson(4)
        for (column in listOf("packet_id", "sender_peer_id", "packet_type", "cbor_payload", "signature_hex", "received_at_utc")) {
            assertTrue("4.json mesh_ledger is missing column $column", json.contains("`$column`"))
        }
    }

    @Test fun migrationSqlCarriesPacketTypeCheck() {
        // The packet_type CHECK exists only in the Migration(2, 3) raw SQL,
        // not in any Room entity or schema JSON.
        assertTrue(
            vaultDatabaseSource().contains("CHECK(packet_type IN ('PIN_SHARE', 'TEXT_MSG', 'SOS_BEACON', 'STAND_STATUS'))")
        )
    }

    @Test fun migrationSixToSevenCarriesRecordingSessionTables() {
        // REA auto-copy wave 2 item 4 (OsmAnd 2C): the session store
        // lands as Migration(6, 7) with four tables, after main's
        // Migration(5, 6) tombstones (Plan D) claimed v6. The 7.json Room
        // schema export is a follow-up; this pins the migration SQL, so it
        // cannot silently drop a table.
        val source = vaultDatabaseSource()
        assertTrue(source.contains("Migration(6, 7)"))
        for (table in listOf(
            "recording_sessions", "recording_segments",
            "recording_fixes", "recording_waypoints"
        )) {
            assertTrue("Migration(6, 7) is missing table $table", source.contains(table))
        }
        assertTrue(source.contains("recordingSessionDao()"))
        assertTrue(source.contains("version = 9"))
    }

    @Test fun referenceSqlChecksAreNotProductionChecks() {
        val reference = File(repoRoot, "schemas/field_vault.sql").readText()
        assertTrue("Reference SQL lost its pin_type CHECK", reference.contains("CHECK"))
        assertFalse(
            "Production schema now has CHECKs; the reference/production split this test pins is gone — update both suites",
            schemaJson(4).contains("CHECK(")
        )
    }

    @Test fun schemaJsonsFiveAndSixExistWithTheirTables() {
        // 5.json (delta journal) and 6.json (Plan D tombstones) are now
        // committed, so genuine v5/v6 databases can be built for migration
        // tests instead of forging PRAGMA user_version on a current DB.
        for (version in 5..6) {
            val file = File(repoRoot, "app/schemas/com.huntingdog.data.vault.VaultDatabase/$version.json")
            assertTrue("Missing Room schema JSON for version $version", file.isFile)
        }
        val five = File(repoRoot, "app/schemas/com.huntingdog.data.vault.VaultDatabase/5.json").readText()
        assertTrue(five.contains("delta_journal"))
        val six = File(repoRoot, "app/schemas/com.huntingdog.data.vault.VaultDatabase/6.json").readText()
        assertTrue(six.contains("\"deleted\""))
        assertTrue(six.contains("deleted_at_utc"))
    }
    // HD-45: the exported Room history must cover every shipped migration,
    // not stop at v6. 7/8/9.json were regenerated from the exact revisions
    // that introduced v7 (recording), v8 (geofence) and v9 (map presets) with
    // serialized KSP, so their identity hashes are authentic, not placeholders.
    @Test fun schemaJsonsSevenThroughNinePinTheMigrationChain() {
        val seven = schemaJson(7)
        for (table in listOf("recording_sessions", "recording_segments", "recording_fixes", "recording_waypoints")) {
            assertTrue("7.json is missing $table", seven.contains("\"tableName\": \"$table\""))
        }
        val eight = schemaJson(8)
        assertTrue(eight.contains("geofence_json"))
        val nine = schemaJson(9)
        for (table in listOf("map_presets", "map_preset_layers", "map_overlays")) {
            assertTrue("9.json is missing $table", nine.contains("\"tableName\": \"$table\""))
        }
    }

    @Test fun schemaJsonsSevenThroughNineCarryAuthenticIdentityHashes() {
        for (version in 7..9) {
            val hash = Regex("\"identityHash\": \"([0-9a-fA-F]+)\"")
                .find(schemaJson(version))?.groupValues?.get(1)
            assertNotNull("$version.json has no identityHash", hash)
            assertNotEquals(
                "$version.json still carries the hand-written zero placeholder",
                "0".repeat(hash!!.length), hash
            )
        }
    }
}