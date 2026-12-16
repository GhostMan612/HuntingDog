// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-14: relative guidance and the compass tape may only consume a known
 * TRUE heading; HD-08: every layer needs a visible credit line. These cover
 * the pure input-selection helpers MapScreen uses.
 */
class MapHeadingInputTest {
    @Test fun magneticOnlyOrUnreliableReadingsAreNeverUsableAsTrue() {
        assertNull(usableTrueHeadingDeg(null, "UNAVAILABLE"))
        assertNull(usableTrueHeadingDeg(123.0, "LOW"))
        assertNull(usableTrueHeadingDeg(123.0, "UNRELIABLE"))
        assertNull(usableTrueHeadingDeg(123.0, "UNAVAILABLE"))
        assertNull(usableTrueHeadingDeg(Double.NaN, "HIGH"))
        assertNull(usableTrueHeadingDeg(Double.POSITIVE_INFINITY, "MEDIUM"))
    }

    @Test fun accurateTrueHeadingIsUsable() {
        assertEquals(123.0, usableTrueHeadingDeg(123.0, "HIGH")!!, 0.0)
        assertEquals(123.0, usableTrueHeadingDeg(123.0, "MEDIUM")!!, 0.0)
    }

    @Test fun losingTheHeadingClearsInsteadOfLingering() {
        assertNull(nextSmoothedHeadingDeg(270.0, null, 0.25))
        assertNull(nextSmoothedHeadingDeg(270.0, Double.NaN, 0.25))
    }

    @Test fun firstReadingIsNotEasedFromNorth() {
        assertEquals(270.0, nextSmoothedHeadingDeg(null, 270.0, 0.25)!!, 0.0)
        assertEquals(90.0, nextSmoothedHeadingDeg(Double.NaN, 90.0, 0.25)!!, 0.0)
    }

    @Test fun laterReadingsSmoothAcrossNorth() {
        // 350 -> 10 is +20 degrees; half of it lands on 360 = 0.
        assertEquals(0.0, nextSmoothedHeadingDeg(350.0, 10.0, 0.5)!!, 1e-9)
    }

    @Test fun creditLineNamesTheProviderForEveryLiveMode() {
        assertTrue(mapCreditLine(MapLayerMode.STREET, null, null).contains("OpenStreetMap"))
        assertTrue(mapCreditLine(MapLayerMode.TOPO, null, null).contains("OpenTopoMap"))
        assertTrue(mapCreditLine(MapLayerMode.SATELLITE, null, null).contains("Esri"))
    }

    @Test fun offlineCreditUsesPackAttributionThenPackName() {
        assertEquals("Pack credit", mapCreditLine(MapLayerMode.OFFLINE, "Pack credit", "Pack"))
        assertEquals("Offline pack: Pack", mapCreditLine(MapLayerMode.OFFLINE, "  ", "Pack"))
        assertTrue(mapCreditLine(MapLayerMode.OFFLINE, null, null).isNotBlank())
    }
}
