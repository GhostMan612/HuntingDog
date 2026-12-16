// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * HD-37: the map's private drafts live in process memory - rotation-safe,
 * never in a saved-instance-state Bundle - and are purged on discard or
 * lock while non-sensitive scroll position can survive.
 */
class MapDraftMemoryTest {

    @Before
    fun setUp() {
        MapDraftMemory.purge()
    }

    @After
    fun tearDown() {
        MapDraftMemory.purge()
    }

    @Test
    fun valuesSurviveOutsideTheComposition() {
        MapDraftMemory.put("pinDraft.new", "private text")
        assertEquals("private text", MapDraftMemory.get("pinDraft.new"))
    }

    @Test
    fun purgeDraftsDropsDraftsAndSeededFixButKeepsScroll() {
        MapDraftMemory.put("pinDraft.new", "private text")
        MapDraftMemory.put("pin.dropLat", 46.0)
        MapDraftMemory.put("map.telemetry", true)
        MapDraftMemory.toolsScrollPosition = 120
        MapDraftMemory.purgeDrafts()
        assertNull(MapDraftMemory.get("pinDraft.new"))
        assertNull(MapDraftMemory.get("pin.dropLat"))
        assertEquals(true, MapDraftMemory.get("map.telemetry"))
        assertEquals(120, MapDraftMemory.toolsScrollPosition)
    }

    @Test
    fun purgeDropsEverything() {
        MapDraftMemory.put("pinDraft.new", "private text")
        MapDraftMemory.toolsScrollPosition = 120
        MapDraftMemory.purge()
        assertNull(MapDraftMemory.get("pinDraft.new"))
        assertEquals(0, MapDraftMemory.toolsScrollPosition)
    }

    @Test
    fun nullValuesRemoveTheEntry() {
        MapDraftMemory.put("pin.editing", "pin")
        MapDraftMemory.put("pin.editing", null)
        assertNull(MapDraftMemory.get("pin.editing"))
    }
}
