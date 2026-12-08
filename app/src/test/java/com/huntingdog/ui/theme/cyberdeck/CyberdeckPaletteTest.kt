// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CyberdeckPaletteTest {

    @Test fun redLightWinsOverDark() {
        assertEquals(CyberdeckPalettes.RedLight, cyberdeckPalette(nightVisionMode = true, darkTheme = true))
        assertEquals(CyberdeckPalettes.RedLight, cyberdeckPalette(nightVisionMode = true, darkTheme = false))
    }

    @Test fun darkWithoutRedLight() {
        assertEquals(CyberdeckPalettes.Dark, cyberdeckPalette(nightVisionMode = false, darkTheme = true))
    }

    @Test fun lightByDefault() {
        assertEquals(CyberdeckPalettes.Light, cyberdeckPalette(nightVisionMode = false, darkTheme = false))
    }

    @Test fun proposedConstantsMatchBrief() {
        // Brief §2 proposals (D-T4, Glenn reviews, not locked).
        assertEquals(0xFFB08D57, CyberdeckPalettes.BRASS)
        assertEquals(0xFFE6D9B8, CyberdeckPalettes.AGED_PAPER)
        assertEquals(0xFF1C1E22, CyberdeckPalettes.GUNMETAL)
    }

    @Test fun allVariantsFullyOpaque() {
        assertTrue(CyberdeckPalettes.Light.allOpaque())
        assertTrue(CyberdeckPalettes.Dark.allOpaque())
        assertTrue(CyberdeckPalettes.RedLight.allOpaque())
    }

    @Test fun redLightPaperIsDarkRedNeverWhite() {
        // No white paper in red-light mode: the dial face is near-black red.
        assertEquals(0xFF1A0505, CyberdeckPalettes.RedLight.paper)
        assertEquals(0xFF0D0202, CyberdeckPalettes.RedLight.paperDark)
        assertNotEquals(CyberdeckPalettes.Light.paper, CyberdeckPalettes.RedLight.paper)
        // Ink matches the app's red-light onSurface (#FF6B63).
        assertEquals(0xFFFF6B63, CyberdeckPalettes.RedLight.ink)
        assertEquals(0xFFFF6B63, CyberdeckPalettes.RedLight.onSurface)
    }

    @Test fun pressScaleShrinksTwoToThreePercent() {
        assertTrue(CYBERDECK_PRESS_SCALE in 0.95f..0.99f)
        assertTrue(CYBERDECK_PRESS_SCALE < 1f)
    }
}
