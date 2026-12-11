// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import com.huntingdog.data.JdbcReferenceQuery
import com.huntingdog.data.repoRoot
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Geofence migration tests (REA wave 2, item 02; spec
 * docs/rea/specs/geofence-model.md sections 5.1 and 8). Pure JVM, no
 * device needed.
 *
 * The Room-level migration is covered on-device by
 * VaultMigrationDeviceTest.genuineVersionFourMigrationAddsGeofenceColumnAndRetainsPins
 * (a genuine v4 database opened through VaultDatabase.open() runs the
 * real Migration(4, 5), Migration(5, 6) then Migration(6, 7)). These tests cover the same
 * migration from the JVM side: they run the exact SQL statement the
 * migration executes (shared constant GeofenceMigration.ADD_COLUMN_SQL,
 * so the two cannot drift) against a real SQLite database built from the
 * reference schema, and pin the wiring in VaultDatabase.kt at the source
 * level, in the ProductionVaultSchemaTest style.
 */
class GeofenceMigrationTest {
    private lateinit var query: JdbcReferenceQuery
    @Before fun open() { query = JdbcReferenceQuery.vault() }
    @After fun close() = query.close()

    private fun insertPin(id: String) {
        query.connection.prepareStatement(
            "INSERT INTO tactical_pins(pin_id,pin_type,title,lat,lon,visibility,created_at_utc,updated_at_utc) VALUES(?,'CAMP','Test',45,-93,'PRIVATE_VAULT',1,1)"
        ).use { it.setString(1, id); it.executeUpdate() }
    }

    @Test fun migrationSqlAddsNullableGeofenceColumn() {
        insertPin("pin-1")
        insertPin("pin-2")
        query.connection.createStatement().use { it.executeUpdate(GeofenceMigration.ADD_COLUMN_SQL) }
        val columns = query.rows("PRAGMA table_info(tactical_pins)")
        val geofenceColumn = columns.single { it["name"] == "geofence_json" }
        assertEquals("TEXT", geofenceColumn["type"])
        // Nullable, no default: pre-existing rows read back NULL.
        assertEquals("0", geofenceColumn["notnull"])
        assertNull(geofenceColumn["dflt_value"])
    }

    @Test fun preExistingPinsReadBackWithNoGeofence() {
        insertPin("pin-1")
        insertPin("pin-2")
        query.connection.createStatement().use { it.executeUpdate(GeofenceMigration.ADD_COLUMN_SQL) }
        val rows = query.rows("SELECT pin_id, geofence_json FROM tactical_pins ORDER BY pin_id")
        assertEquals(2, rows.size)
        assertTrue(rows.all { it["geofence_json"] == null })
    }

    @Test fun geofenceJsonRoundTripsThroughTheNewColumn() {
        insertPin("pin-1")
        query.connection.createStatement().use { it.executeUpdate(GeofenceMigration.ADD_COLUMN_SQL) }
        val json = """{"circleRadiusM":250,"boxSouth":45.9,"boxWest":-94.6,"boxNorth":46.1,"boxEast":-94.4,"notifyEnter":true}"""
        query.connection.prepareStatement("UPDATE tactical_pins SET geofence_json = ? WHERE pin_id = 'pin-1'")
            .use { it.setString(1, json); it.executeUpdate() }
        val readBack = query.rows("SELECT geofence_json FROM tactical_pins WHERE pin_id = 'pin-1'").single()["geofence_json"]
        assertEquals(json, readBack)
    }

    @Test fun vaultDatabaseRegistersMigrationSevenToEightAndVersionEight() {
        val source = File(repoRoot, "app/src/main/java/com/huntingdog/data/vault/VaultDatabase.kt").readText()
        assertTrue("VaultDatabase must be at version 8", source.contains("version = 8"))
        assertTrue("Migration(7, 8) must be registered", source.contains("Migration(7, 8)"))
        assertTrue(
            "Migration(7, 8) must run the shared geofence SQL",
            source.contains("GeofenceMigration.ADD_COLUMN_SQL")
        )
    }

    @Test fun vaultPinEntityCarriesTheGeofenceColumn() {
        val source = File(repoRoot, "app/src/main/java/com/huntingdog/data/vault/VaultModels.kt").readText()
        assertTrue(source.contains("@ColumnInfo(name = \"geofence_json\")"))
        assertTrue(source.contains("val geofence: PinGeofence? = null"))
    }
}
