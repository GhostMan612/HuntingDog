// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import com.huntingdog.core.map.GeoCoordinate
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/**
 * Geofence model tests (REA wave 2, item 02; spec
 * docs/rea/specs/geofence-model.md section 8). Pure JVM, no device
 * needed. Every test goes through the single decode source
 * (GeofenceModel.decode / decodeStored) — no test parses geofence fields
 * on its own.
 */
class GeofenceModelTest {
    private fun pinAt(lat: Double, lon: Double, geofence: PinGeofence? = null) = VaultPin(
        id = "pin", type = PinType.CAMP, title = "Test", lat = lat, lon = lon,
        visibility = PinVisibility.PRIVATE_VAULT, createdAtUtc = 1, updatedAtUtc = 1,
        geofence = geofence
    )

    private val centre = pinAt(
        46.0, -94.5,
        PinGeofence(circleRadiusM = 100)
    )

    // ---- Contains: circle (great-circle, boundary inclusive) ----

    @Test fun circleCentreIsInside() {
        assertTrue(GeofenceModel.contains(centre, 46.0, -94.5))
    }

    @Test fun circleBoundaryIsInside() {
        // Exactly at the radius, due north — boundary is inclusive.
        val at = GeofenceModel.destinationPoint(46.0, -94.5, 0.0, 100.0)
        assertTrue(GeofenceModel.contains(centre, at.lat, at.lon))
    }

    @Test fun circleJustOutsideIsOutside() {
        val outside = GeofenceModel.destinationPoint(46.0, -94.5, 0.0, 101.0)
        assertFalse(GeofenceModel.contains(centre, outside.lat, outside.lon))
    }

    @Test fun circleOneKilometreAwayIsOutside() {
        val far = GeofenceModel.destinationPoint(46.0, -94.5, 0.0, 1000.0)
        assertFalse(GeofenceModel.contains(centre, far.lat, far.lon))
    }

    @Test fun circleUsesGreatCircleDistanceNotPlanarApproximation() {
        // At latitude 80, one degree of longitude is ~19.4 km, not ~111 km.
        // (80.0, 0.05) is 965 m from (80.0, 0.0) — inside a 1,000 m fence.
        // A planar / equirectangular approximation using 111,320 m/degree
        // for longitude would call it 5,566 m away and say outside.
        val highLat = pinAt(80.0, 0.0, PinGeofence(circleRadiusM = 1000))
        assertTrue(GeofenceModel.contains(highLat, 80.0, 0.05))
        assertFalse(GeofenceModel.contains(highLat, 80.0, 0.06))
    }

    // ---- Contains: box (inclusive edges) ----

    private val boxPin = pinAt(
        45.5, -93.5,
        PinGeofence(boxSouth = 45.0, boxWest = -94.0, boxNorth = 46.0, boxEast = -93.0)
    )

    @Test fun boxInsideAndOnEachEdgeIsInside() {
        assertTrue(GeofenceModel.contains(boxPin, 45.5, -93.5))
        assertTrue(GeofenceModel.contains(boxPin, 45.0, -93.5)) // south edge
        assertTrue(GeofenceModel.contains(boxPin, 46.0, -93.5)) // north edge
        assertTrue(GeofenceModel.contains(boxPin, 45.5, -94.0)) // west edge
        assertTrue(GeofenceModel.contains(boxPin, 45.5, -93.0)) // east edge
        assertTrue(GeofenceModel.contains(boxPin, 45.0, -94.0)) // corner
    }

    @Test fun boxJustOutsideEachEdgeIsOutside() {
        assertFalse(GeofenceModel.contains(boxPin, 44.999, -93.5))
        assertFalse(GeofenceModel.contains(boxPin, 46.001, -93.5))
        assertFalse(GeofenceModel.contains(boxPin, 45.5, -94.001))
        assertFalse(GeofenceModel.contains(boxPin, 45.5, -92.999))
    }

    @Test fun boxTouchingEquatorOnOneEdgeIsKept() {
        // South edge on the equator; the pin itself is at (0.5, 0.0) — one
        // zero coordinate, a real place, not Null Island.
        val equatorial = pinAt(
            0.5, 0.0,
            PinGeofence(boxSouth = 0.0, boxWest = -1.0, boxNorth = 1.0, boxEast = 1.0)
        )
        assertNotNull(GeofenceModel.decode(equatorial))
        assertTrue(GeofenceModel.contains(equatorial, 0.0, 0.0))
        assertFalse(GeofenceModel.contains(equatorial, -0.001, 0.0))
    }

    // ---- Contains: OR semantics ----

    @Test fun orSemanticsCircleOnlyBoxOnlyBothNeither() {
        val both = pinAt(
            46.0, -94.5,
            PinGeofence(
                circleRadiusM = 100,
                boxSouth = 45.9, boxWest = -94.6, boxNorth = 46.1, boxEast = -94.4
            )
        )
        val circleOnly = GeofenceModel.destinationPoint(46.0, -94.5, 0.0, 50.0)
        // 50 m north is inside the circle and inside the box (both).
        assertTrue(GeofenceModel.contains(both, circleOnly.lat, circleOnly.lon))
        // Box corner is far outside the 100 m circle but inside the box.
        assertTrue(GeofenceModel.contains(both, 46.09, -94.59))
        // Circle-only shape: box dropped, same point outside the box region.
        val circleAlone = pinAt(46.0, -94.5, PinGeofence(circleRadiusM = 100))
        assertTrue(GeofenceModel.contains(circleAlone, circleOnly.lat, circleOnly.lon))
        assertFalse(GeofenceModel.contains(circleAlone, 46.09, -94.59))
        // Box-only shape: circle dropped.
        val boxAlone = pinAt(
            46.0, -94.5,
            PinGeofence(boxSouth = 45.9, boxWest = -94.6, boxNorth = 46.1, boxEast = -94.4)
        )
        // OR semantics: the 50 m-north point lies inside the +/-0.1deg box too,
        // so box-only still contains it; a point outside the box is not.
        assertTrue(GeofenceModel.contains(boxAlone, circleOnly.lat, circleOnly.lon))
        assertTrue(GeofenceModel.contains(boxAlone, 46.09, -94.59))
        assertFalse(GeofenceModel.contains(boxAlone, 47.0, -94.5))
        // Neither shape's point.
        assertFalse(GeofenceModel.contains(both, 47.0, -94.5))
    }

    // ---- Decode: presence ----

    @Test fun decodePresenceRules() {
        assertNull(GeofenceModel.decodeStored(null, 46.0, -94.5))
        assertNull(GeofenceModel.decodeStored(PinGeofence(circleRadiusM = 0), 46.0, -94.5))
        assertNull(GeofenceModel.decodeStored(PinGeofence(circleRadiusM = -5), 46.0, -94.5))
        val circleOnly = GeofenceModel.decodeStored(PinGeofence(circleRadiusM = 100), 46.0, -94.5)
        assertNotNull(circleOnly)
        assertEquals(100, circleOnly!!.circleRadiusM)
        assertNull(circleOnly.box)
        val boxOnly = GeofenceModel.decodeStored(
            PinGeofence(boxSouth = 45.0, boxWest = -94.0, boxNorth = 46.0, boxEast = -93.0),
            46.0, -94.5
        )
        assertNotNull(boxOnly)
        assertNull(boxOnly!!.circleRadiusM)
        assertNotNull(boxOnly.box)
        val both = GeofenceModel.decodeStored(
            PinGeofence(
                circleRadiusM = 100,
                boxSouth = 45.0, boxWest = -94.0, boxNorth = 46.0, boxEast = -93.0,
                notifyEnter = true, notifyExit = true
            ),
            46.0, -94.5
        )
        assertNotNull(both)
        assertEquals(100, both!!.circleRadiusM)
        assertNotNull(both.box)
        assertTrue(both.notifyEnter)
        assertTrue(both.notifyExit)
        // A geofence with no surviving shape is null, never empty.
        assertNull(
            GeofenceModel.decodeStored(
                PinGeofence(boxSouth = 0.0, boxWest = 0.0, boxNorth = 0.0, boxEast = 0.0),
                46.0, -94.5
            )
        )
        // Notify flags default off.
        val defaults = GeofenceModel.decodeStored(PinGeofence(circleRadiusM = 100), 46.0, -94.5)
        assertFalse(defaults!!.notifyEnter)
        assertFalse(defaults.notifyExit)
    }

    // ---- Decode: (0,0) guard ----

    @Test fun decodeNullIslandGuard() {
        val nullIsland = pinAt(0.0, 0.0, PinGeofence(circleRadiusM = 100))
        assertNull(GeofenceModel.decode(nullIsland))
        assertTrue(GeofenceModel.isNullIsland(0.0, 0.0))
        // One zero coordinate is a real place and is kept.
        assertNotNull(GeofenceModel.decode(pinAt(0.0, -93.1, PinGeofence(circleRadiusM = 100))))
        assertNotNull(GeofenceModel.decode(pinAt(45.0, 0.0, PinGeofence(circleRadiusM = 100))))
        assertFalse(GeofenceModel.isNullIsland(0.0, -93.1))
        assertFalse(GeofenceModel.isNullIsland(45.0, 0.0))
        // dropNullIsland keeps the rest of the list.
        val pins = listOf(
            pinAt(0.0, 0.0, PinGeofence(circleRadiusM = 100)),
            pinAt(46.0, -94.5, PinGeofence(circleRadiusM = 100)),
            pinAt(0.0, -93.1)
        )
        assertEquals(listOf("46.0,-94.5", "0.0,-93.1"), GeofenceModel.dropNullIsland(pins).map { "${it.lat},${it.lon}" })
    }

    // ---- Decode: normalization ----

    @Test fun decodeNormalizesTransposedBox() {
        val decoded = GeofenceModel.decodeStored(
            PinGeofence(boxSouth = 46.0, boxWest = -93.0, boxNorth = 45.0, boxEast = -94.0),
            46.0, -94.5
        )
        assertNotNull(decoded)
        assertEquals(GeofenceBox(45.0, -94.0, 46.0, -93.0), decoded!!.box)
        // Every consumer sees the normalized form: the intended rectangle.
        assertTrue(GeofenceModel.contains(pinAt(46.0, -94.5, PinGeofence(boxSouth = 46.0, boxWest = -93.0, boxNorth = 45.0, boxEast = -94.0)), 45.5, -93.5))
    }

    @Test fun decodeRejectsOutOfRangeBoxBounds() {
        assertThrows(IllegalArgumentException::class.java) {
            GeofenceModel.decodeStored(
                PinGeofence(boxSouth = -91.0, boxWest = -94.0, boxNorth = 46.0, boxEast = -93.0),
                46.0, -94.5
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            GeofenceModel.decodeStored(
                PinGeofence(boxSouth = 45.0, boxWest = -181.0, boxNorth = 46.0, boxEast = -93.0),
                46.0, -94.5
            )
        }
    }

    @Test fun normalizeStoredIsIdempotentAndPreservesCanonicalInstances() {
        val canonical = PinGeofence(circleRadiusM = 100, boxSouth = 45.0, boxWest = -94.0, boxNorth = 46.0, boxEast = -93.0)
        assertSame(canonical, GeofenceModel.normalizeStored(canonical))
        val transposed = PinGeofence(boxSouth = 46.0, boxWest = -93.0, boxNorth = 45.0, boxEast = -94.0)
        val normalized = GeofenceModel.normalizeStored(transposed)
        assertEquals(PinGeofence(boxSouth = 45.0, boxWest = -94.0, boxNorth = 46.0, boxEast = -93.0), normalized)
        assertSame(normalized, GeofenceModel.normalizeStored(normalized))
    }

    @Test fun buildStoredReturnsNullWhenNoShapeSurvives() {
        assertNull(GeofenceModel.buildStored(null, null, null, null, null))
        assertNull(GeofenceModel.buildStored(0, null, null, null, null))
        assertNull(GeofenceModel.buildStored(null, 45.0, null, 46.0, -93.0))
        assertNotNull(GeofenceModel.buildStored(100, null, null, null, null))
        assertNotNull(GeofenceModel.buildStored(null, 45.0, -94.0, 46.0, -93.0))
    }

    // ---- Icon validation ----

    @Test fun iconCodePointValidationFallsBackToDefaultGlyph() {
        for (bad in listOf(0, -1, 0xD800, 0xDFFF, 0x110000, Int.MIN_VALUE)) {
            assertEquals(GeofenceModel.DEFAULT_ICON_CODE_POINT, GeofenceModel.resolveIconCodePoint(bad))
            assertFalse(GeofenceModel.isValidIconCodePoint(bad))
        }
        // Valid: a BMP glyph and an astral-plane glyph.
        assertEquals(0x41, GeofenceModel.resolveIconCodePoint(0x41))
        assertEquals(0x1F4CD, GeofenceModel.resolveIconCodePoint(0x1F4CD))
        assertTrue(GeofenceModel.isValidIconCodePoint(0x41))
        assertTrue(GeofenceModel.isValidIconCodePoint(0x1F4CD))
        // Astral-plane glyphs render as a surrogate pair, not a truncated unit.
        assertEquals("📍", GeofenceModel.iconGlyph(0x1F4CD))
        assertEquals(2, GeofenceModel.iconGlyph(0x1F4CD).length)
        assertEquals("A", GeofenceModel.iconGlyph(0x41))
        // An invalid code point still yields the default glyph, never tofu.
        assertEquals("📍", GeofenceModel.iconGlyph(0xD800))
    }

    // ---- Crossing events ----

    @Test fun crossingEventsRespectNotifyFlagsAndFirstFix() {
        val bothOn = Geofence(circleRadiusM = 100, box = null, notifyEnter = true, notifyExit = true)
        val enterOnly = Geofence(circleRadiusM = 100, box = null, notifyEnter = true, notifyExit = false)
        val neither = Geofence(circleRadiusM = 100, box = null)
        // First fix: no event, even when starting inside.
        assertNull(GeofenceCrossing.evaluate(null, true, bothOn))
        assertNull(GeofenceCrossing.evaluate(null, false, bothOn))
        // Enter / exit with flags on.
        assertEquals(GeofenceCrossingEvent.ENTER, GeofenceCrossing.evaluate(false, true, bothOn))
        assertEquals(GeofenceCrossingEvent.EXIT, GeofenceCrossing.evaluate(true, false, bothOn))
        // Matching flag off: no event.
        assertNull(GeofenceCrossing.evaluate(true, false, enterOnly))
        assertNull(GeofenceCrossing.evaluate(false, true, neither))
        assertNull(GeofenceCrossing.evaluate(true, false, neither))
        // No transition: no event.
        assertNull(GeofenceCrossing.evaluate(true, true, bothOn))
        assertNull(GeofenceCrossing.evaluate(false, false, bothOn))
    }

    // ---- Tessellation / overlay agreement ----

    @Test fun circleVertexCountBoundsChordDeviation() {
        assertEquals(24, GeofenceModel.circleVertexCount(100))
        assertEquals(32, GeofenceModel.circleVertexCount(1000))
        assertEquals(32, GeofenceModel.circleVertexCount(10000))
        assertTrue(GeofenceModel.circleVertexCount(100) in GeofenceModel.MIN_CIRCLE_VERTICES..GeofenceModel.MAX_CIRCLE_VERTICES)
        assertTrue(GeofenceModel.maxChordDeviationMeters(100, 24) <= 1.0)
        assertTrue(GeofenceModel.maxChordDeviationMeters(1000, 32) <= 5.0)
        assertTrue(GeofenceModel.maxChordDeviationMeters(10000, 32) <= 50.0)
        assertTrue(GeofenceModel.maxChordDeviationMeters(100000, 32) <= 500.0)
    }

    @Test fun circlePolygonRingIsClosedAndOnTheCircle() {
        val fence = GeofenceModel.decode(centre)!!
        val rings = fence.polygonRings(46.0, -94.5)
        assertEquals(1, rings.size)
        val ring = rings.single()
        assertEquals(GeofenceModel.circleVertexCount(100) + 1, ring.size)
        assertEquals(ring.first(), ring.last())
        // Every vertex sits on the true great circle (within float error),
        // so the overlay and the contains-test agree within the chord bound.
        ring.forEach { point ->
            val distance = GeofenceModel.haversineMeters(46.0, -94.5, point.lat, point.lon)
            assertEquals(100.0, distance, 0.5)
        }
    }

    @Test fun boxPolygonRingIsTheFivePointClosedRing() {
        val fence = GeofenceModel.decode(boxPin)!!
        val rings = fence.polygonRings(45.5, -93.5)
        assertEquals(1, rings.size)
        assertEquals(
            listOf(
                GeoCoordinate(45.0, -94.0),
                GeoCoordinate(46.0, -94.0),
                GeoCoordinate(46.0, -93.0),
                GeoCoordinate(45.0, -93.0),
                GeoCoordinate(45.0, -94.0)
            ),
            rings.single()
        )
    }

    @Test fun geofenceWithBothShapesReturnsTwoRings() {
        val fence = GeofenceModel.decode(
            pinAt(
                46.0, -94.5,
                PinGeofence(
                    circleRadiusM = 100,
                    boxSouth = 45.9, boxWest = -94.6, boxNorth = 46.1, boxEast = -94.4
                )
            )
        )!!
        assertEquals(2, fence.polygonRings(46.0, -94.5).size)
    }

    // ---- JSON shape: absent serializes as absent ----

    @Test fun jsonOmitsNullGeofenceAndOldJsonDecodesToNull() {
        val plain = pinAt(46.0, -94.5)
        val encoded = Json.encodeToString(plain)
        assertFalse("A null geofence must be omitted from JSON, not encoded as null", encoded.contains("geofence"))
        assertEquals(plain, Json.decodeFromString<VaultPin>(encoded))
        // Old JSON without the key decodes with a null geofence.
        val oldJson = """{"id":"pin","type":"CAMP","title":"Test","lat":46.0,"lon":-94.5,"visibility":"PRIVATE_VAULT","notes":"","createdAtUtc":1,"updatedAtUtc":1}"""
        assertNull(Json.decodeFromString<VaultPin>(oldJson).geofence)
        // A geofenced pin round-trips through JSON.
        val fenced = pinAt(46.0, -94.5, PinGeofence(circleRadiusM = 100))
        assertTrue(Json.encodeToString(fenced).contains("geofence"))
        assertEquals(fenced, Json.decodeFromString<VaultPin>(Json.encodeToString(fenced)))
    }

    // ---- forStorage normalization ----

    @Test fun forStorageNormalizesGeofenceAndPreservesGroupId() {
        val shapeless = pinAt(46.0, -94.5, PinGeofence(circleRadiusM = 0)).also { it.groupId = "group-1" }
        val stored = VaultPolicy.forStorage(shapeless)
        assertNull(stored.geofence)
        assertEquals("group-1", stored.groupId)
        val transposed = pinAt(
            46.0, -94.5,
            PinGeofence(boxSouth = 46.0, boxWest = -93.0, boxNorth = 45.0, boxEast = -94.0)
        )
        val normalized = VaultPolicy.forStorage(transposed)
        assertEquals(
            PinGeofence(boxSouth = 45.0, boxWest = -94.0, boxNorth = 46.0, boxEast = -93.0),
            normalized.geofence
        )
        val allZeroBox = pinAt(
            46.0, -94.5,
            PinGeofence(boxSouth = 0.0, boxWest = 0.0, boxNorth = 0.0, boxEast = 0.0)
        )
        assertNull(VaultPolicy.forStorage(allZeroBox).geofence)
    }
}
