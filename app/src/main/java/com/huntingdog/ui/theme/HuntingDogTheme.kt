// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme

import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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

@Composable
fun HuntingDogTheme(
    nightVisionMode: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialExpressiveTheme(
        colorScheme = if (nightVisionMode) RedLightNightColors else FieldDarkColors,
        motionScheme = MotionScheme.expressive(),
        content = content
    )
}
