// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.vault.MESH_CANDIDATES_SQL
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultPolicy
import com.huntingdog.data.vault.VISIBLE_PINS_SQL
import java.sql.SQLException
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * REFERENCE-SQL suite (Plan B, P3-c): every test here builds its database
 * from schemas/field_vault.sql via JdbcReferenceQuery.vault(). That reference
 * SQL contains CHECKs and triggers that the production Room schema does NOT
 * contain (see ProductionVaultSchemaTest) — so these tests prove the
 * reference SQL's invariants, not the shipped schema's. Do not read them as
 * covering production. The production schema's actual sqlite_master SQL is
 * asserted in ProductionVaultSchemaTest.
 */
class VaultSchemaTest {
    private lateinit var query: JdbcReferenceQuery
    @Before fun open() { query = JdbcReferenceQuery.vault() }
    @After fun close() = query.close()

    private fun insert(type: String = "CAMP", visibility: String = "PRIVATE_VAULT", id: String = "pin") {
        query.connection.prepareStatement(
            "INSERT INTO tactical_pins(pin_id,pin_type,title,lat,lon,visibility,created_at_utc,updated_at_utc) VALUES(?,?,'Test',45,-93,?,1,1)"
        ).use { it.setString(1, id); it.setString(2, type); it.setString(3, visibility); it.executeUpdate() }
    }

    @Test fun vaultSchemaIsValidSqlite() { assertEquals("ok", query.rows("PRAGMA integrity_check").single().values.single()) }
    @Test fun secretInsertCannotSetMeshVisibility() { assertThrows(SQLException::class.java) { insert("SECRET_FISHING_SPOT", "TRUSTED_MESH") } }
    @Test fun secretInsertCannotSetExportableVisibility() { assertThrows(SQLException::class.java) { insert("SECRET_FISHING_SPOT", "EXPORTABLE") } }
    @Test fun privateSecretCanBeStored() { insert("SECRET_FISHING_SPOT"); assertEquals(1, query.rows("SELECT * FROM tactical_pins").size) }
    @Test fun secretUpdateCannotBecomeShareable() {
        insert("SECRET_FISHING_SPOT")
        assertThrows(SQLException::class.java) {
            query.connection.createStatement().use { it.executeUpdate("UPDATE tactical_pins SET visibility='EXPORTABLE'") }
        }
    }
    @Test fun secretCannotBeRetypedAsShareable() {
        insert("SECRET_FISHING_SPOT")
        assertThrows(SQLException::class.java) {
            query.connection.createStatement().use {
                it.executeUpdate("UPDATE tactical_pins SET pin_type='CAMP', visibility='EXPORTABLE'")
            }
        }
        val row = query.rows("SELECT pin_type, visibility FROM tactical_pins").single()
        assertEquals("SECRET_FISHING_SPOT", row["pin_type"])
        assertEquals("PRIVATE_VAULT", row["visibility"])
    }
    @Test fun shareablePinCannotBeReclassifiedAsSecret() {
        insert(visibility = "TRUSTED_MESH")
        assertThrows(SQLException::class.java) {
            query.connection.createStatement().use { it.executeUpdate("UPDATE tactical_pins SET pin_type='SECRET_FISHING_SPOT'") }
        }
    }
    @Test fun meshSqlExcludesPrivatePins() { insert(); assertTrue(query.rows(MESH_CANDIDATES_SQL).isEmpty()) }
    @Test fun meshSqlAllowsNormalSharedPins() { insert(visibility = "TRUSTED_MESH"); assertEquals(1, query.rows(MESH_CANDIDATES_SQL).size) }
    @Test fun meshSqlDefendsAgainstLegacyShareableSecrets() {
        query.connection.createStatement().use { it.executeUpdate("DROP TRIGGER secret_spot_insert_guard") }
        insert("SECRET_FISHING_SPOT", "TRUSTED_MESH")
        assertTrue(query.rows(MESH_CANDIDATES_SQL).isEmpty())
    }
    // Plan D, A-P2-15: a tombstoned pin is excluded from mesh shares and
    // from the UI/export query, but the row is retained in the table.
    @Test fun meshSqlExcludesDeletedPins() {
        insert(visibility = "TRUSTED_MESH")
        query.connection.createStatement().use { it.executeUpdate("UPDATE tactical_pins SET deleted=1, deleted_at_utc=2") }
        assertTrue(query.rows(MESH_CANDIDATES_SQL).isEmpty())
    }
    @Test fun visiblePinsSqlReturnsLivePins() {
        insert(visibility = "TRUSTED_MESH")
        assertEquals(1, query.rows(VISIBLE_PINS_SQL).size)
    }
    @Test fun visiblePinsSqlExcludesDeletedPinsButRetainsTheRow() {
        insert(visibility = "TRUSTED_MESH")
        query.connection.createStatement().use { it.executeUpdate("UPDATE tactical_pins SET deleted=1, deleted_at_utc=2") }
        assertTrue(query.rows(VISIBLE_PINS_SQL).isEmpty())
        val retained = query.rows("SELECT * FROM tactical_pins").single()
        assertEquals("pin", retained["pin_id"])
        assertEquals("1", retained["deleted"])
        assertEquals("2", retained["deleted_at_utc"])
    }
    @Test fun invalidPinTypeIsRejected() { assertThrows(SQLException::class.java) { insert("NOT_A_PIN") } }
    @Test fun invalidVisibilityIsRejected() { assertThrows(SQLException::class.java) { insert(visibility = "PUBLIC") } }
    @Test fun duplicateIdentifiersCannotOverwriteExistingPin() {
        insert()
        assertThrows(SQLException::class.java) { insert() }
        assertEquals(1, query.rows("SELECT * FROM tactical_pins").size)
    }
    @Test fun deletingPinRetainsJournalAndClearsAssociation() {
        insert()
        query.connection.createStatement().use {
            it.executeUpdate("INSERT INTO field_journal_entries(entry_id,pin_id,title,body,created_at_utc) VALUES('entry','pin','Note','Private',1)")
            it.executeUpdate("DELETE FROM tactical_pins")
        }
        assertNull(query.rows("SELECT pin_id FROM field_journal_entries").single()["pin_id"])
    }
    @Test fun invalidCoordinatesAreRejectedByRepositoryPolicy() {
        val pin = VaultPin("pin", PinType.CAMP, "Note", 91.0, -93.0, createdAtUtc = 1, updatedAtUtc = 1)
        assertThrows(IllegalArgumentException::class.java) { VaultPolicy.forStorage(pin) }
        assertThrows(IllegalArgumentException::class.java) { VaultPolicy.forStorage(pin.copy(lat = 45.0, lon = Double.NaN)) }
    }
    @Test fun blankTitleIsRejectedByRepositoryPolicy() {
        val pin = VaultPin("pin", PinType.CAMP, "", 45.0, -93.0, visibility = PinVisibility.PRIVATE_VAULT, createdAtUtc = 1, updatedAtUtc = 1)
        assertThrows(IllegalArgumentException::class.java) { VaultPolicy.forStorage(pin) }
    }
}
