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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Cyberdeck theme pack (P2 follow-up): the square icon-button companion to
// [CyberdeckButton]. Same chamfered shape, same brass chrome, same press
// spring — for the Close / expand / browser controls that carry an icon
// instead of text. HD-35: 48 dp touch target, a 24 dp glyph by default
// (independent of the target), an explicit button role and an optional
// toggle state. Animations stay on scale / alpha (render thread).

/** Default glyph size for [CyberdeckIconButton]; the touch target is [CYBERDECK_MIN_TOUCH_SIZE] (HD-35). */
val CYBERDECK_ICON_SIZE: Dp = 24.dp

/**
 * The shared icon button.
 *
 * HD-35 contract: 48 dp minimum layout space, an explicit [role], an
 * optional [toggleState] for expand/collapse or on/off controls, and a
 * meaningful [onClickLabel]. [iconSize] only changes the drawn glyph, never
 * the touch target.
 */
@Composable
fun CyberdeckIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector,
    contentDescription: String?,
    iconSize: Dp = CYBERDECK_ICON_SIZE,
    role: Role = CYBERDECK_BUTTON_ROLE,
    toggleState: ToggleableState? = null,
    onClickLabel: String? = null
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
            // HD-35: the layout box is the touch target; the glyph below is
            // free to be smaller (or larger) without changing it.
            .size(CYBERDECK_MIN_TOUCH_SIZE)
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
                role = role,
                onClickLabel = onClickLabel,
                onClick = onClick
            )
            .semantics {
                toggleState?.let { toggleableState = it }
            },
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides Color(palette.raisedContent)) {
            androidx.compose.material3.Icon(
                icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(iconSize)
            )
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
