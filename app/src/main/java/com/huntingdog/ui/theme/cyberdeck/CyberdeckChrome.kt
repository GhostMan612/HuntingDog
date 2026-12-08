// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

// Cyberdeck theme pack (P1): the one chrome-drawing routine. Buttons and
// frames share it, so the brass border, inner line, edge highlight and
// screws look identical everywhere. No duplicated frame-drawing code.

/**
 * Draw the brass chrome for a chamfered rectangle of this [DrawScope]'s
 * size: outer brass border, inset inner line, a bright top edge, and
 * screws. [screwCorners] is how many corners get screws (4 for frames,
 * 2 — the top corners — for buttons, 0 for ghost buttons).
 */
internal fun DrawScope.drawBrassChrome(
    palette: CyberdeckPalette,
    chamferPx: Float,
    screwCorners: Int = 4,
    glowAlpha: Float = 0f
) {
    val brass = Color(palette.brass)
    val brassDeep = Color(palette.brassDeep)
    val brassBright = Color(palette.brassBright)
    val outer = CyberdeckShapes.chamferedPath(size.width, size.height, chamferPx)
    drawPath(outer, color = brass, style = Stroke(width = 2.dp.toPx()))
    val inset = 3.dp.toPx()
    translate(inset, inset) {
        val inner = CyberdeckShapes.chamferedPath(
            size.width - 2 * inset, size.height - 2 * inset, (chamferPx - inset).coerceAtLeast(0f)
        )
        drawPath(inner, color = brassDeep, style = Stroke(width = 1.dp.toPx()))
    }
    // Bright top edge, between the chamfers.
    val topY = 1.dp.toPx()
    drawLine(
        color = brassBright.copy(alpha = 0.55f),
        start = Offset(chamferPx, topY),
        end = Offset(size.width - chamferPx, topY),
        strokeWidth = 1.dp.toPx()
    )
    if (glowAlpha > 0f) {
        drawPath(
            outer,
            color = Color(palette.phosphor).copy(alpha = glowAlpha),
            style = Stroke(width = 2.dp.toPx())
        )
    }
    if (screwCorners > 0) {
        val r = 2.5.dp.toPx()
        val insetScrew = 7.dp.toPx()
        val corners = listOf(
            Offset(insetScrew, insetScrew),
            Offset(size.width - insetScrew, insetScrew),
            Offset(size.width - insetScrew, size.height - insetScrew),
            Offset(insetScrew, size.height - insetScrew)
        ).take(screwCorners)
        corners.forEach { center ->
            drawCircle(color = brassBright, radius = r, center = center)
            drawCircle(color = brassDeep, radius = r * 0.45f, center = center)
        }
    }
}
