// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.ai

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class HoundOrbMode {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING
}

fun houndOrbMode(busy: Boolean, listening: Boolean, speaking: Boolean): HoundOrbMode = when {
    listening -> HoundOrbMode.LISTENING
    speaking -> HoundOrbMode.SPEAKING
    busy -> HoundOrbMode.THINKING
    else -> HoundOrbMode.IDLE
}

@Composable
fun AnimatedHoundOrb(
    mode: HoundOrbMode,
    modifier: Modifier = Modifier,
    orbSize: androidx.compose.ui.unit.Dp = 180.dp,
    animated: Boolean = true
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.tertiary
    val surface = MaterialTheme.colorScheme.surface
    val duration = when (mode) {
        HoundOrbMode.SPEAKING -> 900
        HoundOrbMode.LISTENING -> 1_800
        HoundOrbMode.THINKING -> 1_400
        HoundOrbMode.IDLE -> 3_200
    }
    val phase: Float
    val slowPhase: Float
    if (animated) {
        val transition = rememberInfiniteTransition(label = "houndOrb")
        val animatedPhase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = duration, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "houndOrbPhase"
        )
        phase = animatedPhase
        // Slow second hand: drives the idle halo pulse and the counter-orbiting
        // dot, so the hound never sits still even at rest.
        val slowTransition = rememberInfiniteTransition(label = "houndOrbSlow")
        val animatedSlowPhase by slowTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 5_200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "houndOrbSlowPhase"
        )
        slowPhase = animatedSlowPhase
    } else {
        phase = 0f
        slowPhase = 0f
    }
    Canvas(modifier.size(orbSize)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val base = minOf(size.width, size.height) / 2f
        val wave = sin(phase * 2f * PI.toFloat())
        val breathe = if (mode == HoundOrbMode.IDLE) 1f + 0.045f * wave else 1f
        val speakPulse = if (mode == HoundOrbMode.SPEAKING) 1f + 0.07f * wave else 1f
        val scale = breathe * speakPulse
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primary.copy(alpha = 0.38f), Color.Transparent),
                center = center,
                radius = base * 0.94f * scale
            ),
            radius = base * 0.94f * scale,
            center = center
        )
        when (mode) {
            HoundOrbMode.LISTENING -> {
                for (ring in 0..1) {
                    val ringPhase = (phase + ring * 0.5f) % 1f
                    drawCircle(
                        color = secondary.copy(alpha = (1f - ringPhase) * 0.65f),
                        radius = base * (0.66f + 0.3f * ringPhase),
                        center = center,
                        style = Stroke(width = 3.dp.toPx())
                    )
                }
            }
            HoundOrbMode.THINKING -> {
                val orbitRadius = base * 0.84f
                drawArc(
                    color = secondary,
                    startAngle = phase * 360f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(center.x - orbitRadius, center.y - orbitRadius),
                    size = Size(orbitRadius * 2f, orbitRadius * 2f),
                    style = Stroke(width = 5.dp.toPx())
                )
                val dotAngle = Math.toRadians((phase * 360f + 110f).toDouble())
                drawCircle(
                    color = primary,
                    radius = 5.dp.toPx(),
                    center = Offset(
                        center.x + orbitRadius * cos(dotAngle).toFloat(),
                        center.y + orbitRadius * sin(dotAngle).toFloat()
                    )
                )
            }
            HoundOrbMode.SPEAKING -> {
                drawCircle(
                    color = secondary.copy(alpha = 0.55f),
                    radius = base * (0.8f + 0.08f * wave),
                    center = center,
                    style = Stroke(width = 4.dp.toPx())
                )
            }
            HoundOrbMode.IDLE -> {
                drawCircle(
                    color = primary.copy(alpha = 0.35f + 0.15f * wave),
                    radius = base * 0.78f,
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
                // Slow halo pulse: a second ring breathing out and fading.
                drawCircle(
                    color = secondary.copy(alpha = (1f - slowPhase) * 0.28f),
                    radius = base * (0.66f + 0.30f * slowPhase),
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
                // Counter-orbiting dot: drifts the opposite way from the
                // THINKING orbit, so the idle hound never sits still.
                val counterAngle = Math.toRadians((-slowPhase * 360f).toDouble())
                val counterRadius = base * 0.84f
                drawCircle(
                    color = secondary.copy(alpha = 0.55f),
                    radius = 3.5.dp.toPx(),
                    center = Offset(
                        center.x + counterRadius * cos(counterAngle).toFloat(),
                        center.y + counterRadius * sin(counterAngle).toFloat()
                    )
                )
            }
        }
        val head = base * 0.52f * scale
        // Idle blink: the eyes dip shut once per cycle. Idle sway: the head
        // drifts a degree either way so the hound looks alive at rest.
        // Both are IDLE-only; the other modes keep their own motion.
        val blinkDip = if (mode == HoundOrbMode.IDLE) {
            (1f - abs(phase - 0.04f) / 0.04f).coerceIn(0f, 1f)
        } else 0f
        val eyeScale = 1f - 0.85f * blinkDip
        val sway = if (mode == HoundOrbMode.IDLE) sin(phase * 2f * PI.toFloat()) * 1.5f else 0f
        fun point(x: Float, y: Float) = Offset(center.x + x * head, center.y + y * head)
        val corners = listOf(
            -0.72f to -0.62f, -0.38f to -0.34f, -0.3f to -0.55f, 0.3f to -0.55f,
            0.38f to -0.34f, 0.72f to -0.62f, 0.55f to -0.1f, 0.34f to 0.3f,
            0.15f to 0.5f, -0.15f to 0.5f, -0.34f to 0.3f, -0.55f to -0.1f
        )
        val silhouette = Path().apply {
            corners.forEachIndexed { index, (x, y) ->
                val corner = point(x, y)
                if (index == 0) moveTo(corner.x, corner.y) else lineTo(corner.x, corner.y)
            }
            close()
        }
        rotate(degrees = sway, pivot = center) {
            drawPath(silhouette, color = primary)
            drawCircle(color = surface, radius = head * 0.11f * eyeScale, center = point(-0.27f, -0.02f))
            drawCircle(color = surface, radius = head * 0.11f * eyeScale, center = point(0.27f, -0.02f))
            drawCircle(color = surface, radius = head * 0.12f, center = point(0f, 0.34f))
        }
    }
}
