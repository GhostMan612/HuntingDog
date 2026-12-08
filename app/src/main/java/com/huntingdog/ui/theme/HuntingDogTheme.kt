// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme

import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.huntingdog.ui.theme.cyberdeck.CyberdeckTheme

private val FieldDarkColors = darkColorScheme(
    primary = Color(0xFF4CAF50),
    secondary = Color(0xFFD97706),
    background = Color(0xFF0E1410),
    surface = Color(0xFF161F19),
    onBackground = Color(0xFFE8F0EA),
    onSurface = Color(0xFFE8F0EA)
)

private val RedLightNightColors = darkColorScheme(
    primary = Color(0xFFFF3B30),
    secondary = Color(0xFFB91C1C),
    background = Color(0xFF050000),
    surface = Color(0xFF140404),
    onBackground = Color(0xFFFF6B63),
    onSurface = Color(0xFFFF6B63)
)

private val FieldLightColors = lightColorScheme(
    primary = Color(0xFF236B30),
    secondary = Color(0xFF8A4B00),
    background = Color(0xFFF4F8F3),
    surface = Color(0xFFF4F8F3)
)

@Composable
fun HuntingDogTheme(
    nightVisionMode: Boolean = false,
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialExpressiveTheme(
        colorScheme = when {
            nightVisionMode -> RedLightNightColors
            darkTheme -> FieldDarkColors
            else -> FieldLightColors
        },
        motionScheme = MotionScheme.expressive(),
        content = {
            // The cyberdeck palette always matches this theme's mode, so no
            // component can forget the red-light variant.
            CyberdeckTheme(nightVisionMode = nightVisionMode, darkTheme = darkTheme) {
                content()
            }
        }
    )
}
