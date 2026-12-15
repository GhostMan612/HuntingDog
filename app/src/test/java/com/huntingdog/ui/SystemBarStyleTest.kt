// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-34: the system-bar appearance resolves from the same mode as the theme.
 * Red-light always wins: near-black bars with light icons, never a white bar
 * with dark icons even when the light theme preference is on.
 *
 * The expected colors are read from the real theme schemes instead of being
 * duplicated as ARGB literals, so changing a theme background fails here
 * instead of silently drifting from the window bars.
 */
class SystemBarStyleTest {

    @Test
    fun redLightOverridesTheLightThemePreference() {
        val red = systemBarStyle(redLight = true, darkTheme = false)
        val redOnDark = systemBarStyle(redLight = true, darkTheme = true)
        assertEquals(red, redOnDark)
        assertFalse(red.darkIcons)
        assertEquals(themeBackground("RedLightNightColors"), red.windowBackground)
        assertEquals(red.windowBackground, red.statusBar)
        assertEquals(red.statusBar, red.navigationBar)
    }

    @Test
    fun darkThemeKeepsLightIconsOnTheFieldBackground() {
        val dark = systemBarStyle(redLight = false, darkTheme = true)
        assertFalse(dark.darkIcons)
        assertEquals(themeBackground("FieldDarkColors"), dark.windowBackground)
        assertEquals(dark.windowBackground, dark.statusBar)
    }

    @Test
    fun lightThemeUsesDarkIconsOnTheLightBackground() {
        val light = systemBarStyle(redLight = false, darkTheme = false)
        assertTrue(light.darkIcons)
        assertEquals(themeBackground("FieldLightColors"), light.windowBackground)
        assertEquals(light.windowBackground, light.navigationBar)
    }

    @Test
    fun everyModeKeepsTheBarsOpaque() {
        listOf(
            systemBarStyle(redLight = true, darkTheme = false),
            systemBarStyle(redLight = false, darkTheme = true),
            systemBarStyle(redLight = false, darkTheme = false)
        ).forEach { style ->
            assertEquals(0xFF, style.windowBackground ushr 24)
            assertEquals(0xFF, style.statusBar ushr 24)
            assertEquals(0xFF, style.navigationBar ushr 24)
        }
    }

    /**
     * The theme's ColorSchemes are private to HuntingDogTheme.kt, so the
     * background role is read reflectively from the real scheme. Color is an
     * inline class, so its getter is name-mangled and may return the unboxed
     * packed value; both representations are accepted here.
     */
    private fun themeBackground(scheme: String): Int {
        val owner = Class.forName("com.huntingdog.ui.theme.HuntingDogThemeKt")
        val field = owner.getDeclaredField(scheme).apply { isAccessible = true }
        val colorScheme = field.get(null)
        val getter = colorScheme.javaClass.methods.first {
            it.name.startsWith("getBackground") && it.parameterCount == 0
        }
        val raw = getter.invoke(colorScheme)
        val color = if (raw is Long) Color(raw.toULong()) else raw as Color
        fun channel(value: Float): Int = (value * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (channel(color.alpha) shl 24) or
            (channel(color.red) shl 16) or
            (channel(color.green) shl 8) or
            channel(color.blue)
    }
}
