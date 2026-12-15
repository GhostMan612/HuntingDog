// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * HD-33: each map source owns its memoized payload. A wind edit feeds the
 * scent cone only, so the track payload is not rebuilt.
 */
class MapPayloadCacheTest {

    @Test
    fun sameInputReturnsTheSamePayloadInstance() {
        val cache = SourcePayloadCache()
        val tracks = listOf("a", "b")
        val first = cache.payload("tracks", tracks) { it.joinToString(",") }
        val second = cache.payload("tracks", tracks) { error("must not rebuild") }
        assertSame(first, second)
        assertEquals("a,b", second)
    }

    @Test
    fun aWindEditDoesNotRebuildTheTrackPayload() {
        val cache = SourcePayloadCache()
        val tracks = listOf("track-1")
        val trackPayload = cache.payload("tracks", tracks) { it.joinToString(",") }
        // Wind only feeds the scent cone.
        cache.payload("scent", 180.0) { "cone:$it" }
        cache.payload("scent", 270.0) { "cone:$it" }
        val afterWind = cache.payload("tracks", tracks) { error("track payload rebuilt by a wind edit") }
        assertSame(trackPayload, afterWind)
        assertEquals(setOf("tracks", "scent"), cache.cachedSources())
    }

    @Test
    fun changedInputRebuildsOnlyThatSource() {
        val cache = SourcePayloadCache()
        cache.payload("pins", listOf("p1")) { it.joinToString() }
        val changed = cache.payload("pins", listOf("p1", "p2")) { it.joinToString() }
        assertEquals("p1, p2", changed)
    }

    @Test
    fun boundedLruCacheEvictsTheLeastRecentlyUsedEntry() {
        val cache = BoundedLruCache<String, Int>(maxEntries = 2)
        cache.put("a", 1)
        cache.put("b", 2)
        assertEquals(1, cache.get("a"))
        cache.put("c", 3) // "b" is now the least recently used
        assertEquals(2, cache.size())
        assertNull(cache.get("b"))
        assertEquals(1, cache.get("a"))
        assertEquals(3, cache.get("c"))
    }
}
