// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * HD-30: the camera survives Map leaving composition in protected
 * in-process state: target, zoom, tilt and rotation round-trip, intentional
 * movement is tracked separately, and nothing invalid is remembered.
 */
class MapCameraMemoryTest {
    @Before fun setUp() {
        MapCameraMemory.clear()
    }

    @After fun tearDown() {
        MapCameraMemory.clear()
    }

    @Test fun nothingIsRestoredBeforeACameraIsRecorded() {
        assertNull(MapCameraMemory.restore())
    }

    @Test fun targetZoomTiltAndRotationRoundTrip() {
        MapCameraMemory.record(46.25, -94.5, 12.0, 30.0, 45.0)
        val restored = requireNotNull(MapCameraMemory.restore())
        assertEquals(46.25, restored.lat, 0.0)
        assertEquals(-94.5, restored.lon, 0.0)
        assertEquals(12.0, restored.zoom, 0.0)
        assertEquals(30.0, restored.tilt, 0.0)
        assertEquals(45.0, restored.bearing, 0.0)
    }

    @Test fun invalidCoordinatesAreNeverRemembered() {
        MapCameraMemory.record(Double.NaN, -94.5, 12.0, 0.0, 0.0)
        MapCameraMemory.record(91.0, -94.5, 12.0, 0.0, 0.0)
        MapCameraMemory.record(46.0, 181.0, 12.0, 0.0, 0.0)
        assertNull(MapCameraMemory.restore())
    }

    @Test fun movementAndPackApplicationAreTrackedSeparatelyFromTheCamera() {
        assertFalse(MapCameraMemory.userMoved)
        assertFalse(MapCameraMemory.centeredOnFix)
        MapCameraMemory.userMoved = true
        MapCameraMemory.lastAppliedPackId = "pack-a"
        MapCameraMemory.record(46.0, -94.0, 10.0, 0.0, 0.0)
        assertEquals("pack-a", MapCameraMemory.lastAppliedPackId)
        assertTrue(MapCameraMemory.userMoved)
        assertEquals(46.0, MapCameraMemory.restore()!!.lat, 0.0)
    }

    @Test fun clearForgetsTheProcessView() {
        MapCameraMemory.record(46.0, -94.0, 10.0, 0.0, 0.0)
        MapCameraMemory.userMoved = true
        MapCameraMemory.centeredOnFix = true
        MapCameraMemory.lastAppliedPackId = "pack-a"
        MapCameraMemory.clear()
        assertNull(MapCameraMemory.restore())
        assertFalse(MapCameraMemory.userMoved)
        assertFalse(MapCameraMemory.centeredOnFix)
        assertNull(MapCameraMemory.lastAppliedPackId)
    }
}
