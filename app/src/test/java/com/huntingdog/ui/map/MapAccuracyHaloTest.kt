// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-31: the accuracy halo is a screen-space illustration, so its radius
 * follows the settled zoom, is clamped at the extremes, and says when it is
 * clamped instead of implying an exact boundary.
 */
class MapAccuracyHaloTest {

    @Test
    fun metersPerPixelShrinksWithZoom() {
        val z10 = metersPerPixel(0.0, 10.0)
        val z15 = metersPerPixel(0.0, 15.0)
        assertTrue(z10 > z15)
        // Five zoom levels are a factor of 2^5.
        assertEquals(z10 / 32.0, z15, 1e-9)
    }

    @Test
    fun highLatitudeHasFewerMetersPerPixel() {
        assertTrue(metersPerPixel(60.0, 12.0) < metersPerPixel(0.0, 12.0))
        // Mercator latitude is clamped, so a polar coordinate stays finite.
        assertEquals(metersPerPixel(85.0, 12.0), metersPerPixel(95.0, 12.0), 1e-9)
        assertTrue(metersPerPixel(Double.NaN, 12.0).isNaN())
    }

    @Test
    fun radiusIsTheAccuracyInPixelsWhenItFits() {
        val halo = accuracyHaloPx(100f, metersPerPixel = 2.0)
        assertEquals(50f, halo.radiusPx, 1e-4f)
        assertFalse(halo.clamped)
    }

    @Test
    fun tinyAccuracyIsClampedToAMinimum() {
        val halo = accuracyHaloPx(1f, metersPerPixel = 100.0)
        assertEquals(10f, halo.radiusPx, 0f)
        assertTrue(halo.clamped)
    }

    @Test
    fun hugeAccuracyIsClampedToAMaximum() {
        val halo = accuracyHaloPx(10_000f, metersPerPixel = 0.1)
        assertEquals(220f, halo.radiusPx, 0f)
        assertTrue(halo.clamped)
    }

    @Test
    fun unknownAccuracyIsIllustrativeAndMarked() {
        val halo = accuracyHaloPx(null, metersPerPixel = 2.0) // 25 m default -> 12.5 px
        assertEquals(12.5f, halo.radiusPx, 1e-4f)
        assertFalse(halo.clamped)
        assertTrue(accuracyHaloPx(null, metersPerPixel = 0.0).clamped)
    }

    @Test
    fun niceScaleDistanceRoundsDownToAReadableStep() {
        assertEquals(10.0, niceScaleDistance(12.0), 1e-9)
        assertEquals(20.0, niceScaleDistance(23.0), 1e-9)
        assertEquals(5.0, niceScaleDistance(9.9), 1e-9)
        assertEquals(0.0, niceScaleDistance(0.0), 0.0)
        assertEquals(0.0, niceScaleDistance(Double.NaN), 0.0)
    }
}
