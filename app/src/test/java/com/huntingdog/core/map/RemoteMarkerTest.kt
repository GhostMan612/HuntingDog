// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteMarkerTest {
    private val observer = GeoCoordinate(44.0, -93.0)

    @Test fun destinationDueNorthHalfDegreeOfLatitude() {
        // Half a degree: a full degree (111,195 m) exceeds MAX_RANGE_METERS
        // (100 km), so the require() in destinationPoint rejects it.
        val target = RemoteMarker.destinationPoint(44.0, -93.0, 0.0, 55_597.5)
        assertEquals(44.5, target.lat, 0.001)
        assertEquals(-93.0, target.lon, 0.001)
    }

    @Test fun destinationDueEastRoundTripsThroughCompassMath() {
        val target = RemoteMarker.destinationPoint(44.0, -93.0, 90.0, 85_000.0)
        // Great-circle, not rhumb line: a due-east great circle from 44N
        // curves south of the parallel (44.0 holds only on a rhumb line).
        // Spherical destination lands at 43.995076; distance/bearing below
        // are the round-trip invariants.
        assertEquals(43.9951, target.lat, 0.001)
        assertEquals(85_000.0, CompassTapeMath.haversineDistanceMeters(44.0, -93.0, target.lat, target.lon), 5.0)
        assertEquals(90.0, CompassTapeMath.initialBearingDegrees(44.0, -93.0, target.lat, target.lon), 0.5)
    }

    @Test fun destinationSouthWestRoundTrips() {
        val target = RemoteMarker.destinationPoint(44.0, -93.0, 225.0, 10_000.0)
        assertEquals(10_000.0, CompassTapeMath.haversineDistanceMeters(44.0, -93.0, target.lat, target.lon), 5.0)
        assertEquals(225.0, CompassTapeMath.initialBearingDegrees(44.0, -93.0, target.lat, target.lon), 0.5)
    }

    @Test fun destinationCrossesAntimeridian() {
        val target = RemoteMarker.destinationPoint(0.0, 179.999, 90.0, 10_000.0)
        assertTrue(target.lon < 0.0)
        assertEquals(-179.911, target.lon, 0.001)
    }

    @Test fun magneticBearingCorrectedByDeclination() {
        assertEquals(95.0, RemoteMarker.correctMagneticBearing(100.0, -5.0), 0.0001)
        assertEquals(5.0, RemoteMarker.correctMagneticBearing(355.0, 10.0), 0.0001)
        assertEquals(142.0, RemoteMarker.correctMagneticBearing(142.0, null), 0.0001)
    }

    @Test fun yardsAndMetersConvert() {
        assertEquals(91.44, RemoteMarker.toMeters(100.0, DistanceUnit.YARDS), 0.0001)
        assertEquals(100.0, RemoteMarker.fromMeters(91.44, DistanceUnit.YARDS), 0.0001)
        assertEquals(250.0, RemoteMarker.toMeters(250.0, DistanceUnit.METERS), 0.0001)
    }

    @Test fun manualMarkerFromMagneticAzimuth() {
        val reading = computeRemoteMarker(
            observer = observer,
            magneticAzimuthDeg = 100.0,
            declinationDeg = -5.0,
            rangeMeters = 320.0 * DistanceUnit.YARDS.metersPerUnit,
            origin = RemoteMarkerOrigin.MANUAL
        )
        assertEquals(95.0, reading.trueBearingDeg, 0.0001)
        assertEquals(-5.0, reading.declinationDegApplied!!, 0.0001)
        assertEquals(292.608, reading.rangeMeters, 0.0001)
        assertEquals(2, reading.observerToTargetLine.size)
        assertEquals(observer, reading.observerToTargetLine[0])
        assertEquals(reading.target, reading.observerToTargetLine[1])
        assertEquals(
            292.608,
            CompassTapeMath.haversineDistanceMeters(observer.lat, observer.lon, reading.target.lat, reading.target.lon),
            1.0
        )
    }

    @Test fun trueAzimuthNeedsNoDeclination() {
        val reading = computeRemoteMarker(
            observer = observer,
            trueAzimuthDeg = 270.0,
            rangeMeters = 500.0,
            origin = RemoteMarkerOrigin.MANUAL
        )
        assertEquals(270.0, reading.trueBearingDeg, 0.0001)
        assertEquals(null, reading.declinationDegApplied)
    }

    @Test(expected = IllegalArgumentException::class)
    fun bothAzimuthsRejected() {
        computeRemoteMarker(
            observer = observer, trueAzimuthDeg = 90.0, magneticAzimuthDeg = 90.0,
            rangeMeters = 100.0, origin = RemoteMarkerOrigin.MANUAL
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun noAzimuthRejected() {
        computeRemoteMarker(observer = observer, rangeMeters = 100.0, origin = RemoteMarkerOrigin.MANUAL)
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroRangeRejected() {
        computeRemoteMarker(observer = observer, trueAzimuthDeg = 90.0, rangeMeters = 0.0, origin = RemoteMarkerOrigin.MANUAL)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rangeOverCapRejected() {
        computeRemoteMarker(
            observer = observer, trueAzimuthDeg = 90.0,
            rangeMeters = RemoteMarker.MAX_RANGE_METERS + 1.0, origin = RemoteMarkerOrigin.MANUAL
        )
    }

    @Test fun vaultPinCarriesProvenance() {
        val reading = computeRemoteMarker(
            observer = observer,
            magneticAzimuthDeg = 142.0,
            declinationDeg = 3.0,
            rangeMeters = 320.0 * DistanceUnit.YARDS.metersPerUnit,
            origin = RemoteMarkerOrigin.MANUAL
        )
        val pin = reading.toVaultPin("Ridge buck", nowUtc = 1_700_000_000_000L)
        assertEquals(reading.target.lat, pin.lat, 0.0)
        assertEquals(reading.target.lon, pin.lon, 0.0)
        assertEquals(145.0, pin.facingBearingDeg!!, 0.0001)
        assertEquals(com.huntingdog.data.vault.PinVisibility.PRIVATE_VAULT, pin.visibility)
        assertTrue(pin.notes.contains("Remote marker (manual entry)"))
        assertTrue(pin.notes.contains("declination +3.0"))
        assertTrue(pin.notes.contains("44.000000"))
    }
}
