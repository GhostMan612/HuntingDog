// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.map

import com.huntingdog.data.vault.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PhotoPinKmlTest {
    private fun pin(id: String = "pin", visibility: PinVisibility = PinVisibility.EXPORTABLE) =
        VaultPin(id, PinType.CAMP, "North stand", 45.0, -93.0, 120.0, null, visibility,
            notes = "A&B <tag>", createdAtUtc = 1, updatedAtUtc = 2)

    private fun plainPin() =
        VaultPin("pin", PinType.CAMP, "Stand", 45.0, -93.0, createdAtUtc = 1, updatedAtUtc = 2)

    private fun photo(
        id: String = "photo-1",
        pinId: String = "pin",
        relPath: String = "photos/photo-1.jpg",
        caption: String = "Buck at dawn",
        useAsIcon: Boolean = false
    ) = PhotoAttachment(id, pinId, relPath, 1_700_000_000_000, 45.0, -93.0,
        caption = caption, widthPx = 4032, heightPx = 3024, useAsIcon = useAsIcon)

    @Test fun photoPointPinsAtCaptureLocation() {
        val point = PhotoPinPolicy.photoPoint(photo())
        assertEquals(45.0, point.lat, 0.0)
        assertEquals(-93.0, point.lon, 0.0)
        assertEquals(1_700_000_000_000, point.createdAtUtc)
        assertEquals(1_700_000_000_000, point.updatedAtUtc)
        assertEquals("Buck at dawn", point.title)
        assertEquals("photo-point-photo-1", point.id)
        assertEquals(PinVisibility.PRIVATE_VAULT, point.visibility)
    }

    @Test fun photoPointTitleFallsBackToFileName() {
        val point = PhotoPinPolicy.photoPoint(photo(caption = ""))
        assertEquals("photo-1.jpg", point.title)
        val named = PhotoPinPolicy.photoPoint(photo(caption = ""), title = "  ")
        assertEquals("photo-1.jpg", named.title)
        val explicit = PhotoPinPolicy.photoPoint(photo(), title = "Ridge cam")
        assertEquals("Ridge cam", explicit.title)
    }

    @Test fun kmlRoundTripPhotoPin() {
        val exported = SpatialExchangeCodec.exportKml(listOf(pin()), photos = listOf(photo()))
        assertTrue(exported.contains("""<img src="photo-1.jpg" width="400"/>"""))
        assertTrue(exported.contains("Buck at dawn"))
        val parsed = SpatialExchangeCodec.importKml(exported)
        assertEquals(listOf(pin()), parsed.pins)
        assertEquals(listOf(photo()), parsed.photos)
    }

    @Test fun kmlPhotoWidthIsConfigurable() {
        val narrow = SpatialExchangeCodec.exportKml(listOf(pin()), photos = listOf(photo()), photoWidthPx = 64)
        assertTrue(narrow.contains("width=\"64\""))
        assertFalse(narrow.contains("width=\"400\""))
        val wide = SpatialExchangeCodec.exportKml(listOf(pin()), photos = listOf(photo()), photoWidthPx = 2048)
        assertTrue(wide.contains("width=\"2048\""))
    }

    @Test fun kmlPhotoWidthOutOfRangeRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.exportKml(listOf(pin()), photos = listOf(photo()), photoWidthPx = 63)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.exportKml(listOf(pin()), photos = listOf(photo()), photoWidthPx = 2049)
        }
        assertThrows(IllegalArgumentException::class.java) { PhotoKmlExport.requireWidth(0) }
    }

    @Test fun kmlPrivatePinPhotoNotExported() {
        val locked = SpatialExchangeCodec.importKml(
            SpatialExchangeCodec.exportKml(listOf(pin(visibility = PinVisibility.PRIVATE_VAULT)), photos = listOf(photo())))
        assertTrue(locked.pins.isEmpty())
        assertTrue(locked.photos.isEmpty())
        val unlocked = SpatialExchangeCodec.importKml(
            SpatialExchangeCodec.exportKml(listOf(pin(visibility = PinVisibility.PRIVATE_VAULT)), true, photos = listOf(photo())))
        assertEquals(listOf(pin(visibility = PinVisibility.PRIVATE_VAULT)), unlocked.pins)
        assertEquals(listOf(photo()), unlocked.photos)
    }

    @Test fun kmlPhotoForUnexportedPinIsDropped() {
        val parsed = SpatialExchangeCodec.importKml(
            SpatialExchangeCodec.exportKml(listOf(pin()), photos = listOf(photo(pinId = "no-such-pin"))))
        assertEquals(listOf(pin()), parsed.pins)
        assertTrue(parsed.photos.isEmpty())
    }

    @Test fun kmlPhotoPinIdMismatchRejected() {
        // Hand-built XML embeds the JSON raw, so the pin/photo JSON must
        // carry no XML-special characters here (the codec's own export
        // escapes them; this test is about the pinId check, not escaping).
        val photoJson = Json.encodeToString(photo(pinId = "other-pin"))
        val xml = """<kml xmlns="http://www.opengis.net/kml/2.2"><Document><Placemark><name>Stand</name><ExtendedData><Data name="photo"><value>$photoJson</value></Data><Data name="huntingdog"><value>${Json.encodeToString(plainPin())}</value></Data></ExtendedData><Point><coordinates>-93,45</coordinates></Point></Placemark></Document></kml>"""
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importKml(xml) }
    }

    @Test fun kmlTooManyPhotosPerPinRejected() {
        val many = (1..9).map { photo(id = "photo-$it") }
        assertThrows(IllegalArgumentException::class.java) {
            SpatialExchangeCodec.exportKml(listOf(pin()), photos = many)
        }
        val data = many.joinToString("") { p ->
            """<Data name="photo"><value>${Json.encodeToString(p)}</value></Data>"""
        }
        val xml = """<kml xmlns="http://www.opengis.net/kml/2.2"><Document><Placemark><name>Stand</name><ExtendedData>$data<Data name="huntingdog"><value>${Json.encodeToString(plainPin())}</value></Data></ExtendedData><Point><coordinates>-93,45</coordinates></Point></Placemark></Document></kml>"""
        assertThrows(IllegalArgumentException::class.java) { SpatialExchangeCodec.importKml(xml) }
    }

    @Test fun photoUseAsIconEmitsIconStyle() {
        val exported = SpatialExchangeCodec.exportKml(listOf(pin()), photos = listOf(photo(useAsIcon = true)))
        assertTrue(exported.contains("<IconStyle>"))
        assertTrue(exported.contains("<href>photo-1.jpg</href>"))
        val plain = SpatialExchangeCodec.exportKml(listOf(pin()), photos = listOf(photo()))
        assertFalse(plain.contains("<IconStyle>"))
    }

    @Test fun photoRelPathTraversalRejected() {
        for (bad in listOf("../evil.jpg", "/abs/photo.jpg", "photos/../../evil.jpg",
            "photos\\win.jpg", "photos//double.jpg", "photos/./dot.jpg", "")) {
            assertThrows(IllegalArgumentException::class.java) {
                PhotoPinPolicy.forStorage(photo(relPath = bad))
            }
        }
        assertEquals(photo(), PhotoPinPolicy.forStorage(photo()))
    }

    @Test fun photoValidationRejectsBadValues() {
        assertThrows(IllegalArgumentException::class.java) { PhotoPinPolicy.forStorage(photo().copy(lat = 91.0)) }
        assertThrows(IllegalArgumentException::class.java) { PhotoPinPolicy.forStorage(photo().copy(lon = -181.0)) }
        assertThrows(IllegalArgumentException::class.java) { PhotoPinPolicy.forStorage(photo().copy(capturedAtUtc = -1)) }
        assertThrows(IllegalArgumentException::class.java) { PhotoPinPolicy.forStorage(photo().copy(widthPx = 0)) }
        assertThrows(IllegalArgumentException::class.java) {
            PhotoPinPolicy.forStorage(photo().copy(caption = "x".repeat(PhotoPinPolicy.MAX_CAPTION_CHARS + 1)))
        }
    }

    @Test fun photoNotesSurviveRoundTripWithPhotos() {
        val parsed = SpatialExchangeCodec.importKml(
            SpatialExchangeCodec.exportKml(listOf(pin()), photos = listOf(photo())))
        assertEquals("A&B <tag>", parsed.pins.single().notes)
    }

    @Test fun photoLessKmlOutputIsUnchanged() {
        // No photos: the Placemark shape is exactly the wave-1 one, so a
        // photo-less export still round-trips through the old expectations.
        val exported = SpatialExchangeCodec.exportKml(listOf(pin()))
        assertFalse(exported.contains("CDATA"))
        assertFalse(exported.contains("photo"))
        val parsed = SpatialExchangeCodec.importKml(exported)
        assertEquals(listOf(pin()), parsed.pins)
        assertTrue(parsed.photos.isEmpty())
    }
}
