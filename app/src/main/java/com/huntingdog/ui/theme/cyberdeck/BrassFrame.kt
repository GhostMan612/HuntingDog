// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

// Cyberdeck theme pack (P1/P3): the one panel/frame component. It reuses the
// P2 shape ([ChamferedShape]) and the shared [drawBrassChrome] routine, so
// banners and section frames share the same shape constants and no
// frame-drawing code is duplicated. Replaces plain Card section frames
// (HuntingDogApp FieldCard) in the P4/P5 follow-up.

@Composable
fun BrassFrame(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalCyberdeckPalette.current
    val shape = remember { ChamferedShape(CyberdeckShapes.CHAMFER) }
    val density = LocalDensity.current
    val chamferPx = with(density) { CyberdeckShapes.CHAMFER.toPx() }
    Box(
        modifier
            .clip(shape)
            .background(Color(palette.surface))
    ) {
        // The 8dp spacing matches the old FieldCard, so BrassFrame is a
        // drop-in for section frames.
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
        }
        Canvas(Modifier.matchParentSize()) {
            drawBrassChrome(
                palette = palette,
                chamferPx = chamferPx,
                screwCorners = 4,
                glowAlpha = 0f
            )
        }
    }
}
