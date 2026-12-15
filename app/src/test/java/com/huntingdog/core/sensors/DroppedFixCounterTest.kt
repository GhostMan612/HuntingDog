// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-04: the dropped-fix counter counts exactly the fixes the recorder
 * accepted in memory but could not persist - no store, a rejected append, or
 * a throwing append - and nothing else.
 */
class DroppedFixCounterTest {

    @Test fun noStoreCountsTheFixAsDropped() {
        assertTrue(
            DroppedFixCounter.shouldCount(hasStore = false, appendAccepted = false, threw = false)
        )
    }

    @Test fun acceptedAppendDoesNotCount() {
        assertFalse(
            DroppedFixCounter.shouldCount(hasStore = true, appendAccepted = true, threw = false)
        )
    }

    @Test fun rejectedAppendCounts() {
        assertTrue(
            DroppedFixCounter.shouldCount(hasStore = true, appendAccepted = false, threw = false)
        )
    }

    @Test fun throwingAppendCountsEvenIfItReportedSuccess() {
        assertTrue(
            DroppedFixCounter.shouldCount(hasStore = true, appendAccepted = true, threw = true)
        )
    }
}
