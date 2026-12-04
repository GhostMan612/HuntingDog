// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WindConeGeometryTest {
    @Test fun northWindPointsSouth() {
        val ring = WindConeGeometry.ring(45.0, -93.0, 0.0)
        assertTrue(ring[9].lat < 45.0)
        assertEquals(-93.0, ring[9].lon, 0.000001)
    }
    @Test fun eastWindPointsWest() { assertTrue(WindConeGeometry.ring(45.0, -93.0, 90.0)[9].lon < -93.0) }
    @Test fun wrapAroundIsIdentical() {
        assertEquals(WindConeGeometry.ring(45.0, -93.0, 0.0), WindConeGeometry.ring(45.0, -93.0, 360.0))
        assertEquals(WindConeGeometry.ring(45.0, -93.0, 270.0), WindConeGeometry.ring(45.0, -93.0, -90.0))
    }
    @Test fun polygonIsClosedWithOriginAndArc() {
        val ring = WindConeGeometry.ring(45.0, -93.0, 0.0)
        assertEquals(19, ring.size)
        assertEquals(ring.first(), ring.last())
        val json = Json.parseToJsonElement(WindConeGeometry.geoJson(45.0, -93.0, 0.0)).jsonObject
        assertEquals("Polygon", json.getValue("type").jsonPrimitive.content)
        assertEquals(19, json.getValue("coordinates").jsonArray.single().jsonArray.size)
    }
    @Test fun rangeIsGeodesic() {
        val point = WindConeGeometry.ring(0.0, 0.0, 0.0)[9]
        assertEquals(250.0, -Math.toRadians(point.lat) * WindConeGeometry.EARTH_RADIUS_METERS, 0.01)
    }
    @Test fun polesAndAntimeridianRemainFinite() {
        for (lat in listOf(-90.0, 90.0, 0.0)) for (lon in listOf(-180.0, 180.0)) {
            assertTrue(WindConeGeometry.ring(lat, lon, 270.0).all { it.lat.isFinite() && it.lon in -180.0..180.0 })
        }
    }
    @Test fun invalidCoordinatesAreRejected() {
        for ((lat, lon) in listOf(91.0 to 0.0, 0.0 to 181.0, Double.NaN to 0.0, 0.0 to Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { WindConeGeometry.ring(lat, lon, 0.0) }
        }
    }
    @Test fun invalidGeometryParametersAreRejected() {
        for (spread in listOf(0.0, -1.0, 180.0, Double.NaN)) assertThrows(IllegalArgumentException::class.java) {
            WindConeGeometry.ring(45.0, -93.0, 0.0, spread)
        }
        for (range in listOf(0.0, -1.0, Double.POSITIVE_INFINITY)) assertThrows(IllegalArgumentException::class.java) {
            WindConeGeometry.ring(45.0, -93.0, 0.0, rangeMeters = range)
        }
        assertThrows(IllegalArgumentException::class.java) { WindConeGeometry.ring(0.0, 0.0, Double.NaN) }
    }
}
