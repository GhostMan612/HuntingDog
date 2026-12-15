// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.sensors.RecorderSessionCoordinator
import com.huntingdog.data.vault.RoomRecordingSessionStore
import com.huntingdog.data.vault.VaultDatabase
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * HD-04 on device: the durable recorder survives process death and the stop
 * path commits the finished track exactly once. Uses the real SQLCipher vault
 * (not a fake store), so the Room mapping and the track commit are proven
 * together - the acceptance the JVM coordinator tests cannot cover.
 */
@RunWith(AndroidJUnit4::class)
class RecorderDurabilityDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun name() = "recorder_${UUID.randomUUID()}.db"

    @Test fun sessionSurvivesProcessDeathAndCommitsOnce() = runBlocking {
        VaultDatabase.open(context, name()).useVault { db ->
            val store = RoomRecordingSessionStore(db.recordingSessionDao())
            val now = 1_700_000_000_000L
            val first = RecorderSessionCoordinator(store) { now }
            val id = first.startOrResume("Field track")
            assertTrue(first.appendFix(45.0, -93.0, null, 5f, null, 1_000_000_000L))
            assertTrue(first.appendFix(45.0005, -93.0, null, 5f, null, 2_000_000_000L))

            // Process death: a brand-new coordinator over the same store,
            // sharing no in-memory state with the first one.
            val reopened = RecorderSessionCoordinator(store) { now + 60_000 }
            assertEquals(id, reopened.startOrResume("Field track"))
            assertTrue(reopened.appendFix(45.001, -93.0, null, 5f, null, 3_000_000_000L))
            val committed = mutableListOf<String>()
            val track = reopened.finishAndCommit { finished ->
                committed += finished.id
                db.dao().upsertTrack(finished)
            }
            assertNotNull(track)
            assertEquals(id, track!!.id)
            assertEquals(3, track.points.size)
            assertEquals(listOf(id), committed)
            assertEquals(3, store.fixCountForSession(id))

            // Stop twice: same track, no second commit, no duplicated rows.
            val again = reopened.finishAndCommit { finished ->
                committed += finished.id
                db.dao().upsertTrack(finished)
            }
            assertEquals(track, again)
            assertEquals(listOf(id), committed)
            assertEquals(1, db.dao().observeTracks().first().count { it.id == id })
        }
    }
}
