// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.core.sensors.FixReading
import com.huntingdog.core.sensors.FixSource
import com.huntingdog.core.sensors.MAX_USABLE_FIX_AGE_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-16: every location outcome is explained - precise, approximate only,
 * denied, or device location off - and manual placement stays available.
 * HD-07: the small location state keeps a measured bearing but never prints
 * a heading it does not have.
 */
class MapLocationAccessTest {

    @Test
    fun preciseAndOnAndKnownIsQuiet() {
        assertNull(locationAccessMessage(fine = true, coarse = true, locationEnabled = true, hasCoordinate = true))
    }

    @Test
    fun approximateOnlyIsExplained() {
        val message = locationAccessMessage(fine = false, coarse = true, locationEnabled = true, hasCoordinate = true)
        assertNotNull(message)
        assertTrue(message!!.contains("Approximate"))
        assertTrue(message.contains("manually"))
    }

    @Test
    fun denialKeepsManualPlacementAvailable() {
        val message = locationAccessMessage(fine = false, coarse = false, locationEnabled = true, hasCoordinate = false)
        assertTrue(message!!.contains("denied"))
        assertTrue(message.contains("Drop pin"))
    }

    @Test
    fun deviceLocationOffIsExplained() {
        val message = locationAccessMessage(fine = true, coarse = true, locationEnabled = false, hasCoordinate = true)
        assertTrue(message!!.contains("off"))
        assertTrue(message.contains("manually"))
    }

    @Test
    fun waitingForAFixIsNotSilent() {
        val message = locationAccessMessage(fine = true, coarse = false, locationEnabled = true, hasCoordinate = false)
        assertTrue(message!!.contains("waiting"))
    }

    @Test
    fun stateTextKeepsTheMeasuredBearingAndLabelsStaleness() {
        val current = FixReading(46.0, -94.0, 8f, 1_000L, FixSource.GNSS)
        val text = locationStateText(current, 247.0, 247.0)
        assertTrue(text.contains("±8 m"))
        assertTrue(text.contains("247°"))
        assertFalse(text.contains("stale"))
        val stale = FixReading(46.0, -94.0, 8f, MAX_USABLE_FIX_AGE_MS + 1, FixSource.LAST_KNOWN)
        assertTrue(locationStateText(stale, null, null).contains("stale"))
        assertEquals("No location", locationStateText(null, null, null))
    }

    @Test
    fun magneticOnlyHeadingIsNotPrintedAsTheMeasuredBearing() {
        val current = FixReading(46.0, -94.0, 8f, 1_000L, FixSource.GNSS)
        assertFalse(locationStateText(current, 247.0, null).contains("247"))
    }

    @Test
    fun hintNamesTheGnssProblem() {
        assertEquals("GPS off", locationStateHint("DISABLED"))
        assertEquals("Approximate only", locationStateHint("COARSE_ONLY"))
        assertEquals("Permission needed", locationStateHint("PERMISSION_REQUIRED"))
        assertEquals("Live fix", locationStateHint("FIX"))
    }
}
