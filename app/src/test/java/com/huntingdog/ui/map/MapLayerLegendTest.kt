// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLayerLegendTest {
    @Test fun dayLegendsCoverEveryRenderedOverlayLayer() {
        val legends = MapLayerLegends.legendsFor(night = false)
        assertEquals(
            listOf("tactical-pins", "mn-public-lands", "vault-tracks", "recon-path", "scent-cone", "user-location"),
            legends.map { it.layerId }
        )
    }

    @Test fun nightLegendsCoverTheSameLayers() {
        val legends = MapLayerLegends.legendsFor(night = true)
        assertEquals(
            listOf("tactical-pins", "mn-public-lands", "vault-tracks", "recon-path", "scent-cone", "user-location"),
            legends.map { it.layerId }
        )
    }

    @Test fun everySwatchHasValidHexAndNonBlankLabel() {
        listOf(false, true).forEach { night ->
            MapLayerLegends.legendsFor(night).forEach { legend ->
                assertTrue(legend.swatches.isNotEmpty())
                legend.swatches.forEach { swatch ->
                    assertTrue(LegendSwatch.COLOR_HEX_REGEX.matches(swatch.colorHex))
                    assertTrue(swatch.label.isNotBlank())
                }
            }
        }
    }

    @Test fun dayPinsLegendShowsTrapStatusDots() {
        val pins = MapLayerLegends.legendsFor(night = false).first { it.layerId == "tactical-pins" }
        assertEquals(
            listOf("Pin", "Trap — check OK", "Trap — check due soon", "Trap — check overdue"),
            pins.swatches.map { it.label }
        )
        assertEquals(LegendSwatchKind.MARKER, pins.swatches.first().kind)
        assertTrue(pins.swatches.drop(1).all { it.kind == LegendSwatchKind.DOT })
    }

    @Test fun nightPinsLegendCollapsesToOneRedMarker() {
        val pins = MapLayerLegends.legendsFor(night = true).first { it.layerId == "tactical-pins" }
        assertEquals(1, pins.swatches.size)
        assertEquals(LegendSwatchKind.MARKER, pins.swatches.first().kind)
        assertEquals("#FF3B30", pins.swatches.first().colorHex)
    }

    @Test fun allThreeSwatchKindsAreRepresented() {
        val kinds = MapLayerLegends.legendsFor(night = false)
            .flatMap { it.swatches }.map { it.kind }.toSet()
        assertEquals(setOf(LegendSwatchKind.DOT, LegendSwatchKind.LINE, LegendSwatchKind.MARKER), kinds)
    }

    @Test(expected = IllegalArgumentException::class)
    fun shortHexColorIsRejected() {
        LegendSwatch(LegendSwatchKind.DOT, "#FFF", "Dot")
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonHexColorIsRejected() {
        LegendSwatch(LegendSwatchKind.LINE, "#GGGGGG", "Line")
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankSwatchLabelIsRejected() {
        LegendSwatch(LegendSwatchKind.MARKER, "#90CAF9", "  ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun legendWithNoSwatchesIsRejected() {
        MapLayerLegend("layer", "Layer", emptyList())
    }

    @Test(expected = IllegalArgumentException::class)
    fun legendWithDuplicateSwatchLabelsIsRejected() {
        MapLayerLegend(
            "layer", "Layer", listOf(
                LegendSwatch(LegendSwatchKind.DOT, "#66BB6A", "Same"),
                LegendSwatch(LegendSwatchKind.LINE, "#81D4FA", "Same")
            )
        )
    }
}
