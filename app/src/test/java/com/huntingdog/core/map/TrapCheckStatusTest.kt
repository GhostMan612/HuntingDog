// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import org.junit.Assert.*
import org.junit.Test

class TrapCheckStatusTest {
    private val checked = 100_000_000L
    private fun at(hours: Double, interval: Int = 24) = TrapCheckStatus.evaluate(interval, checked, checked + (hours * 3_600_000).toLong())
    @Test fun justCheckedIsOk() { assertEquals(TrapState.OK, at(0.0).state); assertEquals(24.0, at(0.0).remainingHours, 0.0) }
    @Test fun beforeSoonBoundaryIsOk() { assertEquals(TrapState.OK, at(17.999).state) }
    @Test fun sixHoursRemainingIsDueSoon() { assertEquals(TrapState.DUE_SOON, at(18.0).state) }
    @Test fun justBeforeDeadlineIsDueSoon() { assertEquals(TrapState.DUE_SOON, at(23.999).state) }
    @Test fun exactDeadlineIsOverdue() { assertEquals(TrapState.OVERDUE, at(24.0).state) }
    @Test fun overdueHoursAreNegative() { assertEquals(-2.0, at(26.0).remainingHours, 0.0) }
    @Test fun shortIntervalsUseQuarterInterval() { assertEquals(TrapState.OK, at(2.9, 4).state); assertEquals(TrapState.DUE_SOON, at(3.0, 4).state) }
    @Test fun missingCheckDoesNotImplyOk() { assertEquals(TrapState.OVERDUE, TrapCheckStatus.evaluate(lastCheckedUtc = null, nowUtc = checked).state) }
    @Test fun backwardsClockIsFailClosed() { assertTrue(TrapCheckStatus.evaluate(24, checked, checked - 1).clockUncertain) }
    @Test fun invalidIntervalsFail() {
        listOf(0, -1, 721).forEach { interval ->
            assertThrows(IllegalArgumentException::class.java) { at(0.0, interval) }
        }
    }
    @Test fun overdueRendersAbsoluteHours() {
        assertEquals("OVERDUE by 2.0h", at(26.0).displayLabel())
        assertEquals("OVERDUE by 0.0h", at(24.0).displayLabel())
    }
    @Test fun okAndDueSoonRenderRemainingHours() {
        assertEquals("OK • 24.0h", at(0.0).displayLabel())
        assertEquals("DUE_SOON • 6.0h", at(18.0).displayLabel())
    }
    @Test fun backwardsClockRendersClockUncertain() {
        val label = TrapCheckStatus.evaluate(24, checked, checked - 1).displayLabel()
        assertTrue(label, label.contains("clock uncertain"))
        assertTrue(label, label.startsWith("OVERDUE by"))
    }
    @Test fun missingCheckRendersOverdueWithoutClockUncertain() {
        val label = TrapCheckStatus.evaluate(lastCheckedUtc = null, nowUtc = checked).displayLabel()
        assertEquals("OVERDUE by 0.0h", label)
    }
}
