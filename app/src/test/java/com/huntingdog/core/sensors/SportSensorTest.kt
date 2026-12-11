// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SportSensorTest {
    private fun stubSource(
        id: String,
        category: SportSensorCategory,
        readings: List<SportSensorReading> = emptyList(),
    ) = object : SportSensorSource {
        override val id: String = id
        override val category: SportSensorCategory = category
        override val deviceName: String = "stub $id"
        override val connected = MutableStateFlow(true)
        override fun readings(): Flow<SportSensorReading> = flowOf(*readings.toTypedArray())
        override fun start() = Unit
        override fun stop() = Unit
    }

    @Test fun registryStartsEmpty() {
        val registry = SportSensorRegistry()
        assertTrue(registry.sources().isEmpty())
        assertNull(registry.sourceById("none"))
    }

    @Test fun registerListsAndFiltersByCategory() {
        val registry = SportSensorRegistry()
        registry.register(stubSource("hrm-1", SportSensorCategory.HEART_RATE))
        registry.register(stubSource("pwr-1", SportSensorCategory.POWER))
        registry.register(stubSource("hrm-2", SportSensorCategory.HEART_RATE))
        assertEquals(3, registry.sources().size)
        assertEquals(listOf("hrm-1", "hrm-2"), registry.sourcesFor(SportSensorCategory.HEART_RATE).map { it.id })
        assertEquals("pwr-1", registry.sourceById("pwr-1")?.id)
        assertTrue(registry.sourcesFor(SportSensorCategory.RADAR).isEmpty())
    }

    @Test fun reRegisteringSameIdReplacesInsteadOfDuplicating() {
        val registry = SportSensorRegistry()
        registry.register(stubSource("hrm-1", SportSensorCategory.HEART_RATE))
        registry.register(stubSource("hrm-1", SportSensorCategory.HEART_RATE))
        assertEquals(1, registry.sources().size)
    }

    @Test fun unregisterRemovesAndReports() {
        val registry = SportSensorRegistry()
        registry.register(stubSource("hrm-1", SportSensorCategory.HEART_RATE))
        assertTrue(registry.unregister("hrm-1"))
        assertFalse(registry.unregister("hrm-1"))
        assertTrue(registry.sources().isEmpty())
    }

    @Test fun registryMergesReadingsFromAllSources() = runTest {
        val registry = SportSensorRegistry()
        registry.register(stubSource("hrm-1", SportSensorCategory.HEART_RATE,
            listOf(SportSensorReading.HeartRate(90, 0L))))
        registry.register(stubSource("pwr-1", SportSensorCategory.POWER,
            listOf(SportSensorReading.Power(200, 0L))))
        val readings = registry.readings().toList()
        assertEquals(2, readings.size)
        assertTrue(readings.any { it is SportSensorReading.HeartRate && it.bpm == 90 })
        assertTrue(readings.any { it is SportSensorReading.Power && it.watts == 200 })
    }

    @Test fun emptyRegistryMergesToEmptyFlow() = runTest {
        assertTrue(SportSensorRegistry().readings().toList().isEmpty())
    }

    @Test fun outOfRangeReadingsCannotBeBuilt() {
        assertThrows(IllegalArgumentException::class.java) { SportSensorReading.HeartRate(19, 0L) }
        assertThrows(IllegalArgumentException::class.java) { SportSensorReading.HeartRate(251, 0L) }
        assertThrows(IllegalArgumentException::class.java) { SportSensorReading.Cadence(-1.0, 0L) }
        assertThrows(IllegalArgumentException::class.java) { SportSensorReading.Speed(41.0, 0L) }
        assertThrows(IllegalArgumentException::class.java) { SportSensorReading.Power(-5, 0L) }
        assertThrows(IllegalArgumentException::class.java) { SportSensorReading.RadarVehicle(501.0, true, 0L) }
        assertThrows(IllegalArgumentException::class.java) { SportSensorReading.HeartRate(90, -1L) }
    }

    @Test fun readingCategoriesMatchTheirSensorKind() {
        assertEquals(SportSensorCategory.HEART_RATE, SportSensorReading.HeartRate(90, 0L).category)
        assertEquals(SportSensorCategory.SPEED_CADENCE, SportSensorReading.Cadence(85.0, 0L).category)
        assertEquals(SportSensorCategory.SPEED_CADENCE, SportSensorReading.Speed(5.0, 0L).category)
        assertEquals(SportSensorCategory.POWER, SportSensorReading.Power(200, 0L).category)
        assertEquals(SportSensorCategory.RADAR, SportSensorReading.RadarVehicle(40.0, true, 0L).category)
    }

    @Test fun simulatedSourceEmitsDeterministicRamp() = runTest {
        val source = SimulatedSportSensorSource(startBpm = 70, peakBpm = 78, stepBpm = 4, intervalMs = 1_000L)
        val readings = source.readings().take(4).toList()
        assertEquals(listOf(70, 74, 78, 78), readings.map { (it as SportSensorReading.HeartRate).bpm })
        assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L), readings.map { it.atMs })
    }

    @Test fun simulatedSourceStartAndStopToggleConnected() {
        val source = SimulatedSportSensorSource()
        assertFalse(source.connected.value)
        source.start()
        assertTrue(source.connected.value)
        source.stop()
        assertFalse(source.connected.value)
    }

    @Test fun simulatedSourceRejectsBadParameters() {
        assertThrows(IllegalArgumentException::class.java) { SimulatedSportSensorSource(startBpm = 10) }
        assertThrows(IllegalArgumentException::class.java) { SimulatedSportSensorSource(peakBpm = 60, startBpm = 70) }
        assertThrows(IllegalArgumentException::class.java) { SimulatedSportSensorSource(stepBpm = 0) }
        assertThrows(IllegalArgumentException::class.java) { SimulatedSportSensorSource(intervalMs = 0) }
    }
}
