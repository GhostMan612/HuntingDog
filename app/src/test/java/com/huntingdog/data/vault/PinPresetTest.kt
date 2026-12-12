// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import com.huntingdog.ui.map.PinIconCatalog
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

// Preset-as-data pin taxonomy (REA pass 2, pattern 4D): design adapted from
// @comapeo/schema `schema/preset/v1.json` (MIT, Copyright 2022 Digital
// Democracy) — a preset is a data document, not code. Fresh Kotlin
// reimplementation; no CoMapeo source pasted.
class PinPresetTest {

    private fun bundledJson(): String =
        javaClass.classLoader!!
            .getResourceAsStream("presets/default_pin_presets.json")!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun bundledSet(): PresetSet = PresetRegistry.load(bundledJson())

    private fun preset(
        id: String = "test.preset",
        tags: Map<String, kotlinx.serialization.json.JsonElement> = mapOf(
            "huntingdog:pin" to JsonPrimitive("trail-cam")
        ),
        geometry: Set<PresetGeometry> = setOf(PresetGeometry.POINT),
        color: String = "#7C9A5C"
    ) = PinPreset(
        id = id, name = "Test", geometry = geometry, tags = tags,
        addTags = tags, icon = "pin-trail_cam", color = color
    )

    private fun tags(vararg pairs: Pair<String, String>) =
        pairs.associate { (k, v) -> k to JsonPrimitive(v) }

    @Test fun bundledSetParsesAndValidates() {
        val set = PresetPolicy.forStorage(bundledSet())
        assertEquals(9, set.presets.size)
        assertEquals(6, set.fields.size)
        assertEquals(1, set.schemaVersion)
    }

    @Test fun bundledSetCoversEveryPinTypeWithItsIcon() {
        val set = bundledSet()
        PinType.entries.forEach { type ->
            val preset = PresetRegistry.bundledPresetFor(type, set)
            assertNotNull("no bundled preset for $type", preset)
            assertEquals(PinIconCatalog.symbolImageId(type), preset!!.icon)
            assertEquals(setOf(PresetGeometry.POINT), preset.geometry)
            assertTrue(preset.tags.isNotEmpty())
            assertEquals(preset.tags, preset.addTags)
        }
        assertEquals(
            PinType.entries.size,
            PinType.entries.map { PresetRegistry.presetIdForPinType(it) }.distinct().size
        )
    }

    @Test fun bundledFieldsResolveAndAreTyped() {
        val set = bundledSet()
        val trap = set.presets.first { it.id == "huntingdog.trap" }
        val fields = PresetRegistry.resolveFields(trap, set)
        assertEquals(listOf("notes", "trap-check-interval-h", "bait", "last-checked"),
            fields.map { it.id })
        assertEquals(PresetFieldType.TEXT, fields.first { it.id == "notes" }.type)
        assertEquals("multiline", fields.first { it.id == "notes" }.appearance)
        assertEquals(PresetFieldType.SELECT_ONE, fields.first { it.id == "bait" }.type)
        assertEquals(listOf("none", "meat", "fish", "grain", "other"),
            fields.first { it.id == "bait" }.options.map { it.value.toString().trim('"') })
        val cam = set.presets.first { it.id == "huntingdog.trail-cam" }
        assertEquals(PresetFieldType.SELECT_MULTIPLE,
            PresetRegistry.resolveFields(cam, set).first { it.id == "species" }.type)
        assertTrue(set.presets.all { PresetRegistry.missingFieldRefs(it, set.fields).isEmpty() })
    }

    @Test fun matchMostTagsWins() {
        val generic = preset("generic", tags("huntingdog:pin" to "trail-cam"))
        val specific = preset("specific", tags(
            "huntingdog:pin" to "trail-cam", "species" to "deer"
        ))
        val obs = tags("huntingdog:pin" to "trail-cam", "species" to "deer")
        assertEquals("specific",
            PresetRegistry.matchPreset(obs, PresetGeometry.POINT, listOf(generic, specific))!!.id)
        // Order-independent: the more specific preset wins either way round.
        assertEquals("specific",
            PresetRegistry.matchPreset(obs, PresetGeometry.POINT, listOf(specific, generic))!!.id)
        // Observation without the extra tag falls back to the generic preset.
        assertEquals("generic",
            PresetRegistry.matchPreset(
                tags("huntingdog:pin" to "trail-cam"),
                PresetGeometry.POINT, listOf(generic, specific)
            )!!.id)
    }

    @Test fun matchRequiresAllTagsAndGeometry() {
        val p = preset()
        assertNull(PresetRegistry.matchPreset(
            tags("huntingdog:pin" to "stand-blind"), PresetGeometry.POINT, listOf(p)))
        assertNull(PresetRegistry.matchPreset(
            tags("huntingdog:pin" to "trail-cam"), PresetGeometry.LINE, listOf(p)))
        assertNull(PresetRegistry.matchPreset(emptyMap(), PresetGeometry.POINT, listOf(p)))
        assertNull(PresetRegistry.matchPreset(
            tags("huntingdog:pin" to "trail-cam"), PresetGeometry.POINT, emptyList()))
    }

    @Test fun emptyTagsPresetIsGeometryFallback() {
        val fallback = preset("fallback", tags = emptyMap())
        assertEquals(0, PresetRegistry.scorePreset(fallback, emptyMap(), PresetGeometry.POINT))
        assertEquals("fallback",
            PresetRegistry.matchPreset(emptyMap(), PresetGeometry.POINT, listOf(fallback))!!.id)
        assertEquals(-1, PresetRegistry.scorePreset(fallback, emptyMap(), PresetGeometry.AREA))
    }

    @Test fun arrayTagValuesMatchExactly() {
        val p = preset("multi", tags = mapOf(
            "species" to JsonArray(listOf(JsonPrimitive("deer"), JsonPrimitive("bear")))
        ))
        val match = mapOf(
            "species" to JsonArray(listOf(JsonPrimitive("deer"), JsonPrimitive("bear")))
        )
        val noMatch = mapOf(
            "species" to JsonArray(listOf(JsonPrimitive("deer")))
        )
        assertEquals(1, PresetRegistry.scorePreset(p, match, PresetGeometry.POINT))
        assertEquals(-1, PresetRegistry.scorePreset(p, noMatch, PresetGeometry.POINT))
    }

    @Test fun applyPresetRemovesThenAdds() {
        val p = preset().copy(
            removeTags = mapOf("old" to JsonPrimitive("x")),
            addTags = mapOf("huntingdog:pin" to JsonPrimitive("trail-cam"), "old" to JsonPrimitive("y"))
        )
        val result = PresetRegistry.applyPreset(p, tags("old" to "x", "keep" to "1"))
        assertEquals("y", (result["old"] as JsonPrimitive).content)
        assertEquals("trail-cam", (result["huntingdog:pin"] as JsonPrimitive).content)
        assertEquals("1", (result["keep"] as JsonPrimitive).content)
        // removeTags alone drops the key.
        val removed = PresetRegistry.applyPreset(
            preset().copy(addTags = emptyMap(), removeTags = mapOf("old" to JsonPrimitive("x"))),
            tags("old" to "x"))
        assertFalse(removed.containsKey("old"))
    }

    @Test fun resolveFieldsSkipsMissingRefsAndReportsThem() {
        val fields = mapOf("notes" to PresetField("notes", "Notes", PresetFieldType.TEXT))
        val p = preset().copy(fieldRefs = listOf(
            PresetDocRef("notes"), PresetDocRef("gone"), PresetDocRef("gone")
        ))
        assertEquals(listOf("notes"), PresetRegistry.resolveFields(p, fields).map { it.id })
        assertEquals(listOf("gone"), PresetRegistry.missingFieldRefs(p, fields))
    }

    @Test fun validationRejectsBadPresets() {
        assertThrows(IllegalArgumentException::class.java) {
            PresetPolicy.forStorage(preset(color = "7C9A5C"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PresetPolicy.forStorage(preset(color = "#7C9A5"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PresetPolicy.forStorage(preset(geometry = emptySet()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PresetPolicy.forStorage(preset().copy(name = ""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PresetPolicy.forStorage(preset().copy(schemaVersion = 2))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PresetPolicy.forStorage(preset().copy(
                tags = mapOf("bad" to buildJsonObject { put("nested", "no") })
            ))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PresetPolicy.forStorage(
                preset().copy(fieldRefs = listOf(PresetDocRef("notes"))),
                fields = emptyMap()
            )
        }
    }

    @Test fun validationRejectsDuplicatePresetIds() {
        val set = PresetSet(presets = listOf(preset("dup"), preset("dup")))
        assertThrows(IllegalArgumentException::class.java) { PresetPolicy.forStorage(set) }
    }

    @Test fun tagValueRuleAcceptsScalarsAndArraysOnly() {
        assertTrue(PresetPolicy.isTagValue(JsonPrimitive("x")))
        assertTrue(PresetPolicy.isTagValue(JsonPrimitive(3)))
        assertTrue(PresetPolicy.isTagValue(JsonPrimitive(true)))
        assertTrue(PresetPolicy.isTagValue(JsonNull))
        assertTrue(PresetPolicy.isTagValue(JsonArray(listOf(JsonPrimitive("a")))))
        assertFalse(PresetPolicy.isTagValue(buildJsonObject { put("nested", "no") }))
        assertFalse(PresetPolicy.isTagValue(
            JsonArray(listOf(buildJsonObject { put("nested", "no") }))))
    }

    @Test fun presetRoundTripsThroughJson() {
        val json = Json { encodeDefaults = true }
        val original = preset().copy(
            fieldRefs = listOf(PresetDocRef("notes")),
            terms = listOf("camera"),
            geometry = setOf(PresetGeometry.POINT, PresetGeometry.VERTEX)
        )
        val decoded = json.decodeFromString<PinPreset>(json.encodeToString(original))
        assertEquals(original, decoded)
    }

    @Test fun presetSetIgnoresUnknownKeys() {
        val set = PresetRegistry.load(
            """{"schemaVersion":1,"futureField":"ignored","presets":[
                {"id":"x","name":"X","icon":"pin-camp","color":"#E67E22","unknown":true}
            ]}"""
        )
        assertEquals(1, set.presets.size)
        assertEquals("x", set.presets[0].id)
    }
}
