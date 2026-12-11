// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

// Cyberdeck theme pack (P4): the banner background texture.
//
// Rebase onto WO-014 (PR #35, 8 Dec 2026 — Glenn's call: adapt the theme
// to WO-014's structure): the old ThemedBanner composable and its
// LogoButton are GONE. WO-014's unified 52dp AppBanner (HuntingDogApp.kt)
// owns the banner now — logo 34dp to the full-screen GlobalSettingsScreen,
// Tune to the per-tab drawer — and this file keeps only the part of the
// theme that survives: the procedural Canvas texture (brushed gunmetal +
// faint topo contours — no web assets, no new binary). AppBanner draws it
// as its base, keeps its per-tab photo as a faint overlay on top (so the
// tab stays identifiable and the per-tab drawables stay referenced — the
// asset-manifest check fails on dead media), and draws the brass bottom
// rule itself as a 2dp strip above the overlay, so the rule stays crisp.
//
// D-T1 recommendation, as built: procedural texture. A Glenn-supplied photo
// background remains an open alternative (spec it, drop it in, no code
// change beyond the Image source).

@Composable
// BoxScope receiver: matchParentSize() is a BoxScope member — the plain
// Modifier receiver left it unresolved (compile error, run 48083760214).
// Sole call site (HuntingDogApp.kt AppBanner) is inside a Box, so this
// changes nothing at the call site.
fun BoxScope.CyberdeckBannerBackground(modifier: Modifier = Modifier) {
    val palette = LocalCyberdeckPalette.current
    // matchParentSize, NOT fillMaxSize: the canvas must match the banner's
    // height — a fillMaxSize child would stretch the banner to the whole
    // top-bar area (same trap as the dial/buttons in PR-A).
    Canvas(modifier.matchParentSize()) {
        val gunmetal = Color(palette.gunmetal)
        val gunmetalLight = Color(palette.gunmetalLight)
        drawRect(
            brush = Brush.verticalGradient(listOf(gunmetalLight, gunmetal))
        )
        // Brushed-metal streaks: faint horizontal lines.
        val streak = Color(palette.brass).copy(alpha = 0.05f)
        val step = size.height / 9f
        for (i in 1..8) {
            val y = step * i
            drawLine(streak, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }
        // Topo contours: nested irregular rings, brass at low alpha.
        val contour = Color(palette.brass).copy(alpha = 0.14f)
        val cx = size.width * 0.82f
        val cy = size.height * 0.5f
        for (ring in 1..4) {
            val rx = size.width * 0.10f * ring
            val ry = size.height * 0.42f * ring
            val path = Path().apply {
                moveTo(cx - rx, cy)
                cubicTo(cx - rx * 0.6f, cy - ry, cx + rx * 0.6f, cy - ry, cx + rx, cy)
                cubicTo(cx + rx * 0.6f, cy + ry, cx - rx * 0.6f, cy + ry, cx - rx, cy)
                close()
            }
            drawPath(path, color = contour, style = Stroke(width = 1.dp.toPx()))
        }
        // No brass bottom rule here: AppBanner draws it as a 2dp strip
        // ABOVE the per-tab photo overlay, so it is never dimmed by it.
    }
}
