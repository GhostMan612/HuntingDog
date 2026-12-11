// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow

/**
 * The one concrete [SportSensorSource] in this slice: a deterministic
 * simulated heart-rate monitor. No radio, no permissions, no hardware — it
 * exists so the sensor registry and the audio coach can be exercised end to
 * end (in unit tests and on a device) before any real BLE/ANT+ source lands.
 *
 * Behavior: emits [startBpm] immediately on collection, then rises by
 * [stepBpm] every [intervalMs] until [peakBpm], then holds at the peak.
 * Fully deterministic — the same parameters always produce the same
 * sequence, which is what makes it a test fixture as well as a demo source.
 */
class SimulatedSportSensorSource(
    private val startBpm: Int = 72,
    private val peakBpm: Int = 152,
    private val stepBpm: Int = 4,
    private val intervalMs: Long = 1_000L,
) : SportSensorSource {
    init {
        require(startBpm in 20..250) { "startBpm out of range: $startBpm" }
        require(peakBpm in 20..250) { "peakBpm out of range: $peakBpm" }
        require(peakBpm >= startBpm) { "peakBpm ($peakBpm) must be >= startBpm ($startBpm)" }
        require(stepBpm > 0) { "stepBpm must be positive: $stepBpm" }
        require(intervalMs > 0) { "intervalMs must be positive: $intervalMs" }
    }

    override val id: String = "simulated-hrm"
    override val category: SportSensorCategory = SportSensorCategory.HEART_RATE
    override val deviceName: String = "Simulated heart-rate monitor"

    private val connectedMutable = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = connectedMutable.asStateFlow()

    override fun readings(): Flow<SportSensorReading> = flow {
        var bpm = startBpm
        var elapsedMs = 0L
        while (true) {
            emit(SportSensorReading.HeartRate(bpm, elapsedMs))
            delay(intervalMs)
            elapsedMs += intervalMs
            if (bpm < peakBpm) bpm = minOf(peakBpm, bpm + stepBpm)
        }
    }

    override fun start() {
        connectedMutable.value = true
    }

    override fun stop() {
        connectedMutable.value = false
    }
}
