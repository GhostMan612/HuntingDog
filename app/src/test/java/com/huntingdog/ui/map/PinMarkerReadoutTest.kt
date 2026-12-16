// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.core.map.BearingGuidanceCalculator
import com.huntingdog.core.map.GeoCoordinate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HD-29: Details and Bearing only; the bearing readout is straight-line. */
class PinMarkerReadoutTest {
    private val origin = GeoCoordinate(44.0, -93.0)
    private val target = GeoCoordinate(44.001, -93.0)

    @Test fun onlyDetailsAndBearingTabsExist() {
        assertEquals(listOf("Details", "Bearing"), PinMarkerTab.entries.map { it.label })
    }

    @Test fun noFixShowsOnlyTheNoFixLine() {
        val lines = PinBearingReadout.lines(null)
        assertEquals(listOf(PinBearingReadout.NO_FIX), lines)
        assertTrue(lines.single().contains("straight-line"))
    }

    @Test fun fixShowsBearingAndDistanceWithoutATurnInstruction() {
        val guidance = BearingGuidanceCalculator.compute(origin, 90.0, target, "Stand")
        val lines = PinBearingReadout.lines(guidance)
        assertEquals(2, lines.size)
        assertTrue(lines[0].startsWith("Bearing: "))
        assertTrue(lines[0].contains("(N)"))
        assertTrue(lines[1].startsWith("Distance: "))
        assertFalse(lines.any { it.contains("Turn") })
    }

    @Test fun straightLineNoticeNeverClaimsARoute() {
        assertTrue(PinBearingReadout.STRAIGHT_LINE_ONLY.contains("Straight-line only"))
        assertTrue(PinBearingReadout.STRAIGHT_LINE_ONLY.contains("No route is calculated"))
        assertFalse(PinBearingReadout.STRAIGHT_LINE_ONLY.contains("route found", ignoreCase = true))
    }
}
