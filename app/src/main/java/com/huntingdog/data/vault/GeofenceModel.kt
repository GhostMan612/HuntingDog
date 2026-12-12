// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.core.map.WindConeGeometry
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geofence model (REA auto-copy wave 2, item 02). Fresh Kotlin
 * reimplementation from the S1 spec in docs/rea/specs/geofence-model.md
 * (Meshtastic waypoint-geofence pattern 1B, GPL-3.0, ideas-only — no
 * Meshtastic code or text is pasted here).
 *
 * One geofence per pin, optional, absent by default. A geofence is a
 * circle centred on the pin itself (only a radius is stored) and/or an
 * axis-aligned WSEN box with its own bounds, with OR semantics: a point
 * is inside when it is inside the circle OR inside the box. Two
 * independent notify flags (enter / exit) are the v1 per-fence actions;
 * the alert engine that consumes them is a separate spec and PR.
 *
 * [GeofenceModel.decode] is the SINGLE decode source (spec section 3):
 * the alert engine, the map overlays and the pin editor must all call
 * it. No consumer may decode geofence coordinates on its own. All guards
 * and normalization (spec section 4) run inside it, so every consumer
 * gets them for free.
 */
@Serializable
data class PinGeofence(
    /** Circle radius in whole metres; centre is always the pin itself. Null or <= 0 means no circle. */
    val circleRadiusM: Int? = null,
    /** Box bounds in decimal degrees. All four must be set for a box; a partial box is absent. */
    val boxSouth: Double? = null,
    val boxWest: Double? = null,
    val boxNorth: Double? = null,
    val boxEast: Double? = null,
    /** Raise a crossing alert when the device enters the region. Default off. */
    val notifyEnter: Boolean = false,
    /** Raise a crossing alert when the device leaves the region. Default off. */
    val notifyExit: Boolean = false
) {
    /** True when at least one shape field is set (before normalization). */
    val hasShape: Boolean
        get() = circleRadiusM != null ||
            (boxSouth != null && boxWest != null && boxNorth != null && boxEast != null)
}

/** A normalized axis-aligned box: south <= north and west <= east always hold. */
data class GeofenceBox(val south: Double, val west: Double, val north: Double, val east: Double) {
    init {
        require(south.isFinite() && north.isFinite() && west.isFinite() && east.isFinite()) { "Geofence box bounds must be finite" }
        require(south in -90.0..90.0 && north in -90.0..90.0) { "Geofence box latitude out of range" }
        require(west in -180.0..180.0 && east in -180.0..180.0) { "Geofence box longitude out of range" }
        require(south <= north && west <= east) { "Geofence box corners are not normalized" }
    }

    /** Box containment is inclusive on all four edges — a point exactly on an edge is inside. */
    fun contains(lat: Double, lon: Double): Boolean = lat in south..north && lon in west..east

    /** Five-point closed ring: southwest -> northwest -> northeast -> southeast -> southwest. */
    fun ring(): List<GeoCoordinate> = listOf(
        GeoCoordinate(south, west),
        GeoCoordinate(north, west),
        GeoCoordinate(north, east),
        GeoCoordinate(south, east),
        GeoCoordinate(south, west)
    )
}

/**
 * The in-memory geofence: normalized shapes plus notify flags. Produced
 * only by [GeofenceModel.decode]; never constructed from stored fields
 * by a consumer. The circle centre is NOT stored here — it is always the
 * pin's own coordinates, passed to [contains] and [polygonRings].
 */
data class Geofence(
    val circleRadiusM: Int?,
    val box: GeofenceBox?,
    val notifyEnter: Boolean = false,
    val notifyExit: Boolean = false
) {
    /**
     * OR semantics: inside the circle (great-circle distance to the pin
     * centre <= radius, boundary inclusive) OR inside the box (inclusive
     * edges). When only one shape is set, that shape alone decides.
     */
    fun contains(lat: Double, lon: Double, centerLat: Double, centerLon: Double): Boolean {
        val inCircle = circleRadiusM?.let {
            GeofenceModel.haversineMeters(centerLat, centerLon, lat, lon) <= it
        } ?: false
        val inBox = box?.contains(lat, lon) ?: false
        return inCircle || inBox
    }

    /**
     * Ground-polygon rings for the map overlay, in the same geometry the
     * contains-test uses: circle rings are tessellated great-circle rings
     * (see [GeofenceModel.circleVertexCount] for the deviation bound) and
     * box rings are the five-point closed ring. Every ring is closed
     * (first point repeated last). Rings are returned circle-first, then
     * box; a geofence with one shape returns one ring.
     */
    fun polygonRings(centerLat: Double, centerLon: Double): List<List<GeoCoordinate>> {
        val rings = mutableListOf<List<GeoCoordinate>>()
        circleRadiusM?.let { radius ->
            val count = GeofenceModel.circleVertexCount(radius)
            val ring = (0 until count).map { step ->
                GeofenceModel.destinationPoint(centerLat, centerLon, 360.0 * step / count, radius.toDouble())
            } + GeofenceModel.destinationPoint(centerLat, centerLon, 0.0, radius.toDouble())
            rings += ring
        }
        box?.let { rings += it.ring() }
        return rings
    }
}

/** A crossing event the (future) alert engine raises; the model only decides, it never notifies. */
enum class GeofenceCrossingEvent { ENTER, EXIT }

object GeofenceCrossing {
    /**
     * Pure crossing decision for one fence. [previousInside] is null on
     * the first fix — no event is raised then, so a device that starts
     * inside a fence does not get a spurious ENTER. An event is raised
     * only when the matching notify flag is on; a fence with both flags
     * off never raises.
     */
    fun evaluate(previousInside: Boolean?, inside: Boolean, geofence: Geofence): GeofenceCrossingEvent? {
        if (previousInside == null || previousInside == inside) return null
        if (inside) return if (geofence.notifyEnter) GeofenceCrossingEvent.ENTER else null
        return if (geofence.notifyExit) GeofenceCrossingEvent.EXIT else null
    }
}

object GeofenceModel {
    const val EARTH_RADIUS_METERS: Double = WindConeGeometry.EARTH_RADIUS_METERS

    /** Minimum/maximum circle tessellation vertices (see [circleVertexCount]). */
    const val MIN_CIRCLE_VERTICES = 24
    const val MAX_CIRCLE_VERTICES = 180

    /** The default pin glyph, used when no icon is chosen or the code point is invalid (U+1F4CD 📍). */
    const val DEFAULT_ICON_CODE_POINT = 0x1F4CD

    /**
     * THE single decode source (spec section 3). Turns a pin's stored
     * geofence into the in-memory model, or null when the pin defines no
     * geofence. Applies every guard: the (0,0) pin is dropped (null),
     * shape-presence rules, box-corner normalization, all-zero-box
     * rejection. Every consumer — alert engine, map overlays, pin
     * editor, mesh/QR decode — must call this, never parse fields itself.
     */
    fun decode(pin: VaultPin): Geofence? = decodeStored(pin.geofence, pin.lat, pin.lon)

    /** Same as [decode] for a stored geofence plus its pin's centre. */
    fun decodeStored(stored: PinGeofence?, centerLat: Double, centerLon: Double): Geofence? {
        if (isNullIsland(centerLat, centerLon)) return null
        val normalized = normalizeStored(stored) ?: return null
        val box = if (normalized.boxSouth != null && normalized.boxWest != null &&
            normalized.boxNorth != null && normalized.boxEast != null
        ) {
            GeofenceBox(normalized.boxSouth, normalized.boxWest, normalized.boxNorth, normalized.boxEast)
        } else null
        return Geofence(
            circleRadiusM = normalized.circleRadiusM,
            box = box,
            notifyEnter = normalized.notifyEnter,
            notifyExit = normalized.notifyExit
        )
    }

    /** Convenience: decode the pin and test a point against it; false when the pin has no geofence. */
    fun contains(pin: VaultPin, lat: Double, lon: Double): Boolean =
        decode(pin)?.contains(lat, lon, pin.lat, pin.lon) ?: false

    /**
     * Normalizes a stored geofence to its canonical form (spec section 4):
     * radius <= 0 drops the circle; a partial box (not all four bounds
     * set) drops the box; an all-zero box drops the box; box corners are
     * normalized so south <= north and west <= east. Returns the input
     * instance unchanged when it is already canonical, or null when no
     * shape survives. Throws on out-of-range or non-finite box bounds.
     * A geofence whose shapes are both absent must serialize as absent
     * (null), never as an empty geofence object.
     */
    fun normalizeStored(stored: PinGeofence?): PinGeofence? {
        if (stored == null) return null
        val radius = stored.circleRadiusM?.takeIf { it > 0 }
        val box = normalizedBoxOrNull(stored)
        if (radius == null && box == null) return null
        if (radius == stored.circleRadiusM && box?.south == stored.boxSouth && box?.west == stored.boxWest &&
            box?.north == stored.boxNorth && box?.east == stored.boxEast
        ) {
            return stored
        }
        return stored.copy(
            circleRadiusM = radius,
            boxSouth = box?.south,
            boxWest = box?.west,
            boxNorth = box?.north,
            boxEast = box?.east
        )
    }

    /**
     * Editor/storage constructor: builds the stored form from raw inputs
     * (radius in whole metres, four box bounds, notify flags) and returns
     * null when no shape survives normalization, so a cleared geofence
     * stores as absent. A radius <= 0 means "no circle"; a partial box
     * means "no box". Throws on out-of-range box bounds.
     */
    fun buildStored(
        circleRadiusM: Int?,
        boxSouth: Double?,
        boxWest: Double?,
        boxNorth: Double?,
        boxEast: Double?,
        notifyEnter: Boolean = false,
        notifyExit: Boolean = false
    ): PinGeofence? = normalizeStored(
        PinGeofence(
            circleRadiusM = circleRadiusM?.takeIf { it > 0 },
            boxSouth = boxSouth,
            boxWest = boxWest,
            boxNorth = boxNorth,
            boxEast = boxEast,
            notifyEnter = notifyEnter,
            notifyExit = notifyExit
        )
    )

    /**
     * The (0,0) coordinate guard (spec section 4.1): a pin at exactly
     * latitude 0, longitude 0 is dropped on every decode path. This is an
     * equality check on the exact (0,0) pair — a pin at (0.0, -93.1) or
     * (45.0, 0.0) is a real place on the equator / prime meridian and is
     * kept. Only the exact pair is discarded.
     */
    fun isNullIsland(lat: Double, lon: Double): Boolean = lat == 0.0 && lon == 0.0

    /** Drops every (0,0) pin from a decoded list; the rest decode untouched. */
    fun dropNullIsland(pins: List<VaultPin>): List<VaultPin> =
        pins.filterNot { isNullIsland(it.lat, it.lon) }

    /**
     * Icon code-point validation with fallback (spec section 4.2). The
     * icon is a Unicode code point; 0 means "no icon chosen". Valid only
     * when it is a Unicode scalar value: 1..0x10FFFF excluding the
     * surrogate range 0xD800..0xDFFF. Any invalid value falls back to the
     * default pin glyph; the pin itself is always kept.
     */
    fun isValidIconCodePoint(codePoint: Int): Boolean =
        codePoint in 1..0x10FFFF && codePoint !in 0xD800..0xDFFF

    fun resolveIconCodePoint(codePoint: Int): Int =
        if (isValidIconCodePoint(codePoint)) codePoint else DEFAULT_ICON_CODE_POINT

    /**
     * Renders a code point as text. Astral-plane code points (above
     * 0xFFFF, including most emoji) are emitted as a surrogate pair —
     * never truncated to a single 16-bit unit.
     */
    fun iconGlyph(codePoint: Int): String =
        String(Character.toChars(resolveIconCodePoint(codePoint)))

    /**
     * Circle tessellation density (spec section 5.4, open question 1).
     * Adaptive vertex count chosen so the maximum chord deviation — the
     * gap between a straight polygon edge and the true great-circle arc —
     * stays at or below max(1 m, 0.5% of the radius), clamped to
     * [MIN_CIRCLE_VERTICES, MAX_CIRCLE_VERTICES]. The overlay polygon and
     * the contains-test therefore agree within that bound: a point the
     * overlay shows as inside tests as inside, and vice versa, within the
     * stated deviation. Verified values: radius 100 m -> 24 vertices,
     * 0.86 m max deviation; 1,000 m -> 32 vertices, 4.8 m; 10,000 m -> 32
     * vertices, 48 m; 100,000 m -> 32 vertices, 482 m.
     */
    fun circleVertexCount(radiusM: Int): Int {
        require(radiusM > 0) { "Circle radius must be positive" }
        val targetDeviationM = max(1.0, radiusM * 0.005)
        val ratio = (1.0 - targetDeviationM / radiusM).coerceIn(-1.0, 1.0)
        val count = ceil(PI / acos(ratio)).toInt()
        return count.coerceIn(MIN_CIRCLE_VERTICES, MAX_CIRCLE_VERTICES)
    }

    /** Maximum chord deviation in metres for a circle of [radiusM] drawn with [vertexCount] vertices. */
    fun maxChordDeviationMeters(radiusM: Int, vertexCount: Int): Double {
        require(radiusM > 0 && vertexCount >= 3) { "Invalid circle tessellation parameters" }
        return radiusM * (1.0 - cos(PI / vertexCount))
    }

    /** Great-circle distance in metres (haversine, mean-earth radius). */
    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLambda = Math.toRadians(lon2 - lon1)
        val a = sin(dPhi / 2).let { it * it } +
            cos(phi1) * cos(phi2) * sin(dLambda / 2).let { it * it }
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(a).coerceIn(0.0, 1.0))
    }

    /** Destination point: [distanceM] metres from (lat, lon) along [bearingDeg] (spherical earth). */
    fun destinationPoint(lat: Double, lon: Double, bearingDeg: Double, distanceM: Double): GeoCoordinate {
        val angular = distanceM / EARTH_RADIUS_METERS
        val bearing = Math.toRadians(bearingDeg)
        val phi = Math.toRadians(lat)
        val lambda = Math.toRadians(lon)
        val p = asin(
            (sin(phi) * cos(angular) + cos(phi) * sin(angular) * cos(bearing)).coerceIn(-1.0, 1.0)
        )
        val l = lambda + atan2(
            sin(bearing) * sin(angular) * cos(phi),
            cos(angular) - sin(phi) * sin(p)
        )
        return GeoCoordinate(Math.toDegrees(p), ((Math.toDegrees(l) + 540) % 360) - 180)
    }

    private fun normalizedBoxOrNull(stored: PinGeofence): NormalizedBox? {
        val south = stored.boxSouth
        val west = stored.boxWest
        val north = stored.boxNorth
        val east = stored.boxEast
        if (south == null && west == null && north == null && east == null) return null
        // A partial box (some bounds set, others not) is absent, not an error:
        // the editor never produces one, and a peer that sends one has no
        // well-defined rectangle to decode.
        if (south == null || west == null || north == null || east == null) return null
        require(south.isFinite() && north.isFinite() && west.isFinite() && east.isFinite()) {
            "Geofence box bounds must be finite"
        }
        require(south in -90.0..90.0 && north in -90.0..90.0) { "Geofence box latitude out of range" }
        require(west in -180.0..180.0 && east in -180.0..180.0) { "Geofence box longitude out of range" }
        val normalizedSouth = min(south, north)
        val normalizedNorth = max(south, north)
        val normalizedWest = min(west, east)
        val normalizedEast = max(west, east)
        // An all-zero box describes no real region and is treated as absent
        // (spec section 4.1). A box touching the equator / prime meridian on
        // one edge only is kept.
        if (normalizedSouth == 0.0 && normalizedWest == 0.0 && normalizedNorth == 0.0 && normalizedEast == 0.0) {
            return null
        }
        return NormalizedBox(normalizedSouth, normalizedWest, normalizedNorth, normalizedEast)
    }

    private data class NormalizedBox(val south: Double, val west: Double, val north: Double, val east: Double)
}

/**
 * Room Migration(5, 6) SQL (spec section 5.1): one nullable TEXT column
 * carries the whole geofence as JSON. Every pre-existing row reads back
 * NULL, i.e. "no geofence". The SQL lives here as a named constant so the
 * migration in VaultDatabase.kt and the JVM migration test run the exact
 * same statement and cannot drift.
 */
object GeofenceMigration {
    const val ADD_COLUMN_SQL = "ALTER TABLE tactical_pins ADD COLUMN geofence_json TEXT"
}
