// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompassTapeMathTest {
    private val tolerance = 0.5

    @Test fun cardinalBearingsFromOrigin() {
        assertEquals(0.0, CompassTapeMath.initialBearingDegrees(44.0, -93.0, 45.0, -93.0), tolerance)
        assertEquals(90.0, CompassTapeMath.initialBearingDegrees(44.0, -93.0, 44.0, -92.0), tolerance)
        assertEquals(180.0, CompassTapeMath.initialBearingDegrees(44.0, -93.0, 43.0, -93.0), tolerance)
        assertEquals(270.0, CompassTapeMath.initialBearingDegrees(44.0, -93.0, 44.0, -94.0), tolerance)
    }

    @Test fun samePointBearingIsNorthAndDistanceZero() {
        assertEquals(0.0, CompassTapeMath.initialBearingDegrees(44.0, -93.0, 44.0, -93.0), tolerance)
        assertEquals(0.0, CompassTapeMath.haversineDistanceMeters(44.0, -93.0, 44.0, -93.0), tolerance)
    }

    @Test fun haversineOneDegreeOfLatitude() {
        val meters = CompassTapeMath.haversineDistanceMeters(44.0, -93.0, 45.0, -93.0)
        assertEquals(111_195.0, meters, 300.0)
    }

    @Test fun haversineAntipodalPointsAreFinite() {
        val meters = CompassTapeMath.haversineDistanceMeters(0.0, 0.0, 0.0, 180.0)
        assertTrue(meters.isFinite())
        assertEquals(20_015_086.8, meters, 300.0)
    }

    @Test fun smoothingWithNaNAlphaKeepsCurrentHeading() {
        assertEquals(359.0, CompassTapeMath.smoothHeadingDegrees(359.0, 1.0, Double.NaN), tolerance)
    }

    @Test fun relativeBearingWrapsAcrossNorth() {
        assertEquals(20.0, CompassTapeMath.relativeBearingDegrees(350.0, 10.0), tolerance)
        assertEquals(-20.0, CompassTapeMath.relativeBearingDegrees(10.0, 350.0), tolerance)
        assertEquals(0.0, CompassTapeMath.relativeBearingDegrees(45.0, 45.0), tolerance)
        assertEquals(180.0, CompassTapeMath.relativeBearingDegrees(0.0, 180.0), tolerance)
        assertEquals(180.0, CompassTapeMath.relativeBearingDegrees(180.0, 360.0), tolerance)
    }

    @Test fun smoothingCrossesNorthWithoutWhippingBackward() {
        assertEquals(0.0, CompassTapeMath.smoothHeadingDegrees(359.0, 1.0, 0.5), 1.5)
        assertEquals(359.5, CompassTapeMath.smoothHeadingDegrees(359.0, 1.0, 0.25), 1.5)
        assertEquals(1.0, CompassTapeMath.smoothHeadingDegrees(359.0, 1.0, 1.0), tolerance)
        assertEquals(359.0, CompassTapeMath.smoothHeadingDegrees(359.0, 1.0, 0.0), tolerance)
        assertEquals(90.0, CompassTapeMath.smoothHeadingDegrees(0.0, 90.0, 1.0), tolerance)
    }

    @Test fun fovClampingAndVisibility() {
        assertEquals(60.0, CompassTapeMath.clampRelativeBearingDegrees(95.0), tolerance)
        assertEquals(-60.0, CompassTapeMath.clampRelativeBearingDegrees(-95.0), tolerance)
        assertEquals(30.0, CompassTapeMath.clampRelativeBearingDegrees(30.0), tolerance)
        assertTrue(CompassTapeMath.isWithinFov(60.0))
        assertTrue(CompassTapeMath.isWithinFov(-60.0))
        assertFalse(CompassTapeMath.isWithinFov(60.5))
        assertFalse(CompassTapeMath.isWithinFov(-120.0))
    }

    @Test fun distanceFormattingMetersAndKilometers() {
        assertEquals("0m", CompassTapeMath.formatDistanceMeters(0.0))
        assertEquals("0m", CompassTapeMath.formatDistanceMeters(-5.0))
        assertEquals("340m", CompassTapeMath.formatDistanceMeters(340.0))
        assertEquals("999m", CompassTapeMath.formatDistanceMeters(999.0))
        assertEquals("1km", CompassTapeMath.formatDistanceMeters(1000.0))
        assertEquals("1.2km", CompassTapeMath.formatDistanceMeters(1200.0))
    }

    @Test fun headingBadgeUsesLatinDigitsUnderArabicLocale() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar"))
            assertEquals("042° NE", CompassTapeMath.formatHeadingBadge(42.0))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    @Test fun headingBadgeFormatsThreeDigitsAndCardinal() {
        assertEquals("042° NE", CompassTapeMath.formatHeadingBadge(42.0))
        assertEquals("000° N", CompassTapeMath.formatHeadingBadge(0.0))
        assertEquals("359° N", CompassTapeMath.formatHeadingBadge(359.0))
        assertEquals("180° S", CompassTapeMath.formatHeadingBadge(180.0))
        assertEquals("270° W", CompassTapeMath.formatHeadingBadge(270.0))
    }
}
