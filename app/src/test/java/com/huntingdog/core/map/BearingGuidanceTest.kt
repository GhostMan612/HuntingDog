// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BearingGuidanceTest {
    private val tolerance = 0.5
    private val origin = GeoCoordinate(44.0, -93.0)

    @Test fun cardinalBearingsToTarget() {
        assertEquals(
            0.0,
            BearingGuidanceCalculator.compute(origin, null, GeoCoordinate(45.0, -93.0), "North").targetBearingDeg,
            tolerance
        )
        assertEquals(
            90.0,
            BearingGuidanceCalculator.compute(origin, null, GeoCoordinate(44.0, -92.0), "East").targetBearingDeg,
            tolerance
        )
        assertEquals(
            180.0,
            BearingGuidanceCalculator.compute(origin, null, GeoCoordinate(43.0, -93.0), "South").targetBearingDeg,
            tolerance
        )
        assertEquals(
            270.0,
            BearingGuidanceCalculator.compute(origin, null, GeoCoordinate(44.0, -94.0), "West").targetBearingDeg,
            tolerance
        )
    }

    @Test fun distanceToTargetIsOneDegreeOfLatitude() {
        val guidance = BearingGuidanceCalculator.compute(
            origin, null, GeoCoordinate(45.0, -93.0), "North"
        )
        assertEquals(111_195.0, guidance.distanceMeters, 300.0)
        assertEquals("111.2km", guidance.distanceText)
    }

    @Test fun samePointIsAtTargetWithZeroDistance() {
        val guidance = BearingGuidanceCalculator.compute(origin, 0.0, origin, "Here")
        assertEquals(0.0, guidance.distanceMeters, tolerance)
        assertEquals(0.0, guidance.targetBearingDeg, tolerance)
        assertTrue(guidance.isAtTarget)
        assertEquals("0m", guidance.distanceText)
    }

    @Test fun relativeBearingWrapsAcrossNorth() {
        val guidance = BearingGuidanceCalculator.compute(
            origin, 350.0, GeoCoordinate(44.0, -92.0), "East"
        )
        // Absolute bearing ~90, heading 350 -> relative +100 (turn right).
        assertEquals(100.0, guidance.relativeBearingDeg!!, tolerance)
        assertEquals("Turn right", guidance.turnHint)
    }

    @Test fun turnHintsCoverAheadLeftRightAndBehind() {
        val north = GeoCoordinate(45.0, -93.0)
        assertEquals("Ahead", BearingGuidanceCalculator.compute(origin, 0.0, north, "N").turnHint)
        assertEquals("Turn right", BearingGuidanceCalculator.compute(origin, 0.0, GeoCoordinate(44.0, -92.0), "E").turnHint)
        assertEquals("Turn left", BearingGuidanceCalculator.compute(origin, 0.0, GeoCoordinate(44.0, -94.0), "W").turnHint)
        assertEquals("Behind you", BearingGuidanceCalculator.compute(origin, 0.0, GeoCoordinate(43.0, -93.0), "S").turnHint)
    }

    @Test fun noHeadingMeansNoRelativeBearingOrTurnHint() {
        val guidance = BearingGuidanceCalculator.compute(
            origin, null, GeoCoordinate(45.0, -93.0), "North"
        )
        assertNull(guidance.relativeBearingDeg)
        assertNull(guidance.headingDeg)
        assertNull(guidance.turnHint)
        assertEquals("000° N", guidance.bearingBadge)
        assertEquals("N", guidance.cardinal)
    }

    @Test fun nonFiniteHeadingIsTreatedAsUnknown() {
        val guidance = BearingGuidanceCalculator.compute(
            origin, Double.NaN, GeoCoordinate(45.0, -93.0), "North"
        )
        assertNull(guidance.relativeBearingDeg)
        assertNull(guidance.headingDeg)
    }

    @Test fun headingIsNormalizedPast360() {
        val guidance = BearingGuidanceCalculator.compute(
            origin, 370.0, GeoCoordinate(45.0, -93.0), "North"
        )
        assertEquals(10.0, guidance.headingDeg!!, tolerance)
        assertEquals(-10.0, guidance.relativeBearingDeg!!, tolerance)
    }

    @Test fun bearingBadgeAndDistanceText() {
        val guidance = BearingGuidanceCalculator.compute(
            origin, null, GeoCoordinate(44.0, -92.0), "East stand"
        )
        assertEquals("090° E", guidance.bearingBadge)
        assertEquals("E", guidance.cardinal)
        assertFalse(guidance.isAtTarget)
    }

    @Test fun fallbackMessageMatchesSpecCopy() {
        assertEquals("No route found — guiding by bearing", BearingGuidanceCalculator.FALLBACK_MESSAGE)
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonFiniteObserverCoordinateIsRejected() {
        BearingGuidanceCalculator.compute(
            GeoCoordinate(Double.NaN, -93.0), null, GeoCoordinate(45.0, -93.0), "North"
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonFiniteTargetCoordinateIsRejected() {
        BearingGuidanceCalculator.compute(
            origin, null, GeoCoordinate(45.0, Double.POSITIVE_INFINITY), "North"
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankTargetNameIsRejected() {
        BearingGuidanceCalculator.compute(origin, null, GeoCoordinate(45.0, -93.0), "   ")
    }
}
