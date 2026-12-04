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
    @Test fun xmlEntitiesAndWrongVersionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importGpx("""<!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///secret">]><gpx/>""") }
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importGpx("""<gpx version="1.0"/>""") }
    }
    @Test fun duplicateIdsAndUnsupportedGeometryFail() {
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.exportGeoJson(listOf(pin(), pin())) }
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.importGeoJson("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Polygon","coordinates":[]}}]}""")
        }
    }
}
