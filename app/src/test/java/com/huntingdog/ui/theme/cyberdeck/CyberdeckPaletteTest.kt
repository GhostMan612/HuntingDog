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

    // HD-09: raised controls draw light content on gunmetalLight, not
    // onSurface (which is 1.24:1 in the light variant).
    @Test fun raisedControlContentMeetsContrastInEveryVariant() {
        for (palette in listOf(CyberdeckPalettes.Light, CyberdeckPalettes.Dark, CyberdeckPalettes.RedLight)) {
            val ratio = contrastRatio(palette.raisedContent, palette.gunmetalLight)
            assertTrue("raised content contrast was $ratio", ratio >= 4.5)
        }
        // The old pairing is genuinely broken in the light variant.
        assertTrue(contrastRatio(CyberdeckPalettes.Light.onSurface, CyberdeckPalettes.Light.gunmetalLight) < 2.0)
    }

    private fun contrastRatio(a: Long, b: Long): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun relativeLuminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF).toDouble() / 255.0
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    @Test fun pressScaleShrinksTwoToThreePercent() {
        assertTrue(CYBERDECK_PRESS_SCALE in 0.95f..0.99f)
        assertTrue(CYBERDECK_PRESS_SCALE < 1f)
    }
}
