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

// HD-34: red-light mode is not "the dark theme with a red primary". Every
// role is resolved to a red-on-near-black value here - including containers,
// outlines, error roles and inverse roles - so no Material component falls
// back to a white or blue default (buttons, dialogs, disabled controls,
// chips, text fields, snackbars). Values stay in the same low-luminance
// family as the cyberdeck RedLight palette (CyberdeckPalette.kt).
private val RedLightNightColors = darkColorScheme(
    primary = Color(0xFFFF3B30),
    onPrimary = Color(0xFF1A0000),
    primaryContainer = Color(0xFF4A0503),
    onPrimaryContainer = Color(0xFFE87F72),
    inversePrimary = Color(0xFF8A1F18),
    secondary = Color(0xFFE05A50),
    onSecondary = Color(0xFF1A0000),
    secondaryContainer = Color(0xFF3A0A08),
    onSecondaryContainer = Color(0xFFE87F72),
    tertiary = Color(0xFFE05A50),
    onTertiary = Color(0xFF1A0000),
    tertiaryContainer = Color(0xFF3A0A08),
    onTertiaryContainer = Color(0xFFE87F72),
    background = Color(0xFF050000),
    onBackground = Color(0xFFFF6B63),
    surface = Color(0xFF140404),
    onSurface = Color(0xFFFF6B63),
    surfaceVariant = Color(0xFF2A0A08),
    // Dialog body text resolves to onSurfaceVariant. The old #E8A09A is a
    // pale salmon (green 0.63, blue 0.60): bright enough in both channels
    // to count as a bright-neutral leak in the HD-26 synthetic render and
    // to put real green/blue light into red-light mode. #D97A6E keeps the
    // same hue family at green 0.48 / blue 0.43, still 6:1 on the dialog
    // container. Every "on" role below is capped the same way.
    onSurfaceVariant = Color(0xFFD97A6E),
    surfaceTint = Color(0xFFFF3B30),
    inverseSurface = Color(0xFF3A0A08),
    inverseOnSurface = Color(0xFFE87F72),
    error = Color(0xFFF47A6B),
    onError = Color(0xFF1A0000),
    errorContainer = Color(0xFF4A0503),
    onErrorContainer = Color(0xFFE87F72),
    outline = Color(0xFF8A3A34),
    outlineVariant = Color(0xFF5A1F1A),
    scrim = Color(0xFF000000),
    // Surface-container and fixed roles were previously left to the
    // baseline dark defaults - neutral greys and pale lavenders. The
    // AlertDialog container itself resolves to surfaceContainerHigh, so
    // these are part of the red-light surface, not an afterthought.
    surfaceBright = Color(0xFF38120D),
    surfaceDim = Color(0xFF0D0202),
    surfaceContainer = Color(0xFF1E0605),
    surfaceContainerHigh = Color(0xFF2A0A08),
    surfaceContainerHighest = Color(0xFF38120D),
    surfaceContainerLow = Color(0xFF140404),
    surfaceContainerLowest = Color(0xFF050000),
    primaryFixed = Color(0xFF7A241C),
    primaryFixedDim = Color(0xFF5A1A14),
    onPrimaryFixed = Color(0xFFE87F72),
    onPrimaryFixedVariant = Color(0xFFD97A6E),
    secondaryFixed = Color(0xFF6E2019),
    secondaryFixedDim = Color(0xFF521711),
    onSecondaryFixed = Color(0xFFE87F72),
    onSecondaryFixedVariant = Color(0xFFD97A6E),
    tertiaryFixed = Color(0xFF6E2019),
    tertiaryFixedDim = Color(0xFF521711),
    onTertiaryFixed = Color(0xFFE87F72),
    onTertiaryFixedVariant = Color(0xFFD97A6E)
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
