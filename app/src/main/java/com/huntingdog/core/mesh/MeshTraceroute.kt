// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import com.huntingdog.core.map.GeoCoordinate

/**
 * Mesh traceroute overlay (REA pass 2, pattern 1D — Meshtastic, GPL-3.0, ideas-only).
 *
 * Fresh HuntingDog reimplementation from the described behavior only: a
 * traceroute's forward and return routes are drawn on the mesh map, and the
 * host reports how many of the named hops could actually be placed — never
 * more hops than can be rendered. No Meshtastic source was read or copied;
 * the pattern (route overlay + honest placeable-hop count) is the only thing
 * taken, per the pass-2 verdict (GPL-3.0 vs MIT HuntingDog).
 *
 * A hop is placeable only when HuntingDog already knows a position for that
 * node id — the own fix, a last-heard mesh position, or a vault pin. A route
 * through nodes never heard from still reports honestly: the unplaced hops
 * are counted, named in the resolution, and drawn as gaps between the hops
 * that could be placed — never invented, never silently dropped from the
 * count.
 *
 * Pure Kotlin: no Android, no MapLibre, no transport. The overlay is
 * rendered from [TracerouteGeoJson]; the trace itself is supplied by a
 * future mesh diagnostic — no traceroute packet exists on
 * [AndroidMeshTransport] yet (see the PR body).
 */

/** Which leg of a traceroute a hop belongs to. */
enum class TracerouteLeg {
    FORWARD,
    RETURN;

    /** Lowercase name used in GeoJSON properties and layer filters. */
    val geoJsonName: String get() = name.lowercase()
}

/** One hop named by a traceroute leg, in trace order. */
data class TracerouteHop(
    /** Mesh node id as named by the trace (peer id / node number string). */
    val nodeId: String,
    /** Signal-to-noise ratio in dB reported for this hop, when the radio supplied one. */
    val snrDb: Double? = null,
    /** Received signal strength in dBm reported for this hop, when the radio supplied one. */
    val rssiDbm: Int? = null
) {
    init {
        require(nodeId.isNotBlank()) { "Traceroute hop nodeId must not be blank" }
    }
}

/** A completed hop-by-hop route trace over the mesh. */
data class MeshTraceroute(
    /**
     * Forward route in trace order: [route] first element is the origin,
     * last is the destination. Must name at least one hop.
     */
    val route: List<TracerouteHop>,
    /** Return route in trace order (destination back to origin), when the trace captured one. */
    val returnRoute: List<TracerouteHop> = emptyList(),
    val startedAtMillis: Long,
    val completedAtMillis: Long? = null
) {
    init {
        require(route.isNotEmpty()) { "Traceroute route must name at least one hop" }
    }

    /** Every hop the trace named, forward leg then return leg. */
    val namedHops: List<TracerouteHop> get() = route + returnRoute
}

/** Where a known mesh-node position came from. */
enum class MeshNodePositionSource {
    /** This device's own current fix. */
    SELF,
    /** Last position heard for the node over the mesh. */
    LAST_HEARD,
    /** A vault pin the user placed for the node. */
    VAULT_PIN
}

/** A known position for one mesh node. */
data class MeshNodePosition(
    val nodeId: String,
    val coordinate: GeoCoordinate,
    val lastSeenMillis: Long,
    val source: MeshNodePositionSource
) {
    init {
        require(nodeId.isNotBlank()) { "Mesh node position nodeId must not be blank" }
    }
}

/** A hop that could actually be placed on the map. */
data class PlacedHop(
    /** Index of the hop within its leg (0-based, trace order). */
    val hopIndex: Int,
    val leg: TracerouteLeg,
    val hop: TracerouteHop,
    val position: MeshNodePosition
)

/** A hop the trace named but no known position exists for. Never drawn, always counted. */
data class UnplacedHop(
    val hopIndex: Int,
    val leg: TracerouteLeg,
    val hop: TracerouteHop
)

/**
 * One drawable segment between two consecutively placed hops of the same leg.
 * When [unplacedHopsBetween] is greater than zero the straight line between
 * the endpoints is an interpolation across unplaced hops, not the true path —
 * renderers must be able to show that (see [TracerouteGeoJson]).
 */
data class TracerouteSegment(
    val from: PlacedHop,
    val to: PlacedHop,
    val unplacedHopsBetween: Int
) {
    init {
        require(from.leg == to.leg) { "A traceroute segment stays within one leg" }
        require(to.hopIndex > from.hopIndex) { "Segment endpoints must be in trace order" }
        require(unplacedHopsBetween == to.hopIndex - from.hopIndex - 1) {
            "unplacedHopsBetween must equal the hop-index gap minus one"
        }
    }

    val hasGap: Boolean get() = unplacedHopsBetween > 0
}

/**
 * Honest resolution of a traceroute against known node positions.
 *
 * The count rule is the whole point: [totalHops] counts every hop the trace
 * named, [placeableHops] counts only those actually placeable, and [summary]
 * reports both — "n of m hops mappable" — so a route through nodes never
 * heard from still reports honestly.
 */
data class TracerouteResolution(
    val traceroute: MeshTraceroute,
    val placed: List<PlacedHop>,
    val unplaced: List<UnplacedHop>
) {
    /** Every hop the trace named, both legs. */
    val totalHops: Int get() = traceroute.namedHops.size

    /** Hops with a known position — the only hops ever drawn. */
    val placeableHops: Int get() = placed.size

    /** "n of m hops mappable" — m is every hop named, n only those placeable. */
    val summary: String get() = "$placeableHops of $totalHops hops mappable"

    /** True when every named hop could be placed. */
    val isComplete: Boolean get() = placeableHops == totalHops

    /** True when any drawn segment skips over unplaced hops. */
    val hasGaps: Boolean get() =
        TracerouteLeg.entries.any { leg -> segmentsFor(leg).any { it.hasGap } }

    /** Placed hops of one leg, in trace order. */
    fun placedFor(leg: TracerouteLeg): List<PlacedHop> =
        placed.filter { it.leg == leg }.sortedBy { it.hopIndex }

    /** Unplaced hops of one leg, in trace order. */
    fun unplacedFor(leg: TracerouteLeg): List<UnplacedHop> =
        unplaced.filter { it.leg == leg }.sortedBy { it.hopIndex }

    /** "n of m hops mappable" for one leg. */
    fun summaryFor(leg: TracerouteLeg): String {
        val named = when (leg) {
            TracerouteLeg.FORWARD -> traceroute.route.size
            TracerouteLeg.RETURN -> traceroute.returnRoute.size
        }
        return "${placedFor(leg).size} of $named hops mappable"
    }

    /** Drawable segments for one leg: consecutive placed hops, gaps flagged. */
    fun segmentsFor(leg: TracerouteLeg): List<TracerouteSegment> {
        val hops = placedFor(leg)
        return hops.zipWithNext { from, to ->
            TracerouteSegment(from, to, to.hopIndex - from.hopIndex - 1)
        }
    }
}

/**
 * Resolves a traceroute into placeable hops. The shared selection helper:
 * every host that renders a trace counts "mappable hops" the same way.
 *
 * A hop is placed only when [positions] holds a position for its node id.
 * Unknown nodes are reported in [TracerouteResolution.unplaced] — their
 * positions are never guessed, interpolated into existence, or borrowed
 * from a neighbouring hop.
 */
object TracerouteOverlay {
    fun resolve(
        traceroute: MeshTraceroute,
        positions: Map<String, MeshNodePosition>
    ): TracerouteResolution {
        val placed = mutableListOf<PlacedHop>()
        val unplaced = mutableListOf<UnplacedHop>()
        fun resolveLeg(leg: TracerouteLeg, hops: List<TracerouteHop>) {
            hops.forEachIndexed { index, hop ->
                val position = positions[hop.nodeId]
                if (position != null) {
                    placed += PlacedHop(index, leg, hop, position)
                } else {
                    unplaced += UnplacedHop(index, leg, hop)
                }
            }
        }
        resolveLeg(TracerouteLeg.FORWARD, traceroute.route)
        resolveLeg(TracerouteLeg.RETURN, traceroute.returnRoute)
        return TracerouteResolution(traceroute, placed, unplaced)
    }
}
