// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.sensors

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import com.huntingdog.core.sensors.DashboardCell
import com.huntingdog.core.sensors.DashboardLayout
import com.huntingdog.core.sensors.DashboardResolver
import com.huntingdog.core.sensors.DashboardScope
import com.huntingdog.core.sensors.DashboardSeries
import com.huntingdog.core.sensors.DashboardSourceId
import com.huntingdog.core.sensors.DashboardTrackData
import com.huntingdog.core.sensors.FieldTelemetry

/**
 * The dashboard as a map overlay (REA pass 2, pattern 9C — Locus Map
 * ideas-only). Renders a [DashboardLayout] as a cell grid under the
 * [com.huntingdog.ui.theme.cyberdeck.DialTape] compass tape: each cell is
 * one stat or one chart, each cell's source is changeable through the
 * layout (the per-cell edit screen is follow-up), and the scope chips
 * switch every track-accumulated cell between whole-track and lap.
 *
 * The tape itself is not duplicated here — the HEADING source renders as a
 * badge cell while [com.huntingdog.ui.map.TacticalCompassTape] keeps
 * owning the scrolling tape above.
 *
 * [track] / [lap] are null until the recorder feed is wired in; track
 * cells then read "— not recording" / "— no lap yet" instead of inventing
 * values. [seriesBySource] feeds CHART cells; a chart cell with no series
 * yet renders its latest value as text and an empty sparkline.
 */
@Composable
fun DashboardOverlay(
    layout: DashboardLayout,
    scope: DashboardScope,
    telemetry: FieldTelemetry,
    track: DashboardTrackData?,
    lap: DashboardTrackData?,
    seriesBySource: Map<DashboardSourceId, DashboardSeries> = emptyMap(),
    onScopeChange: (DashboardScope) -> Unit = {},
    modifier: Modifier = Modifier,
    shadowed: Boolean = true
) {
    val scopedCells = layout.cells.map { cell ->
        if (cell.sourceId.supportsLap) cell.copy(scope = scope) else cell
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DashboardScope.entries.forEach { candidate ->
                FilterChip(
                    selected = scope == candidate,
                    onClick = { onScopeChange(candidate) },
                    label = { Text(candidate.label) }
                )
            }
        }
        dashboardRows(scopedCells, layout.columns).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                row.forEach { cell ->
                    DashboardCellView(
                        cell = cell,
                        telemetry = telemetry,
                        track = track,
                        lap = lap,
                        series = seriesBySource[cell.sourceId],
                        shadowed = shadowed,
                        modifier = Modifier.weight(cell.columnSpan.toFloat())
                    )
                }
            }
        }
    }
}

/**
 * Packs cells into rows of [columns] span-units; a full-width cell
 * (span == columns) always gets its own row.
 */
internal fun dashboardRows(cells: List<DashboardCell>, columns: Int): List<List<DashboardCell>> {
    val rows = mutableListOf<List<DashboardCell>>()
    var current = mutableListOf<DashboardCell>()
    var used = 0
    fun flush() {
        if (current.isNotEmpty()) {
            rows += current.toList()
            current = mutableListOf()
            used = 0
        }
    }
    cells.forEach { cell ->
        val span = cell.columnSpan.coerceIn(1, columns)
        if (span == columns) {
            flush()
            rows += listOf(cell)
        } else {
            if (used + span > columns) flush()
            current += cell
            used += span
        }
    }
    flush()
    return rows
}

@Composable
private fun DashboardCellView(
    cell: DashboardCell,
    telemetry: FieldTelemetry,
    track: DashboardTrackData?,
    lap: DashboardTrackData?,
    series: DashboardSeries?,
    shadowed: Boolean,
    modifier: Modifier = Modifier
) {
    val value = DashboardResolver.resolve(cell, telemetry, track, lap, series)
    val onSurface = MaterialTheme.colorScheme.onSurface
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (shadowed) Color.Transparent else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        contentColor = onSurface
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(value.label, style = MaterialTheme.typography.labelSmall, color = onSurface.copy(alpha = 0.7f))
            Text(
                value.valueText,
                style = MaterialTheme.typography.titleMedium,
                color = if (value.available) onSurface else onSurface.copy(alpha = 0.5f)
            )
            val chartSeries = DashboardResolver.resolveSeries(cell, series)
            if (chartSeries != null && chartSeries.size > 1) {
                val primary = MaterialTheme.colorScheme.primary
                Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                    val points = chartSeries.samples.map { it.second }
                    val min = points.min()
                    val max = points.max()
                    val span = (max - min).takeIf { it > 0 } ?: 1.0
                    val path = Path()
                    points.forEachIndexed { index, sample ->
                        val x = size.width * index / (points.size - 1).toFloat()
                        val y = size.height - ((sample - min) / span * size.height).toFloat()
                        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color = primary, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
                    val last = points.last()
                    val lastX = size.width
                    val lastY = size.height - ((last - min) / span * size.height).toFloat()
                    drawCircle(color = primary, radius = 3.dp.toPx(), center = Offset(lastX - 2.dp.toPx(), lastY))
                }
            }
            value.subText?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = onSurface.copy(alpha = 0.7f)) }
        }
    }
}
