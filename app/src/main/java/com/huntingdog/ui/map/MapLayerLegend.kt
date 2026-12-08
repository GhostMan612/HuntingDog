// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp

/**
 * Per-layer legends, reimplemented from the BaseMap pattern-11F behavioral
 * spec (ideas-only): layers carry first-class legends with symbol swatches
 * (Dot / Line / Marker). The model is pure Kotlin so it is unit-testable;
 * the composables below only render it.
 *
 * Colors are kept in lock-step with the layers actually drawn by
 * [NativeMapCanvas], so the legend never describes a symbol the map does
 * not render. At night the canvas collapses most overlays to red, and the
 * legend collapses with it.
 */
enum class LegendSwatchKind {
    DOT,
    LINE,
    MARKER
}

data class LegendSwatch(
    val kind: LegendSwatchKind,
    /** "#RRGGBB" hex, matching the paint color of the rendered layer. */
    val colorHex: String,
    val label: String
) {
    init {
        require(COLOR_HEX_REGEX.matches(colorHex)) { "Legend swatch color must be #RRGGBB, got '$colorHex'" }
        require(label.isNotBlank()) { "Legend swatch label must not be blank" }
    }

    companion object {
        val COLOR_HEX_REGEX = Regex("^#[0-9A-Fa-f]{6}$")
    }
}

data class MapLayerLegend(
    val layerId: String,
    val layerLabel: String,
    val swatches: List<LegendSwatch>
) {
    init {
        require(layerId.isNotBlank()) { "Legend layer id must not be blank" }
        require(layerLabel.isNotBlank()) { "Legend layer label must not be blank" }
        require(swatches.isNotEmpty()) { "Legend for '$layerId' must carry at least one swatch" }
        require(swatches.map { it.label }.distinct().size == swatches.size) {
            "Legend for '$layerId' has duplicate swatch labels"
        }
    }
}

object MapLayerLegends {
    /**
     * Legends for every overlay layer the map currently renders.
     * [night] selects the night-vision palette (see [NativeMapCanvas]).
     */
    fun legendsFor(night: Boolean): List<MapLayerLegend> {
        val red = "#FF3B30"
        val pins = if (night) {
            MapLayerLegend(
                layerId = "tactical-pins",
                layerLabel = "Tactical pins",
                swatches = listOf(LegendSwatch(LegendSwatchKind.MARKER, red, "Pin (night)"))
            )
        } else {
            MapLayerLegend(
                layerId = "tactical-pins",
                layerLabel = "Tactical pins",
                swatches = listOf(
                    LegendSwatch(LegendSwatchKind.MARKER, "#90CAF9", "Pin"),
                    LegendSwatch(LegendSwatchKind.DOT, "#66BB6A", "Trap — check OK"),
                    LegendSwatch(LegendSwatchKind.DOT, "#FFB300", "Trap — check due soon"),
                    LegendSwatch(LegendSwatchKind.DOT, "#EF5350", "Trap — check overdue")
                )
            )
        }
        return listOf(
            pins,
            MapLayerLegend(
                layerId = "mn-public-lands",
                layerLabel = "MN public lands",
                swatches = listOf(
                    LegendSwatch(
                        LegendSwatchKind.DOT,
                        if (night) red else "#5EC278",
                        "Public-land center — not an access boundary"
                    )
                )
            ),
            MapLayerLegend(
                layerId = "vault-tracks",
                layerLabel = "Recorded tracks",
                swatches = listOf(
                    LegendSwatch(LegendSwatchKind.LINE, if (night) red else "#81D4FA", "Breadcrumb track")
                )
            ),
            MapLayerLegend(
                layerId = "recon-path",
                layerLabel = "Recon route",
                swatches = listOf(
                    LegendSwatch(LegendSwatchKind.LINE, if (night) red else "#FF9800", "Recon route"),
                    LegendSwatch(LegendSwatchKind.MARKER, if (night) red else "#FF9800", "Recon waypoint / home")
                )
            ),
            MapLayerLegend(
                layerId = "scent-cone",
                layerLabel = "Scent cone",
                swatches = listOf(
                    LegendSwatch(
                        LegendSwatchKind.LINE,
                        if (night) red else "#FFB74D",
                        "Scent cone — selected stand only"
                    )
                )
            ),
            MapLayerLegend(
                layerId = "user-location",
                layerLabel = "Your location",
                swatches = listOf(
                    LegendSwatch(LegendSwatchKind.DOT, "#1976D2", "Your position"),
                    LegendSwatch(LegendSwatchKind.LINE, "#1976D2", "Heading")
                )
            )
        )
    }
}

/** Parses a validated "#RRGGBB" swatch color without touching android.graphics. */
fun LegendSwatch.composeColor(): Color {
    val hex = colorHex.removePrefix("#")
    val r = hex.substring(0, 2).toInt(16) / 255f
    val g = hex.substring(2, 4).toInt(16) / 255f
    val b = hex.substring(4, 6).toInt(16) / 255f
    return Color(r, g, b)
}

@Composable
fun LegendSwatchView(swatch: LegendSwatch, modifier: Modifier = Modifier) {
    val color = swatch.composeColor()
    Canvas(modifier.size(28.dp, 20.dp)) {
        when (swatch.kind) {
            LegendSwatchKind.DOT -> drawCircle(
                color = color,
                radius = size.minDimension / 2f - 1f,
                center = Offset(size.width / 2f, size.height / 2f)
            )
            LegendSwatchKind.LINE -> drawLine(
                color = color,
                start = Offset(0f, size.height / 2f),
                end = Offset(size.width, size.height / 2f),
                strokeWidth = 3.dp.toPx()
            )
            LegendSwatchKind.MARKER -> {
                val centerX = size.width / 2f
                val centerY = size.height / 2f
                val top = 1f
                val bottom = size.height - 1f
                val half = 6.dp.toPx()
                drawPath(
                    Path().apply {
                        moveTo(centerX, top)
                        lineTo(centerX - half, centerY)
                        lineTo(centerX + half, centerY)
                        close()
                    },
                    color = color
                )
                drawCircle(color = color, radius = 3.dp.toPx(), center = Offset(centerX, (centerY + bottom) / 2f))
            }
        }
    }
}

@Composable
fun MapLayerLegendList(legends: List<MapLayerLegend>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
        legends.forEach { legend ->
            Column {
                Text(legend.layerLabel, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                legend.swatches.forEach { swatch ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LegendSwatchView(swatch)
                        Spacer(Modifier.width(8.dp))
                        Text(swatch.label, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
