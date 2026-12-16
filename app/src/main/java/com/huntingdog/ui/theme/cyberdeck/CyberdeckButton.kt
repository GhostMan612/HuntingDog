// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Cyberdeck theme pack (P1/P2): the one button component for the whole app.
// Chamfered shape, Canvas brass chrome, press shrinks 2–3% and drops the
// shadow, release springs back. Idle pulse is an optional slow phosphor
// glow. Animations stay on scale / alpha (render thread) — no layout
// animation, so the map screen cannot drop frames because of a button.

/** Press scale: 3% shrink. Kept as a constant so tests can pin the range. */
const val CYBERDECK_PRESS_SCALE: Float = 0.97f

/**
 * HD-35: every independent Cyberdeck control reserves at least 48 dp of
 * LAYOUT space, whether or not its chrome or glyph is smaller. Compose can
 * expand hit areas, so this is the contract the layout is built on rather
 * than a visual accident.
 */
val CYBERDECK_MIN_TOUCH_SIZE: Dp = 48.dp

/** Default accessibility role for Cyberdeck controls (HD-35). */
val CYBERDECK_BUTTON_ROLE: Role = Role.Button

enum class CyberdeckButtonStyle {
    /** Full chrome: border, inner line, top screws, gunmetal fill. */
    Primary,
    /** Smaller padding and chamfer; same chrome, no screws. */
    Compact,
    /** Transparent fill, brass border only; for inline / dialog actions. */
    Ghost
}

/**
 * The shared text button.
 *
 * HD-35 contract: the layout is never smaller than [CYBERDECK_MIN_TOUCH_SIZE],
 * the clickable exposes [role] (Button by default), and callers can supply a
 * [toggleState] for on/off controls plus [onClickLabel] so TalkBack announces
 * a meaningful action instead of a bare "button". Padding remains purely
 * visual: it never decides the touch target.
 */
@Composable
fun CyberdeckButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: CyberdeckButtonStyle = CyberdeckButtonStyle.Primary,
    pulse: Boolean = false,
    role: Role = CYBERDECK_BUTTON_ROLE,
    toggleState: ToggleableState? = null,
    onClickLabel: String? = null,
    content: @Composable RowScope.() -> Unit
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
        label = "cyberdeck-press"
    )
    val density = LocalDensity.current
    val shadowPx = with(density) { 6.dp.toPx() }
    val shadow by animateFloatAsState(
        targetValue = if (pressed) 0f else shadowPx,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "cyberdeck-shadow"
    )
    val glowAlpha = if (pulse && enabled) {
        val infinite = rememberInfiniteTransition(label = "cyberdeck-pulse")
        infinite.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.55f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
            ),
            label = "cyberdeck-glow"
        ).value
    } else {
        0f
    }
    val chamfer = when (style) {
        CyberdeckButtonStyle.Primary -> CyberdeckShapes.CHAMFER
        CyberdeckButtonStyle.Compact,
        CyberdeckButtonStyle.Ghost -> CyberdeckShapes.COMPACT_CHAMFER
    }
    val shape = remember(chamfer) { ChamferedShape(chamfer) }
    val chamferPx = with(density) { chamfer.toPx() }
    Box(
        modifier
            // HD-35: reserve the touch target in layout before any visual
            // chrome is drawn; the chrome then fills the allocated space.
            // defaultMinSize pushes the minimum constraints through the
            // clickable below, so the hit area itself is 48 dp, not just the
            // painted bounds.
            .defaultMinSize(minWidth = CYBERDECK_MIN_TOUCH_SIZE, minHeight = CYBERDECK_MIN_TOUCH_SIZE)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                shadowElevation = shadow
                this.shape = shape
                clip = true
            }
            .clip(shape)
            .background(
                when (style) {
                    CyberdeckButtonStyle.Primary,
                    CyberdeckButtonStyle.Compact -> Color(palette.gunmetalLight)
                    CyberdeckButtonStyle.Ghost -> Color.Transparent
                }
            )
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
            }
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(
                    horizontal = if (style == CyberdeckButtonStyle.Compact) 10.dp else 16.dp,
                    vertical = if (style == CyberdeckButtonStyle.Compact) 6.dp else 10.dp
                )
        ) {
            CompositionLocalProvider(
                LocalContentColor provides Color(
                    if (style == CyberdeckButtonStyle.Ghost) palette.onSurface else palette.raisedContent
                )
            ) {
                content()
            }
        }
        // matchParentSize: the chrome draws on the button's edge, sized by the
        // content — a fillMaxSize canvas would stretch the button instead.
        Canvas(Modifier.matchParentSize()) {
            drawBrassChrome(
                palette = palette,
                chamferPx = chamferPx,
                screwCorners = if (style == CyberdeckButtonStyle.Primary) 2 else 0,
                glowAlpha = glowAlpha
            )
        }
    }
}
