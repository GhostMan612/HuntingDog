// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

// Cyberdeck theme pack (P2 follow-up): the square icon-button companion to
// [CyberdeckButton]. Same chamfered shape, same brass chrome, same press
// spring — for the Close / expand / browser controls that carry an icon
// instead of text. 48dp touch target, icon centred. Animations stay on
// scale / alpha (render thread).

@Composable
fun CyberdeckIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector,
    contentDescription: String?
) {
    val palette = LocalCyberdeckPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) CYBERDECK_PRESS_SCALE else 1f,
        animationSpec = spring(
            stiffness = Spring.StiffnessMediumLow,
            dampingRatio = Spring.DampingRatioMediumBouncy
        ),
        label = "cyberdeck-icon-press"
    )
    val density = LocalDensity.current
    val shadowPx = with(density) { 4.dp.toPx() }
    val shadow by animateFloatAsState(
        targetValue = if (pressed) 0f else shadowPx,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "cyberdeck-icon-shadow"
    )
    val shape = remember { ChamferedShape(CyberdeckShapes.COMPACT_CHAMFER) }
    val chamferPx = with(density) { CyberdeckShapes.COMPACT_CHAMFER.toPx() }
    Box(
        modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                shadowElevation = shadow
                this.shape = shape
                clip = true
            }
            .clip(shape)
            .background(Color(palette.gunmetalLight))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides Color(palette.raisedContent)) {
            androidx.compose.material3.Icon(icon, contentDescription = contentDescription)
        }
        Canvas(Modifier.matchParentSize()) {
            drawBrassChrome(
                palette = palette,
                chamferPx = chamferPx,
                screwCorners = 0,
                glowAlpha = 0f
            )
        }
    }
}
