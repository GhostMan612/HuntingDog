// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import kotlin.math.*
import kotlinx.serialization.json.*

data class GeoCoordinate(val lat: Double, val lon: Double) {
    init {
        require(lat.isFinite() && lat in -90.0..90.0) { "Invalid latitude" }
        require(lon.isFinite() && lon in -180.0..180.0) { "Invalid longitude" }
    }
}

object WindConeGeometry {
    const val EARTH_RADIUS_METERS = 6_371_008.8

    fun ring(
        lat: Double, lon: Double, windFromDeg: Double,
        spreadDeg: Double = 45.0, rangeMeters: Double = 250.0
    ): List<GeoCoordinate> {
        val origin = GeoCoordinate(lat, lon)
        require(windFromDeg.isFinite())
        require(spreadDeg.isFinite() && spreadDeg > 0 && spreadDeg < 180)
        require(rangeMeters.isFinite() && rangeMeters > 0 && rangeMeters <= 100_000)
        val downwind = ((windFromDeg % 360 + 360) % 360 + 180) % 360
        val phi = Math.toRadians(lat)
        val lambda = Math.toRadians(lon)
        val distance = rangeMeters / EARTH_RADIUS_METERS
        return listOf(origin) + (0..16).map { step ->
            val bearing = Math.toRadians(downwind - spreadDeg / 2 + spreadDeg * step / 16)
            val p = asin((sin(phi) * cos(distance) + cos(phi) * sin(distance) * cos(bearing)).coerceIn(-1.0, 1.0))
            val l = lambda + atan2(sin(bearing) * sin(distance) * cos(phi), cos(distance) - sin(phi) * sin(p))
            GeoCoordinate(Math.toDegrees(p), ((Math.toDegrees(l) + 540) % 360) - 180)
        } + origin
    }

    fun geoJson(lat: Double, lon: Double, windFromDeg: Double, spreadDeg: Double = 45.0, rangeMeters: Double = 250.0): String =
        buildJsonObject {
            put("type", "Polygon")
            put("coordinates", buildJsonArray {
                add(buildJsonArray { ring(lat, lon, windFromDeg, spreadDeg, rangeMeters).forEach {
                    add(buildJsonArray { add(it.lon); add(it.lat) })
                } })
            })
        }.toString()
}
