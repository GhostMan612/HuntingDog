// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-15: stationary users must not lose freshness. A valid fix that fails the
 * 5 m movement gate is still a trustworthy observation, so only the movement
 * anchor stays put; freshness follows the observation. It ages out when
 * observations actually stop, never because the publisher timer fired.
 * Offsets use the gate's own spherical-earth constant (1 degree of latitude
 * = PI / 180 * 6_371_000 m ≈ 111_195 m) so distances are exact for its
 * haversine.
 */
class FieldSensorObservationFreshnessTest {
    private val origin = FixSample(45.0, -93.0, 10f, 1_000_000_000L)

    private fun northOf(
        anchor: FixSample,
        meters: Double,
        elapsedRealtimeNanos: Long,
        accuracy: Float? = 10f
    ): FixSample {
        val degrees = meters / 6_371_000.0 * (180.0 / Math.PI)
        return FixSample(anchor.latitude + degrees, anchor.longitude, accuracy, elapsedRealtimeNanos)
    }

    private fun northOfOrigin(
        meters: Double,
        accuracy: Float? = 10f,
        elapsedRealtimeNanos: Long = 2_000_000_000L
    ): FixSample = northOf(origin, meters, elapsedRealtimeNanos, accuracy)

    @Test fun stationaryAccurateFixIsObservedWithoutMovingTheAnchor() {
        val assessment = assessFix(origin, northOfOrigin(2.0))
        assertTrue(assessment.trustworthyObservation)
        assertFalse(assessment.acceptedMovement)
        // acceptFix still means movement only: the anchor does not move.
        assertFalse(acceptFix(origin, northOfOrigin(2.0)))
    }

    @Test fun firstFixIsBothObservationAndMovement() {
        val assessment = assessFix(null, origin)
        assertTrue(assessment.trustworthyObservation)
        assertTrue(assessment.acceptedMovement)
    }

    @Test fun movementBeyondFiveMetersIsAccepted() {
        // 5.5 m avoids a floating-point tie exactly on the gate's boundary.
        val assessment = assessFix(origin, northOfOrigin(5.5))
        assertTrue(assessment.trustworthyObservation)
        assertTrue(assessment.acceptedMovement)
    }

    @Test fun movementJustUnderFiveMetersIsObservedButNotAccepted() {
        val assessment = assessFix(origin, northOfOrigin(4.9))
        assertTrue(assessment.trustworthyObservation)
        assertFalse(assessment.acceptedMovement)
    }

    @Test fun spikeIsNeitherObservedNorAccepted() {
        // 100 m in 1 s = 100 m/s, above the 55 m/s plausibility cap.
        val spike = assessFix(origin, northOfOrigin(100.0))
        assertFalse(spike.trustworthyObservation)
        assertFalse(spike.acceptedMovement)
    }

    @Test fun poorAccuracyIsNeitherObservedNorAccepted() {
        val bad = assessFix(origin, northOfOrigin(2.0, accuracy = 26f))
        assertFalse(bad.trustworthyObservation)
        assertFalse(bad.acceptedMovement)
    }

    @Test fun unknownAccuracyFailsClosedForBothAnswers() {
        val unknown = assessFix(origin, northOfOrigin(2.0, accuracy = null))
        assertFalse(unknown.trustworthyObservation)
        assertFalse(unknown.acceptedMovement)
    }

    @Test fun nonMonotonicTimeIsNeitherObservedNorAccepted() {
        val sameStamp = assessFix(origin, northOfOrigin(2.0, elapsedRealtimeNanos = origin.elapsedRealtimeNanos))
        assertFalse(sameStamp.trustworthyObservation)
        assertFalse(sameStamp.acceptedMovement)
        val older = assessFix(origin, northOfOrigin(2.0, elapsedRealtimeNanos = origin.elapsedRealtimeNanos - 1))
        assertFalse(older.trustworthyObservation)
        assertFalse(older.acceptedMovement)
    }

    @Test fun outOfRangeCoordinatesAreNeitherObservedNorAccepted() {
        val bad = assessFix(null, origin.copy(latitude = 91.0))
        assertFalse(bad.trustworthyObservation)
        assertFalse(bad.acceptedMovement)
    }

    @Test fun coarseCeilingStillAppliesToObservations() {
        val coarse = origin.copy(accuracyMeters = 200f)
        assertFalse(assessFix(null, coarse).trustworthyObservation)
        assertTrue(assessFix(null, coarse, ACCEPT_COARSE_FIX_MAX_ACCURACY_METERS).trustworthyObservation)
    }

    @Test fun fiveMinutesOfStationarySamplesStayFresh() {
        val anchor = origin
        var observedAt: Long? = origin.elapsedRealtimeNanos
        val firstSampleNanos = origin.elapsedRealtimeNanos + 1_000_000_000L
        val sampleCount = 300
        for (index in 0 until sampleCount) {
            val now = firstSampleNanos + index * 1_000_000_000L
            // 1-4 m from the anchor: accurate, plausible, never a movement.
            val sample = northOf(anchor, 1.0 + (index % 4), now)
            val assessment = assessFix(anchor, sample)
            assertTrue(assessment.trustworthyObservation)
            assertFalse(assessment.acceptedMovement)
            observedAt = advanceObservationNanos(observedAt, sample.elapsedRealtimeNanos)
            val age = observedFixAgeMs(now, observedAt) ?: -1L
            assertEquals(0L, age)
            assertTrue(isFixFresh(age))
        }
        // Updates stop. At exactly two minutes the last observation is still
        // usable; one millisecond later it is stale.
        val lastObservationNanos = firstSampleNanos + (sampleCount - 1) * 1_000_000_000L
        assertTrue(isFixFresh(observedFixAgeMs(lastObservationNanos + 120_000_000_000L, observedAt)))
        assertFalse(isFixFresh(observedFixAgeMs(lastObservationNanos + 120_001_000_000L, observedAt)))
    }

    @Test fun timerTickAloneCannotReviveAStalePoint() {
        // The publisher runs every second, but only location callbacks advance
        // the observation time; a tick at three minutes must stay stale.
        val observedAt = 10_000_000_000L
        val tick = observedAt + 180_000_000_000L
        assertEquals(180_000L, observedFixAgeMs(tick, observedAt) ?: -1L)
        assertFalse(isFixFresh(observedFixAgeMs(tick, observedAt)))
    }

    @Test fun unknownObservationFailsClosed() {
        assertNull(observedFixAgeMs(5_000_000_000L, null))
        assertFalse(isFixFresh(observedFixAgeMs(5_000_000_000L, null)))
    }

    @Test fun observationAgeClampsClockSkewToZero() {
        assertEquals(0L, observedFixAgeMs(1_000_000_000L, 2_000_000_000L) ?: -1L)
    }

    @Test fun observationTimestampNeverMovesBackwards() {
        assertEquals(5L, advanceObservationNanos(null, 5L))
        assertEquals(10L, advanceObservationNanos(10L, 5L))
        assertEquals(12L, advanceObservationNanos(10L, 12L))
    }
    // An out-of-order callback older than the latest observation must not
    // move the anchor or be published as a current fix.
    @Test fun anOlderCallbackCannotMoveTheAnchorBackwards() {
        // The anchor is old, observations have advanced to 20 s, and a delayed
        // callback from 5 s arrives: it is plausible against the anchor but
        // older than the observation, so it must not move anything.
        val anchor = FixSample(45.0, -93.0, 10f, 1_000_000_000L)
        val delayed = northOf(anchor, 50.0, 5_000_000_000L)
        assertFalse(assessFix(anchor, delayed, notBeforeNanos = 20_000_000_000L).acceptedMovement)
        assertFalse(assessFix(anchor, delayed, notBeforeNanos = 20_000_000_000L).trustworthyObservation)
        // Without the observation floor the same sample is a valid movement.
        assertTrue(assessFix(anchor, delayed).acceptedMovement)
    }}
