// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.data.vault.RecordingFixEntity
import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.RecordingSession
import com.huntingdog.data.vault.RecordingSessionEntity
import com.huntingdog.data.vault.RecordingSessionStatus
import com.huntingdog.data.vault.RecordingSessionStore
import com.huntingdog.data.vault.RecordingSegmentEntity
import com.huntingdog.data.vault.RecordingWaypointEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin tests for [RecorderSessionCoordinator]: lifecycle idempotence,
 * ordered appends, pause/resume segment splits, read-only snapshots, exactly
 * once finish, discard, recovery listing, and crash-safe resume by a brand-new
 * coordinator over the same durable store. The store is an in-memory fake; no
 * Android, Room, or Robolectric is involved.
 */
class RecorderSessionCoordinatorTest {
    private val startUtc = 1_700_000_000_000L

    private class Clock(var now: Long) {
        fun tick(delta: Long = 1_000): Long {
            now += delta
            return now
        }
    }

    private class FakeStore : RecordingSessionStore {
        val sessions = linkedMapOf<String, RecordingSessionEntity>()
        val segments = linkedMapOf<String, RecordingSegmentEntity>()
        val fixes = linkedMapOf<String, MutableList<RecordingFixEntity>>()
        val waypoints = linkedMapOf<String, RecordingWaypointEntity>()
        private var nextFixId = 0L

        override suspend fun saveSession(session: RecordingSessionEntity) {
            check(session.id !in sessions) { "Session already exists: ${session.id}" }
            sessions[session.id] = session
        }
        override suspend fun updateSession(session: RecordingSessionEntity) {
            check(session.id in sessions) { "Recording session no longer exists: ${session.id}" }
            sessions[session.id] = session
        }
        override suspend fun sessionById(id: String): RecordingSessionEntity? = sessions[id]
        override suspend fun openSessions(): List<RecordingSessionEntity> =
            sessions.values.filter {
                it.status == RecordingSessionStatus.RECORDING || it.status == RecordingSessionStatus.PAUSED
            }
        override suspend fun deleteSession(id: String) {
            sessions.remove(id)
            val segmentIds = segments.values.filter { it.sessionId == id }.map { it.id }
            segments.values.removeIf { it.sessionId == id }
            segmentIds.forEach { fixes.remove(it) }
            waypoints.values.removeIf { it.sessionId == id }
        }
        override suspend fun saveSegment(segment: RecordingSegmentEntity) {
            check(segment.id !in segments) { "Segment already exists: ${segment.id}" }
            check(segments.values.none { it.sessionId == segment.sessionId && it.segmentIndex == segment.segmentIndex }) {
                "Duplicate segment index ${segment.segmentIndex} for session ${segment.sessionId}"
            }
            segments[segment.id] = segment
        }
        override suspend fun updateSegment(segment: RecordingSegmentEntity) {
            check(segment.id in segments) { "Recording segment no longer exists: ${segment.id}" }
            segments[segment.id] = segment
        }
        override suspend fun segmentsForSession(sessionId: String): List<RecordingSegmentEntity> =
            segments.values.filter { it.sessionId == sessionId }.sortedBy { it.segmentIndex }
        override suspend fun appendFix(fix: RecordingFixEntity): Long {
            val stored = fix.copy(id = ++nextFixId)
            fixes.getOrPut(fix.segmentId) { mutableListOf() } += stored
            return stored.id
        }
        override suspend fun fixesForSegment(segmentId: String): List<RecordingFixEntity> =
            (fixes[segmentId] ?: emptyList()).sortedBy { it.sequence }
        override suspend fun fixCountForSession(sessionId: String): Int =
            fixes.values.flatten().count { it.sessionId == sessionId }
        override suspend fun saveWaypoint(waypoint: RecordingWaypointEntity) {
            check(waypoint.id !in waypoints) { "Waypoint already exists: ${waypoint.id}" }
            waypoints[waypoint.id] = waypoint
        }
        override suspend fun updateWaypoint(waypoint: RecordingWaypointEntity): Int =
            if (waypoint.id in waypoints) {
                waypoints[waypoint.id] = waypoint
                1
            } else 0
        override suspend fun deleteWaypoint(id: String) {
            waypoints.remove(id)
        }
        override suspend fun waypointsForSession(sessionId: String): List<RecordingWaypointEntity> =
            waypoints.values.filter { it.sessionId == sessionId }.sortedBy { it.atUtc }
    }

    private fun coordinator(store: FakeStore, clock: Clock) =
        RecorderSessionCoordinator(store, nowUtc = { clock.now })

    private fun northOf(meters: Double): Double =
        45.0 + meters / 6_371_000.0 * (180.0 / Math.PI)

    private suspend fun RecorderSessionCoordinator.appendNorthOf(
        meters: Double,
        elapsedNanos: Long,
        clock: Clock
    ): Boolean {
        clock.tick()
        return appendFix(northOf(meters), -93.0, 100.0, 10f, null, elapsedNanos)
    }

    @Test fun startOrResumeCreatesOneSessionAndIsIdempotent() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)

        assertNull(coordinator.sessionId)
        val id = coordinator.startOrResume("Morning track")
        assertEquals(id, coordinator.sessionId)
        assertEquals(id, coordinator.startOrResume("Ignored while active"))

        assertEquals(1, store.sessions.size)
        assertEquals(1, store.segments.values.count { it.sessionId == id })
        assertEquals(RecordingSessionStatus.RECORDING, store.sessionById(id)!!.status)
    }

    @Test fun startOrResumeResumesTheNewestOpenSession() = runTest {
        val store = FakeStore()
        store.saveSession(
            RecordingSessionEntity(
                id = "older", name = "Older", status = RecordingSessionStatus.RECORDING,
                startedAtUtc = startUtc, createdAtUtc = startUtc, updatedAtUtc = startUtc
            )
        )
        store.saveSegment(RecordingSegmentEntity("older-segment", "older", 0, startUtc))
        store.saveSession(
            RecordingSessionEntity(
                id = "newer", name = "Newer", status = RecordingSessionStatus.PAUSED,
                startedAtUtc = startUtc + 10_000, createdAtUtc = startUtc + 10_000,
                updatedAtUtc = startUtc + 10_000
            )
        )
        val coordinator = coordinator(store, Clock(startUtc + 20_000))

        assertEquals("newer", coordinator.startOrResume("Fresh"))
        // The stored PAUSED phase is preserved until the caller resumes.
        assertFalse(coordinator.appendFix(46.0, -94.5, null, 5f, null, 1_000_000_000L))
        assertTrue(coordinator.resume())
        assertTrue(coordinator.appendFix(46.0, -94.5, null, 5f, null, 1_000_000_000L))
        assertEquals(2, store.sessions.size)
    }

    @Test fun appendFixPersistsInOrder() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)
        val id = coordinator.startOrResume("Track")

        assertTrue(coordinator.appendNorthOf(0.0, 1_000_000_000L, clock))
        assertTrue(coordinator.appendNorthOf(50.0, 3_000_000_000L, clock))
        assertTrue(coordinator.appendNorthOf(100.0, 5_000_000_000L, clock))

        val segment = store.segmentsForSession(id).single()
        val fixes = store.fixesForSegment(segment.id)
        assertEquals(listOf(1L, 2L, 3L), fixes.map { it.sequence })
        assertEquals(listOf(northOf(0.0), northOf(50.0), northOf(100.0)), fixes.map { it.lat })
        assertEquals(listOf(startUtc + 1_000, startUtc + 2_000, startUtc + 3_000), fixes.map { it.atUtc })
        assertEquals(listOf(1_000_000_000L, 3_000_000_000L, 5_000_000_000L), fixes.map { it.elapsedNanos })
    }

    @Test fun appendFixReturnsFalseWhilePaused() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)
        val id = coordinator.startOrResume("Track")

        assertTrue(coordinator.appendNorthOf(0.0, 1_000_000_000L, clock))
        assertTrue(coordinator.pause())
        assertFalse(coordinator.appendNorthOf(50.0, 3_000_000_000L, clock))
        assertEquals(1, store.fixCountForSession(id))

        assertTrue(coordinator.resume())
        assertTrue(coordinator.appendNorthOf(50.0, 4_000_000_000L, clock))
        assertEquals(2, store.fixCountForSession(id))
    }

    @Test fun operationsWithoutSessionAreNoOps() = runTest {
        val store = FakeStore()
        val coordinator = coordinator(store, Clock(startUtc))

        assertFalse(coordinator.appendFix(45.0, -93.0, null, null, null, 1_000_000_000L))
        assertFalse(coordinator.pause())
        assertFalse(coordinator.resume())
        assertNull(coordinator.partialSnapshot())
        assertNull(coordinator.finish())
        assertTrue(coordinator.recoverable().isEmpty())
    }

    @Test fun finishTwiceReturnsTheSameTrackAndKeepsOneSessionRow() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)
        val id = coordinator.startOrResume("Morning track")
        assertTrue(coordinator.appendNorthOf(0.0, 1_000_000_000L, clock))
        assertTrue(coordinator.appendNorthOf(50.0, 3_000_000_000L, clock))
        val fixesBefore = store.fixCountForSession(id)

        val first = coordinator.finish()
        assertNull(coordinator.sessionId)
        val second = coordinator.finish()

        assertNotNull(first)
        assertEquals(first, second)
        assertEquals(id, first!!.id)
        assertEquals("Morning track", first.name)
        assertEquals(2, first.points.size)
        assertEquals(1, store.sessions.size)
        assertEquals(fixesBefore, store.fixCountForSession(id))
        assertEquals(RecordingSessionStatus.FINISHED, store.sessionById(id)!!.status)
        assertFalse(coordinator.appendNorthOf(100.0, 5_000_000_000L, clock))
    }

    @Test fun finishWithFewerThanTwoPointsReturnsNullAndIsIdempotent() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)
        val id = coordinator.startOrResume("Track")
        assertTrue(coordinator.appendNorthOf(0.0, 1_000_000_000L, clock))

        assertNull(coordinator.finish())
        assertNull(coordinator.finish())
        assertEquals(1, store.sessions.size)
        assertEquals(1, store.fixCountForSession(id))
        assertEquals(RecordingSessionStatus.FINISHED, store.sessionById(id)!!.status)
    }

    @Test fun newCoordinatorAfterProcessDeathResumesAndFinishesWithAllPoints() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val first = coordinator(store, clock)
        val id = first.startOrResume("Track")
        assertTrue(first.appendNorthOf(0.0, 1_000_000_000L, clock))
        assertTrue(first.appendNorthOf(50.0, 3_000_000_000L, clock))

        // The process dies here: only the durable rows in the store survive.
        val second = RecorderSessionCoordinator(store, nowUtc = { clock.now })

        assertEquals(id, second.startOrResume("Would replace the track if it started fresh"))
        assertTrue(second.appendNorthOf(100.0, 5_000_000_000L, clock))
        val track = second.finish()

        assertNotNull(track)
        assertEquals(id, track!!.id)
        assertEquals(3, track.points.size)
        assertEquals(listOf(northOf(0.0), northOf(50.0), northOf(100.0)), track.points.map { it.lat })
        val segment = store.segmentsForSession(id).single()
        assertEquals(listOf(1L, 2L, 3L), store.fixesForSegment(segment.id).map { it.sequence })
    }

    @Test fun partialSnapshotIsReadOnlyAndDoesNotStopRecording() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)
        val id = coordinator.startOrResume("Track")

        assertTrue(coordinator.appendNorthOf(0.0, 1_000_000_000L, clock))
        assertNull(coordinator.partialSnapshot())
        assertTrue(coordinator.appendNorthOf(50.0, 3_000_000_000L, clock))

        val snapshot = coordinator.partialSnapshot()
        assertNotNull(snapshot)
        assertEquals(id, snapshot!!.id)
        assertEquals(2, snapshot.points.size)
        assertNull(snapshot.endedAtUtc)

        // Read-only: no second session or segment, same fixes, still recording.
        assertEquals(1, store.sessions.size)
        assertEquals(1, store.segmentsForSession(id).size)
        assertEquals(2, store.fixCountForSession(id))
        assertEquals(RecordingSessionStatus.RECORDING, store.sessionById(id)!!.status)
        assertTrue(coordinator.appendNorthOf(100.0, 5_000_000_000L, clock))
        assertEquals(3, store.fixCountForSession(id))
    }

    @Test fun discardDeletesTheSessionAndStopsAppending() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)
        val id = coordinator.startOrResume("Track")
        assertTrue(coordinator.appendNorthOf(0.0, 1_000_000_000L, clock))
        assertTrue(coordinator.appendNorthOf(50.0, 3_000_000_000L, clock))

        coordinator.discard()

        assertNull(coordinator.sessionId)
        assertNull(store.sessionById(id))
        assertTrue(store.segmentsForSession(id).isEmpty())
        assertEquals(0, store.fixCountForSession(id))
        assertTrue(coordinator.recoverable().isEmpty())
        assertFalse(coordinator.appendNorthOf(100.0, 5_000_000_000L, clock))
        assertNull(coordinator.partialSnapshot())
    }

    @Test fun recoverableListsOnlyRecordingAndPausedSessions() = runTest {
        val store = FakeStore()
        val coordinator = coordinator(store, Clock(startUtc))
        val liveId = coordinator.startOrResume("Live")
        store.saveSession(
            RecordingSessionEntity(
                id = "paused-1", name = "Paused", status = RecordingSessionStatus.PAUSED,
                startedAtUtc = startUtc, createdAtUtc = startUtc, updatedAtUtc = startUtc
            )
        )
        store.saveSession(
            RecordingSessionEntity(
                id = "done-1", name = "Done", status = RecordingSessionStatus.FINISHED,
                startedAtUtc = startUtc, endedAtUtc = startUtc, createdAtUtc = startUtc,
                updatedAtUtc = startUtc
            )
        )
        store.saveSession(
            RecordingSessionEntity(
                id = "gone-1", name = "Gone", status = RecordingSessionStatus.DISCARDED,
                startedAtUtc = startUtc, createdAtUtc = startUtc, updatedAtUtc = startUtc
            )
        )

        assertEquals(setOf(liveId, "paused-1"), coordinator.recoverable().map { it.id }.toSet())
    }

    // HD-04 stop path: the track must reach the vault before the session stops
    // being recoverable, and a failure must leave it open for the next resume.
    @Test fun finishAndCommitCommitsTheTrackThenFinalizesOnce() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)
        val id = coordinator.startOrResume("Track")
        assertTrue(coordinator.appendNorthOf(0.0, 1_000_000_000L, clock))
        assertTrue(coordinator.appendNorthOf(50.0, 3_000_000_000L, clock))
        val committed = mutableListOf<BreadcrumbTrack>()

        val first = coordinator.finishAndCommit { committed += it }
        val second = coordinator.finishAndCommit { committed += it }

        assertEquals(first, second)
        assertEquals(listOf(first), committed)
        assertEquals(id, first?.id)
        assertEquals(2, first!!.points.size)
        assertEquals(RecordingSessionStatus.FINISHED, store.sessionById(id)!!.status)
    }

    @Test fun finishAndCommitFailureLeavesTheSessionOpenForRecovery() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)
        val id = coordinator.startOrResume("Track")
        assertTrue(coordinator.appendNorthOf(0.0, 1_000_000_000L, clock))
        assertTrue(coordinator.appendNorthOf(50.0, 3_000_000_000L, clock))

        val failure = runCatching {
            coordinator.finishAndCommit { throw IllegalStateException("vault closed") }
        }

        assertTrue(failure.isFailure)
        assertEquals(RecordingSessionStatus.RECORDING, store.sessionById(id)!!.status)
        assertEquals(1, coordinator.recoverable().size)
    }

    // A stop after process death adopts the open session instead of losing it.
    @Test fun finishAdoptsAnOpenSessionFromAPreviousProcess() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val first = coordinator(store, clock)
        val id = first.startOrResume("Track")
        assertTrue(first.appendNorthOf(0.0, 1_000_000_000L, clock))
        assertTrue(first.appendNorthOf(50.0, 3_000_000_000L, clock))

        val reopened = coordinator(store, Clock(startUtc + 60_000))
        val track = reopened.finish()

        assertEquals(id, track?.id)
        assertEquals(2, track!!.points.size)
        assertEquals(RecordingSessionStatus.FINISHED, store.sessionById(id)!!.status)
    }

    @Test fun pauseResumeSplitsSegments() = runTest {
        val store = FakeStore()
        val clock = Clock(startUtc)
        val coordinator = coordinator(store, clock)
        val id = coordinator.startOrResume("Track")
        assertTrue(coordinator.appendNorthOf(0.0, 1_000_000_000L, clock))

        val pausedAt = clock.tick(10_000)
        assertTrue(coordinator.pause())
        assertFalse(coordinator.pause())
        val resumedAt = clock.tick(60_000)
        assertTrue(coordinator.resume())
        assertFalse(coordinator.resume())
        assertTrue(coordinator.appendNorthOf(50.0, 61_000_000_000L, clock))

        val segments = store.segmentsForSession(id)
        assertEquals(listOf(0, 1), segments.map { it.segmentIndex })
        assertEquals(pausedAt, segments[0].endedAtUtc)
        assertEquals(resumedAt, segments[1].startedAtUtc)
        assertNull(segments[1].endedAtUtc)
        assertEquals(1, store.fixesForSegment(segments[0].id).size)
        assertEquals(1, store.fixesForSegment(segments[1].id).size)
        assertEquals(1L, store.fixesForSegment(segments[1].id).single().sequence)
    }
}
