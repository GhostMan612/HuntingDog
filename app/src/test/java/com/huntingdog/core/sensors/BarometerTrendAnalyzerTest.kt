// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.*
import org.junit.Test

class BarometerTrendAnalyzerTest {
    private val hour = 3_600_000L
    private fun readings(start: Double, end: Double) = listOf(PressureReading(0, start), PressureReading(hour, end))
    @Test fun steadyPressureIsSteady() { assertEquals(PressureTrend.STEADY, BarometerTrendAnalyzer.analyze(readings(1000.0, 1000.3), hour).trend) }
    @Test fun risingFastIncludesThreshold() { assertEquals(PressureTrend.RISING_FAST, BarometerTrendAnalyzer.analyze(readings(1000.0, 1001.0), hour).trend) }
    @Test fun fallingFastIncludesThreshold() { assertEquals(PressureTrend.FALLING_FAST, BarometerTrendAnalyzer.analyze(readings(1000.0, 999.0), hour).trend) }
    @Test fun absentHardwareIsUnavailable() { assertEquals(PressureTrend.UNAVAILABLE, BarometerTrendAnalyzer.analyze(readings(1000.0, 998.0), hour, false).trend) }
    @Test fun emptyAndShortHistoryAreUnavailable() {
        assertEquals(PressureTrend.UNAVAILABLE, BarometerTrendAnalyzer.analyze(emptyList(), hour).trend)
        assertEquals(PressureTrend.UNAVAILABLE, BarometerTrendAnalyzer.analyze(readings(1000.0, 999.0).map { it.copy(timestampMs = it.timestampMs / 3) }, hour / 3).trend)
    }
    @Test fun duplicateTimesCannotProduceInfiniteSlope() {
        assertNull(BarometerTrendAnalyzer.analyze(listOf(PressureReading(hour, 1000.0), PressureReading(hour, 999.0)), hour).hPaPerHour)
    }
    @Test fun invalidPressuresAreDiscarded() {
        val result = BarometerTrendAnalyzer.analyze(listOf(PressureReading(0, Double.NaN), PressureReading(hour, Double.POSITIVE_INFINITY), PressureReading(hour, -1.0)), hour)
        assertEquals(PressureTrend.UNAVAILABLE, result.trend)
    }
    @Test fun futureReadingsFailClosed() { assertEquals("Clock changed", BarometerTrendAnalyzer.analyze(readings(1000.0, 998.0), hour - 1).reason) }
    @Test fun staleAndOutOfWindowReadingsAreUnavailable() {
        assertEquals(PressureTrend.UNAVAILABLE, BarometerTrendAnalyzer.analyze(readings(1000.0, 998.0), hour * 5).trend)
        assertEquals("Stale readings", BarometerTrendAnalyzer.analyze(readings(1000.0, 998.0), hour + 6 * 60_000).reason)
    }
    @Test fun regressionHandlesOutOfOrderReadings() {
        val result = BarometerTrendAnalyzer.analyze(readings(1000.0, 998.0).reversed(), hour)
        assertEquals(-2.0, result.hPaPerHour!!, 0.0001)
    }
}
