// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// Cyberdeck theme pack (P1): one shape language. Chamfered corners are the
// house shape — the same constants feed the button, the frame and the dial,
// so no component invents its own corners. The outline math is pure (a list
// of [Offset]s) and JVM-tested; the [Shape] is a thin wrapper over it.

object CyberdeckShapes {
    /** House chamfer for buttons and frames. */
    val CHAMFER: Dp = 10.dp

    /** Larger chamfer for the dial face. */
    val DIAL_CHAMFER: Dp = 16.dp

    /** Small chamfer for compact / ghost buttons. */
    val COMPACT_CHAMFER: Dp = 6.dp

    /**
     * Chamfered-rectangle outline points, clockwise from the top edge, in
     * pixel space. Eight points: two per corner. The chamfer is clamped to
     * half the shorter side so a tiny box still yields a valid outline.
     * A chamfer of 0 yields the four rectangle corners (duplicated per
     * corner, which is harmless for a path).
     */
    fun chamferedOutlinePoints(widthPx: Float, heightPx: Float, chamferPx: Float): List<Offset> {
        // A control can be narrower than the chrome inset (the inner outline is
        // size - 2 * inset), which used to make the upper bound negative and
        // throw from coerceIn on device. Non-finite or negative sizes collapse.
        val w = widthPx.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val h = heightPx.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val c = chamferPx.takeIf { it.isFinite() }?.coerceIn(0f, minOf(w, h) / 2f) ?: 0f
        return listOf(
            Offset(c, 0f),
            Offset(w - c, 0f),
            Offset(w, c),
            Offset(w, h - c),
            Offset(w - c, h),
            Offset(c, h),
            Offset(0f, h - c),
            Offset(0f, c)
        )
    }

    /** The same outline as a [Path], for Canvas chrome drawing. */
    fun chamferedPath(widthPx: Float, heightPx: Float, chamferPx: Float): Path {
        val points = chamferedOutlinePoints(widthPx, heightPx, chamferPx)
        return Path().apply {
            moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
            close()
        }
    }
}

/** A [Shape] whose outline is a chamfered rectangle. */
class ChamferedShape(private val chamfer: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val chamferPx = with(density) { chamfer.toPx() }
        return Outline.Generic(CyberdeckShapes.chamferedPath(size.width, size.height, chamferPx))
    }
}

/** The dial face shape: a chamfered rectangle with the dial chamfer. */
fun DialShape(): Shape = ChamferedShape(CyberdeckShapes.DIAL_CHAMFER)

/** CornerSize helper kept for Material shapes that need the house chamfer. */
fun chamferCornerSize(): CornerSize = CornerSize(CyberdeckShapes.CHAMFER)
