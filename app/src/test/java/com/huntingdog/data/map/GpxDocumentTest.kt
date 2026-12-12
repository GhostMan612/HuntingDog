// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.map

import com.huntingdog.data.vault.*
import org.junit.Assert.*
import org.junit.Test

class GpxDocumentTest {
    private fun pin(id: String = "pin", type: PinType = PinType.CAMP, visibility: PinVisibility = PinVisibility.EXPORTABLE) =
        VaultPin(id, type, "Café <&\"'>", 45.0, -93.0, 120.0, 270.0, visibility,
            trapCheckIntervalHours = 24, lastCheckedUtc = 1, notes = "A&B <tag>", createdAtUtc = 1, updatedAtUtc = 2)
    private fun point(lat: Double, lon: Double, atUtc: Long? = null) = GpxPoint(lat, lon, 100.0, atUtc)
    private fun group() = PinGroupPolicy.forStorage(PinGroup("group-1", "North Stand", "Opening-week stand set",
        listOf("stand", "2026"), PinVisibility.EXPORTABLE, createdAtUtc = 1, updatedAtUtc = 2))
    private fun route() = GpxRoute("route-1", "Approach", "Walk-in line",
        listOf(point(45.0, -93.0, 1), point(45.01, -93.0, 2), point(45.02, -93.0, 3)),
        PinVisibility.EXPORTABLE, createdAtUtc = 1, updatedAtUtc = 2)
    private fun track() = GpxTrack("track-1", "Morning loop", "",
        listOf(
            GpxTrackSegment(listOf(point(45.0, -93.0, 1), point(45.01, -93.0, 2))),
            GpxTrackSegment(listOf(point(45.02, -93.01, 3), point(45.03, -93.01, 4), point(45.04, -93.02, 5)))
        ), PinVisibility.EXPORTABLE, createdAtUtc = 1, updatedAtUtc = 2)
    private fun doc(): GpxDocument {
        val grouped = pin("grouped").also { it.groupId = "group-1" }
        return GpxDocument("doc-1", "Hunt 2026-12-08", "Opening day", createdAtUtc = 1,
            waypoints = listOf(grouped, pin("plain")), routes = listOf(route()), tracks = listOf(track()), groups = listOf(group()))
    }

    @Test fun documentRoundTrip() {
        val original = doc()
        val parsed = GpxDocumentCodec.import(GpxDocumentCodec.export(original))
        assertEquals(original, parsed)
        assertEquals("group-1", parsed.waypoints.single { it.id == "grouped" }.groupId)
        assertNull(parsed.waypoints.single { it.id == "plain" }.groupId)
        assertEquals(2, parsed.tracks.single().segments.size)
        assertEquals(5, parsed.tracks.single().points.size)
    }

    @Test fun documentRoundTripWithPrivateVaultUnlock() {
        val privateDoc = doc().copy(
            waypoints = listOf(pin("secret", PinType.SECRET_FISHING_SPOT, PinVisibility.PRIVATE_VAULT)),
            routes = listOf(route().copy(visibility = PinVisibility.PRIVATE_VAULT)),
            tracks = listOf(track().copy(visibility = PinVisibility.PRIVATE_VAULT)),
            groups = listOf(group().copy(visibility = PinVisibility.PRIVATE_VAULT))
        )
        val locked = GpxDocumentCodec.import(GpxDocumentCodec.export(privateDoc))
        assertTrue(locked.waypoints.isEmpty() && locked.routes.isEmpty() && locked.tracks.isEmpty() && locked.groups.isEmpty())
        assertEquals(privateDoc, GpxDocumentCodec.import(GpxDocumentCodec.export(privateDoc, true)))
    }

    @Test fun externalMultiSegmentTrackAndRouteImport() {
        val xml = """<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1"><metadata><name>External</name></metadata>""" +
            """<wpt lat="45" lon="-93"><name>Local</name></wpt>""" +
            """<rte><name>Plan</name><rtept lat="45" lon="-93"/><rtept lat="46" lon="-93"/></rte>""" +
            """<trk><name>Walk</name><trkseg><trkpt lat="45" lon="-93"/><trkpt lat="45.01" lon="-93"/></trkseg>""" +
            """<trkseg><trkpt lat="45.02" lon="-93"/><trkpt lat="45.03" lon="-93"/></trkseg></trk></gpx>"""
        val parsed = GpxDocumentCodec.import(xml)
        assertEquals("External", parsed.name)
        assertEquals(PinVisibility.PRIVATE_VAULT, parsed.waypoints.single().visibility)
        assertEquals(PinType.TRAIL_MARKER, parsed.waypoints.single().type)
        assertEquals("Local", parsed.waypoints.single().title)
        assertEquals("Plan", parsed.routes.single().name)
        assertEquals(2, parsed.routes.single().points.size)
        assertEquals(PinVisibility.PRIVATE_VAULT, parsed.routes.single().visibility)
        assertEquals("Walk", parsed.tracks.single().name)
        assertEquals(2, parsed.tracks.single().segments.size)
        assertEquals(4, parsed.tracks.single().points.size)
    }

    @Test fun gpxLoggerShapedFileRoundTrips() {
        // The shape GpxLogger writes: metadata, one <trk>, bare <hdop> /
        // <course> / <speed> per point (not GPX 1.1 point elements).
        val xml = """<gpx version="1.1" creator="HuntingDog - GPX writer adapted from 2maps-and (MIT, https://github.com/mikhail-angelov/2maps-and)" xmlns="http://www.topografix.com/GPX/1/1" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd">""" +
            """<metadata><name>track_20261208_060000.gpx</name></metadata><trk><name>Location Track</name><trkseg>""" +
            """<trkpt lat="45.0" lon="-93.0"><ele>100.0</ele><time>2026-12-08T06:00:00Z</time><hdop>5.0</hdop><course>90.0</course><speed>1.5</speed></trkpt>""" +
            """<trkpt lat="45.01" lon="-93.0"><ele>101.0</ele><time>2026-12-08T06:01:00Z</time><hdop>4.0</hdop><course>91.0</course><speed>1.6</speed></trkpt>""" +
            """</trkseg></trk></gpx>"""
        val parsed = GpxDocumentCodec.import(xml)
        val points = parsed.tracks.single().points
        assertEquals(5.0, points[0].hdopM)
        assertEquals(90.0, points[0].courseDeg)
        assertEquals(1.5, points[0].speedMps)
        assertEquals(4.0, points[1].hdopM)
        // Export writes course/speed under <extensions>; import reads both shapes.
        // The track is PRIVATE_VAULT (external-import default), so the
        // re-export needs the explicit unlock or it is filtered out.
        val reparsed = GpxDocumentCodec.import(GpxDocumentCodec.export(parsed, true))
        assertEquals(points, reparsed.tracks.single().points)
    }

    @Test fun crudOperations() {
        var doc = GpxDocument("doc")
        doc = doc.addWaypoint(pin("w1"))
        doc = doc.addGroup(group())
        doc = doc.addWaypoint(pin("w2").also { it.groupId = "group-1" })
        doc = doc.updateWaypoint(pin("w1").copy(title = "Renamed"))
        assertEquals("Renamed", doc.findWaypoint("w1")?.title)
        doc = doc.addRoute(route())
        doc = doc.addRoutePoint("route-1", point(45.03, -93.0, 4))
        assertEquals(4, doc.findRoute("route-1")?.points?.size)
        doc = doc.removeRoutePoint("route-1", 0)
        assertEquals(3, doc.findRoute("route-1")?.points?.size)
        doc = doc.addTrack(track())
        doc = doc.addTrackSegment("track-1", GpxTrackSegment(listOf(point(45.05, -93.02, 6))))
        assertEquals(3, doc.findTrack("track-1")?.segments?.size)
        doc = doc.replaceTrackSegment("track-1", 2, GpxTrackSegment(listOf(point(45.05, -93.02, 6), point(45.06, -93.02, 7))))
        assertEquals(7, doc.findTrack("track-1")?.points?.size)
        doc = doc.removeTrackSegment("track-1", 2)
        assertEquals(2, doc.findTrack("track-1")?.segments?.size)
        doc = doc.deleteGroup("group-1")
        assertTrue(doc.groups.isEmpty())
        assertNull(doc.findWaypoint("w2")?.groupId)
        doc = doc.deleteRoute("route-1").deleteTrack("track-1").deleteWaypoint("w1").deleteWaypoint("w2")
        assertTrue(doc.routes.isEmpty() && doc.tracks.isEmpty() && doc.waypoints.isEmpty())
        val withOne = doc.addWaypoint(pin("w1"))
        assertThrows(IllegalArgumentException::class.java) { withOne.addWaypoint(pin("w1")) }
        assertThrows(IllegalArgumentException::class.java) { withOne.updateWaypoint(pin("missing")) }
        assertThrows(IllegalArgumentException::class.java) { withOne.deleteTrack("missing") }
        assertThrows(IllegalArgumentException::class.java) { withOne.addTrackSegment("missing", GpxTrackSegment()) }
        assertThrows(IllegalArgumentException::class.java) { withOne.removeTrackSegment("track-1", 0) }
    }

    @Test fun pointIndexByDistance() {
        val track = GpxTrack("t", "North", segments = listOf(
            GpxTrackSegment(listOf(point(45.0, -93.0), point(45.01, -93.0), point(45.02, -93.0), point(45.03, -93.0)))
        ))
        val doc = GpxDocument("doc", tracks = listOf(track))
        assertEquals(0, doc.pointIndexByDistance("t", 0.0))
        assertEquals(0, doc.pointIndexByDistance("t", -5.0))
        assertEquals(1, doc.pointIndexByDistance("t", 1000.0))
        assertEquals(2, doc.pointIndexByDistance("t", 2223.0))
        assertEquals(3, doc.pointIndexByDistance("t", 5000.0))
        assertThrows(IllegalArgumentException::class.java) { doc.pointIndexByDistance("missing", 100.0) }
    }

    @Test fun pointIndexByDistanceSkipsSegmentBreaks() {
        // Two 2-point segments, 0.01 deg apart within each: legs total
        // 2 x 1111.95 m. If the break counted as a leg, 1500 m would land
        // on index 2; with the break skipped it lands on index 3.
        val track = GpxTrack("t", "Split", segments = listOf(
            GpxTrackSegment(listOf(point(45.0, -93.0), point(45.01, -93.0))),
            GpxTrackSegment(listOf(point(45.02, -93.0), point(45.03, -93.0)))
        ))
        val doc = GpxDocument("doc", tracks = listOf(track))
        assertEquals(1, doc.pointIndexByDistance("t", 1000.0))
        assertEquals(3, doc.pointIndexByDistance("t", 1500.0))
        assertEquals(3, doc.pointIndexByDistance("t", 5000.0))
    }

    @Test fun routeProcessingAndNearestPoint() {
        val route = GpxRoute("r", "Legs", points = listOf(point(45.0, -93.0), point(46.0, -93.0), point(46.0, -92.0)))
        val distances = route.cumulativeDistancesMeters()
        assertEquals(0.0, distances[0], 0.0)
        assertEquals(111194.93, distances[1], 1.0)
        assertEquals(188436.91, distances[2], 1.0)
        assertEquals(188436.91, route.distanceMeters(), 1.0)
        val processed = route.processPoints()
        assertEquals(0.0, processed[0].bearingToNextDeg!!, 0.01)
        assertEquals(89.64, processed[1].bearingToNextDeg!!, 0.01)
        assertNull(processed[2].bearingToNextDeg)
        assertEquals(0, route.nearestPointIndex(45.0, -93.0))
        assertEquals(2, route.nearestPointIndex(46.0, -92.0))
        assertNull(GpxRoute("empty", "Empty").nearestPointIndex(45.0, -93.0))
    }

    @Test fun mergedAndGeneralTrack() {
        val doc = doc()
        assertEquals(1, doc.generalTrack()?.segments?.size)
        assertEquals(5, doc.generalTrack()?.points?.size)
        assertEquals(2, doc.findTrack("track-1")?.segments?.size)
        assertEquals(5, doc.findTrack("track-1")?.merged()?.points?.size)
        assertNull(GpxDocument("empty").generalTrack())
    }

    @Test fun breadcrumbTrackConversions() {
        val original = BreadcrumbTrack("t", "Trail",
            listOf(TrackPoint(45.0, -93.0, 100.0, 1), TrackPoint(45.01, -93.1, 110.0, 2)),
            1, 2, PinVisibility.EXPORTABLE)
        val asGpx = original.toGpxTrack()
        assertEquals(1, asGpx.segments.size)
        assertEquals(1L, asGpx.createdAtUtc)
        assertEquals(2L, asGpx.updatedAtUtc)
        assertEquals(original, asGpx.toBreadcrumbTrack())
        assertThrows(IllegalArgumentException::class.java) {
            GpxTrack("one", "One", segments = listOf(GpxTrackSegment(listOf(point(45.0, -93.0))))).toBreadcrumbTrack()
        }
    }

    @Test fun spatialImportInterop() {
        // The legacy GPX path is group-unaware and single-segment: a
        // document with ungrouped pins and one single-segment track
        // survives it; groups and multi-segment shape need the document
        // codec instead (documentRoundTrip covers that).
        val single = track().copy(segments = listOf(GpxTrackSegment(track().points)))
        val original = doc().copy(tracks = listOf(single), groups = emptyList(),
            waypoints = listOf(pin("plain")))
        val legacy = SpatialExchangeCodec.importGpx(
            SpatialExchangeCodec.exportGpx(original.toSpatialImport().pins, tracks = original.toSpatialImport().tracks))
        val back = GpxDocumentCodec.fromSpatialImport(legacy, id = "doc-1")
        assertEquals(original.waypoints, back.waypoints)
        assertEquals(original.tracks.map { it.toBreadcrumbTrack() }, back.tracks.map { it.toBreadcrumbTrack() })
        assertTrue(back.groups.isEmpty() && back.routes.isEmpty())
    }

    @Test fun validationRejectsBadDocuments() {
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentPolicy.forStorage(doc().copy(tracks = listOf(track(), track())))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentPolicy.forStorage(doc().copy(waypoints = listOf(pin("w").also { it.groupId = "missing" })))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentPolicy.forStorage(GpxDocument("d", tracks = listOf(GpxTrack("t", "Empty"))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentPolicy.forStorage(GpxDocument("d",
                tracks = listOf(GpxTrack("t", "One", segments = listOf(GpxTrackSegment(listOf(point(45.0, -93.0))))))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentPolicy.forStorage(GpxDocument("d",
                routes = listOf(GpxRoute("r", "One", points = listOf(point(45.0, -93.0))))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentPolicy.forStorage(GpxDocument("d",
                tracks = listOf(track().copy(segments = listOf(GpxTrackSegment(listOf(point(91.0, -93.0), point(45.0, -93.0))))))))
        }
        assertThrows(IllegalArgumentException::class.java) { GpxDocumentCodec.export(doc().copy(tracks = listOf(track(), track()))) }
    }

    @Test fun rejectsBadXml() {
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentCodec.import("""<!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///secret">]><gpx/>""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentCodec.import("""<gpx xmlns="http://example.invalid" version="1.1"/>""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentCodec.import("""<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.0"/>""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            GpxDocumentCodec.import("x".repeat(SpatialExchangeCodec.MAX_BYTES + 1))
        }
    }

    @Test fun externalWaypointDefaultsPrivate() {
        val xml = """<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1"><wpt lat="45" lon="-93"><name>Local</name></wpt></gpx>"""
        val parsed = GpxDocumentCodec.import(xml)
        assertEquals(PinVisibility.PRIVATE_VAULT, parsed.waypoints.single().visibility)
        assertEquals(PinType.TRAIL_MARKER, parsed.waypoints.single().type)
    }

    @Test fun danglingGroupIdIsDroppedOnImport() {
        // A file naming a group it does not carry leaves the waypoint
        // ungrouped instead of failing the whole import; forStorage
        // stays strict for programmatically built documents.
        val xml = """<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1">""" +
            """<wpt lat="45" lon="-93"><name>Local</name><extensions xmlns:hd="urn:huntingdog:spatial:1"><hd:groupId>ghost</hd:groupId></extensions></wpt></gpx>"""
        val parsed = GpxDocumentCodec.import(xml)
        assertNull(parsed.waypoints.single().groupId)
    }
}
