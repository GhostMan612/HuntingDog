// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-34: the system-bar appearance resolves from the same mode as the theme.
 * Red-light always wins: near-black bars with light icons, never a white bar
 * with dark icons even when the light theme preference is on.
 */
class SystemBarStyleTest {

    @Test
    fun redLightOverridesTheLightThemePreference() {
        val red = systemBarStyle(redLight = true, darkTheme = false)
        val redOnDark = systemBarStyle(redLight = true, darkTheme = true)
        assertEquals(red, redOnDark)
        assertFalse(red.darkIcons)
        assertEquals(0xFF050000.toInt(), red.windowBackground)
        assertEquals(red.windowBackground, red.statusBar)
        assertEquals(red.statusBar, red.navigationBar)
    }

    @Test
    fun darkThemeKeepsLightIconsOnTheFieldBackground() {
        val dark = systemBarStyle(redLight = false, darkTheme = true)
        assertFalse(dark.darkIcons)
        assertEquals(0xFF0E1410.toInt(), dark.windowBackground)
        assertEquals(dark.windowBackground, dark.statusBar)
    }

    @Test
    fun lightThemeUsesDarkIconsOnTheLightBackground() {
        val light = systemBarStyle(redLight = false, darkTheme = false)
        assertTrue(light.darkIcons)
        assertEquals(0xFFF4F8F3.toInt(), light.windowBackground)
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
}
