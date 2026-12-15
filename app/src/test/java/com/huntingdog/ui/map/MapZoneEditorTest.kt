// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-18: the editor is a visual-zone editor. A saved zone keeps its shape
 * and any stored notify flags when only the title changes, and no alert is
 * offered or invented.
 */
class MapZoneEditorTest {
    @Test fun editingOnlyTheTitleKeepsTheBoundaryAndStoredFlags() {
        val saved = zoneGeofenceForSave(
            radiusText = "500",
            boxSouthText = "",
            boxWestText = "",
            boxNorthText = "",
            boxEastText = "",
            storedNotifyEnter = true,
            storedNotifyExit = true
        )
        assertNotNull(saved)
        val zone = requireNotNull(saved)
        assertEquals(500L, zone.circleRadiusM!!.toLong())
        assertTrue(zone.notifyEnter)
        assertTrue(zone.notifyExit)
    }

    @Test fun boxBoundaryIsPreserved() {
        val saved = zoneGeofenceForSave(
            radiusText = "",
            boxSouthText = "45.0",
            boxWestText = "-94.0",
            boxNorthText = "45.5",
            boxEastText = "-93.5",
            storedNotifyEnter = false,
            storedNotifyExit = true
        )!!
        assertEquals(45.0, saved.boxSouth!!, 0.0)
        assertEquals(-94.0, saved.boxWest!!, 0.0)
        assertEquals(45.5, saved.boxNorth!!, 0.0)
        assertEquals(-93.5, saved.boxEast!!, 0.0)
        assertTrue(saved.notifyExit)
    }

    @Test fun clearingEveryShapeFieldDropsTheWholeZone() {
        assertNull(
            zoneGeofenceForSave(
                radiusText = "",
                boxSouthText = "",
                boxWestText = "",
                boxNorthText = "",
                boxEastText = "",
                storedNotifyEnter = true,
                storedNotifyExit = true
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun partialBoxIsRejected() {
        zoneGeofenceForSave(
            radiusText = "",
            boxSouthText = "45.0",
            boxWestText = "",
            boxNorthText = "",
            boxEastText = "",
            storedNotifyEnter = false,
            storedNotifyExit = false
        )
    }
}
