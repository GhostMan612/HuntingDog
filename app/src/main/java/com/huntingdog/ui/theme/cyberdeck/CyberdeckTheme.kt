// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

// Cyberdeck theme pack (P1): the palette reaches every cyberdeck component
// through this composition local. [com.huntingdog.ui.theme.HuntingDogTheme]
// provides it, so the palette always matches the app's (nightVision, dark)
// mode — no component reads the mode itself and no component can forget the
// red-light variant.

val LocalCyberdeckPalette = staticCompositionLocalOf { CyberdeckPalettes.Dark }

@Composable
fun CyberdeckTheme(
    nightVisionMode: Boolean,
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(
        LocalCyberdeckPalette provides cyberdeckPalette(nightVisionMode, darkTheme)
    ) {
        content()
    }
}
