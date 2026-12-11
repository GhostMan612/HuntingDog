// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A-P3-37: the book's circular EMA — heading is an angle, so averaging must
 * happen on the unit circle (atan2 of the blended sin/cos), not linearly.
 */
class HeadingSmoothingTest {
    @Test fun wrapAroundSmoothsToZeroNot180() {
        // 359° then 1° must smooth toward 0°, not snap to 180°.
        val smoothed = circularEmaHeading(359.0, 1.0)
        assertTrue("smoothed=$smoothed", smoothed < 5.0 || smoothed > 355.0)
    }

    @Test fun firstSampleIsTakenRaw() {
        assertEquals(42.0, circularEmaHeading(null, 42.0), 0.0)
        assertEquals(350.0, circularEmaHeading(null, -10.0), 0.0)
    }

    @Test fun repeatedSamplesConverge() {
        var heading: Double? = 0.0
        repeat(50) { heading = circularEmaHeading(heading, 90.0) }
        assertEquals(90.0, heading!!, 1.0)
    }

    @Test fun wrapConvergesAcrossZero() {
        var heading: Double? = 350.0
        repeat(50) { heading = circularEmaHeading(heading, 10.0) }
        assertEquals(10.0, heading!!, 1.0)
    }
}
