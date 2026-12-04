// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

enum class PressureTrend { STEADY, RISING_FAST, FALLING_FAST, UNAVAILABLE }
data class PressureReading(val timestampMs: Long, val hPa: Double)
data class PressureAnalysis(val trend: PressureTrend, val hPaPerHour: Double?, val sampleCount: Int, val reason: String)

object BarometerTrendAnalyzer {
    const val WINDOW_MS = 3 * 60 * 60_000L
    const val MIN_SPAN_MS = 30 * 60_000L
    const val FAST_HPA_PER_HOUR = 1.0

    fun analyze(readings: List<PressureReading>, nowMs: Long, sensorAvailable: Boolean = true): PressureAnalysis {
        require(nowMs >= 0)
        if (!sensorAvailable) return PressureAnalysis(PressureTrend.UNAVAILABLE, null, 0, "No pressure sensor")
        if (readings.any { it.timestampMs > nowMs }) return PressureAnalysis(PressureTrend.UNAVAILABLE, null, 0, "Clock changed")
        val samples = readings.filter {
            it.timestampMs >= 0 && nowMs - it.timestampMs <= WINDOW_MS && it.hPa.isFinite() && it.hPa in 300.0..1100.0
        }.associateBy { it.timestampMs }.values.sortedBy { it.timestampMs }
        if (samples.size < 2 || samples.last().timestampMs - samples.first().timestampMs < MIN_SPAN_MS) {
            return PressureAnalysis(PressureTrend.UNAVAILABLE, null, samples.size, "Warming up: need 30 minutes")
        }
        if (nowMs - samples.last().timestampMs > 5 * 60_000) return PressureAnalysis(PressureTrend.UNAVAILABLE, null, samples.size, "Stale readings")
        val base = samples.first().timestampMs
        val xs = samples.map { (it.timestampMs - base) / 3_600_000.0 }
        val xMean = xs.average()
        val pressureMean = samples.map { it.hPa }.average()
        val denominator = xs.sumOf { (it - xMean) * (it - xMean) }
        val slope = samples.indices.sumOf { (xs[it] - xMean) * (samples[it].hPa - pressureMean) } / denominator
        val trend = when {
            slope >= FAST_HPA_PER_HOUR -> PressureTrend.RISING_FAST
            slope <= -FAST_HPA_PER_HOUR -> PressureTrend.FALLING_FAST
            else -> PressureTrend.STEADY
        }
        return PressureAnalysis(trend, slope, samples.size, "Pressure trend only; not a weather forecast")
    }
}
