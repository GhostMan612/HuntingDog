// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import java.io.File
import org.junit.Assert.assertFalse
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

    @Test fun referenceSqlChecksAreNotProductionChecks() {
        val reference = File(repoRoot, "schemas/field_vault.sql").readText()
        assertTrue("Reference SQL lost its pin_type CHECK", reference.contains("CHECK"))
        assertFalse(
            "Production schema now has CHECKs; the reference/production split this test pins is gone — update both suites",
            schemaJson(4).contains("CHECK(")
        )
    }

    @Test fun schemaJsonsFiveAndSixAwaitToolchainExport() {
        // Known gap pinned here, not hidden: Migration(4, 5) (REA C9) and
        // Migration(5, 6) (REA wave 2, item 02, geofence) both shipped
        // without regenerated schema JSONs — exporting 5.json/6.json needs
        // the Android toolchain, which the authoring VM does not have.
        // The genuine v5 identity hash therefore cannot be forged yet
        // either, which is why VaultMigrationDeviceTest proves Migration
        // (5, 6) from a genuine v4 database instead of a v5 one. When the
        // JSONs are exported, update this test to assert presence (and
        // that 6.json carries the geofence_json column) instead of absence;
        // do not delete it silently.
        for (version in 5..6) {
            assertFalse(
                "Unexpected Room schema JSON for version $version — update this test and VaultMigrationDeviceTest to use its identity hash",
                File(repoRoot, "app/schemas/com.huntingdog.data.vault.VaultDatabase/$version.json").isFile
            )
        }
    }
}
