// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-34: the embedded DNR WebView must not flash bright in red-light mode:
 * near-black red background before first paint, platform force-dark on
 * API 29+ only, and no change at all outside red-light mode.
 */
class DnrWebNightTest {

    @Test
    fun forceDarkOnlyInRedLightOnSupportedApi() {
        assertTrue(dnrWebForceDark(nightVisionMode = true, sdkInt = 29))
        assertTrue(dnrWebForceDark(nightVisionMode = true, sdkInt = 36))
        assertFalse(dnrWebForceDark(nightVisionMode = true, sdkInt = 28))
        assertFalse(dnrWebForceDark(nightVisionMode = false, sdkInt = 36))
    }

    @Test
    fun nightBackgroundIsNearBlackRedAndDayIsUnchanged() {
        assertEquals(0xFF050000.toInt(), dnrWebBackgroundArgb(nightVisionMode = true))
        assertEquals(0xFFFFFFFF.toInt(), dnrWebBackgroundArgb(nightVisionMode = false))
    }
}
