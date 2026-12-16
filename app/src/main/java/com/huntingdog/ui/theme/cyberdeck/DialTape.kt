// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.core.recon.ReconWaypoint
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.ui.map.TacticalCompassTape
import kotlin.random.Random

// Cyberdeck theme pack (P1): the compass tape as a cyberdeck dial. The
// tape itself is untouched behaviourally — [TacticalCompassTape] still owns
// every tick, marker, label and the heading badge, scrolling exactly as
// before. This wrapper only dresses it: aged VU-meter paper behind (warm
// gradient + vignette + deterministic noise, cached until the size changes
// so heading updates never redraw it), the tape clipped to the dial shape,
// and brass ring + screws + glass glare drawn on top. Red-light renders
// the dial red-on-dark — no white paper ever shows.

@Composable
fun DialTape(
    headingDeg: Double,
    userLocation: GeoCoordinate?,
    pins: List<VaultPin>,
    reconWaypoints: List<ReconWaypoint>,
    focusedPinId: String?,
    nightVisionMode: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalCyberdeckPalette.current
    val density = LocalDensity.current
    val chamferPx = with(density) { CyberdeckShapes.DIAL_CHAMFER.toPx() }
    val glareAlpha = if (palette == CyberdeckPalettes.RedLight) 0.04f else 0.10f
    // Glass glare is white by day; in red-light mode it takes the palette
    // ink so the dial never emits white light, even at glare alpha.
    val glareColor = if (palette == CyberdeckPalettes.RedLight) Color(palette.ink) else Color.White
    // Deterministic paper grain in unit space; drawn once per size, not per heading.
    val grain = remember {
        val random = Random(0xD1A1)
        List(140) { Offset(random.nextFloat(), random.nextFloat()) }
    }
    Box(modifier) {
        // fillMaxWidth (not fillMaxSize): the tape's content sets the dial's
        // height. A fillMaxSize child would stretch the dial to the whole
        // map column instead.
        Box(
            Modifier
                .fillMaxWidth()
                .clip(DialShape())
                .drawWithCache {
                    val paperBrush = Brush.verticalGradient(
                        listOf(Color(palette.paper), Color(palette.paperDark))
                    )
                    val vignetteBrush = Brush.radialGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(palette.ink).copy(alpha = 0.18f)
                        ),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = maxOf(size.width, size.height) * 0.75f
                    )
                    val grainRadius = 1.dp.toPx()
                    val grainColor = Color(palette.ink).copy(alpha = 0.05f)
                    onDrawBehind {
                        drawRect(paperBrush)
                        grain.forEach { unit ->
                            drawCircle(
                                color = grainColor,
                                radius = grainRadius,
                                center = Offset(unit.x * size.width, unit.y * size.height)
                            )
                        }
                        drawRect(vignetteBrush)
                    }
                }
        ) {
            TacticalCompassTape(
                headingDeg = headingDeg,
                userLocation = userLocation,
                pins = pins,
                reconWaypoints = reconWaypoints,
                focusedPinId = focusedPinId,
                nightVisionMode = nightVisionMode,
                dial = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        // matchParentSize: the chrome overlays the dial exactly, sized by the
        // paper box — a fillMaxSize canvas would stretch the dial instead.
        Canvas(Modifier.matchParentSize()) {
            drawBrassChrome(
                palette = palette,
                chamferPx = chamferPx,
                screwCorners = 4,
                glowAlpha = 0f
            )
            val dialPath = CyberdeckShapes.chamferedPath(size.width, size.height, chamferPx)
            val glarePath = Path().apply {
                moveTo(0f, size.height * 0.55f)
                lineTo(size.width * 0.45f, 0f)
                lineTo(size.width * 0.70f, 0f)
                lineTo(0f, size.height)
                close()
            }
            clipPath(dialPath) {
                drawPath(
                    glarePath,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            glareColor.copy(alpha = glareAlpha),
                            glareColor.copy(alpha = 0f)
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(size.width * 0.7f, size.height)
                    )
                )
            }
        }
    }
}
