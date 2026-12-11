// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.map

import com.huntingdog.data.vault.*
import org.junit.Assert.*
import org.junit.Test

class SpatialExchangeCodecTest {
    private fun pin(type: PinType = PinType.CAMP, visibility: PinVisibility = PinVisibility.EXPORTABLE) =
        VaultPin("pin", type, "Café <&\"'>", 45.0, -93.0, 120.0, 270.0, visibility,
            trapCheckIntervalHours = 24, lastCheckedUtc = 1, notes = "A&B <tag>", createdAtUtc = 1, updatedAtUtc = 2)
    private fun track(visibility: PinVisibility = PinVisibility.EXPORTABLE) =
        BreadcrumbTrack("track", "Trail <&>", listOf(TrackPoint(45.0, -93.0, 100.0, 1), TrackPoint(45.1, -93.1, 110.0, 2)),
            1, 2, visibility)
    @Test fun kmlRoundTripPinsTracksAndGroups() {
        val group = PinGroupPolicy.forStorage(PinGroup("group-1", "North Stand", "Opening-week stand set",
            listOf("stand", "2026"), PinVisibility.EXPORTABLE, createdAtUtc = 1, updatedAtUtc = 2))
        val grouped = pin().copy(id = "grouped").also { it.groupId = "group-1" }
        val ungrouped = pin().copy(id = "plain")
        val parsed = SpatialExchangeCodec.importKml(
            SpatialExchangeCodec.exportKml(listOf(grouped, ungrouped), tracks = listOf(track()), groups = listOf(group)))
        assertEquals(listOf(group), parsed.groups)
        assertEquals(listOf(grouped, ungrouped).sortedBy { it.id }, parsed.pins.sortedBy { it.id })
        assertEquals(listOf(track()), parsed.tracks)
    }
    @Test fun kmlGroupVisibilityCapsItsPins() {
        val privateGroup = PinGroupPolicy.forStorage(PinGroup("g-private", "Private",
            visibility = PinVisibility.PRIVATE_VAULT, createdAtUtc = 1, updatedAtUtc = 1))
        val sharedPin = pin().copy(id = "shared", visibility = PinVisibility.EXPORTABLE).also { it.groupId = "g-private" }
        val locked = SpatialExchangeCodec.importKml(SpatialExchangeCodec.exportKml(listOf(sharedPin), groups = listOf(privateGroup)))
        assertTrue(locked.pins.isEmpty()); assertTrue(locked.groups.isEmpty())
        val unlocked = SpatialExchangeCodec.importKml(
            SpatialExchangeCodec.exportKml(listOf(sharedPin), true, groups = listOf(privateGroup)))
        assertEquals(listOf(sharedPin), unlocked.pins); assertEquals(listOf(privateGroup), unlocked.groups)
    }
    @Test fun kmlExternalImportDefaultsPrivate() {
        val xml = """<kml xmlns="http://www.opengis.net/kml/2.2"><Document><Folder><name>Stands</name><Placemark><name>Local</name><Point><coordinates>-93,45</coordinates></Point></Placemark></Folder></Document></kml>"""
        val parsed = SpatialExchangeCodec.importKml(xml)
        assertEquals(PinVisibility.PRIVATE_VAULT, parsed.pins.single().visibility)
        assertEquals("Stands", parsed.groups.single().name)
        assertEquals(PinVisibility.PRIVATE_VAULT, parsed.groups.single().visibility)
        assertEquals(parsed.groups.single().id, parsed.pins.single().groupId)
    }
    @Test fun kmlRejectsEntitiesAndWrongNamespace() {
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importKml("""<!DOCTYPE kml [<!ENTITY x SYSTEM "file:///secret">]><kml/>""") }
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importKml("""<kml xmlns="http://example.invalid"><Document/></kml>""") }
    }
    @Test fun geoJsonRoundTripPinsAndTracks() {
        val parsed = SpatialExchangeCodec.importGeoJson(SpatialExchangeCodec.exportGeoJson(listOf(pin()), tracks = listOf(track())))
        assertEquals(listOf(pin()), parsed.pins); assertEquals(listOf(track()), parsed.tracks)
    }
    @Test fun gpxRoundTripPinsAndTracks() {
        val parsed = SpatialExchangeCodec.importGpx(SpatialExchangeCodec.exportGpx(listOf(pin()), tracks = listOf(track())))
        assertEquals(listOf(pin()), parsed.pins); assertEquals(listOf(track()), parsed.tracks)
    }
    @Test fun xmlSpecialCharactersAreEscaped() {
        val xml = SpatialExchangeCodec.exportGpx(listOf(pin()))
        assertTrue(xml.contains("Café &lt;&amp;&quot;&apos;&gt;"))
        assertFalse(xml.contains("<tag>"))
    }
    @Test fun everySecretAndPrivateVisibilityIsExcludedByDefault() {
        for (type in PinType.entries) for (visibility in PinVisibility.entries) {
            val pins = listOf(pin(type, visibility))
            val expected = if (type == PinType.SECRET_FISHING_SPOT || visibility == PinVisibility.PRIVATE_VAULT) 0 else 1
            assertEquals(expected, SpatialExchangeCodec.importGpx(SpatialExchangeCodec.exportGpx(pins)).pins.size)
            assertEquals(expected, SpatialExchangeCodec.importGeoJson(SpatialExchangeCodec.exportGeoJson(pins)).pins.size)
            assertEquals(expected, SpatialExchangeCodec.importKml(SpatialExchangeCodec.exportKml(pins)).pins.size)
        }
    }
    @Test fun explicitLocalUnlockDoesNotUnlockMesh() {
        val secret = pin(PinType.SECRET_FISHING_SPOT, PinVisibility.PRIVATE_VAULT)
        assertEquals(1, SpatialExchangeCodec.importGeoJson(SpatialExchangeCodec.exportGeoJson(listOf(secret), true)).pins.size)
        assertEquals(1, SpatialExchangeCodec.importGpx(SpatialExchangeCodec.exportGpx(listOf(secret), true)).pins.size)
        assertTrue(VaultPolicy.meshExport(listOf(secret)).isEmpty())
    }
    @Test fun privateTracksRequireExplicitUnlock() {
        val track = track(PinVisibility.PRIVATE_VAULT)
        assertTrue(SpatialExchangeCodec.importGpx(SpatialExchangeCodec.exportGpx(emptyList(), tracks = listOf(track))).tracks.isEmpty())
        assertTrue(SpatialExchangeCodec.importGeoJson(SpatialExchangeCodec.exportGeoJson(emptyList(), tracks = listOf(track))).tracks.isEmpty())
        assertEquals(listOf(track), SpatialExchangeCodec.importGpx(SpatialExchangeCodec.exportGpx(emptyList(), true, listOf(track))).tracks)
    }
    @Test fun serializationIsDeterministic() {
        val a = pin().copy(id = "a"); val b = pin().copy(id = "b")
        assertEquals(SpatialExchangeCodec.exportGpx(listOf(a, b)), SpatialExchangeCodec.exportGpx(listOf(b, a)))
        assertEquals(SpatialExchangeCodec.exportGeoJson(listOf(a, b)), SpatialExchangeCodec.exportGeoJson(listOf(b, a)))
        assertEquals(SpatialExchangeCodec.exportKml(listOf(a, b)), SpatialExchangeCodec.exportKml(listOf(b, a)))
    }
    @Test fun malformedCoordinatesAreRejected() {
        for (lat in listOf(Double.NaN, Double.POSITIVE_INFINITY, -91.0, 91.0)) {
            assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.exportGpx(listOf(pin().copy(lat = lat))) }
            assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.exportGeoJson(listOf(pin().copy(lat = lat))) }
        }
        for (lat in listOf("NaN", "Infinity", "91")) {
            assertThrows(Exception::class.java) {
                SpatialExchangeCodec.importGpx("""<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1"><wpt lat="$lat" lon="0"/></gpx>""")
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.importGeoJson("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[181,0]}}]}""")
        }
    }
    @Test fun externalWaypointsDefaultPrivate() {
        val xml = """<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1"><wpt lat="45" lon="-93"><name>Local</name></wpt></gpx>"""
        assertEquals(PinVisibility.PRIVATE_VAULT, SpatialExchangeCodec.importGpx(xml).pins.single().visibility)
    }
    @Test fun oversizedAndDeeplyNestedInputsFailCleanly() {
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importGpx("x".repeat(SpatialExchangeCodec.MAX_BYTES + 1)) }
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importGeoJson("[".repeat(100) + "]".repeat(100)) }
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.importGpx("""<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1">""" + "<x>".repeat(100) + "</x>".repeat(100) + "</gpx>")
        }
    }
    @Test fun unbalancedClosingBracketsFailInsteadOfResettingDepth() {
        // A-P3-3: excess closing brackets drove the depth counter negative,
        // after which genuinely deep nesting passed the cap check.
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importGeoJson("]") }
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.importGeoJson("]".repeat(40) + "[".repeat(33) + "1")
        }
    }
    @Test fun xmlEntitiesAndWrongVersionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importGpx("""<!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///secret">]><gpx/>""") }
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importGpx("""<gpx version="1.0"/>""") }
    }
    @Test fun smoothingAveragesTheInteriorAndPreservesEndpoints() {
        // Middle point is a 10 m north spike; the window mean pulls it back.
        val spiked = BreadcrumbTrack("track", "Spiked",
            listOf(TrackPoint(45.0, -93.0, 100.0, 1), TrackPoint(45.01, -93.0, 200.0, 2),
                TrackPoint(45.002, -93.0, 120.0, 3)),
            1, 3)
        val smoothed = SpatialExchangeCodec.replaceUnsmoothedPoints(spiked)
        assertEquals("track", smoothed.id)
        assertEquals("Spiked", smoothed.name)
        assertEquals(45.0, smoothed.points[0].lat, 0.0)
        assertEquals(45.004, smoothed.points[1].lat, 0.000_001)
        assertEquals(45.002, smoothed.points[2].lat, 0.0)
        assertEquals(140.0, smoothed.points[1].altitudeM!!, 0.001)
        assertEquals(2L, smoothed.points[1].atUtc)
        assertEquals(100.0, smoothed.points[0].altitudeM!!, 0.001)
        SpatialExchangeCodec.validateTrack(smoothed)
    }

    @Test fun smoothingLeavesShortTracksUnchanged() {
        val short = track()
        assertEquals(short, SpatialExchangeCodec.replaceUnsmoothedPoints(short))
        val two = BreadcrumbTrack("t", "Two",
            listOf(TrackPoint(45.0, -93.0), TrackPoint(45.1, -93.1)), 1, 2)
        assertEquals(two, SpatialExchangeCodec.replaceUnsmoothedPoints(two, 5))
    }

    @Test fun smoothingWindowFiveOnlySmoothsTheCentre() {
        val points = (0..4).map { TrackPoint(45.0 + it * 0.001, -93.0, 100.0 + it * 10.0, it.toLong()) }
        val smoothed = SpatialExchangeCodec.replaceUnsmoothedPoints(
            BreadcrumbTrack("t", "Five", points, 0, 4), 5)
        assertEquals(points[0], smoothed.points[0])
        assertEquals(points[1], smoothed.points[1])
        assertEquals(points[3], smoothed.points[3])
        assertEquals(points[4], smoothed.points[4])
        assertEquals(45.002, smoothed.points[2].lat, 0.000_001)
        assertEquals(120.0, smoothed.points[2].altitudeM!!, 0.001)
    }

    @Test fun smoothingRejectsEvenAndSmallWindows() {
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.replaceUnsmoothedPoints(track(), 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.replaceUnsmoothedPoints(track(), 4)
        }
    }

    @Test fun smoothingAveragesAltitudeOnlyOverFixesThatCarryOne() {
        val points = listOf(
            TrackPoint(45.0, -93.0, null, 1),
            TrackPoint(45.01, -93.0, 200.0, 2),
            TrackPoint(45.002, -93.0, null, 3)
        )
        val smoothed = SpatialExchangeCodec.replaceUnsmoothedPoints(
            BreadcrumbTrack("t", "Alt", points, 1, 3))
        assertEquals(200.0, smoothed.points[1].altitudeM!!, 0.001)
        assertNull(smoothed.points[0].altitudeM)
    }

    @Test fun geoJsonSyncFlagsRoundTrip() {
        val pin = pin().also { it.isAheadOfServer = true; it.lastUpdatedOnServer = 123L }
        val track = track().also { it.isAheadOfServer = true; it.lastUpdatedOnServer = 456L }
        val parsed = SpatialExchangeCodec.importGeoJson(
            SpatialExchangeCodec.exportGeoJson(listOf(pin), tracks = listOf(track)))
        val importedPin = parsed.pins.single()
        assertTrue(importedPin.isAheadOfServer)
        assertFalse(importedPin.isOnServer)
        assertFalse(importedPin.isDeleted)
        assertEquals(123L, importedPin.lastUpdatedOnServer)
        val importedTrack = parsed.tracks.single()
        assertTrue(importedTrack.isAheadOfServer)
        assertFalse(importedTrack.isOnServer)
        assertFalse(importedTrack.isDeleted)
        assertEquals(456L, importedTrack.lastUpdatedOnServer)
    }
    @Test fun geoJsonImportNeverTrustsForeignSyncPosition() {
        // A foreign file claims the pin is on a server and deleted. Both
        // claims are ignored: the import exists only on this device until
        // a mesh peer confirms it, and deletions travel via the delta
        // journal, not file import. Only lastUpdatedOnServer carries over.
        val json = """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"id":"x","type":"CAMP","title":"Foreign","lat":45.0,"lon":-93.0,"createdAtUtc":1,"updatedAtUtc":2},"geometry":{"type":"Point","coordinates":[-93,45]},"sync":{"isOnServer":true,"isAheadOfServer":false,"isDeleted":true,"lastUpdatedOnServer":999}}]}"""
        val imported = SpatialExchangeCodec.importGeoJson(json).pins.single()
        assertFalse(imported.isOnServer)
        assertTrue(imported.isAheadOfServer)
        assertFalse(imported.isDeleted)
        assertEquals(999L, imported.lastUpdatedOnServer)
    }
    @Test fun stagedDeletedPinsAndTracksNeverExport() {
        val pin = pin().also { it.isDeleted = true }
        val track = track().also { it.isDeleted = true }
        assertTrue(SpatialExchangeCodec.importGeoJson(SpatialExchangeCodec.exportGeoJson(listOf(pin), tracks = listOf(track))).pins.isEmpty())
        assertTrue(SpatialExchangeCodec.importGeoJson(SpatialExchangeCodec.exportGeoJson(listOf(pin), tracks = listOf(track))).tracks.isEmpty())
        assertTrue(SpatialExchangeCodec.importGpx(SpatialExchangeCodec.exportGpx(listOf(pin), tracks = listOf(track))).pins.isEmpty())
        assertTrue(SpatialExchangeCodec.importGpx(SpatialExchangeCodec.exportGpx(listOf(pin), tracks = listOf(track))).tracks.isEmpty())
        assertTrue(SpatialExchangeCodec.importKml(SpatialExchangeCodec.exportKml(listOf(pin), tracks = listOf(track))).pins.isEmpty())
        assertTrue(SpatialExchangeCodec.importKml(SpatialExchangeCodec.exportKml(listOf(pin), tracks = listOf(track))).tracks.isEmpty())
        // Even an explicit local unlock does not export a staged deletion.
        assertTrue(SpatialExchangeCodec.importGeoJson(SpatialExchangeCodec.exportGeoJson(listOf(pin), true, listOf(track))).pins.isEmpty())
    }
    @Test fun duplicateIdsAndUnsupportedGeometryFail() {
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.exportGeoJson(listOf(pin(), pin())) }
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.importGeoJson("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Polygon","coordinates":[]}}]}""")
        }
    }
}
