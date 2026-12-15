// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.core.map.MapPackDetails
import com.huntingdog.core.map.OfflineMapPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-21: the tools sheet is a vertical stack of labelled groups. Offline
 * management opens itself only when there is something to fix, and the pin
 * list always states its count.
 */
class MapToolsLayoutTest {
    private val pack = OfflineMapPack("p1", "North Woods", "pack.json", MapPackDetails())

    @Test fun offlineManagementStartsExpandedWhenThePackIsMissing() {
        assertTrue(offlineGroupStartsExpanded(null, null, emptyList()))
    }

    @Test fun offlineManagementStartsExpandedForErrorsOrCorruptRegistrations() {
        assertTrue(offlineGroupStartsExpanded(pack, "bad pack", emptyList()))
        assertTrue(offlineGroupStartsExpanded(pack, null, listOf("broken.pack.json")))
    }

    @Test fun offlineManagementStartsCollapsedWhenEverythingIsHealthy() {
        assertFalse(offlineGroupStartsExpanded(pack, null, emptyList()))
    }

    @Test fun pinCountIsAlwaysShown() {
        assertEquals("Saved pins (0)", savedPinsHeader(0))
        assertEquals("Saved pins (25)", savedPinsHeader(25))
    }
}
