// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.data.map.SpatialExchangeCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin tests for the live-recording state machine behind
 * TrackRecordingService: start/stop transitions, the acceptFix gate, and
 * statistics accumulation. Offsets use the same spherical-earth constant the
 * gate uses (1 degree of latitude = PI / 180 * 6_371_000 m Γëê 111_195 m), so
 * the distances below are exact for the gate's own haversine.
 */
class TrackRecordingStateMachineTest {
    private val startUtc = 1_700_000_000_000L
    private val origin = FixSample(45.0, -93.0, 10f, 1_000_000_000L)

    private fun northOfOrigin(
        meters: Double,
        elapsedRealtimeNanos: Long,
        accuracy: Float? = 10f
    ): FixSample {
        val degrees = meters / 6_371_000.0 * (180.0 / Math.PI)
        return FixSample(45.0 + degrees, -93.0, accuracy, elapsedRealtimeNanos)
    }

    private fun recording(): TrackRecordingStateMachine =
        TrackRecordingStateMachine().also { assertTrue(it.start(startUtc, 1_000_000_000L)) }

    @Test fun startReturnsTrueAndStopWhenIdleReturnsNull() {
        val machine = TrackRecordingStateMachine()
        assertFalse(machine.isRecording)
        assertNull(machine.stop(startUtc))
        assertTrue(machine.start(startUtc, 1_000_000_000L))
        assertTrue(machine.isRecording)
    }

    @Test fun secondStartReturnsFalseAndKeepsFirstSession() {
        val machine = recording()
        assertFalse(machine.start(startUtc + 60_000, 2_000_000_000L))
        assertTrue(machine.isRecording)
        assertNull(machine.statistics)
    }

    @Test fun statisticsAreNullBeforeTheFirstFix() {
        val machine = recording()
        assertNull(machine.statistics)
    }

    @Test fun firstFixIsAcceptedWithZeroDistanceAndNoSpeed() {
        val machine = recording()
        assertTrue(machine.onFix(origin, 100.0, startUtc))
        assertNotNull(machine.statistics)
        val stats = machine.statistics!!
        assertEquals(1, stats.pointCount)
        assertEquals(0.0, stats.distanceMeters, 0.001)
        assertEquals(0L, stats.durationMs)
        assertNull(stats.currentSpeedMps)
        assertNull(stats.averageSpeedMps)
        assertNull(stats.maxSpeedMps)
        assertEquals(100.0, stats.maxAltitudeM!!, 0.001)
        assertEquals(100.0, stats.minAltitudeM!!, 0.001)
        assertEquals(startUtc, stats.lastFixAtUtc)
    }

    @Test fun distanceDurationAndSpeedsAccumulateAcrossSegments() {
        val machine = recording()
        assertTrue(machine.onFix(origin, 100.0, startUtc))
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), 120.5, startUtc + 2_000))
        assertNotNull(machine.statistics)
        val mid = machine.statistics!!
        assertEquals(2, mid.pointCount)
        assertEquals(50.0, mid.distanceMeters, 0.01)
        assertEquals(2_000L, mid.durationMs)
        assertEquals(25.0, mid.currentSpeedMps!!, 0.01)
        assertEquals(25.0, mid.averageSpeedMps!!, 0.01)
        assertEquals(25.0, mid.maxSpeedMps!!, 0.01)
        assertEquals(120.5, mid.maxAltitudeM!!, 0.001)
        assertEquals(100.0, mid.minAltitudeM!!, 0.001)
        assertTrue(machine.onFix(northOfOrigin(100.0, 5_000_000_000L), 90.0, startUtc + 4_000))
        assertNotNull(machine.statistics)
        val stats = machine.statistics!!
        assertEquals(3, stats.pointCount)
        assertEquals(100.0, stats.distanceMeters, 0.01)
        assertEquals(4_000L, stats.durationMs)
        assertEquals(25.0, stats.currentSpeedMps!!, 0.01)
        assertEquals(25.0, stats.averageSpeedMps!!, 0.01)
        assertEquals(25.0, stats.maxSpeedMps!!, 0.01)
        assertEquals(120.5, stats.maxAltitudeM!!, 0.001)
        assertEquals(90.0, stats.minAltitudeM!!, 0.001)
    }

    @Test fun jitterFixUnder5mIsRejected() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertFalse(machine.onFix(northOfOrigin(2.0, 2_000_000_000L), null, startUtc + 1_000))
        assertNotNull(machine.statistics)
        assertEquals(1, machine.statistics!!.pointCount)
    }

    @Test fun spikeFixOver55msIsRejected() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertFalse(machine.onFix(northOfOrigin(200.0, 2_000_000_000L), null, startUtc + 1_000))
        assertNotNull(machine.statistics)
        assertEquals(1, machine.statistics!!.pointCount)
    }

    @Test fun fixWithBadAccuracyIsRejected() {
        val machine = recording()
        assertFalse(machine.onFix(origin.copy(accuracyMeters = 30f), null, startUtc))
        assertNull(machine.statistics)
    }

    @Test fun nonFiniteAltitudeIsDroppedFromExtremesButFixIsKept() {
        val machine = recording()
        assertTrue(machine.onFix(origin, Double.NaN, startUtc))
        assertNotNull(machine.statistics)
        val stats = machine.statistics!!
        assertNull(stats.maxAltitudeM)
        assertNull(stats.minAltitudeM)
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), 50.0, startUtc + 2_000))
        assertNotNull(machine.statistics)
        val later = machine.statistics!!
        assertEquals(50.0, later.maxAltitudeM!!, 0.001)
        assertEquals(50.0, later.minAltitudeM!!, 0.001)
    }

    @Test fun stopWithFewerThanTwoPointsReturnsNull() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertNull(machine.stop(startUtc + 1_000))
        assertFalse(machine.isRecording)
        assertNull(machine.statistics)
    }

    @Test fun finishedTrackIsAValidBreadcrumbTrack() {
        val machine = recording()
        assertTrue(machine.onFix(origin, 100.0, startUtc))
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), 120.5, startUtc + 2_000))
        assertTrue(machine.onFix(northOfOrigin(100.0, 5_000_000_000L), 90.0, startUtc + 4_000))
        val track = machine.stop(startUtc + 4_500)
        assertNotNull(track)
        assertEquals(3, track!!.points.size)
        assertEquals(startUtc, track.startedAtUtc)
        assertEquals(startUtc + 4_500, track.endedAtUtc)
        assertEquals(45.0, track.points[0].lat, 0.0)
        assertEquals(-93.0, track.points[0].lon, 0.0)
        assertEquals(100.0, track.points[0].altitudeM!!, 0.001)
        assertEquals(startUtc, track.points[0].atUtc)
        assertEquals(120.5, track.points[1].altitudeM!!, 0.001)
        // The finished track satisfies the codec's own validation, so it can
        // be exported (GeoJSON / GPX) without further shaping.
        SpatialExchangeCodec.validateTrack(track)
        assertFalse(machine.isRecording)
        assertNull(machine.statistics)
    }

    @Test fun lateFixAfterStopIsIgnored() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), null, startUtc + 2_000))
        assertNotNull(machine.stop(startUtc + 2_000))
        assertFalse(machine.onFix(northOfOrigin(100.0, 5_000_000_000L), null, startUtc + 4_000))
    }

    @Test fun accuracyFilterCountsAcceptedAndSkipped() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        // Accuracy worse than the 25 m filter: skipped, not a point.
        assertFalse(machine.onFix(origin.copy(accuracyMeters = 30f), null, startUtc + 1_000))
        // Jitter under 5 m: skipped by the shared gate.
        assertFalse(machine.onFix(northOfOrigin(2.0, 2_000_000_000L), null, startUtc + 1_000))
        // Spike over 55 m/s: skipped by the shared gate.
        assertFalse(machine.onFix(northOfOrigin(200.0, 3_000_000_000L), null, startUtc + 2_000))
        assertEquals(1, machine.locationsAccepted)
        assertEquals(3, machine.locationsSkipped)
        assertNotNull(machine.statistics)
        assertEquals(1, machine.statistics!!.locationsAccepted)
        assertEquals(3, machine.statistics!!.locationsSkipped)
        assertEquals(1, machine.statistics!!.pointCount)
    }

    @Test fun stricterAccuracyThresholdSkipsFixesTheSharedGateWouldAccept() {
        val machine = TrackRecordingStateMachine(minAccuracyMeters = 5f)
        assertTrue(machine.start(startUtc, 1_000_000_000L))
        assertFalse(machine.onFix(origin, null, startUtc))
        assertEquals(0, machine.locationsAccepted)
        assertEquals(1, machine.locationsSkipped)
        assertNull(machine.statistics)
        assertTrue(machine.onFix(origin.copy(accuracyMeters = 5f), null, startUtc))
        assertEquals(1, machine.locationsAccepted)
    }

    @Test fun discardDropsTheSessionAndLandsInDiscarded() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), null, startUtc + 2_000))
        assertTrue(machine.discard())
        assertTrue(machine.isDiscarded)
        assertFalse(machine.isRecording)
        assertNull(machine.statistics)
        assertNull(machine.stop(startUtc + 2_000))
        assertFalse(machine.discard())
        // A later start begins a clean session.
        assertTrue(machine.start(startUtc + 10_000, 10_000_000_000L))
        assertFalse(machine.isDiscarded)
        assertEquals(0, machine.locationsAccepted)
        assertEquals(0, machine.locationsSkipped)
    }

    @Test fun discardWhenIdleReturnsFalse() {
        val machine = TrackRecordingStateMachine()
        assertFalse(machine.discard())
        assertFalse(machine.isDiscarded)
    }

    @Test fun startTrackingResultHasTheFourOnxOutcomes() {
        assertEquals(
            listOf("Started", "GpsDisabled", "LocationPermissionRequired", "ServiceNotStarted"),
            StartTrackingResult.entries.map { it.name }
        )
    }

    @Test fun pauseReturnsFalseWhenIdleAndResumeReturnsFalseWhenNotPaused() {
        val machine = TrackRecordingStateMachine()
        assertFalse(machine.pause(1_000_000_000L))
        assertFalse(machine.resume(1_000_000_000L))
        assertFalse(machine.isPaused)
        val recording = recording()
        assertFalse(recording.resume(2_000_000_000L))
        assertTrue(recording.pause(2_000_000_000L))
        assertFalse(recording.pause(2_500_000_000L))
        assertTrue(recording.isPaused)
        assertFalse(recording.isRecording)
    }

    @Test fun startWhilePausedReturnsFalseAndKeepsTheSession() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertTrue(machine.pause(2_000_000_000L))
        assertFalse(machine.start(startUtc + 60_000, 3_000_000_000L))
        assertTrue(machine.isPaused)
        assertTrue(machine.resume(3_000_000_000L))
        assertTrue(machine.onFix(northOfOrigin(50.0, 4_000_000_000L), null, startUtc + 3_000))
        assertEquals(2, machine.statistics!!.pointCount)
    }

    @Test fun fixesAreDroppedWhilePausedAndDurationExcludesPausedTime() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), null, startUtc + 2_000))
        assertTrue(machine.pause(3_500_000_000L))
        // Dropped: the gate never sees it, so it cannot become a breadcrumb.
        assertFalse(machine.onFix(northOfOrigin(75.0, 6_000_000_000L), null, startUtc + 5_000))
        assertEquals(2, machine.statistics!!.pointCount)
        assertTrue(machine.resume(10_000_000_000L))
        assertTrue(machine.onFix(northOfOrigin(100.0, 12_000_000_000L), null, startUtc + 11_000))
        assertNotNull(machine.statistics)
        val stats = machine.statistics!!
        assertEquals(3, stats.pointCount)
        // Distance counts the gap leg (the polyline connects the fixes);
        // duration excludes the 6.5 s pause: (12 - 1) - (10 - 3.5) = 4.5 s.
        assertEquals(100.0, stats.distanceMeters, 0.01)
        assertEquals(4_500L, stats.durationMs)
    }

    @Test fun stopFromPausedReturnsTheTrack() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), null, startUtc + 2_000))
        assertTrue(machine.pause(3_500_000_000L))
        val track = machine.stop(startUtc + 4_000)
        assertNotNull(track)
        assertEquals(2, track!!.points.size)
        assertFalse(machine.isPaused)
        assertFalse(machine.isRecording)
    }

    @Test fun snapshotReturnsNullWhenIdleOrTooFewPoints() {
        val machine = TrackRecordingStateMachine()
        assertNull(machine.snapshot(startUtc))
        val recording = recording()
        assertNull(recording.snapshot(startUtc))
        assertTrue(recording.onFix(origin, null, startUtc))
        assertNull(recording.snapshot(startUtc + 1_000))
    }

    @Test fun snapshotReturnsACopyWithoutStoppingTheSession() {
        val machine = recording()
        assertTrue(machine.onFix(origin, 100.0, startUtc))
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), 120.5, startUtc + 2_000))
        val snap = machine.snapshot(startUtc + 2_000, "Breadcrumb track (partial 1)")
        assertNotNull(snap)
        val s = snap!!
        assertEquals("Breadcrumb track (partial 1)", s.name)
        assertEquals(2, s.points.size)
        assertEquals(startUtc, s.startedAtUtc)
        assertEquals(startUtc + 2_000, s.endedAtUtc)
        assertTrue(machine.isRecording)
        // Fixes accepted afterwards never appear in the earlier snapshot.
        assertTrue(machine.onFix(northOfOrigin(100.0, 5_000_000_000L), 90.0, startUtc + 4_000))
        assertEquals(2, s.points.size)
        assertEquals(3, machine.statistics!!.pointCount)
        val finished = machine.stop(startUtc + 4_500)
        assertNotNull(finished)
        assertEquals(3, finished!!.points.size)
        assertTrue(s.id != finished.id)
        // The snapshot satisfies the codec's own validation, so it can be
        // exported (GeoJSON / GPX) without further shaping.
        SpatialExchangeCodec.validateTrack(s)
    }

    @Test fun snapshotWhilePausedReturnsPointsSoFarAndStaysPaused() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), null, startUtc + 2_000))
        assertTrue(machine.pause(3_500_000_000L))
        val snap = machine.snapshot(startUtc + 3_500)
        assertNotNull(snap)
        assertEquals(2, snap!!.points.size)
        assertTrue(machine.isPaused)
    }

    @Test fun restartAfterStopStartsACleanSession() {
        val machine = recording()
        assertTrue(machine.onFix(origin, null, startUtc))
        assertTrue(machine.onFix(northOfOrigin(50.0, 3_000_000_000L), null, startUtc + 2_000))
        assertNotNull(machine.stop(startUtc + 2_000))
        assertTrue(machine.start(startUtc + 10_000, 10_000_000_000L))
        assertTrue(machine.onFix(origin.copy(elapsedRealtimeNanos = 10_000_000_000L), null, startUtc + 10_000))
        assertNotNull(machine.statistics)
        val stats = machine.statistics!!
        assertEquals(1, stats.pointCount)
        assertEquals(0.0, stats.distanceMeters, 0.001)
        assertEquals(startUtc + 10_000, stats.startedAtUtc)
    }
}