// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.VaultPin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapGlyphRegistryTest {

    private fun pin(type: PinType, glyph: String? = null): VaultPin =
        VaultPin(
            id = "pin-1", type = type, title = "Test pin",
            lat = 46.0, lon = -94.5, createdAtUtc = 0L, updatedAtUtc = 0L
        ).also { it.glyph = glyph }

    @Test fun validSingleCodePointsPassThrough() {
        listOf("📍", "🦌", "⚠", "💧", "✈", "👤").forEach { glyph ->
            assertTrue(glyph, MapGlyphRegistry.isValidGlyph(glyph))
            assertEquals(glyph, MapGlyphRegistry.validateGlyph(glyph))
        }
    }

    @Test fun invalidGlyphsFallBack() {
        listOf<String?>(null, "", "   ", "AB", "⚠️", "👨‍👩‍👧", "\u0001", "📍📍").forEach { raw ->
            assertFalse("'$raw' must be invalid", MapGlyphRegistry.isValidGlyph(raw))
            assertEquals("'$raw' must fall back", MapGlyphRegistry.FALLBACK_GLYPH, MapGlyphRegistry.validateGlyph(raw))
        }
    }

    @Test fun everyPinTypeHasADistinctDefaultGlyph() {
        val defaults = PinType.entries.map { MapGlyphRegistry.defaultGlyphFor(it) }
        assertEquals(PinType.entries.size, defaults.distinct().size)
        defaults.forEach { glyph ->
            assertEquals(glyph, MapGlyphRegistry.validateGlyph(glyph))
        }
        assertEquals("🦌", MapGlyphRegistry.defaultGlyphFor(PinType.STAND_BLIND))
        assertEquals("⚠", MapGlyphRegistry.defaultGlyphFor(PinType.HAZARD))
        assertEquals("🎣", MapGlyphRegistry.defaultGlyphFor(PinType.SECRET_FISHING_SPOT))
    }

    @Test fun imageAndLayerIdsAreIdSafeAndDeterministic() {
        val imageId = MapGlyphRegistry.imageIdForGlyph("📍")
        assertEquals("glyph-u1f4cd", imageId)
        assertTrue(imageId, MapGlyphRegistry.GLYPH_ID_REGEX.matches(imageId))
        val layerId = MapGlyphRegistry.layerIdForGlyph(MapGlyphLayer.TACTICAL_PINS, "📍")
        assertEquals("glyph-tactical_pins-u1f4cd", layerId)
        assertTrue(layerId, MapGlyphRegistry.GLYPH_ID_REGEX.matches(layerId))
        // Same glyph, different layer: different layer id, same image id.
        val peerLayer = MapGlyphRegistry.layerIdForGlyph(MapGlyphLayer.MESH_PEERS, "📍")
        assertTrue(peerLayer != layerId)
        assertEquals(imageId, MapGlyphRegistry.imageIdForGlyph("📍"))
        // Same layer, different glyph: different ids both ways.
        assertTrue(MapGlyphRegistry.layerIdForGlyph(MapGlyphLayer.TACTICAL_PINS, "🦌") != layerId)
        assertTrue(MapGlyphRegistry.imageIdForGlyph("🦌") != imageId)
        // Invalid glyphs never produce an invalid id — they fall back.
        assertEquals(imageId, MapGlyphRegistry.imageIdForGlyph("not a glyph"))
    }

    @Test fun labelLayerIdIsDistinctFromSymbolLayerIds() {
        val labelId = MapGlyphRegistry.labelLayerIdFor(MapGlyphLayer.TACTICAL_PINS)
        assertEquals("glyph-tactical_pins-labels", labelId)
        assertTrue(labelId, MapGlyphRegistry.GLYPH_ID_REGEX.matches(labelId))
        MapGlyphRegistry.defaultGlyphs().forEach { glyph ->
            assertTrue(labelId != MapGlyphRegistry.layerIdForGlyph(MapGlyphLayer.TACTICAL_PINS, glyph))
        }
    }

    @Test fun glyphForPinPrefersExplicitGlyphThenTypeDefault() {
        assertEquals("🔥", MapGlyphRegistry.glyphForPin(pin(PinType.CAMP, "🔥")))
        assertEquals("⛺", MapGlyphRegistry.glyphForPin(pin(PinType.CAMP, "not a glyph")))
        assertEquals("⛺", MapGlyphRegistry.glyphForPin(pin(PinType.CAMP, null)))
        assertEquals("⛺", MapGlyphRegistry.glyphForPin(pin(PinType.CAMP, "  ")))
    }

    @Test fun groupByGlyphGroupsValidatesAndOrdersByCodePoint() {
        val grouped = MapGlyphRegistry.groupByGlyph(
            listOf("🦌", "📍", "🦌", "junk", "⚠")
        ) { it }
        assertEquals(listOf("⚠", "📍", "🦌"), grouped.keys.toList())
        assertEquals(listOf("🦌", "🦌"), grouped["🦌"])
        // "junk" is invalid, so it validates to the fallback — and shares
        // that bucket with the literal fallback glyph in the input.
        assertEquals(listOf("📍", "junk"), grouped[MapGlyphRegistry.FALLBACK_GLYPH])
    }

    @Test fun planDedupesSortsAndCarriesSourceAndFilter() {
        val specs = GlyphLayerPlan.plan(
            MapGlyphLayer.TACTICAL_PINS,
            listOf("🪤", "📍", "🪤", "junk", "⚠")
        )
        // "junk" validates to the fallback 📍 and dedupes with it.
        assertEquals(
            listOf("⚠", "📍", "🪤"),
            specs.map { it.glyph }
        )
        specs.forEach { spec ->
            assertEquals("vault-pins", spec.sourceId)
            assertEquals("glyph", spec.filterProperty)
            assertEquals(MapGlyphRegistry.imageIdForGlyph(spec.glyph), spec.imageId)
            assertEquals(MapGlyphRegistry.layerIdForGlyph(MapGlyphLayer.TACTICAL_PINS, spec.glyph), spec.layerId)
        }
        assertEquals(specs.map { it.layerId }.distinct().size, specs.size)
    }

    @Test fun planCoversAllDefaultPinGlyphsInCodePointOrder() {
        val specs = GlyphLayerPlan.plan(MapGlyphLayer.TACTICAL_PINS, MapGlyphRegistry.defaultGlyphs())
        assertEquals(9, specs.size)
        assertEquals(
            listOf("⚠", "⛺", "🎣", "💧", "📷", "🦌", "🧭", "🩸", "🪤"),
            specs.map { it.glyph }
        )
    }

    @Test fun planRejectsLayersWithoutGlyphs() {
        listOf(MapGlyphLayer.TRACKS, MapGlyphLayer.PUBLIC_LANDS, MapGlyphLayer.USER_LOCATION).forEach { layer ->
            try {
                GlyphLayerPlan.plan(layer, listOf("📍"))
                throw AssertionError("plan() must reject $layer")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
            try {
                GlyphLayerPlan.labelSpecFor(layer)
                throw AssertionError("labelSpecFor() must reject $layer")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
    }

    @Test fun labelSpecIsWhiteOnBlackHaloBelowTheIcon() {
        val spec = GlyphLayerPlan.labelSpecFor(MapGlyphLayer.TACTICAL_PINS)
        assertEquals("glyph-tactical_pins-labels", spec.layerId)
        assertEquals("vault-pins", spec.sourceId)
        assertEquals("#FFFFFF", spec.textColorHex)
        assertEquals("#000000", spec.haloColorHex)
        assertTrue(spec.haloWidth > 0f)
        assertTrue(spec.textOffsetYEm > 0f)
    }

    @Test fun layerRegistryCoversEveryMapSourceExactlyOnce() {
        val sourceIds = MapGlyphLayer.entries.map { it.sourceId }
        assertEquals(MapGlyphLayer.entries.size, sourceIds.distinct().size)
        assertEquals(
            setOf("vault-pins", "mesh-peers", "recon-points", "vault-tracks", "public-lands", "user-location"),
            sourceIds.toSet()
        )
        assertEquals(
            setOf(MapGlyphLayer.TACTICAL_PINS, MapGlyphLayer.MESH_PEERS, MapGlyphLayer.RECON_POINTS),
            MapGlyphLayer.entries.filter { it.rendersGlyphs }.toSet()
        )
    }

    @Test fun layerDefaultsAreNullWhereThereIsNoSingleDefault() {
        assertEquals("👤", MapGlyphRegistry.defaultGlyphForLayer(MapGlyphLayer.MESH_PEERS))
        assertEquals("✈", MapGlyphRegistry.defaultGlyphForLayer(MapGlyphLayer.RECON_POINTS))
        assertNull(MapGlyphRegistry.defaultGlyphForLayer(MapGlyphLayer.TACTICAL_PINS))
        assertNull(MapGlyphRegistry.defaultGlyphForLayer(MapGlyphLayer.TRACKS))
        assertNull(MapGlyphRegistry.defaultGlyphForLayer(MapGlyphLayer.PUBLIC_LANDS))
        assertNull(MapGlyphRegistry.defaultGlyphForLayer(MapGlyphLayer.USER_LOCATION))
    }
}
