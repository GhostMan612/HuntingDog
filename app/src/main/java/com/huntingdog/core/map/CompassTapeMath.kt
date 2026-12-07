// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object CompassTapeMath {
    const val EARTH_RADIUS_METERS = 6_371_000.0
    const val TAPE_FOV_DEGREES = 60.0

    fun normalizeDegrees(value: Double): Double {
        if (!value.isFinite()) return 0.0
        var result = value % 360.0
        if (result < 0.0) result += 360.0
        return result
    }

    fun initialBearingDegrees(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Double {
        if (!fromLat.isFinite() || !fromLon.isFinite() || !toLat.isFinite() || !toLon.isFinite()) return 0.0
        if (fromLat == toLat && fromLon == toLon) return 0.0
        val fromRad = Math.toRadians(fromLat)
        val toRad = Math.toRadians(toLat)
        val deltaLon = Math.toRadians(toLon - fromLon)
        val y = sin(deltaLon) * cos(toRad)
        val x = cos(fromRad) * sin(toRad) - sin(fromRad) * cos(toRad) * cos(deltaLon)
        return normalizeDegrees(Math.toDegrees(atan2(y, x)))
    }

    fun haversineDistanceMeters(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Double {
        if (!fromLat.isFinite() || !fromLon.isFinite() || !toLat.isFinite() || !toLon.isFinite()) return 0.0
        val dLat = Math.toRadians(toLat - fromLat)
        val dLon = Math.toRadians(toLon - fromLon)
        val fromRad = Math.toRadians(fromLat)
        val toRad = Math.toRadians(toLat)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(fromRad) * cos(toRad) * sin(dLon / 2) * sin(dLon / 2)
        val clampedA = a.coerceIn(0.0, 1.0)
        val c = 2 * atan2(sqrt(clampedA), sqrt(1.0 - clampedA))
        return EARTH_RADIUS_METERS * c
    }

    fun relativeBearingDegrees(headingDeg: Double, targetBearingDeg: Double): Double {
        var relative = normalizeDegrees(targetBearingDeg) - normalizeDegrees(headingDeg)
        if (relative > 180.0) relative -= 360.0
        if (relative <= -180.0) relative += 360.0
        return relative
    }

    fun smoothHeadingDegrees(currentDeg: Double, targetDeg: Double, alpha: Double): Double {
        if (!alpha.isFinite()) return normalizeDegrees(currentDeg)
        val clampedAlpha = alpha.coerceIn(0.0, 1.0)
        val current = normalizeDegrees(currentDeg)
        val target = normalizeDegrees(targetDeg)
        var delta = target - current
        if (delta > 180.0) delta -= 360.0
        if (delta < -180.0) delta += 360.0
        return normalizeDegrees(current + delta * clampedAlpha)
    }

    fun clampRelativeBearingDegrees(relativeDeg: Double, fovDeg: Double = TAPE_FOV_DEGREES): Double =
        relativeDeg.coerceIn(-fovDeg, fovDeg)

    fun isWithinFov(relativeDeg: Double, fovDeg: Double = TAPE_FOV_DEGREES): Boolean =
        relativeDeg >= -fovDeg && relativeDeg <= fovDeg

    fun cardinalLabel8(headingDeg: Double): String {
        val normalized = normalizeDegrees(headingDeg)
        val labels = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val index = ((normalized + 22.5) / 45.0).toInt() % 8
        return labels[index]
    }

    fun formatDistanceMeters(meters: Double): String {
        if (!meters.isFinite() || meters < 0.0) return "0m"
        return if (meters < 1000.0) {
            "${meters.roundToInt()}m"
        } else {
            val km = (meters / 100.0).roundToInt() / 10.0
            if (km == km.toLong().toDouble()) "${km.toLong()}km" else "${km}km"
        }
    }

    fun formatHeadingBadge(headingDeg: Double): String {
        val rounded = normalizeDegrees(headingDeg).roundToInt() % 360
        return String.format(Locale.ROOT, "%03d° %s", rounded, cardinalLabel8(rounded.toDouble()))
    }
}
