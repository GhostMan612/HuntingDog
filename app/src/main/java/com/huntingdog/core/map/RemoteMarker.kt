// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import java.util.UUID
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Remote Marker (REA pass 2, pattern 11A — BaseMap, proprietary, ideas-only).
 *
 * Fresh HuntingDog reimplementation from the described behavior only: an
 * observer fix + a declination-corrected bearing + a range produce a pin at
 * the distant observed target by spherical offset from the phone's location,
 * with an observer-to-target line. No Applied Ballistics, no BLE GATT link,
 * no vendor SDK in this PR — the manual fallback (typed distance in
 * yards/meters + azimuth from the compass) ships first and works with zero
 * hardware. [RemoteMarkerOrigin.RANGEFINDER] is reserved for a future BLE
 * rangefinder reading; nothing in this file talks to a device.
 *
 * The pin computation itself uses range + azimuth only. Inclination, when a
 * future rangefinder supplies it, is carried on the reading for display and
 * does not move the 2D pin.
 */
enum class RemoteMarkerOrigin {
    /** Typed distance + compass/typed azimuth; no hardware required. */
    MANUAL,

    /** A BLE-paired rangefinder supplied range + azimuth. Not wired yet. */
    RANGEFINDER
}

enum class DistanceUnit(val label: String, val metersPerUnit: Double) {
    YARDS("yd", 0.9144),
    METERS("m", 1.0)
}

object RemoteMarker {

    /** Longest range the manual entry accepts (100 km, same cap as wind-cone geometry). */
    const val MAX_RANGE_METERS = 100_000.0

    /**
     * Great-circle destination point: the point [distanceMeters] away from
     * ([observerLat], [observerLon]) along [trueBearingDeg] (degrees clockwise
     * from true north). Spherical-earth offset on the same radius
     * [CompassTapeMath] uses for its haversine/bearing math, so a computed
     * marker round-trips through [CompassTapeMath.haversineDistanceMeters]
     * and [CompassTapeMath.initialBearingDegrees].
     */
    fun destinationPoint(
        observerLat: Double,
        observerLon: Double,
        trueBearingDeg: Double,
        distanceMeters: Double
    ): GeoCoordinate {
        require(observerLat.isFinite() && observerLat in -90.0..90.0) { "Invalid observer latitude" }
        require(observerLon.isFinite() && observerLon in -180.0..180.0) { "Invalid observer longitude" }
        require(trueBearingDeg.isFinite()) { "Bearing must be finite" }
        require(distanceMeters.isFinite() && distanceMeters > 0.0 && distanceMeters <= MAX_RANGE_METERS) {
            "Range must be > 0 and <= $MAX_RANGE_METERS m"
        }
        val angularDistance = distanceMeters / CompassTapeMath.EARTH_RADIUS_METERS
        val bearing = Math.toRadians(CompassTapeMath.normalizeDegrees(trueBearingDeg))
        val fromLat = Math.toRadians(observerLat)
        val fromLon = Math.toRadians(observerLon)
        val toLat = asin(
            sin(fromLat) * cos(angularDistance) +
                cos(fromLat) * sin(angularDistance) * cos(bearing)
        )
        val toLon = fromLon + atan2(
            sin(bearing) * sin(angularDistance) * cos(fromLat),
            cos(angularDistance) - sin(fromLat) * sin(toLat)
        )
        return GeoCoordinate(
            lat = Math.toDegrees(toLat),
            lon = CompassTapeMath.normalizeDegrees(Math.toDegrees(toLon) + 180.0) - 180.0
        )
    }

    /**
     * Corrects a magnetic bearing to true north. Declination is positive
     * east, matching [android.hardware.GeomagneticField.declination] as used
     * by the field-sensor repository (true = magnetic + declination).
     * A null declination means "no provider available" and corrects by 0.
     */
    fun correctMagneticBearing(magneticBearingDeg: Double, declinationDeg: Double?): Double {
        require(magneticBearingDeg.isFinite()) { "Bearing must be finite" }
        val declination = declinationDeg?.takeIf { it.isFinite() } ?: 0.0
        return CompassTapeMath.normalizeDegrees(magneticBearingDeg + declination)
    }

    fun toMeters(value: Double, unit: DistanceUnit): Double {
        require(value.isFinite() && value > 0.0) { "Distance must be > 0" }
        return value * unit.metersPerUnit
    }

    fun fromMeters(meters: Double, unit: DistanceUnit): Double {
        require(meters.isFinite() && meters > 0.0) { "Distance must be > 0" }
        return meters / unit.metersPerUnit
    }
}

/**
 * One remote-marker computation: where the observer stood, where the target
 * pin lands, the true bearing and range it was computed from, and the
 * observer-to-target line (two points, for the map polyline).
 */
data class RemoteMarkerReading(
    val observer: GeoCoordinate,
    val target: GeoCoordinate,
    val trueBearingDeg: Double,
    val rangeMeters: Double,
    val origin: RemoteMarkerOrigin,
    /** Declination applied to the magnetic azimuth, in degrees east. Null when a true azimuth was supplied directly. */
    val declinationDegApplied: Double?,
    /** Inclination from a rangefinder, when supplied; display only, never moves the pin. */
    val inclinationDeg: Double? = null
) {
    /** Observer -> target line, in map order. */
    val observerToTargetLine: List<GeoCoordinate> get() = listOf(observer, target)

    /**
     * Stores the marker as a vault pin. The vault has no remote-origin
     * column (a Room schema change is out of scope for this PR), so provenance
     * is recorded in the pin itself: the facing bearing is the true bearing
     * and the notes carry the origin, range, azimuth, and observer fix.
     */
    fun toVaultPin(title: String, type: PinType = PinType.TRAIL_MARKER, nowUtc: Long): VaultPin {
        val rangeText = if (rangeMeters >= 1000.0) {
            "%.2f km".format(rangeMeters / 1000.0)
        } else {
            "%.0f m".format(rangeMeters)
        }
        val originText = when (origin) {
            RemoteMarkerOrigin.MANUAL -> "manual entry"
            RemoteMarkerOrigin.RANGEFINDER -> "rangefinder"
        }
        val notes = "Remote marker ($originText): range $rangeText, true bearing " +
            "%.1f°".format(trueBearingDeg) +
            ", observer %.6f, %.6f".format(observer.lat, observer.lon) +
            (declinationDegApplied?.let { ", declination %+.1f°".format(it) } ?: "") +
            (inclinationDeg?.let { ", inclination %.1f°".format(it) } ?: "")
        return VaultPin(
            id = UUID.randomUUID().toString(),
            type = type,
            title = title.trim().ifBlank { "Remote marker" },
            lat = target.lat,
            lon = target.lon,
            facingBearingDeg = trueBearingDeg,
            visibility = PinVisibility.PRIVATE_VAULT,
            notes = notes,
            createdAtUtc = nowUtc,
            updatedAtUtc = nowUtc
        )
    }
}

/**
 * Computes a remote marker. Supply either a true azimuth (already corrected)
 * or a magnetic azimuth plus the local declination; the magnetic path is the
 * one the compass fallback uses. Exactly one azimuth source must be present.
 */
fun computeRemoteMarker(
    observer: GeoCoordinate,
    trueAzimuthDeg: Double? = null,
    magneticAzimuthDeg: Double? = null,
    declinationDeg: Double? = null,
    rangeMeters: Double,
    origin: RemoteMarkerOrigin,
    inclinationDeg: Double? = null
): RemoteMarkerReading {
    require((trueAzimuthDeg == null) != (magneticAzimuthDeg == null)) {
        "Supply exactly one of true azimuth or magnetic azimuth"
    }
    val trueBearing = if (trueAzimuthDeg != null) {
        require(trueAzimuthDeg.isFinite()) { "Bearing must be finite" }
        CompassTapeMath.normalizeDegrees(trueAzimuthDeg)
    } else {
        RemoteMarker.correctMagneticBearing(magneticAzimuthDeg!!, declinationDeg)
    }
    val target = RemoteMarker.destinationPoint(observer.lat, observer.lon, trueBearing, rangeMeters)
    return RemoteMarkerReading(
        observer = observer,
        target = target,
        trueBearingDeg = trueBearing,
        rangeMeters = rangeMeters,
        origin = origin,
        declinationDegApplied = if (trueAzimuthDeg != null) null else (declinationDeg?.takeIf { it.isFinite() } ?: 0.0),
        inclinationDeg = inclinationDeg?.takeIf { it.isFinite() }
    )
}
