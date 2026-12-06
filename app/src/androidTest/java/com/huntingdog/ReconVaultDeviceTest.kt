// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.recon.DjiMobileSdkBridge
import com.huntingdog.core.recon.ReconMissionPlan
import com.huntingdog.core.recon.ReconWaypoint
import com.huntingdog.data.vault.JournalEntry
import com.huntingdog.data.vault.MeshLedgerEntity
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReconVaultDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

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

    @Test fun versionThreeToFourMigrationPreservesPinsJournalLedgerAndSecretGuards() = runBlocking {
        val name = "recon_migration_${UUID.randomUUID()}.db"
        val secret = VaultPin(
            "recon-secret", PinType.SECRET_FISHING_SPOT, "Secret retained",
            45.0, -93.0, createdAtUtc = 1, updatedAtUtc = 1
        )
        val ledger = MeshLedgerEntity(
            packetId = UUID.randomUUID().toString(),
            senderPeerId = "a".repeat(32),
            packetType = "TEXT_MSG",
            cborPayload = byteArrayOf(1, 2, 3),
            signatureHex = "ab",
            receivedAtUtc = 1000
        )
        VaultDatabase.open(context, name).useVault { db ->
            db.dao().insertPin(secret)
            db.dao().insertJournal(JournalEntry("recon-entry", "Retained", "encrypted sentinel", 1))
            db.dao().insertLedger(ledger)
            db.openHelper.writableDatabase.execSQL("DROP TABLE drone_missions")
            // v3 had no tombstone columns (Plan D, vault v5); a genuine v3
            // forge drops them so Migration(4,5) can add them back.
            db.openHelper.writableDatabase.execSQL("ALTER TABLE tactical_pins DROP COLUMN deleted")
            db.openHelper.writableDatabase.execSQL("ALTER TABLE tactical_pins DROP COLUMN deleted_at_utc")
            db.openHelper.writableDatabase.execSQL("PRAGMA user_version=3")
            db.openHelper.writableDatabase.execSQL(
                "UPDATE room_master_table SET identity_hash='8f7cf51277fb169f0b176ad4599711ec' WHERE id=42"
            )
        }
        VaultDatabase.open(context, name).useVault { db ->
            val repository = VaultRepository(db.dao())
            assertEquals(listOf(secret), db.dao().pins())
            assertEquals("encrypted sentinel", db.dao().journal().single().body)
            assertEquals(listOf(ledger.packetId), repository.ledgerEntries().map { it.packetId })
            assertTrue(db.dao().droneMissions().isEmpty())
            repository.saveDroneMission(samplePlan())
            assertEquals(1, db.dao().droneMissions().size)
            assertThrows(Exception::class.java) {
                runBlocking {
                    db.dao().insertPin(secret.copy(visibility = PinVisibility.EXPORTABLE))
                }
            }
            assertEquals(listOf(secret), db.dao().pins())
        }
    }

    @Test fun droneMissionPersistsAcrossReopen() = runBlocking {
        val name = "recon_persist_${UUID.randomUUID()}.db"
        val plan = samplePlan(id = "recon-persist")
        VaultDatabase.open(context, name).useVault { db ->
            VaultRepository(db.dao()).saveDroneMission(plan)
        }
        VaultDatabase.open(context, name).useVault { db ->
            val stored = VaultRepository(db.dao()).droneMissions.first()
            assertEquals(listOf(plan), stored)
            val entity = db.dao().droneMissions().single()
            assertEquals("DJI_WPML", entity.adapterType)
            assertEquals("[]", entity.capturedMediaJson)
            assertEquals("PLANNED", entity.status)
        }
    }

    @Test fun reconSheetReachableAndFreeIsReadOnly() {
        compose.onNodeWithText("Map tools").performClick()
        compose.onNodeWithText("Recon mission planner").performClick()
        compose.onNodeWithText("Recon mission planner").assertIsDisplayed()
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("Lawful non-hunting inspection only", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        if (BuildConfig.IS_PRO_EDITION) {
            compose.onNodeWithText("Save mission to encrypted vault").assertExists()
        } else {
            compose.onNodeWithText(
                "Aircraft recon planning requires Pro or an active eligible trial",
                substring = true
            ).assertExists()
        }
    }

    @Test fun djiBridgeFailsHonestlyWhenUnconfigured() = runBlocking {
        val bridge = DjiMobileSdkBridge()
        assertEquals(BuildConfig.DJI_APP_KEY.isNotBlank(), bridge.sdkConfigured)
        assertTrue(bridge.connect().isFailure)
        assertFalse(bridge.telemetry.value.connected)
        assertTrue(bridge.uploadAndStartWpml(File("missing-recon.kmz"), samplePlan()).isFailure)
        assertTrue(bridge.abortAndReturnToHome().isFailure)
        assertFalse(bridge.telemetry.value.connected)
        bridge.disconnect()
        assertFalse(bridge.telemetry.value.connected)
    }
}
