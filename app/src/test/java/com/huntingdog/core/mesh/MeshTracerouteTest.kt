// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import com.huntingdog.core.map.GeoCoordinate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshTracerouteTest {

    private fun pos(nodeId: String, lat: Double, lon: Double) = MeshNodePosition(
        nodeId = nodeId,
        coordinate = GeoCoordinate(lat, lon),
        lastSeenMillis = 1_800_000_000_000L,
        source = MeshNodePositionSource.LAST_HEARD
    )

    private fun hop(nodeId: String) = TracerouteHop(nodeId)

    private val positions = mapOf(
        "node-a" to pos("node-a", 46.0, -94.5),
        "node-b" to pos("node-b", 46.1, -94.4),
        "node-c" to pos("node-c", 46.2, -94.3),
        "node-d" to pos("node-d", 46.3, -94.2)
    )

    @Test
    fun honestCountReportsPlacedOfNamed() {
        val trace = MeshTraceroute(
            route = listOf(hop("node-a"), hop("node-unknown-1"), hop("node-b"), hop("node-unknown-2"), hop("node-c")),
            startedAtMillis = 1_800_000_000_000L
        )
        val resolution = TracerouteOverlay.resolve(trace, positions)
        assertEquals(5, resolution.totalHops)
        assertEquals(3, resolution.placeableHops)
        assertEquals("3 of 5 hops mappable", resolution.summary)
        assertEquals("3 of 5 hops mappable", resolution.summaryFor(TracerouteLeg.FORWARD))
        assertFalse(resolution.isComplete)
        assertTrue(resolution.hasGaps)
    }

    @Test
    fun unknownNodesAreCountedNeverPlacedNeverInvented() {
        val trace = MeshTraceroute(
            route = listOf(hop("node-a"), hop("node-never-heard"), hop("node-b")),
            startedAtMillis = 1_800_000_000_000L
        )
        val resolution = TracerouteOverlay.resolve(trace, positions)
        assertEquals(listOf("node-never-heard"), resolution.unplaced.map { it.hop.nodeId })
        assertEquals(listOf("node-a", "node-b"), resolution.placed.map { it.hop.nodeId })
        // No placed hop claims the unknown node's position.
        assertTrue(resolution.placed.none { it.position.nodeId == "node-never-heard" })
        val geoJson = TracerouteGeoJson.build(resolution)
        assertFalse("unplaced node id must not appear in the payload", geoJson.contains("node-never-heard"))
    }

    @Test
    fun gapSegmentsFlagSkippedHops() {
        val trace = MeshTraceroute(
            route = listOf(hop("node-a"), hop("ghost-1"), hop("ghost-2"), hop("node-b")),
            startedAtMillis = 1_800_000_000_000L
        )
        val resolution = TracerouteOverlay.resolve(trace, positions)
        val segments = resolution.segmentsFor(TracerouteLeg.FORWARD)
        assertEquals(1, segments.size)
        assertEquals(2, segments[0].unplacedHopsBetween)
        assertTrue(segments[0].hasGap)
        val geoJson = TracerouteGeoJson.build(resolution)
        assertTrue(geoJson.contains("\"hasGap\":true"))
        assertTrue(geoJson.contains("\"gapAfter\":2"))
    }

    @Test
    fun adjacentPlacedHopsHaveNoGap() {
        val trace = MeshTraceroute(
            route = listOf(hop("node-a"), hop("node-b"), hop("node-c")),
            startedAtMillis = 1_800_000_000_000L
        )
        val resolution = TracerouteOverlay.resolve(trace, positions)
        assertTrue(resolution.isComplete)
        assertFalse(resolution.hasGaps)
        assertEquals("3 of 3 hops mappable", resolution.summary)
        val segments = resolution.segmentsFor(TracerouteLeg.FORWARD)
        assertEquals(2, segments.size)
        assertTrue(segments.all { it.unplacedHopsBetween == 0 && !it.hasGap })
    }

    @Test
    fun returnLegCountsSeparately() {
        val trace = MeshTraceroute(
            route = listOf(hop("node-a"), hop("node-b")),
            returnRoute = listOf(hop("node-b"), hop("ghost-9"), hop("node-a")),
            startedAtMillis = 1_800_000_000_000L
        )
        val resolution = TracerouteOverlay.resolve(trace, positions)
        assertEquals(5, resolution.totalHops)
        assertEquals(4, resolution.placeableHops)
        assertEquals("4 of 5 hops mappable", resolution.summary)
        assertEquals("2 of 2 hops mappable", resolution.summaryFor(TracerouteLeg.FORWARD))
        assertEquals("2 of 3 hops mappable", resolution.summaryFor(TracerouteLeg.RETURN))
        assertEquals(1, resolution.segmentsFor(TracerouteLeg.RETURN).size)
        assertTrue(resolution.segmentsFor(TracerouteLeg.RETURN)[0].hasGap)
    }

    @Test
    fun sameNodeTwicePlacesBothHops() {
        // A route can revisit a node (e.g. return leg through the origin).
        val trace = MeshTraceroute(
            route = listOf(hop("node-a"), hop("node-b"), hop("node-a")),
            startedAtMillis = 1_800_000_000_000L
        )
        val resolution = TracerouteOverlay.resolve(trace, positions)
        assertEquals(3, resolution.placeableHops)
        assertEquals(listOf(0, 1, 2), resolution.placed.map { it.hopIndex })
        assertEquals(2, resolution.segmentsFor(TracerouteLeg.FORWARD).size)
    }

    @Test
    fun emptyRouteIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MeshTraceroute(route = emptyList(), startedAtMillis = 1_800_000_000_000L)
        }
    }

    @Test
    fun blankNodeIdIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { TracerouteHop("  ") }
        assertThrows(IllegalArgumentException::class.java) {
            MeshNodePosition(" ", GeoCoordinate(46.0, -94.5), 1_800_000_000_000L, MeshNodePositionSource.SELF)
        }
    }

    @Test
    fun geoJsonEmitsLonLatLineAndHopPoints() {
        val trace = MeshTraceroute(
            route = listOf(
                TracerouteHop("node-a", snrDb = 7.5, rssiDbm = -80),
                hop("node-b")
            ),
            startedAtMillis = 1_800_000_000_000L
        )
        val geoJson = TracerouteGeoJson.build(TracerouteOverlay.resolve(trace, positions))
        assertTrue(geoJson.startsWith("{\"type\":\"FeatureCollection\""))
        // GeoJSON coordinate order is [lon, lat].
        assertTrue(geoJson.contains("\"coordinates\":[[-94.5,46],[-94.4,46.1]]"))
        assertTrue(geoJson.contains("\"type\":\"LineString\""))
        assertTrue(geoJson.contains("\"nodeId\":\"node-a\""))
        assertTrue(geoJson.contains("\"hopIndex\":0"))
        assertTrue(geoJson.contains("\"snrDb\":7.5"))
        assertTrue(geoJson.contains("\"rssiDbm\":-80"))
        assertTrue(geoJson.contains("\"leg\":\"forward\""))
    }

    @Test
    fun singlePlacedHopProducesPointsOnlyNoLine() {
        val trace = MeshTraceroute(route = listOf(hop("node-a"), hop("ghost-1")), startedAtMillis = 1_800_000_000_000L)
        val geoJson = TracerouteGeoJson.build(TracerouteOverlay.resolve(trace, positions))
        assertFalse(geoJson.contains("LineString"))
        assertTrue(geoJson.contains("\"type\":\"Point\""))
        assertTrue(geoJson.contains("\"nodeId\":\"node-a\""))
    }

    @Test
    fun nothingPlaceableProducesEmptyCollection() {
        val trace = MeshTraceroute(
            route = listOf(hop("ghost-1"), hop("ghost-2")),
            startedAtMillis = 1_800_000_000_000L
        )
        val resolution = TracerouteOverlay.resolve(trace, positions)
        assertEquals(0, resolution.placeableHops)
        assertEquals("0 of 2 hops mappable", resolution.summary)
        assertEquals("{\"type\":\"FeatureCollection\",\"features\":[]}", TracerouteGeoJson.build(resolution))
    }

    @Test
    fun nightModeUsesNightColour() {
        val trace = MeshTraceroute(route = listOf(hop("node-a"), hop("node-b")), startedAtMillis = 1_800_000_000_000L)
        val resolution = TracerouteOverlay.resolve(trace, positions)
        assertTrue(TracerouteGeoJson.build(resolution, night = false).contains(TracerouteGeoJson.FORWARD_COLOR_DAY))
        assertTrue(TracerouteGeoJson.build(resolution, night = true).contains(TracerouteGeoJson.NIGHT_COLOR))
        assertFalse(TracerouteGeoJson.build(resolution, night = true).contains(TracerouteGeoJson.FORWARD_COLOR_DAY))
    }

    @Test
    fun segmentRejectsCrossLegAndOutOfOrderEndpoints() {
        val placedA = PlacedHop(0, TracerouteLeg.FORWARD, hop("node-a"), positions.getValue("node-a"))
        val placedB = PlacedHop(1, TracerouteLeg.FORWARD, hop("node-b"), positions.getValue("node-b"))
        val placedReturn = PlacedHop(0, TracerouteLeg.RETURN, hop("node-a"), positions.getValue("node-a"))
        assertThrows(IllegalArgumentException::class.java) { TracerouteSegment(placedA, placedReturn, 0) }
        assertThrows(IllegalArgumentException::class.java) { TracerouteSegment(placedB, placedA, 0) }
        assertThrows(IllegalArgumentException::class.java) { TracerouteSegment(placedA, placedB, 1) }
    }
}
