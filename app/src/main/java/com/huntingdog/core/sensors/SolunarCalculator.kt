// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.core.map.GeoCoordinate
import java.time.LocalDate
import kotlin.math.*

enum class SolarEventState { NORMAL, POLAR_DAY, POLAR_NIGHT }

data class SolunarResult(
    val sunriseUtc: Long?, val sunsetUtc: Long?,
    val legalShootingStartUtc: Long?, val legalShootingEndUtc: Long?,
    val moonPhaseName: String,
    val illuminationPct: Double,
    val solarState: SolarEventState
)

object SolunarCalculator {
    private const val DAY_MS = 86_400_000L
    private const val SYNODIC_DAYS = 29.530588853

    fun calculate(lat: Double, lon: Double, epochDay: Long): SolunarResult {
        GeoCoordinate(lat, lon)
        require(epochDay in LocalDate.of(1600, 1, 1).toEpochDay()..LocalDate.of(2400, 12, 31).toEpochDay())
        val julian = epochDay + 2440587.5
        var noon = 720.0 - 4.0 * lon
        repeat(3) { noon = 720.0 - 4.0 * lon - solarTerms(julian + noon / 1440).second }
        val declination = solarTerms(julian + noon / 1440).first
        fun hourAngle(decl: Double): Double =
            (cos(rad(90.833)) - sin(rad(lat)) * sin(decl)) / (cos(rad(lat)) * cos(decl))
        val cosine = hourAngle(declination)
        val state = when {
            cosine < -1 -> SolarEventState.POLAR_DAY
            cosine > 1 -> SolarEventState.POLAR_NIGHT
            else -> SolarEventState.NORMAL
        }
        fun event(rising: Boolean): Long? {
            if (state != SolarEventState.NORMAL) return null
            var minutes = noon + (if (rising) -1 else 1) * 4 * deg(acos(cosine.coerceIn(-1.0, 1.0)))
            repeat(3) {
                val (decl, equation) = solarTerms(julian + minutes / 1440)
                val angle = hourAngle(decl)
                if (angle !in -1.0..1.0) return null
                minutes = 720 - 4 * lon - equation + (if (rising) -1 else 1) * 4 * deg(acos(angle))
            }
            return epochDay * DAY_MS + (minutes * 60_000).roundToLong()
        }
        val sunrise = event(true)
        val sunset = event(false)
        val age = ((julian + 0.5 - 2451550.25972) % SYNODIC_DAYS + SYNODIC_DAYS) % SYNODIC_DAYS
        val phase = age / SYNODIC_DAYS
        val illumination = ((1 - cos(2 * PI * phase)) / 2).coerceIn(0.0, 1.0)
        val names = listOf("New Moon", "Waxing Crescent", "First Quarter", "Waxing Gibbous",
            "Full Moon", "Waning Gibbous", "Last Quarter", "Waning Crescent")
        return SolunarResult(sunrise, sunset, sunrise?.minus(30 * 60_000), sunset?.plus(30 * 60_000),
            names[((phase * 8 + 0.5).toInt()) % 8], illumination, state)
    }

    private fun solarTerms(julian: Double): Pair<Double, Double> {
        val t = (julian - 2451545.0) / 36525.0
        val longitude = (280.46646 + t * (36000.76983 + t * 0.0003032)) % 360
        val anomaly = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val eccentricity = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val center = sin(rad(anomaly)) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(rad(2 * anomaly)) * (0.019993 - 0.000101 * t) + sin(rad(3 * anomaly)) * 0.000289
        val omega = 125.04 - 1934.136 * t
        val apparentLongitude = longitude + center - 0.00569 - 0.00478 * sin(rad(omega))
        val obliquity = 23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60 +
            0.00256 * cos(rad(omega))
        val declination = asin((sin(rad(obliquity)) * sin(rad(apparentLongitude))).coerceIn(-1.0, 1.0))
        val y = tan(rad(obliquity / 2)).pow(2)
        val equation = 4 * deg(y * sin(2 * rad(longitude)) - 2 * eccentricity * sin(rad(anomaly)) +
            4 * eccentricity * y * sin(rad(anomaly)) * cos(2 * rad(longitude)) -
            0.5 * y * y * sin(4 * rad(longitude)) - 1.25 * eccentricity * eccentricity * sin(2 * rad(anomaly)))
        return declination to equation
    }
    private fun rad(value: Double) = Math.toRadians(value)
    private fun deg(value: Double) = Math.toDegrees(value)
}
