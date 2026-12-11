// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.RangefinderPartner
import com.huntingdog.data.vault.RangefinderWaypointData
import com.huntingdog.data.vault.RangefinderWaypointPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RangefinderWaypointDataTest {
    private fun data(
        vendor: RangefinderPartner? = RangefinderPartner.LEUPOLD,
        distMeters: Double = 350.0,
        headingDeg: Double = 42.0,
        headingAccuracyDeg: Double? = 2.5,
        sentPointLat: Double = 46.001,
        sentPointLon: Double = -94.499,
        usesMagneticNorth: Boolean = true,
        observerLat: Double = 46.0,
        observerLon: Double = -94.5,
        declinationDegApplied: Double? = 1.5
    ) = RangefinderWaypointData(
        vendor = vendor,
        distMeters = distMeters,
        headingDeg = headingDeg,
        headingAccuracyDeg = headingAccuracyDeg,
        sentPointLat = sentPointLat,
        sentPointLon = sentPointLon,
        usesMagneticNorth = usesMagneticNorth,
        observerLat = observerLat,
        observerLon = observerLon,
        declinationDegApplied = declinationDegApplied
    )

    @Test fun partnerEnumCarriesAllSixSpecVendors() {
        assertEquals(
            listOf("LEUPOLD", "ONX", "SIG_SAUER", "HORUS", "REVIC", "LEICA"),
            RangefinderPartner.entries.map { it.name }
        )
    }

    @Test fun validObservationPassesPolicy() {
        assertEquals(data(), RangefinderWaypointPolicy.forStorage(data()))
    }

    @Test fun nullVendorIsManualEntry() {
        assertEquals(data(vendor = null), RangefinderWaypointPolicy.forStorage(data(vendor = null)))
    }

    @Test fun zeroOrNegativeRangeRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            RangefinderWaypointPolicy.forStorage(data(distMeters = 0.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RangefinderWaypointPolicy.forStorage(data(distMeters = -10.0))
        }
    }

    @Test fun rangeOverCapRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            RangefinderWaypointPolicy.forStorage(
                data(distMeters = RangefinderWaypointPolicy.MAX_DIST_METERS + 1.0)
            )
        }
    }

    @Test fun headingOutsideZeroTo360Rejected() {
        assertThrows(IllegalArgumentException::class.java) {
            RangefinderWaypointPolicy.forStorage(data(headingDeg = 360.0))
        }
    }

    @Test fun headingAccuracyOverHalfCircleRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            RangefinderWaypointPolicy.forStorage(data(headingAccuracyDeg = 180.1))
        }
    }

    @Test fun toVaultPinLandsOnSentPointWithTrueBearing() {
        val pin = data().toVaultPin("Ranged buck", nowUtc = 1_700_000_000_000L)
        assertEquals(46.001, pin.lat, 0.0)
        assertEquals(-94.499, pin.lon, 0.0)
        assertEquals(42.0, pin.facingBearingDeg!!, 0.0)
        assertEquals(PinType.TRAIL_MARKER, pin.type)
        assertEquals(PinVisibility.PRIVATE_VAULT, pin.visibility)
        assertEquals("Ranged buck", pin.title)
    }

    @Test fun toVaultPinNotesCarryVendorRangeHeadingAndObserver() {
        val notes = data().toVaultPin("Ranged buck", nowUtc = 1L).notes
        assertTrue(notes.contains("Leupold"))
        assertTrue(notes.contains("350 m"))
        assertTrue(notes.contains("magnetic heading 42.0"))
        assertTrue(notes.contains("±2.5"))
        assertTrue(notes.contains("46.000000, -94.500000"))
        assertTrue(notes.contains("+1.5"))
    }

    @Test fun toVaultPinNotesRecordTrueNorthWhenNoMagneticCorrection() {
        val notes = data(vendor = null, usesMagneticNorth = false, declinationDegApplied = null)
            .toVaultPin("Ranged buck", nowUtc = 1L).notes
        assertTrue(notes.contains("manual entry"))
        assertTrue(notes.contains("true heading 42.0"))
    }

    @Test fun blankTitleFallsBackToDefault() {
        assertEquals("Rangefinder waypoint", data().toVaultPin("   ", nowUtc = 1L).title)
    }
}
