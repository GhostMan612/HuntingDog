// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.map

import com.huntingdog.core.map.CompassTapeMath
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.PinGroup
import com.huntingdog.data.vault.PinGroupPolicy
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.TrackPoint
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultPolicy
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.w3c.dom.Element

// Attribution: the single-model shape below adapts the design of OsmAnd's
// GPXFile (OsmAnd-java/.../gpx/GPXFile.java, head e7d8b60, GPLv3) — one
// in-memory model for a GPX file holding tracks, routes, waypoint points
// and named point groups, with point-level CRUD, segment add/replace/
// remove, getPointIndexByDistance and processRoutePoints, and a
// general-track (merged single-segment) view. OsmAnd is GPLv3 and
// HuntingDog is MIT, so this is a fresh Kotlin reimplementation written
// for HuntingDog from the behavioral description in REA pass 1, pattern
// 2A — no OsmAnd source was read into this file and none is pasted here.
//
// What it replaces: until now HuntingDog's GPX handling was a codec, not
// a model. SpatialExchangeCodec.importGpx/exportGpx serializes VaultPin
// as <wpt> and BreadcrumbTrack as a single-segment <trk>; it has no
// <rte> support at all, rejects a track with anything but exactly one
// <trkseg>, and offers no editable track object with segments, groups,
// or point-level CRUD. This document is the editable model the codec
// never had: every consumer (map display, track editing, export, the
// recording service) works through one object.
//
// What it reuses (no duplication): VaultPin is the waypoint, PinGroup is
// the point group (membership via VaultPin.groupId, same as the KML
// folders in SpatialExchangeCodec), BreadcrumbTrack stays the
// recording-service model with conversions both ways, CompassTapeMath
// supplies haversine distance and initial bearing, and the GPX 1.1
// parse/serialize reuses SpatialExchangeCodec's hardened XML entry
// point and JSON helpers. GpxLogger's per-session files (core/track)
// already write this shape — single <trk>, <hdop>/<course>/<speed> per
// point — and import reads that shape back, including multi-segment
// files the old importGpx would have rejected.
//
// Deliberately NOT done here (follow-ups, not this PR): reimplementing
// SpatialExchangeCodec.exportGpx/importGpx on top of this model (their
// behavior and tests are untouched); wiring the document into the UI,
// the recording service, or Room (no persistence for the document yet);
// the GPX 1.0 reader (1.1 only, same as the codec).

/**
 * One point anywhere in a GPX document: a track point, a route point, or
 * a standalone waypoint's position. Carries the GPX 1.1 fields the old
 * codec dropped on import — name/description plus the fix-quality
 * fields GpxLogger already writes ([hdopM], [courseDeg], [speedMps]) —
 * so a logger file round-trips through the model without loss.
 */
@Serializable
data class GpxPoint(
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null,
    val atUtc: Long? = null,
    val name: String = "",
    val description: String = "",
    val hdopM: Double? = null,
    val courseDeg: Double? = null,
    val speedMps: Double? = null
) {
    /** Drops name/description/fix-quality fields — TrackPoint has no room for them. */
    fun toTrackPoint(): TrackPoint = TrackPoint(lat, lon, altitudeM, atUtc)

    companion object {
        fun fromTrackPoint(point: TrackPoint, name: String = "", description: String = ""): GpxPoint =
            GpxPoint(point.lat, point.lon, point.altitudeM, point.atUtc, name, description)
    }
}

/** One continuous run of points inside a track. A new segment is a break: distance never joins across segments. */
@Serializable
data class GpxTrackSegment(val points: List<GpxPoint> = emptyList()) {
    /** Haversine length over consecutive points in this segment only. */
    fun distanceMeters(): Double = points.zipWithNext { a, b ->
        CompassTapeMath.haversineDistanceMeters(a.lat, a.lon, b.lat, b.lon)
    }.sum()

    /** Span of the timed points, or null when fewer than two carry a time. */
    fun durationMs(): Long? {
        val times = points.mapNotNull { it.atUtc }
        return if (times.size >= 2) times.max() - times.min() else null
    }
}

/** A GPX track: one named path made of segments. */
@Serializable
data class GpxTrack(
    val id: String,
    val name: String,
    val description: String = "",
    val segments: List<GpxTrackSegment> = emptyList(),
    val visibility: PinVisibility = PinVisibility.PRIVATE_VAULT,
    val createdAtUtc: Long = 0,
    val updatedAtUtc: Long = 0
) {
    /** All points in order, segments flattened. Segment breaks are lost — see [merged]. */
    val points: List<GpxPoint> get() = segments.flatMap { it.points }

    /** Total length; segment breaks contribute nothing. */
    fun distanceMeters(): Double = segments.sumOf { it.distanceMeters() }

    /** Span of the timed points, or null when fewer than two carry a time. */
    fun durationMs(): Long? {
        val times = points.mapNotNull { it.atUtc }
        return if (times.size >= 2) times.max() - times.min() else null
    }

    /** Single-segment view of this track — the general-track shape OsmAnd's GPXFile keeps alongside the segmented one. */
    fun merged(): GpxTrack = copy(segments = listOf(GpxTrackSegment(points)))

    /**
     * Flattens segments into the recording-service model. Requires at
     * least two points, like BreadcrumbTrack itself; started/ended come
     * from the first/last timed points, falling back to the track's own
     * timestamps when a point carries no time.
     */
    fun toBreadcrumbTrack(): BreadcrumbTrack {
        val flat = points
        require(flat.size >= 2) { "A track needs at least two points" }
        val times = flat.mapNotNull { it.atUtc }
        return BreadcrumbTrack(
            id = id,
            name = name,
            points = flat.map { it.toTrackPoint() },
            startedAtUtc = times.minOrNull() ?: createdAtUtc,
            endedAtUtc = times.maxOrNull() ?: updatedAtUtc,
            visibility = visibility
        )
    }
}

/** One processed route point: the point itself, its distance from the route start, and the bearing onward to the next point (null for the last). */
@Serializable
data class GpxProcessedRoutePoint(
    val point: GpxPoint,
    val distanceFromStartM: Double,
    val bearingToNextDeg: Double?
)

/** A GPX route: an ordered list of route points forming a planned path. Unlike a track, a route has no segments — its points are the plan. */
@Serializable
data class GpxRoute(
    val id: String,
    val name: String,
    val description: String = "",
    val points: List<GpxPoint> = emptyList(),
    val visibility: PinVisibility = PinVisibility.PRIVATE_VAULT,
    val createdAtUtc: Long = 0,
    val updatedAtUtc: Long = 0
) {
    fun distanceMeters(): Double = points.zipWithNext { a, b ->
        CompassTapeMath.haversineDistanceMeters(a.lat, a.lon, b.lat, b.lon)
    }.sum()

    /** Cumulative distance to each route point, metres from the first point; the first entry is always 0. */
    fun cumulativeDistancesMeters(): List<Double> {
        if (points.isEmpty()) return emptyList()
        val out = ArrayList<Double>(points.size)
        var total = 0.0
        out += 0.0
        points.zipWithNext { a, b ->
            total += CompassTapeMath.haversineDistanceMeters(a.lat, a.lon, b.lat, b.lon)
            out += total
        }
        return out
    }

    /** Index of the route point nearest to the given location, or null for an empty route. */
    fun nearestPointIndex(lat: Double, lon: Double): Int? {
        GeoCoordinate(lat, lon)
        return points.indices.minByOrNull {
            CompassTapeMath.haversineDistanceMeters(lat, lon, points[it].lat, points[it].lon)
        }
    }

    /** OsmAnd's processRoutePoints: per-point distance-from-start plus the bearing onward. */
    fun processPoints(): List<GpxProcessedRoutePoint> {
        val distances = cumulativeDistancesMeters()
        return points.mapIndexed { index, point ->
            val bearing = if (index < points.size - 1) {
                CompassTapeMath.initialBearingDegrees(point.lat, point.lon, points[index + 1].lat, points[index + 1].lon)
            } else {
                null
            }
            GpxProcessedRoutePoint(point, distances[index], bearing)
        }
    }
}

/**
 * One GPX document: the single in-memory model for a GPX file.
 *
 * Waypoints are [VaultPin]s (the same model the vault, the mesh, and the
 * codec already use), groups are [PinGroup]s (membership via
 * `VaultPin.groupId`, same as the KML folders), routes are [GpxRoute]s
 * and tracks are [GpxTrack]s. The document is immutable: every CRUD
 * operation returns a new document, so a half-applied edit can never be
 * observed.
 *
 * Validation lives in [GpxDocumentPolicy.forStorage], the single gate
 * for persistence and export — the CRUD operations below check structure
 * only (unknown ids, duplicate ids, out-of-range indexes), so a track
 * can be edited through a transiently invalid state and is caught at
 * the gate instead of mid-edit.
 */
@Serializable
data class GpxDocument(
    val id: String,
    val name: String = "",
    val description: String = "",
    val creator: String = "HuntingDog",
    val createdAtUtc: Long = 0,
    val waypoints: List<VaultPin> = emptyList(),
    val routes: List<GpxRoute> = emptyList(),
    val tracks: List<GpxTrack> = emptyList(),
    val groups: List<PinGroup> = emptyList()
) {
    fun findWaypoint(id: String): VaultPin? = waypoints.singleOrNull { it.id == id }
    fun findRoute(id: String): GpxRoute? = routes.singleOrNull { it.id == id }
    fun findTrack(id: String): GpxTrack? = tracks.singleOrNull { it.id == id }
    fun findGroup(id: String): PinGroup? = groups.singleOrNull { it.id == id }

    private fun requireWaypoint(id: String): VaultPin =
        findWaypoint(id) ?: throw IllegalArgumentException("No waypoint $id")
    private fun requireRoute(id: String): GpxRoute =
        findRoute(id) ?: throw IllegalArgumentException("No route $id")
    private fun requireTrack(id: String): GpxTrack =
        findTrack(id) ?: throw IllegalArgumentException("No track $id")
    private fun requireGroup(id: String): PinGroup =
        findGroup(id) ?: throw IllegalArgumentException("No group $id")

    // -- Waypoints (OsmAnd GPXFile.addPoint / deleteWptPt / updateWptPt) --

    fun addWaypoint(pin: VaultPin): GpxDocument {
        require(waypoints.none { it.id == pin.id }) { "Waypoint ${pin.id} already exists" }
        return copy(waypoints = waypoints + VaultPolicy.forStorage(pin))
    }

    fun updateWaypoint(pin: VaultPin): GpxDocument {
        requireWaypoint(pin.id)
        val stored = VaultPolicy.forStorage(pin)
        return copy(waypoints = waypoints.map { if (it.id == pin.id) stored else it })
    }

    fun deleteWaypoint(id: String): GpxDocument {
        requireWaypoint(id)
        return copy(waypoints = waypoints.filter { it.id != id })
    }

    // -- Routes --

    fun addRoute(route: GpxRoute): GpxDocument {
        require(routes.none { it.id == route.id }) { "Route ${route.id} already exists" }
        return copy(routes = routes + route)
    }

    fun updateRoute(route: GpxRoute): GpxDocument {
        requireRoute(route.id)
        return copy(routes = routes.map { if (it.id == route.id) route else it })
    }

    fun deleteRoute(id: String): GpxDocument {
        requireRoute(id)
        return copy(routes = routes.filter { it.id != id })
    }

    fun addRoutePoint(routeId: String, point: GpxPoint, index: Int? = null): GpxDocument {
        val route = requireRoute(routeId)
        GpxDocumentPolicy.validatePoint(point)
        val points = route.points.toMutableList()
        if (index == null) {
            points += point
        } else {
            require(index in 0..points.size) { "Route point index $index out of range" }
            points.add(index, point)
        }
        return updateRoute(route.copy(points = points))
    }

    fun removeRoutePoint(routeId: String, index: Int): GpxDocument {
        val route = requireRoute(routeId)
        require(index in route.points.indices) { "Route point index $index out of range" }
        return updateRoute(route.copy(points = route.points.filterIndexed { i, _ -> i != index }))
    }

    // -- Tracks + segments (OsmAnd GPXFile.addTrkSegment / replaceSegment / removeTrkSegment) --

    fun addTrack(track: GpxTrack): GpxDocument {
        require(tracks.none { it.id == track.id }) { "Track ${track.id} already exists" }
        return copy(tracks = tracks + track)
    }

    fun updateTrack(track: GpxTrack): GpxDocument {
        requireTrack(track.id)
        return copy(tracks = tracks.map { if (it.id == track.id) track else it })
    }

    fun deleteTrack(id: String): GpxDocument {
        requireTrack(id)
        return copy(tracks = tracks.filter { it.id != id })
    }

    fun addTrackSegment(trackId: String, segment: GpxTrackSegment, index: Int? = null): GpxDocument {
        val track = requireTrack(trackId)
        val segments = track.segments.toMutableList()
        if (index == null) {
            segments += segment
        } else {
            require(index in 0..segments.size) { "Segment index $index out of range" }
            segments.add(index, segment)
        }
        return updateTrack(track.copy(segments = segments))
    }

    fun replaceTrackSegment(trackId: String, index: Int, segment: GpxTrackSegment): GpxDocument {
        val track = requireTrack(trackId)
        require(index in track.segments.indices) { "Segment index $index out of range" }
        return updateTrack(track.copy(segments = track.segments.mapIndexed { i, s -> if (i == index) segment else s }))
    }

    fun removeTrackSegment(trackId: String, index: Int): GpxDocument {
        val track = requireTrack(trackId)
        require(index in track.segments.indices) { "Segment index $index out of range" }
        return updateTrack(track.copy(segments = track.segments.filterIndexed { i, _ -> i != index }))
    }

    // -- Groups (OsmAnd GPXFile.PointsGroup) --

    fun addGroup(group: PinGroup): GpxDocument {
        require(groups.none { it.id == group.id }) { "Group ${group.id} already exists" }
        return copy(groups = groups + PinGroupPolicy.forStorage(group))
    }

    fun updateGroup(group: PinGroup): GpxDocument {
        requireGroup(group.id)
        val stored = PinGroupPolicy.forStorage(group)
        return copy(groups = groups.map { if (it.id == group.id) stored else it })
    }

    fun deleteGroup(id: String): GpxDocument {
        requireGroup(id)
        // Membership dies with the group; the pins stay, ungrouped.
        val detached = waypoints.map { pin ->
            if (pin.groupId == id) pin.copy().also { it.groupId = null } else pin
        }
        return copy(groups = groups.filter { it.id != id }, waypoints = detached)
    }

    /**
     * OsmAnd's getPointIndexByDistance: index of the first point at or
     * beyond the given distance along the track. Distances accumulate
     * inside segments only — the break between segments contributes
     * nothing, so the index never lands on a phantom leg. Distances at
     * or below zero give the first point; beyond the track gives the last.
     */
    fun pointIndexByDistance(trackId: String, distanceMeters: Double): Int {
        val track = requireTrack(trackId)
        val flat = track.points
        require(flat.isNotEmpty()) { "Track $trackId has no points" }
        if (distanceMeters <= 0.0) return 0
        var total = 0.0
        var offset = 0
        for (segment in track.segments) {
            for (i in 1 until segment.points.size) {
                total += CompassTapeMath.haversineDistanceMeters(
                    segment.points[i - 1].lat, segment.points[i - 1].lon,
                    segment.points[i].lat, segment.points[i].lon
                )
                if (total >= distanceMeters) return offset + i
            }
            offset += segment.points.size
        }
        return flat.size - 1
    }

    /** The general track: the first track with its segments merged, the single-segment view for display and export. Null when the document has no tracks. */
    fun generalTrack(): GpxTrack? = tracks.firstOrNull()?.merged()

    /** The legacy exchange shape: waypoints as pins, tracks flattened to BreadcrumbTracks (tracks with fewer than two points cannot be represented there and are skipped), groups carried through. */
    fun toSpatialImport(): SpatialImport {
        val tracks = tracks.mapNotNull { track ->
            if (track.points.size >= 2) track.toBreadcrumbTrack() else null
        }
        return SpatialImport(waypoints, tracks, groups)
    }
}

/** The recording-service model as a single-segment GPX track. */
fun BreadcrumbTrack.toGpxTrack(): GpxTrack = GpxTrack(
    id = id,
    name = name,
    description = "",
    segments = listOf(GpxTrackSegment(points.map { GpxPoint.fromTrackPoint(it) })),
    visibility = visibility,
    createdAtUtc = startedAtUtc,
    updatedAtUtc = endedAtUtc ?: startedAtUtc
)

object GpxDocumentPolicy {
    fun validatePoint(point: GpxPoint) {
        GeoCoordinate(point.lat, point.lon)
        require(point.altitudeM == null || point.altitudeM.isFinite())
        require(point.atUtc == null || point.atUtc >= 0)
        require(point.hdopM == null || (point.hdopM.isFinite() && point.hdopM >= 0.0))
        require(point.courseDeg == null || (point.courseDeg.isFinite() && point.courseDeg in 0.0..<360.0))
        require(point.speedMps == null || (point.speedMps.isFinite() && point.speedMps >= 0.0))
    }

    /**
     * The single gate for persistence and export. Validates ids (unique
     * within each kind), timestamps, point coordinates, and group
     * membership (a waypoint's groupId must name a group in this
     * document); normalizes groups through PinGroupPolicy and pins
     * through VaultPolicy. A track needs at least one segment and two
     * points total, a route at least two points — the same floor
     * BreadcrumbTrack carries, so every stored track converts.
     */
    fun forStorage(doc: GpxDocument): GpxDocument {
        require(doc.id.isNotBlank()) { "GPX document ID is required" }
        require(doc.name.length <= VaultPolicy.MAX_TITLE_CHARS) { "GPX document name exceeds ${VaultPolicy.MAX_TITLE_CHARS} characters" }
        require(doc.description.length <= VaultPolicy.MAX_NOTES_CHARS) { "GPX document description exceeds ${VaultPolicy.MAX_NOTES_CHARS} characters" }
        require(doc.createdAtUtc >= 0)
        val pins = doc.waypoints.map(VaultPolicy::forStorage)
        require(pins.map { it.id }.distinct().size == pins.size) { "Duplicate waypoint IDs" }
        val groups = doc.groups.map(PinGroupPolicy::forStorage)
        require(groups.map { it.id }.distinct().size == groups.size) { "Duplicate group IDs" }
        val groupIds = groups.map { it.id }.toSet()
        require(pins.all { it.groupId == null || it.groupId in groupIds }) { "Waypoint references an unknown group" }
        val routes = doc.routes.map { route ->
            require(route.id.isNotBlank() && route.name.isNotBlank()) { "Route ID and name are required" }
            require(route.points.size >= 2) { "Route ${route.id} needs at least two points" }
            require(route.createdAtUtc >= 0 && route.updatedAtUtc >= route.createdAtUtc)
            route.points.forEach(::validatePoint)
            route
        }
        require(routes.map { it.id }.distinct().size == routes.size) { "Duplicate route IDs" }
        val tracks = doc.tracks.map { track ->
            require(track.id.isNotBlank() && track.name.isNotBlank()) { "Track ID and name are required" }
            require(track.segments.isNotEmpty()) { "Track ${track.id} needs at least one segment" }
            require(track.points.size >= 2) { "Track ${track.id} needs at least two points" }
            require(track.createdAtUtc >= 0 && track.updatedAtUtc >= track.createdAtUtc)
            track.segments.forEach { segment -> segment.points.forEach(::validatePoint) }
            track
        }
        require(tracks.map { it.id }.distinct().size == tracks.size) { "Duplicate track IDs" }
        require(pins.size + routes.size + tracks.size + groups.size <= SpatialExchangeCodec.MAX_ITEMS) {
            "GPX document exceeds ${SpatialExchangeCodec.MAX_ITEMS} items"
        }
        return doc.copy(waypoints = pins, routes = routes, tracks = tracks, groups = groups)
    }
}

object GpxDocumentCodec {
    /**
     * Serializes a document as GPX 1.1. Waypoints become <wpt> (full pin
     * JSON in <hd:data>, group membership in <hd:groupId>), routes become
     * <rte>/<rtept>, tracks become <trk> with every <trkseg> preserved —
     * unlike the legacy exportGpx, which writes one segment per track.
     * Groups ride in a document-level <extensions><hd:groups> (the last
     * child of <gpx>, per the 1.1 schema sequence), and the document id
     * in <metadata><extensions><hd:id>. <course>/<speed> go in
     * <extensions> — they are not GPX 1.1 point elements — while <hdop>
     * is a bare element, as the schema allows.
     *
     * Visibility follows the KML rule: a pin in a private group never
     * exports while locked, whatever its own visibility says.
     */
    fun export(doc: GpxDocument, includePrivateVault: Boolean = false): String {
        val stored = GpxDocumentPolicy.forStorage(doc)
        val groupsById = stored.groups.associateBy { it.id }
        val exportedGroups = stored.groups.filter { includePrivateVault || it.visibility != PinVisibility.PRIVATE_VAULT }
        val exportedPins = (if (includePrivateVault) stored.waypoints else VaultPolicy.meshExport(stored.waypoints))
            .filter { pin ->
                includePrivateVault ||
                    PinGroupPolicy.effectiveVisibility(pin, pin.groupId?.let(groupsById::get)) != PinVisibility.PRIVATE_VAULT
            }
        val exportedRoutes = stored.routes.filter { includePrivateVault || it.visibility != PinVisibility.PRIVATE_VAULT }
        val exportedTracks = stored.tracks.filter { includePrivateVault || it.visibility != PinVisibility.PRIVATE_VAULT }
        val result = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="${SpatialExchangeCodec.xml(stored.creator)}" xmlns="${SpatialExchangeCodec.GPX_NS}" xmlns:hd="${SpatialExchangeCodec.HD_NS}">""")
            append("<metadata>")
            if (stored.name.isNotEmpty()) append("<name>${SpatialExchangeCodec.xml(stored.name)}</name>")
            if (stored.description.isNotEmpty()) append("<desc>${SpatialExchangeCodec.xml(stored.description)}</desc>")
            if (stored.createdAtUtc > 0) append("<time>${Instant.ofEpochMilli(stored.createdAtUtc)}</time>")
            append("<extensions><hd:id>${SpatialExchangeCodec.xml(stored.id)}</hd:id></extensions>")
            append("</metadata>")
            exportedPins.sortedBy { it.id }.forEach { pin ->
                append("""<wpt lat="${pin.lat}" lon="${pin.lon}">""")
                pin.altitudeM?.let { append("<ele>$it</ele>") }
                if (pin.createdAtUtc > 0) append("<time>${Instant.ofEpochMilli(pin.createdAtUtc)}</time>")
                append("<name>${SpatialExchangeCodec.xml(pin.title)}</name>")
                if (pin.notes.isNotEmpty()) append("<desc>${SpatialExchangeCodec.xml(pin.notes)}</desc>")
                append("<extensions><hd:data>${SpatialExchangeCodec.xml(Json.encodeToString(pin))}</hd:data>")
                pin.groupId?.let { append("<hd:groupId>${SpatialExchangeCodec.xml(it)}</hd:groupId>") }
                append("</extensions></wpt>")
            }
            exportedRoutes.sortedBy { it.id }.forEach { route ->
                append("<rte><name>${SpatialExchangeCodec.xml(route.name)}</name>")
                if (route.description.isNotEmpty()) append("<desc>${SpatialExchangeCodec.xml(route.description)}</desc>")
                append("<extensions><hd:data>${SpatialExchangeCodec.xml(Json.encodeToString(route))}</hd:data></extensions>")
                route.points.forEach { append(gpxPointXml(it, "rtept")) }
                append("</rte>")
            }
            exportedTracks.sortedBy { it.id }.forEach { track ->
                append("<trk><name>${SpatialExchangeCodec.xml(track.name)}</name>")
                if (track.description.isNotEmpty()) append("<desc>${SpatialExchangeCodec.xml(track.description)}</desc>")
                append("<extensions><hd:data>${SpatialExchangeCodec.xml(Json.encodeToString(track))}</hd:data></extensions>")
                track.segments.forEach { segment ->
                    append("<trkseg>")
                    segment.points.forEach { append(gpxPointXml(it, "trkpt")) }
                    append("</trkseg>")
                }
                append("</trk>")
            }
            if (exportedGroups.isNotEmpty()) {
                append("<extensions><hd:groups>${SpatialExchangeCodec.xml(Json.encodeToString(exportedGroups))}</hd:groups></extensions>")
            }
            append("</gpx>")
        }
        SpatialExchangeCodec.checkSize(result)
        return result
    }

    /**
     * Parses GPX 1.1 into a document. Multi-segment tracks are preserved
     * (the gap this model closes against importGpx), <rte> becomes
     * routes, and groups round-trip through <hd:groups> + <hd:groupId>.
     * External files without HuntingDog extensions default exactly like
     * the legacy importer: waypoints become TRAIL_MARKER pins and
     * routes/tracks PRIVATE_VAULT, with stable ids derived from the
     * document. A waypoint naming a group that is not in the file is
     * left ungrouped rather than failing the import. Bare <course> /
     * <speed> (the shape GpxLogger writes) and <hd:course> / <hd:speed>
     * (the shape export writes) are both accepted.
     */
    fun import(text: String): GpxDocument {
        val root = SpatialExchangeCodec.parseXmlDocument(text)
        require(root.localName == "gpx" && root.namespaceURI == SpatialExchangeCodec.GPX_NS && root.getAttribute("version") == "1.1")
        val documentId = SpatialExchangeCodec.stableId(text)
        val metadata = root.gpxChildren("metadata").singleOrNull()
        val name = metadata?.gpxChildText("name") ?: ""
        val description = metadata?.gpxChildText("desc") ?: ""
        val createdAtUtc = metadata?.gpxChildText("time")?.let { Instant.parse(it).toEpochMilli() } ?: 0
        val id = metadata?.gpxExtensionValue("id") ?: documentId
        // Groups live in the document-level <extensions>, the last child
        // of <gpx> — not under <metadata>.
        val groups = root.gpxExtensionValue("groups")?.let { encoded ->
            Json.decodeFromJsonElement<List<PinGroup>>(SpatialExchangeCodec.parseJson(encoded))
        } ?: emptyList()
        val groupIds = groups.map { it.id }.toSet()
        var wptCounter = 0
        val waypoints = root.gpxChildren("wpt").map { element ->
            val point = gpxPoint(element)
            val encoded = element.gpxExtensionValue("data")
            val groupId = element.gpxExtensionValue("groupId")?.takeIf { it in groupIds }
            val pin = if (encoded != null) {
                Json.decodeFromJsonElement<VaultPin>(SpatialExchangeCodec.parseJson(encoded))
            } else {
                VaultPin(
                    SpatialExchangeCodec.stableId("wpt:${wptCounter++}:$documentId"),
                    PinType.TRAIL_MARKER,
                    element.gpxChildText("name") ?: "Imported waypoint",
                    point.lat, point.lon, createdAtUtc = 0, updatedAtUtc = 0
                )
            }
            VaultPolicy.forStorage(
                pin.copy(
                    lat = point.lat, lon = point.lon, altitudeM = point.altitudeM,
                    title = element.gpxChildText("name") ?: pin.title,
                    notes = element.gpxChildText("desc") ?: pin.notes
                )
            ).also { it.groupId = groupId ?: pin.groupId }
        }
        var rteCounter = 0
        val routes = root.gpxChildren("rte").map { element ->
            val points = element.gpxChildren("rtept").map(::gpxPoint)
            val encoded = element.gpxExtensionValue("data")
            if (encoded != null) {
                val route = Json.decodeFromJsonElement<GpxRoute>(SpatialExchangeCodec.parseJson(encoded))
                route.copy(
                    name = element.gpxChildText("name") ?: route.name,
                    description = element.gpxChildText("desc") ?: route.description,
                    points = points
                )
            } else {
                GpxRoute(
                    SpatialExchangeCodec.stableId("rte:${rteCounter++}:$documentId"),
                    element.gpxChildText("name") ?: "Imported route",
                    element.gpxChildText("desc") ?: "",
                    points
                )
            }
        }
        var trkCounter = 0
        val tracks = root.gpxChildren("trk").map { element ->
            val segments = element.gpxChildren("trkseg").map { segment ->
                GpxTrackSegment(segment.gpxChildren("trkpt").map(::gpxPoint))
            }
            val encoded = element.gpxExtensionValue("data")
            if (encoded != null) {
                val track = Json.decodeFromJsonElement<GpxTrack>(SpatialExchangeCodec.parseJson(encoded))
                track.copy(
                    name = element.gpxChildText("name") ?: track.name,
                    description = element.gpxChildText("desc") ?: track.description,
                    segments = segments
                )
            } else {
                GpxTrack(
                    SpatialExchangeCodec.stableId("trk:${trkCounter++}:$documentId"),
                    element.gpxChildText("name") ?: "Imported track",
                    element.gpxChildText("desc") ?: "",
                    segments
                )
            }
        }
        require(waypoints.size + routes.size + tracks.size + groups.size <= SpatialExchangeCodec.MAX_ITEMS)
        return GpxDocumentPolicy.forStorage(
            GpxDocument(
                id = id, name = name, description = description, createdAtUtc = createdAtUtc,
                waypoints = waypoints, routes = routes, tracks = tracks, groups = groups
            )
        )
    }

    /** Builds a document from the legacy exchange shape (pins, single-segment tracks, groups); routes are empty. */
    fun fromSpatialImport(import: SpatialImport, id: String = UUID.randomUUID().toString(), name: String = ""): GpxDocument =
        GpxDocument(
            id = id, name = name, waypoints = import.pins,
            tracks = import.tracks.map { it.toGpxTrack() }, groups = import.groups
        )

    private fun gpxPointXml(point: GpxPoint, tag: String): String = buildString {
        append("""<$tag lat="${point.lat}" lon="${point.lon}">""")
        point.altitudeM?.let { append("<ele>$it</ele>") }
        point.atUtc?.let { append("<time>${Instant.ofEpochMilli(it)}</time>") }
        if (point.name.isNotEmpty()) append("<name>${SpatialExchangeCodec.xml(point.name)}</name>")
        if (point.description.isNotEmpty()) append("<desc>${SpatialExchangeCodec.xml(point.description)}</desc>")
        point.hdopM?.let { append("<hdop>$it</hdop>") }
        if (point.courseDeg != null || point.speedMps != null) {
            append("<extensions>")
            point.courseDeg?.let { append("<hd:course>$it</hd:course>") }
            point.speedMps?.let { append("<hd:speed>$it</hd:speed>") }
            append("</extensions>")
        }
        append("</$tag>")
    }

    private fun gpxPoint(element: Element): GpxPoint {
        val lat = element.getAttribute("lat").toDouble()
        val lon = element.getAttribute("lon").toDouble()
        GeoCoordinate(lat, lon)
        val altitude = element.gpxChildText("ele")?.toDouble()
        require(altitude == null || altitude.isFinite())
        val time = element.gpxChildText("time")?.let { Instant.parse(it).toEpochMilli() }
        require(time == null || time >= 0)
        val hdop = element.gpxChildText("hdop")?.toDouble()
        require(hdop == null || (hdop.isFinite() && hdop >= 0.0))
        // Bare <course>/<speed> is the shape GpxLogger writes; export
        // writes <hd:course>/<hd:speed> under <extensions> instead.
        val course = element.gpxChildText("course")?.toDouble()
            ?: element.gpxExtensionValue("course")?.toDouble()
        require(course == null || (course.isFinite() && course in 0.0..<360.0))
        val speed = element.gpxChildText("speed")?.toDouble()
            ?: element.gpxExtensionValue("speed")?.toDouble()
        require(speed == null || (speed.isFinite() && speed >= 0.0))
        return GpxPoint(
            lat, lon, altitude, time,
            element.gpxChildText("name") ?: "",
            element.gpxChildText("desc") ?: "",
            hdop, course, speed
        )
    }

    private fun Element.gpxChildren(name: String): List<Element> = (0 until childNodes.length).mapNotNull { index ->
        (childNodes.item(index) as? Element)?.takeIf { it.localName == name && it.namespaceURI == SpatialExchangeCodec.GPX_NS }
    }

    private fun Element.gpxChildText(name: String): String? = gpxChildren(name).singleOrNull()?.textContent

    private fun Element.gpxExtensionValue(name: String): String? {
        val elements = gpxChildren("extensions").singleOrNull()?.getElementsByTagNameNS(SpatialExchangeCodec.HD_NS, name)
            ?: return null
        require(elements.length <= 1)
        return elements.item(0)?.textContent
    }
}
