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
 *
 * Ratchet (post-#122): red-dominant is not enough. Pale salmon such as
 * #FFB4AB (green 0.71, blue 0.67) is red-dominant yet still puts real
 * green/blue light into night-vision mode, so every night value here is
 * capped at green/blue <= 0.55 — the same cap the dialog fix applied.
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
            assertTrue("$hex green must be capped <= 0.55", g <= 140)
            assertTrue("$hex blue must be capped <= 0.55", b <= 140)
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
            assertTrue("$type green must be capped <= 0.55", color.green <= 0.55f)
            assertTrue("$type blue must be capped <= 0.55", color.blue <= 0.55f)
        }
        val recon = tapeReconColor(night = true)
        assertTrue(recon.red >= recon.green && recon.red >= recon.blue)
        assertTrue(recon.green <= 0.55f && recon.blue <= 0.55f)
        // Capping must not collapse the trap marker into its neighbours.
        val trap = tapeMarkerColor(PinType.TRAP, night = true)
        assertNotEquals(trap, tapeMarkerColor(PinType.SECRET_FISHING_SPOT, night = true))
        assertNotEquals(trap, tapeMarkerColor(PinType.STAND_BLIND, night = true))
        assertNotEquals(trap, tapeMarkerColor(PinType.CAMP, night = true))
    }

    @Test
    fun nightLegendSwatchesAndGlyphLabelsAreCapped() {
        val night = nightAwareLegends(MapLayerLegends.legendsFor(night = true), night = true)
        night.flatMap { it.swatches }.forEach { swatch ->
            val (_, g, b) = channels(swatch.colorHex)
            assertTrue("${swatch.colorHex} green must be capped <= 0.55", g <= 140)
            assertTrue("${swatch.colorHex} blue must be capped <= 0.55", b <= 140)
        }
        // Glyph labels are white by day, capped red in red-light mode.
        assertEquals(
            "#FFFFFF",
            GlyphLayerPlan.labelSpecFor(MapGlyphLayer.TACTICAL_PINS, night = false).textColorHex
        )
        val nightLabel =
            GlyphLayerPlan.labelSpecFor(MapGlyphLayer.TACTICAL_PINS, night = true).textColorHex
        val (_, g, b) = channels(nightLabel)
        assertTrue("$nightLabel green must be capped <= 0.55", g <= 140)
        assertTrue("$nightLabel blue must be capped <= 0.55", b <= 140)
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
