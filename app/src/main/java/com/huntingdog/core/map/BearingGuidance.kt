// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

/**
 * Bearing-only guidance: the fallback when no route exists to a target pin.
 *
 * Behavioral reimplementation (ideas-only, from the BaseMap pattern-11F spec):
 * guidance has two modes — routed turn-by-turn and bearing guidance
 * ("No route found — guiding by bearing"). HuntingDog has no router, so a
 * selected pin is always guided by bearing: straight-line initial bearing
 * plus great-circle distance from the observer's fix, with the bearing
 * relative to the phone's current heading when one is known.
 *
 * Pure Kotlin; no Android dependency. All angles are true degrees, 0–360,
 * clockwise from north. Distances are meters.
 */
data class BearingGuidance(
    val targetName: String,
    val targetBearingDeg: Double,
    val distanceMeters: Double,
    val headingDeg: Double?,
    val relativeBearingDeg: Double?
) {
    /** "042° NE" style badge for the absolute bearing to the target. */
    val bearingBadge: String get() = CompassTapeMath.formatHeadingBadge(targetBearingDeg)

    /** "340m" / "1.2km" style distance readout. */
    val distanceText: String get() = CompassTapeMath.formatDistanceMeters(distanceMeters)

    /** Cardinal direction of the absolute bearing ("N", "NE", ...). */
    val cardinal: String get() = CompassTapeMath.cardinalLabel8(targetBearingDeg)

    /** True once the observer is effectively on top of the target. */
    val isAtTarget: Boolean get() = distanceMeters < 10.0

    /**
     * Turn instruction from the relative bearing: "Ahead", "Turn left",
     * "Turn right", or "Behind you". Null when no heading is known.
     */
    val turnHint: String? get() = relativeBearingDeg?.let { relative ->
        when {
            relative >= -15.0 && relative <= 15.0 -> "Ahead"
            relative > 15.0 && relative < 165.0 -> "Turn right"
            relative < -15.0 && relative > -165.0 -> "Turn left"
            else -> "Behind you"
        }
    }
}

object BearingGuidanceCalculator {
    /** Shown when no route exists and bearing guidance takes over. */
    const val FALLBACK_MESSAGE = "No route found — guiding by bearing"

    /**
     * Computes bearing-only guidance from [from] to [target].
     *
     * [headingDeg] is the observer's current true heading when known; when
     * null the relative bearing and turn hint are null and the UI falls back
     * to the absolute bearing.
     */
    fun compute(
        from: GeoCoordinate,
        headingDeg: Double?,
        target: GeoCoordinate,
        targetName: String
    ): BearingGuidance {
        require(from.lat.isFinite() && from.lon.isFinite()) { "Observer coordinate must be finite" }
        require(target.lat.isFinite() && target.lon.isFinite()) { "Target coordinate must be finite" }
        require(targetName.isNotBlank()) { "Target name must not be blank" }
        val bearing = CompassTapeMath.initialBearingDegrees(from.lat, from.lon, target.lat, target.lon)
        val distance = CompassTapeMath.haversineDistanceMeters(from.lat, from.lon, target.lat, target.lon)
        val normalizedHeading = headingDeg?.takeIf { it.isFinite() }?.let(CompassTapeMath::normalizeDegrees)
        val relative = normalizedHeading?.let { CompassTapeMath.relativeBearingDegrees(it, bearing) }
        return BearingGuidance(
            targetName = targetName.trim(),
            targetBearingDeg = bearing,
            distanceMeters = distance,
            headingDeg = normalizedHeading,
            relativeBearingDeg = relative
        )
    }
}
