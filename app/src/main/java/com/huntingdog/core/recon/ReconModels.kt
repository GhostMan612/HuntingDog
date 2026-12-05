// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.recon

import com.huntingdog.core.map.GeoCoordinate
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * 6_371_008.8 * asin(sqrt(a).coerceIn(0.0, 1.0))
}

@kotlinx.serialization.Serializable
data class ReconWaypoint(
    val lat: Double,
    val lon: Double,
    val altitudeM: Double,
    val capturePhoto: Boolean = true,
    val hoverSeconds: Int = 0
) {
    init {
        GeoCoordinate(lat, lon)
        require(altitudeM.isFinite() && altitudeM in 10.0..120.0) {
            "Waypoint altitude must be within the FAA 400 ft AGL ceiling (10..120 m)"
        }
        require(hoverSeconds in 0..30) { "Hover seconds must be within 0..30" }
    }
}

data class ReconMissionPlan(
    val id: String,
    val name: String,
    val homeLat: Double,
    val homeLon: Double,
    val waypoints: List<ReconWaypoint>,
    val rthAltitudeM: Double,
    val vlosConfirmed: Boolean,
    val lawfulNonHuntingConfirmed: Boolean,
    val createdAtUtc: Long
) {
    init {
        validate()
    }

    fun validate() {
        require(id.isNotBlank()) { "Mission ID is required" }
        require(name.isNotBlank() && name.length <= 128) { "Mission name must be 1..128 characters" }
        GeoCoordinate(homeLat, homeLon)
        require(waypoints.size in 1..20) { "Waypoint count must be within 1..20" }
        require(rthAltitudeM.isFinite() && rthAltitudeM in 15.0..120.0) {
            "Return-to-home altitude must be within 15..120 m"
        }
        require(createdAtUtc >= 0) { "Mission creation time must be non-negative" }
        for (waypoint in waypoints) {
            val distance = haversineMeters(homeLat, homeLon, waypoint.lat, waypoint.lon)
            require(distance <= 500.0) {
                "Waypoint exceeds the 500 m VLOS radius from home (${distance.toInt()} m)"
            }
        }
    }
}
