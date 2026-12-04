// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class SolunarCalculatorTest {
    private fun calculate(day: String) = SolunarCalculator.calculate(44.9537, -93.0900, LocalDate.parse(day).toEpochDay())
    private fun near(expected: String, actual: Long?) {
        assertNotNull(actual)
        assertTrue("$actual differs from $expected", abs(Instant.parse(expected).toEpochMilli() - actual!!) <= 5 * 60_000)
    }
    @Test fun juneSolsticeMatchesUsnoWithinFiveMinutes() {
        val result = calculate("2026-06-21")
        near("2026-06-21T10:26:00Z", result.sunriseUtc)
        near("2026-06-22T02:03:00Z", result.sunsetUtc)
    }
    @Test fun decemberSolsticeMatchesUsnoWithinFiveMinutes() {
        val result = calculate("2026-12-21")
        near("2026-12-21T13:47:00Z", result.sunriseUtc)
        near("2026-12-21T22:34:00Z", result.sunsetUtc)
    }
    @Test fun marchEquinoxMatchesUsnoWithinFiveMinutes() {
        val result = calculate("2026-03-20")
        near("2026-03-20T12:15:00Z", result.sunriseUtc)
        near("2026-03-21T00:25:00Z", result.sunsetUtc)
    }
    @Test fun septemberEquinoxMatchesUsnoWithinFiveMinutes() {
        val result = calculate("2026-09-22")
        near("2026-09-22T12:00:00Z", result.sunriseUtc)
        near("2026-09-23T00:10:00Z", result.sunsetUtc)
    }
    @Test fun thirtyMinuteOffsetsAreExact() {
        val result = calculate("2026-06-21")
        assertEquals(result.sunriseUtc!! - 1_800_000, result.legalShootingStartUtc)
        assertEquals(result.sunsetUtc!! + 1_800_000, result.legalShootingEndUtc)
    }
    @Test fun polarDayDoesNotInventSunriseOrClearance() {
        val result = SolunarCalculator.calculate(89.0, 0.0, LocalDate.parse("2026-06-21").toEpochDay())
        assertEquals(SolarEventState.POLAR_DAY, result.solarState)
        assertNull(result.sunriseUtc); assertNull(result.sunsetUtc); assertNull(result.legalShootingStartUtc)
    }
    @Test fun polarNightDoesNotInventSunset() {
        val result = SolunarCalculator.calculate(89.0, 0.0, LocalDate.parse("2026-12-21").toEpochDay())
        assertEquals(SolarEventState.POLAR_NIGHT, result.solarState)
        assertNull(result.legalShootingEndUtc)
    }
    @Test fun moonIlluminationIsBoundedAcrossAYear() {
        val day = LocalDate.parse("2026-01-01").toEpochDay()
        repeat(366) {
            val result = SolunarCalculator.calculate(44.9537, -93.09, day + it)
            assertTrue(result.illuminationPct in 0.0..1.0)
            assertTrue(result.moonPhaseName.isNotBlank())
        }
    }
    @Test fun invalidInputsAreRejected() {
        for ((lat, lon) in listOf(91.0 to 0.0, 0.0 to -181.0, Double.NaN to 0.0, 0.0 to Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { SolunarCalculator.calculate(lat, lon, 0) }
        }
        assertThrows(IllegalArgumentException::class.java) { SolunarCalculator.calculate(0.0, 0.0, Long.MAX_VALUE) }
    }
    @Test fun calculationsAreDeterministicAndHandleCoordinateEndpoints() {
        assertEquals(calculate("2026-03-20"), calculate("2026-03-20"))
        for (lat in listOf(-90.0, 90.0)) for (lon in listOf(-180.0, 180.0)) {
            assertTrue(SolunarCalculator.calculate(lat, lon, 0).illuminationPct.isFinite())
        }
    }
}
