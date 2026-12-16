// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

// Cyberdeck theme pack (P1): the palette for the steampunk / cyberpunk
// survivalist dial, buttons and frames. Values are the brief's PROPOSAL
// (Glenn reviews, decision D-T4) — brass #B08D57, aged paper #E6D9B8,
// gunmetal #1C1E22 — plus the red-light and dark variants. Every variant
// is resolved here so no component can forget one: red-light mode is
// red-on-dark everywhere, never white paper.
//
// Pure Kotlin (ARGB Longs, no Compose imports) so the variants are plain
// JVM-testable. Composables convert with Color(long).

/** One full cyberdeck palette: light, dark and red-light all carry the same fields. */
data class CyberdeckPalette(
    /** Brass frame / fittings. */
    val brass: Long,
    /** Deep brass for shadows and recessed metal. */
    val brassDeep: Long,
    /** Bright brass for edge highlights. */
    val brassBright: Long,
    /** VU-meter paper: the dial face. */
    val paper: Long,
    /** Darker paper edge for the vignette. */
    val paperDark: Long,
    /** Ink on the paper: tick marks, labels, screws. */
    val ink: Long,
    /** Gunmetal panel background. */
    val gunmetal: Long,
    /** Lighter gunmetal for raised panels. */
    val gunmetalLight: Long,
    /** Card / sheet surface in this variant. */
    val surface: Long,
    /** Text / icons on [surface] and [gunmetal]. */
    val onSurface: Long,
    /** Phosphor amber for active states. */
    val phosphor: Long,
    /** Red used for warnings and the red-light variant's accent. */
    val red: Long,
    /**
     * Text / icons on [gunmetalLight] raised controls (filled buttons,
     * icon buttons). Never [onSurface]: that pairing is dark-on-dark in
     * the light variant (field audit HD-09).
     */
    val raisedContent: Long
) {
    /** True when every channel is fully opaque — no translucent palette color. */
    // Colors are 32-bit ARGB in a Long, so alpha lives at bits 24-31:
    // (ushr 56 read bits 56-63, always zero, so this was always false).
    fun allOpaque(): Boolean = listOf(
        brass, brassDeep, brassBright, paper, paperDark, ink,
        gunmetal, gunmetalLight, surface, onSurface, phosphor, red, raisedContent
    ).all { (it and 0xFF000000L) == 0xFF000000L }
}

object CyberdeckPalettes {
    /** Proposed brass (D-T4, not locked). */
    const val BRASS: Long = 0xFFB08D57
    /** Proposed aged paper (D-T4, not locked). */
    const val AGED_PAPER: Long = 0xFFE6D9B8
    /** Proposed gunmetal (D-T4, not locked). */
    const val GUNMETAL: Long = 0xFF1C1E22

    val Light = CyberdeckPalette(
        brass = BRASS,
        brassDeep = 0xFF7A5A30,
        brassBright = 0xFFD9B380,
        paper = AGED_PAPER,
        paperDark = 0xFFC9B78D,
        ink = 0xFF2A2118,
        gunmetal = GUNMETAL,
        gunmetalLight = 0xFF2E3238,
        surface = 0xFFF4F8F3,
        onSurface = 0xFF1A241C,
        phosphor = 0xFF8A4B00,
        red = 0xFFB3261E,
        raisedContent = 0xFFE8F0EA
    )

    val Dark = CyberdeckPalette(
        brass = BRASS,
        brassDeep = 0xFF7A5A30,
        brassBright = 0xFFD9B380,
        paper = 0xFF4A3D24,
        paperDark = 0xFF2E2515,
        ink = 0xFFE6D9B8,
        gunmetal = GUNMETAL,
        gunmetalLight = 0xFF2E3238,
        surface = 0xFF161F19,
        onSurface = 0xFFE8F0EA,
        phosphor = 0xFFFFB000,
        red = 0xFFFF5252,
        raisedContent = 0xFFE8F0EA
    )

    /** Red-light night vision: red-on-dark, no white paper anywhere. */
    val RedLight = CyberdeckPalette(
        brass = 0xFF7A2A22,
        brassDeep = 0xFF4A130E,
        brassBright = 0xFFB04034,
        paper = 0xFF1A0505,
        paperDark = 0xFF0D0202,
        ink = 0xFFFF6B63,
        gunmetal = 0xFF140404,
        gunmetalLight = 0xFF241010,
        surface = 0xFF140404,
        onSurface = 0xFFFF6B63,
        phosphor = 0xFFFF3B30,
        red = 0xFFFF3B30,
        raisedContent = 0xFFE87F72
    )
}

/**
 * Resolve the palette for the current mode. Red-light wins over dark, the
 * same precedence as [com.huntingdog.ui.theme.HuntingDogTheme].
 */
fun cyberdeckPalette(nightVisionMode: Boolean, darkTheme: Boolean): CyberdeckPalette = when {
    nightVisionMode -> CyberdeckPalettes.RedLight
    darkTheme -> CyberdeckPalettes.Dark
    else -> CyberdeckPalettes.Light
}
