// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.huntingdog.core.map.CompassTapeMath
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.core.recon.ReconWaypoint
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.VaultPin

private data class TapeMarker(
    val relativeDeg: Double,
    val distanceMeters: Double,
    val color: Color,
    val focused: Boolean
)

private data class TapeBearing(
    val bearingDeg: Double,
    val distanceMeters: Double,
    val color: Color,
    val pinId: String?
)

private val CARDINAL_ANGLES = listOf(
    0 to "N", 45 to "NE", 90 to "E", 135 to "SE",
    180 to "S", 225 to "SW", 270 to "W", 315 to "NW"
)

@Composable
fun TacticalCompassTape(
    headingDeg: Double,
    userLocation: GeoCoordinate?,
    pins: List<VaultPin>,
    reconWaypoints: List<ReconWaypoint>,
    focusedPinId: String?,
    nightVisionMode: Boolean,
    modifier: Modifier = Modifier,
    // Cyberdeck dial (P1): when true the tape renders with a transparent
    // background so the DialTape wrapper's VU paper shows through. Default
    // false is the original look, byte-identical behaviour.
    dial: Boolean = false
) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surface
    val heading = CompassTapeMath.normalizeDegrees(if (headingDeg.isFinite()) headingDeg else 0.0)
    val tapePath = remember { Path() }
    val bearings = remember(userLocation, pins, reconWaypoints) {
        if (userLocation == null) {
            emptyList()
        } else {
            val pinBearings = pins.mapNotNull { pin ->
                TapeBearing(
                    bearingDeg = CompassTapeMath.initialBearingDegrees(
                        userLocation.lat, userLocation.lon, pin.lat, pin.lon
                    ),
                    distanceMeters = CompassTapeMath.haversineDistanceMeters(
                        userLocation.lat, userLocation.lon, pin.lat, pin.lon
                    ),
                    color = pinTypeColor(pin.type),
                    pinId = pin.id
                )
            }
            val reconBearings = reconWaypoints.mapNotNull { waypoint ->
                TapeBearing(
                    bearingDeg = CompassTapeMath.initialBearingDegrees(
                        userLocation.lat, userLocation.lon, waypoint.lat, waypoint.lon
                    ),
                    distanceMeters = CompassTapeMath.haversineDistanceMeters(
                        userLocation.lat, userLocation.lon, waypoint.lat, waypoint.lon
                    ),
                    color = Color(0xFFFF9800),
                    pinId = null
                )
            }
            pinBearings + reconBearings
        }
    }
    val markers = remember(bearings, heading, focusedPinId) {
        bearings.map { bearing ->
            TapeMarker(
                relativeDeg = CompassTapeMath.relativeBearingDegrees(heading, bearing.bearingDeg),
                distanceMeters = bearing.distanceMeters,
                color = bearing.color,
                focused = bearing.pinId != null && bearing.pinId == focusedPinId
            )
        }
    }
    val focusedMarker = markers.firstOrNull { it.focused }
        ?: markers.filter { CompassTapeMath.isWithinFov(it.relativeDeg) }
            .minByOrNull { kotlin.math.abs(it.relativeDeg) }
    val tickColor = onSurface.copy(alpha = 0.75f)
    val labelColor = onSurface
    Column(
        modifier
            .background(
                if (dial) Color.Transparent
                else surface.copy(alpha = if (nightVisionMode) 0.5f else 0.32f),
                RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(28.dp)) {
            val tapeWidthDp = maxWidth
            fun xForRelative(relativeDeg: Double) =
                tapeWidthDp / 2 + (tapeWidthDp * (relativeDeg / (2 * CompassTapeMath.TAPE_FOV_DEGREES)).toFloat())
            Canvas(Modifier.fillMaxSize()) {
                val widthPx = size.width
                val centerX = widthPx / 2f
                val pxPerDeg = widthPx / (2f * CompassTapeMath.TAPE_FOV_DEGREES.toFloat())
                for (absolute in 0 until 360 step 5) {
                    val relative = CompassTapeMath.relativeBearingDegrees(heading, absolute.toDouble())
                    if (!CompassTapeMath.isWithinFov(relative)) continue
                    val x = centerX + relative.toFloat() * pxPerDeg
                    val tall = absolute % 15 == 0
                    val tickHeight = if (tall) 14.dp.toPx() else 8.dp.toPx()
                    val bottom = size.height
                    drawLine(
                        color = tickColor,
                        start = Offset(x, bottom),
                        end = Offset(x, bottom - tickHeight),
                        strokeWidth = if (tall) 2.dp.toPx() else 1.dp.toPx()
                    )
                }
                drawLine(
                    color = primary,
                    start = Offset(centerX, 0f),
                    end = Offset(centerX, 16.dp.toPx()),
                    strokeWidth = 3.dp.toPx()
                )
                markers.forEach { marker ->
                    val markerSize = if (marker.focused) 9.dp.toPx() else 7.dp.toPx()
                    val centerY = size.height - 20.dp.toPx()
                    if (CompassTapeMath.isWithinFov(marker.relativeDeg)) {
                        val x = centerX + marker.relativeDeg.toFloat() * pxPerDeg
                        drawDiamond(Offset(x, centerY), markerSize, marker.color, tapePath)
                        if (marker.focused) {
                            drawCircle(
                                color = marker.color.copy(alpha = 0.45f),
                                radius = markerSize * 1.7f,
                                center = Offset(x, centerY),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                            )
                        }
                    } else if (marker.focused) {
                        val edgeX = if (marker.relativeDeg < 0) 8.dp.toPx() else widthPx - 8.dp.toPx()
                        val direction = if (marker.relativeDeg < 0) -1f else 1f
                        tapePath.reset()
                        tapePath.apply {
                            moveTo(edgeX + direction * 6.dp.toPx(), centerY)
                            lineTo(edgeX - direction * 4.dp.toPx(), centerY - 6.dp.toPx())
                            lineTo(edgeX - direction * 4.dp.toPx(), centerY + 6.dp.toPx())
                            close()
                        }
                        drawPath(tapePath, color = marker.color)
                    }
                }
            }
            CARDINAL_ANGLES.forEach { (angle, label) ->
                val relative = CompassTapeMath.relativeBearingDegrees(heading, angle.toDouble())
                if (CompassTapeMath.isWithinFov(relative)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = labelColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.offset {
                            val maxX = maxOf(0f, (tapeWidthDp - 20.dp).toPx())
                            val xPx = (xForRelative(relative) - 10.dp).toPx().coerceIn(0f, maxX)
                            IntOffset(xPx.roundToInt(), 0)
                        }
                    )
                }
            }
            val selected = focusedMarker
            if (selected != null) {
                Text(
                    CompassTapeMath.formatDistanceMeters(selected.distanceMeters),
                    style = MaterialTheme.typography.labelSmall,
                    color = selected.color,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .offset(y = (-2).dp)
                )
            }
        }
        Row(Modifier.align(Alignment.CenterHorizontally)) {
            Text(
                CompassTapeMath.formatHeadingBadge(heading),
                style = MaterialTheme.typography.labelMedium,
                color = primary,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

private fun pinTypeColor(type: PinType): Color = when (type) {
    PinType.SECRET_FISHING_SPOT -> Color(0xFFFF5252)
    PinType.TRAP -> Color(0xFFFFB74D)
    PinType.STAND_BLIND -> Color(0xFF90CAF9)
    else -> Color(0xFFA5D6A7)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDiamond(center: Offset, radius: Float, color: Color, path: Path) {
    path.reset()
    path.apply {
        moveTo(center.x, center.y - radius)
        lineTo(center.x + radius, center.y)
        lineTo(center.x, center.y + radius)
        lineTo(center.x - radius, center.y)
        close()
    }
    drawPath(path, color = color)
}
