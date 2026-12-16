// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.data.vault.PinType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-34: red-light mode keeps the map overlays and tape markers in the red
 * family, and pairs state with shape or text instead of hue alone.
 */
class MapRedLightPaletteTest {

    private fun channels(hex: String): Triple<Int, Int, Int> {
        val h = hex.removePrefix("#")
        return Triple(h.substring(0, 2).toInt(16), h.substring(2, 4).toInt(16), h.substring(4, 6).toInt(16))
    }

    @Test
    fun redLightOverlayStaysInTheRedFamily() {
        val night = mapOverlayColors(night = true)
        listOf(night.puck, night.puckStroke, night.heading, night.guidance, night.accuracy).forEach { hex ->
            val (r, g, b) = channels(hex)
            assertTrue("$hex should be red-dominant", r >= g && r >= b)
            assertTrue("$hex must not be white or blue", g < 200 && b < 200)
        }
        // The guidance line is dashed in red-light mode: shape, not just hue.
        assertTrue(night.guidanceDashed)
    }

    @Test
    fun dayOverlayKeepsBlueAndYellow() {
        val day = mapOverlayColors(night = false)
        assertEquals("#1976D2", day.puck)
        assertEquals("#FFD54F", day.guidance)
        assertFalse(day.guidanceDashed)
    }

    @Test
    fun tapeMarkersStayRedInNightMode() {
        PinType.entries.forEach { type ->
            val color = tapeMarkerColor(type, night = true)
            assertTrue(color.red >= color.green && color.red >= color.blue)
        }
        val recon = tapeReconColor(night = true)
        assertTrue(recon.red >= recon.green && recon.red >= recon.blue)
    }

    @Test
    fun dayMarkersKeepTheirDistinctHues() {
        val trap = tapeMarkerColor(PinType.TRAP, night = false)
        val stand = tapeMarkerColor(PinType.STAND_BLIND, night = false)
        assertNotEquals(trap, stand)
        assertNotEquals(tapeReconColor(night = true), tapeReconColor(night = false))
    }

    @Test
    fun nightLegendDropsTheDayBlueLocationSwatches() {
        val day = MapLayerLegends.legendsFor(night = false)
        val dayLocation = day.first { it.layerId == "user-location" }
        assertTrue(dayLocation.swatches.any { it.colorHex == "#1976D2" })
        val night = nightAwareLegends(day, night = true)
        val nightLocation = night.first { it.layerId == "user-location" }
        assertTrue(nightLocation.swatches.all { it.colorHex == "#FF3B30" })
        // Day legends pass through untouched.
        assertEquals(day, nightAwareLegends(day, night = false))
    }
}
