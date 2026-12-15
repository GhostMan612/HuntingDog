// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-17: camera padding follows a VISIBLE sheet only and is clamped on
 * short screens instead of always moving the camera by 320 dp.
 */
class MapSheetPaddingTest {
    @Test fun noVisibleSheetMeansNoPadding() {
        assertEquals(0, sheetCameraPaddingDp(false, 800))
        assertEquals(0, sheetCameraPaddingDp(false, 0))
    }

    @Test fun tallScreenUsesTheDocumentedDefault() {
        assertEquals(320, sheetCameraPaddingDp(true, 800))
        assertEquals(320, sheetCameraPaddingDp(true, 640))
    }

    @Test fun shortScreenClampsToHalfTheHeight() {
        assertEquals(240, sheetCameraPaddingDp(true, 480))
        assertEquals(160, sheetCameraPaddingDp(true, 320))
        assertEquals(0, sheetCameraPaddingDp(true, 0))
    }

    @Test fun clampNeverGrowsTheDefault() {
        assertEquals(320, sheetCameraPaddingDp(true, 10_000))
    }

    @Test fun markerDetailsAndRangefinderCountAsVisibleSheets() {
        assertTrue(mapSheetVisible(false, false, false, false, false, false, false, true))
        assertTrue(mapSheetVisible(false, false, false, false, false, false, true, false))
    }

    @Test fun everyVisibleSheetKeepsThePaddingConditionTrue() {
        val positions = listOf(
            mapSheetVisible(true, false, false, false, false, false, false, false),
            mapSheetVisible(false, true, false, false, false, false, false, false),
            mapSheetVisible(false, false, true, false, false, false, false, false),
            mapSheetVisible(false, false, false, true, false, false, false, false),
            mapSheetVisible(false, false, false, false, true, false, false, false),
            mapSheetVisible(false, false, false, false, false, true, false, false),
            mapSheetVisible(false, false, false, false, false, false, true, false),
            mapSheetVisible(false, false, false, false, false, false, false, true)
        )
        assertTrue(positions.all { it })
        assertFalse(mapSheetVisible(false, false, false, false, false, false, false, false))
    }
}
