// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.recon.DjiMobileSdkBridge
import com.huntingdog.core.recon.ReconMissionPlan
import com.huntingdog.core.recon.ReconWaypoint
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    // NOTE (Plan B, P3-c / NEW-V4-T1): the old
    // versionThreeToFourMigrationPreservesPinsJournalLedgerAndSecretGuards test
    // was deleted, not moved. It forged "v3" by opening a current-version DB,
    // dropping drone_missions and setting PRAGMA user_version=3 with a forged
    // room_master_table identity hash, so it could never prove Migration(3, 4)
    // creates drone_missions from a genuine v3 database. The genuine
    // replacement is
    // VaultMigrationDeviceTest.genuineVersionThreeMigrationPreservesPinsJournalLedgerAndSecretGuards,
    // which builds a real v3 database from the checked-in 3.json schema and
    // opens it through VaultDatabase.open().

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
        compose.waitForAppContent()
        compose.onNodeWithText("Map tools").performClick()
        // HD-21: the tools are vertical folds now - expand before opening.
        compose.onNodeWithContentDescription("Expand Inspection planning").performScrollTo().performClick()
        compose.onNodeWithText("Recon mission planner").performClick()
        compose.onNodeWithText("Lawful non-hunting inspection only", substring = true).assertIsDisplayed()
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
