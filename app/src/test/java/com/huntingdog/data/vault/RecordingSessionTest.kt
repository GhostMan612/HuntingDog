// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import com.huntingdog.data.map.SpatialExchangeCodec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin tests for the SQLite-backed recording session behind the
 * live track recorder: start/pause/resume/stop transitions, segment
 * splits, the fix log, mid-recording waypoint CRUD, and crash-safe resume
 * (a fresh [RecordingSession] object over the same store picks the
 * recording back up). The store here is an in-memory fake; the Room DAO
 * behind it is covered on-device, and the SQL shape is covered by
 * RecordingSessionSchemaTest over the reference SQL.
 */
class RecordingSessionTest {
    private val startUtc = 1_700_000_000_000L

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
            sessions.values.filter { it.status == RecordingSessionStatus.RECORDING || it.status == RecordingSessionStatus.PAUSED }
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

    private fun northOf(meters: Double, atUtc: Long, elapsedNanos: Long) =
        Triple(45.0 + meters / 6_371_000.0 * (180.0 / Math.PI), -93.0, atUtc to elapsedNanos)

    private suspend fun appendAt(
        session: RecordingSession, metersNorth: Double, atUtc: Long, elapsedNanos: Long,
        altitudeM: Double? = 100.0
    ): Boolean {
        val (lat, lon, _) = northOf(metersNorth, atUtc, elapsedNanos)
        return session.appendFix(lat, lon, altitudeM, 10f, null, atUtc, elapsedNanos)
    }

    @Test fun startCreatesSessionAndFirstSegment() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Morning track", startUtc)
        assertTrue(session.isRecording)
        assertEquals(RecordingSessionStatus.RECORDING, session.currentStatus)
        assertEquals("Morning track", session.name)
        assertEquals(startUtc, session.startedAtUtc)
        val segments = session.segments()
        assertEquals(1, segments.size)
        assertEquals(0, segments.single().segmentIndex)
        assertNull(segments.single().endedAtUtc)
        assertEquals(listOf(session.id), RecordingSession.openSessions(store).map { it.id })
    }

    @Test fun startRejectsBlankName() = runTest {
        val store = FakeStore()
        val failure = runCatching { RecordingSession.start(store, "  ", startUtc) }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun appendFixPersistsInOrder() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertTrue(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L))
        assertTrue(appendAt(session, 100.0, startUtc + 4_000, 5_000_000_000L))
        assertEquals(3, session.fixCount())
        val fixes = store.fixesForSegment(session.segments().single().id)
        assertEquals(listOf(1L, 2L, 3L), fixes.map { it.sequence })
        assertEquals(45.0, fixes[0].lat, 0.0)
        assertEquals(startUtc, fixes[0].atUtc)
        assertEquals(1_000_000_000L, fixes[0].elapsedNanos)
    }

    @Test fun appendFixRejectsInvalidCoordinates() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        val failure = runCatching {
            session.appendFix(91.0, -93.0, null, null, null, startUtc, 1_000_000_000L)
        }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        assertEquals(0, session.fixCount())
    }

    @Test fun appendFixWhenPausedReturnsFalse() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertTrue(session.pause(startUtc + 1_000))
        assertFalse(session.isRecording)
        assertTrue(session.isPaused)
        assertFalse(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L))
        assertEquals(1, session.fixCount())
    }

    @Test fun pauseResumeStartsNewSegment() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertTrue(session.pause(startUtc + 1_000))
        assertFalse(session.pause(startUtc + 1_000))
        assertTrue(session.resume(startUtc + 60_000))
        assertFalse(session.resume(startUtc + 60_000))
        assertTrue(appendAt(session, 50.0, startUtc + 61_000, 61_000_000_000L))
        val segments = session.segments()
        assertEquals(2, segments.size)
        assertEquals(listOf(0, 1), segments.map { it.segmentIndex })
        assertEquals(startUtc + 1_000, segments[0].endedAtUtc)
        assertNull(segments[1].endedAtUtc)
        assertEquals(startUtc + 60_000, segments[1].startedAtUtc)
        val track = session.finish(startUtc + 62_000)
        assertNotNull(track)
        assertEquals(2, track!!.points.size)
        assertEquals(45.0, track.points[0].lat, 0.0)
    }

    @Test fun startNewSegmentSplitsWhileRecording() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertTrue(session.startNewSegment(startUtc + 1_000))
        assertTrue(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L))
        val segments = session.segments()
        assertEquals(2, segments.size)
        assertEquals(startUtc + 1_000, segments[0].endedAtUtc)
        assertEquals(1, store.fixesForSegment(segments[0].id).size)
        assertEquals(1, store.fixesForSegment(segments[1].id).size)
        assertEquals(1L, store.fixesForSegment(segments[1].id).single().sequence)
    }

    @Test fun finishCollectsTrackAcrossSegments() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Morning track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L, 100.0))
        assertTrue(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L, 120.5))
        assertTrue(session.startNewSegment(startUtc + 3_000))
        assertTrue(appendAt(session, 100.0, startUtc + 4_000, 5_000_000_000L, 90.0))
        val track = session.finish(startUtc + 4_500)
        assertNotNull(track)
        assertEquals(session.id, track!!.id)
        assertEquals("Morning track", track.name)
        assertEquals(3, track.points.size)
        assertEquals(startUtc, track.startedAtUtc)
        assertEquals(startUtc + 4_500, track.endedAtUtc)
        assertEquals(120.5, track.points[1].altitudeM!!, 0.001)
        assertEquals(PinVisibility.PRIVATE_VAULT, track.visibility)
        // The finished track satisfies the codec's own validation, so it can
        // be exported (GeoJSON / GPX) without further shaping.
        SpatialExchangeCodec.validateTrack(track)
        assertEquals(RecordingSessionStatus.FINISHED, session.currentStatus)
        assertFalse(session.isRecording)
    }

    @Test fun finishWithFewerThanTwoPointsReturnsNullButFinishes() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertNull(session.finish(startUtc + 1_000))
        assertEquals(RecordingSessionStatus.FINISHED, session.currentStatus)
        assertNull(session.finish(startUtc + 2_000))
    }

    @Test fun finishIsIdempotent() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertTrue(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L))
        val first = session.finish(startUtc + 2_000)
        val second = session.finish(startUtc + 3_000)
        assertNotNull(first)
        assertEquals(first, second)
    }

    @Test fun collectTrackWithoutFinishing() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertNull(session.collectTrack())
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertNull(session.collectTrack())
        assertTrue(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L))
        val track = session.collectTrack()
        assertNotNull(track)
        assertEquals(2, track!!.points.size)
        assertNull(track.endedAtUtc)
        assertTrue(session.isRecording)
    }

    @Test fun discardDeletesAllRows() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        session.insertWaypoint(45.0, -93.0, null, "Stand", atUtc = startUtc)
        session.discard()
        assertEquals(RecordingSessionStatus.DISCARDED, session.currentStatus)
        assertNull(store.sessionById(session.id))
        assertTrue(store.segmentsForSession(session.id).isEmpty())
        assertEquals(0, session.fixCount())
        assertTrue(store.waypointsForSession(session.id).isEmpty())
        assertTrue(RecordingSession.openSessions(store).isEmpty())
        assertFalse(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L))
    }

    @Test fun resumeAfterCrashContinuesSameSegment() = runTest {
        val store = FakeStore()
        val first = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(first, 0.0, startUtc, 1_000_000_000L))
        assertTrue(appendAt(first, 50.0, startUtc + 2_000, 3_000_000_000L))
        // The process died: a fresh session object over the same store.
        val resumed = RecordingSession.resume(store, first.id, startUtc + 5_000)
        assertNotNull(resumed)
        assertTrue(resumed!!.isRecording)
        assertEquals(1, resumed.segments().size)
        assertTrue(appendAt(resumed, 100.0, startUtc + 6_000, 7_000_000_000L))
        val fixes = store.fixesForSegment(resumed.segments().single().id)
        assertEquals(listOf(1L, 2L, 3L), fixes.map { it.sequence })
        val track = resumed.finish(startUtc + 7_000)
        assertNotNull(track)
        assertEquals(3, track!!.points.size)
    }

    @Test fun resumePausedSessionStaysPausedUntilResumed() = runTest {
        val store = FakeStore()
        val first = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(first, 0.0, startUtc, 1_000_000_000L))
        assertTrue(first.pause(startUtc + 1_000))
        val resumed = RecordingSession.resume(store, first.id, startUtc + 60_000)
        assertNotNull(resumed)
        assertTrue(resumed!!.isPaused)
        assertFalse(appendAt(resumed, 50.0, startUtc + 61_000, 61_000_000_000L))
        assertTrue(resumed.resume(startUtc + 60_000))
        assertTrue(appendAt(resumed, 50.0, startUtc + 61_000, 61_000_000_000L))
        assertEquals(2, resumed.segments().size)
    }

    @Test fun resumeUnknownOrFinishedSessionReturnsNull() = runTest {
        val store = FakeStore()
        assertNull(RecordingSession.resume(store, "no-such-session", startUtc))
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertTrue(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L))
        assertNotNull(session.finish(startUtc + 2_000))
        assertNull(RecordingSession.resume(store, session.id, startUtc + 3_000))
    }

    @Test fun openSessionsListsOnlyRecordingAndPaused() = runTest {
        val store = FakeStore()
        val recording = RecordingSession.start(store, "Live", startUtc)
        val paused = RecordingSession.start(store, "Paused", startUtc)
        assertTrue(paused.pause(startUtc + 1_000))
        val finished = RecordingSession.start(store, "Done", startUtc)
        assertTrue(appendAt(finished, 0.0, startUtc, 1_000_000_000L))
        assertTrue(appendAt(finished, 50.0, startUtc + 2_000, 3_000_000_000L))
        assertNotNull(finished.finish(startUtc + 2_000))
        val open = RecordingSession.openSessions(store).map { it.id }.toSet()
        assertEquals(setOf(recording.id, paused.id), open)
    }

    @Test fun waypointCrudDuringRecording() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        val waypoint = session.insertWaypoint(45.0, -93.0, 100.0, "Stand", "First stand", startUtc)
        assertEquals(session.segments().single().id, waypoint.segmentId)
        assertEquals(listOf(waypoint), session.waypoints())
        val edited = waypoint.copy(title = "Stand (moved)", notes = "Second look")
        assertTrue(session.updateWaypoint(edited))
        assertEquals("Stand (moved)", session.waypoints().single().title)
        session.deleteWaypoint(waypoint.id)
        assertTrue(session.waypoints().isEmpty())
        // Deleting an unknown waypoint is a no-op, not a failure.
        session.deleteWaypoint("no-such-waypoint")
    }

    @Test fun waypointWhilePausedAttachesToLastSegment() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(session.pause(startUtc + 1_000))
        val waypoint = session.insertWaypoint(45.0, -93.0, null, "Stand", atUtc = startUtc + 1_000)
        assertEquals(session.segments().single().id, waypoint.segmentId)
    }

    @Test fun waypointValidationRejectsBlankTitleAndBadCoordinates() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(
            runCatching { session.insertWaypoint(45.0, -93.0, null, "  ", atUtc = startUtc) }
                .exceptionOrNull() is IllegalArgumentException
        )
        assertTrue(
            runCatching { session.insertWaypoint(91.0, -93.0, null, "Stand", atUtc = startUtc) }
                .exceptionOrNull() is IllegalArgumentException
        )
    }

    @Test fun waypointInFinishedSessionThrows() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertTrue(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L))
        assertNotNull(session.finish(startUtc + 2_000))
        assertTrue(
            runCatching { session.insertWaypoint(45.0, -93.0, null, "Stand", atUtc = startUtc + 3_000) }
                .exceptionOrNull() is IllegalStateException
        )
    }

    @Test fun updateWaypointForAnotherSessionThrows() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        val foreign = RecordingWaypointEntity(
            id = "w1", sessionId = "another-session", lat = 45.0, lon = -93.0,
            title = "Stand", atUtc = startUtc
        )
        assertTrue(
            runCatching { session.updateWaypoint(foreign) }
                .exceptionOrNull() is IllegalArgumentException
        )
    }

    @Test fun appendFixAfterFinishReturnsFalse() = runTest {
        val store = FakeStore()
        val session = RecordingSession.start(store, "Track", startUtc)
        assertTrue(appendAt(session, 0.0, startUtc, 1_000_000_000L))
        assertTrue(appendAt(session, 50.0, startUtc + 2_000, 3_000_000_000L))
        assertNotNull(session.finish(startUtc + 2_000))
        assertFalse(appendAt(session, 100.0, startUtc + 4_000, 5_000_000_000L))
        assertEquals(2, session.fixCount())
    }
}
