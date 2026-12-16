// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.VaultPin

/**
 * Glyph-per-layer map rendering, reimplemented from scratch for HuntingDog
 * (MIT). The pattern was inspired by Meshtastic's `WaypointLayers`
 * (GPL-3.0, ideas-only — none of its code was used): one MapLibre
 * SymbolLayer per distinct glyph, because MapLibre binds one image per
 * layer, so the glyphs are grouped; a waypoint icon is an arbitrary code
 * point from the mesh, and the basemap's font has no emoji coverage, so
 * each glyph is rasterized into a style image first.
 *
 * The registry is the single source of truth for which map layer renders
 * which glyphs, so layers stay visually distinct: tactical pins, mesh
 * peers, and recon waypoints each get their own glyph set, while tracks,
 * public lands, and the user location render as lines/circles and carry no
 * glyphs. Layer ids are derived from glyph code points so they stay
 * id-safe.
 *
 * Pure Kotlin, no Android or MapLibre dependency, so it is unit-testable on
 * the JVM. The Android side (rasterizing a glyph to a bitmap, adding the
 * layers to a style) lives in [GlyphRasterizer] and [NativeMapCanvas].
 */
enum class MapGlyphLayer(
    /** The GeoJSON source id this layer draws from (see [NativeMapCanvas]). */
    val sourceId: String,
    val label: String,
    /** False for layers that render as lines/circles and carry no glyphs. */
    val rendersGlyphs: Boolean
) {
    TACTICAL_PINS("vault-pins", "Tactical pins", true),
    MESH_PEERS("mesh-peers", "Mesh peers", true),
    RECON_POINTS("recon-points", "Recon waypoints", true),
    TRACKS("vault-tracks", "Recorded tracks", false),
    PUBLIC_LANDS("public-lands", "MN public lands", false),
    USER_LOCATION("user-location", "Your location", false)
}

/** One MapLibre SymbolLayer rendering a single glyph. */
data class GlyphSymbolLayerSpec(
    /** Id-safe layer id, derived from the glyph's code points. */
    val layerId: String,
    /** Style image id the layer binds (see [MapGlyphRegistry.imageIdForGlyph]). */
    val imageId: String,
    /** The single validated glyph this layer renders. */
    val glyph: String,
    /** The GeoJSON source id (a [MapGlyphLayer.sourceId]). */
    val sourceId: String,
    /** Feature property the layer filters on; features carry it as "glyph". */
    val filterProperty: String = "glyph"
)

/**
 * The separate label layer for a glyph layer: labels are their own layer,
 * not part of the symbol layer, so text styling (font, halo, offset) is
 * independent of the icon. White text by day, capped red text in
 * red-light mode (never white at night), black halo, offset below the
 * icon. Specced here; wiring the label layer into the canvas is
 * follow-up (it needs a UX call on label density — a title on every pin
 * is clutter).
 */
data class GlyphLabelLayerSpec(
    val layerId: String,
    val sourceId: String,
    /** "#RRGGBB" — white text by day, capped red in red-light mode. */
    val textColorHex: String,
    /** "#RRGGBB" — black halo so the label reads over any basemap. */
    val haloColorHex: String,
    /** Halo width in points. */
    val haloWidth: Float,
    /** Vertical text offset in ems; positive moves the label below the icon. */
    val textOffsetYEm: Float
)

object MapGlyphRegistry {

    /** Fallback when a glyph is missing or not a single Unicode scalar. */
    const val FALLBACK_GLYPH = "📍"

    /** MapLibre layer/image ids may only carry letters, digits, `-` and `_`. */
    val GLYPH_ID_REGEX = Regex("^[A-Za-z0-9_-]+$")

    /**
     * True when [raw] is exactly one Unicode code point and not a control
     * character, a lone variation selector, or a lone joiner. Multi-code-
     * point sequences (ZWJ families, emoji + VS16 such as "⚠️") are NOT
     * single glyphs for this registry — they fail, and [validateGlyph]
     * falls back — because layer/image ids are derived from code points
     * and must stay one-to-one with the glyph.
     */
    fun isValidGlyph(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val trimmed = raw.trim()
        if (trimmed.codePointCount(0, trimmed.length) != 1) return false
        val cp = trimmed.codePointAt(0)
        if (Character.isISOControl(cp)) return false
        if (cp == 0xFE0F || cp == 0x200D) return false
        return true
    }

    /** The glyph itself when valid, [FALLBACK_GLYPH] otherwise. */
    fun validateGlyph(raw: String?): String =
        if (isValidGlyph(raw)) raw!!.trim() else FALLBACK_GLYPH

    /**
     * Default glyph per pin type. All nine are distinct single code points,
     * so each type renders its own SymbolLayer. The glyph is the *symbol*,
     * not the artwork: built-in types keep their bundled drawables
     * ([PinIconCatalog]) registered under the glyph's image id, so the
     * rendered pin is unchanged — the glyph only decides which layer a pin
     * belongs to, and what renders when a mesh peer supplies an icon.
     */
    fun defaultGlyphFor(type: PinType): String = when (type) {
        PinType.TRAIL_CAM -> "📷"
        PinType.STAND_BLIND -> "🦌"
        PinType.TRAP -> "🪤"
        PinType.SECRET_FISHING_SPOT -> "🎣"
        PinType.BLOOD_TRAIL -> "🩸"
        PinType.TRAIL_MARKER -> "🧭"
        PinType.CAMP -> "⛺"
        PinType.WATER_SOURCE -> "💧"
        PinType.HAZARD -> "⚠"
    }

    /** Distinct default glyphs across all pin types, in type order. */
    fun defaultGlyphsByType(): Map<PinType, String> =
        PinType.entries.associateWith { defaultGlyphFor(it) }

    /** The distinct default glyphs, for layer planning. */
    fun defaultGlyphs(): Set<String> = defaultGlyphsByType().values.toSet()

    /**
     * Default glyph for a whole layer (not per pin type). Null when the
     * layer has no single default — tactical pins are per-type, and line /
     * circle layers render no glyphs.
     */
    fun defaultGlyphForLayer(layer: MapGlyphLayer): String? = when (layer) {
        MapGlyphLayer.MESH_PEERS -> "👤"
        MapGlyphLayer.RECON_POINTS -> "✈"
        else -> null
    }

    /**
     * The glyph a pin renders: its explicit mesh-supplied glyph when that
     * is a valid single code point, else its type default. Never returns an
     * invalid glyph.
     */
    fun glyphForPin(pin: VaultPin): String {
        val explicit = pin.glyph
        return if (isValidGlyph(explicit)) explicit!!.trim() else defaultGlyphFor(pin.type)
    }

    /** Hex code points of [glyph], joined with `-` (e.g. "1f4cd"). */
    fun codePointsHex(glyph: String): String {
        val parts = mutableListOf<String>()
        var i = 0
        while (i < glyph.length) {
            val cp = glyph.codePointAt(i)
            parts += cp.toString(16)
            i += Character.charCount(cp)
        }
        return parts.joinToString("-")
    }

    /** Style image id for a glyph, e.g. "glyph-u1f4cd" for 📍. */
    fun imageIdForGlyph(glyph: String): String =
        "glyph-u" + codePointsHex(validateGlyph(glyph))

    /** SymbolLayer id for [glyph] on [layer], e.g. "glyph-tactical_pins-u1f4cd". */
    fun layerIdForGlyph(layer: MapGlyphLayer, glyph: String): String =
        "glyph-" + layer.name.lowercase() + "-u" + codePointsHex(validateGlyph(glyph))

    /** Label-layer id for [layer], e.g. "glyph-tactical_pins-labels". */
    fun labelLayerIdFor(layer: MapGlyphLayer): String =
        "glyph-" + layer.name.lowercase() + "-labels"

    /**
     * Groups [items] by their (validated) glyph. Keys are sorted by code
     * point so layer planning is deterministic — the same glyph set always
     * yields the same layer order.
     */
    fun <T> groupByGlyph(items: List<T>, glyphOf: (T) -> String): Map<String, List<T>> {
        val grouped = items.groupBy { validateGlyph(glyphOf(it)) }
        return grouped.entries.sortedBy { it.key.codePointAt(0) }
            .associate { it.key to it.value }
    }
}

/**
 * Turns a layer + glyph set into the ordered SymbolLayer specs the canvas
 * adds to the style. Fill layers are NOT planned here: callers add fills
 * (geofence fills, scent cone) BEFORE these symbol layers, so a marker is
 * never hidden behind its own boundary fill.
 */
object GlyphLayerPlan {

    const val LABEL_TEXT_COLOR_HEX = "#FFFFFF"
    /** Red-light label text: green/blue capped <= 0.55, ~7.2:1 on the night basemap. */
    const val LABEL_TEXT_COLOR_NIGHT_HEX = "#E87F72"
    const val LABEL_HALO_COLOR_HEX = "#000000"
    const val LABEL_HALO_WIDTH = 1.5f
    const val LABEL_TEXT_OFFSET_Y_EM = 1.2f

    /**
     * One spec per distinct glyph, sorted by code point for a deterministic
     * layer order. Invalid glyphs are validated (and fall back) before
     * planning, so a bad mesh icon can never produce a bad layer id.
     */
    fun plan(layer: MapGlyphLayer, glyphs: Collection<String>): List<GlyphSymbolLayerSpec> {
        require(layer.rendersGlyphs) { "Layer ${layer.name} renders no glyphs" }
        return glyphs.map { MapGlyphRegistry.validateGlyph(it) }.distinct()
            .sortedBy { it.codePointAt(0) }
            .map { specFor(layer, it) }
    }

    /** The single spec for [glyph] on [layer]. */
    fun specFor(layer: MapGlyphLayer, glyph: String): GlyphSymbolLayerSpec {
        require(layer.rendersGlyphs) { "Layer ${layer.name} renders no glyphs" }
        val valid = MapGlyphRegistry.validateGlyph(glyph)
        return GlyphSymbolLayerSpec(
            layerId = MapGlyphRegistry.layerIdForGlyph(layer, valid),
            imageId = MapGlyphRegistry.imageIdForGlyph(valid),
            glyph = valid,
            sourceId = layer.sourceId
        )
    }

    /** The separate label-layer spec for [layer] (see [GlyphLabelLayerSpec]). */
    fun labelSpecFor(layer: MapGlyphLayer, night: Boolean = false): GlyphLabelLayerSpec {
        require(layer.rendersGlyphs) { "Layer ${layer.name} renders no glyphs" }
        return GlyphLabelLayerSpec(
            layerId = MapGlyphRegistry.labelLayerIdFor(layer),
            sourceId = layer.sourceId,
            textColorHex = if (night) LABEL_TEXT_COLOR_NIGHT_HEX else LABEL_TEXT_COLOR_HEX,
            haloColorHex = LABEL_HALO_COLOR_HEX,
            haloWidth = LABEL_HALO_WIDTH,
            textOffsetYEm = LABEL_TEXT_OFFSET_Y_EM
        )
    }
}
