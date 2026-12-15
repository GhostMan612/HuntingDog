// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixFreshnessTest {

    private fun fix(
        lat: Double? = 46.0,
        lon: Double? = -94.5,
        accuracy: Float? = 8f,
        ageMs: Long? = 1_000L,
        source: FixSource = FixSource.GNSS
    ) = FixReading(lat, lon, accuracy, ageMs, source)

    @Test fun freshPreciseFixIsCurrent() {
        val reading = fix()
        assertEquals(FixState.CURRENT, reading.state)
        assertTrue(reading.usableForGuidance)
        assertTrue(reading.usableForPrecisePin)
    }

    // HD-02 acceptance: 120000 ms is still valid, 120001 ms is not.
    @Test fun ageBoundaryIsInclusiveAtTwoMinutes() {
        assertEquals(FixState.CURRENT, fix(ageMs = 120_000L).state)
        assertEquals(FixState.STALE, fix(ageMs = 120_001L).state)
        assertTrue(fix(ageMs = 120_000L).usableForGuidance)
        assertFalse(fix(ageMs = 120_001L).usableForGuidance)
        assertFalse(fix(ageMs = 120_001L).usableForPrecisePin)
    }

    @Test fun unknownAgeFailsClosed() {
        val reading = fix(ageMs = null)
        assertEquals(FixState.STALE, reading.state)
        assertFalse(reading.usableForGuidance)
    }

    @Test fun coarseFixGuidesButNeverSeedsAPin() {
        val coarse = fix(accuracy = 120f)
        assertEquals(FixState.APPROXIMATE, coarse.state)
        assertTrue(coarse.usableForGuidance)
        assertFalse(coarse.usableForPrecisePin)
    }

    @Test fun accuracyBoundaryMatchesTheSharedGate() {
        assertEquals(FixState.CURRENT, fix(accuracy = PRECISE_FIX_MAX_ACCURACY_METERS).state)
        assertEquals(FixState.APPROXIMATE, fix(accuracy = PRECISE_FIX_MAX_ACCURACY_METERS + 0.1f).state)
        assertEquals(FixState.APPROXIMATE, fix(accuracy = null).state)
        assertEquals(FixState.APPROXIMATE, fix(accuracy = Float.NaN).state)
    }

    @Test fun missingCoordinateIsAbsentWhateverTheMetadata() {
        assertEquals(FixState.ABSENT, fix(lat = null).state)
        assertEquals(FixState.ABSENT, fix(lon = null).state)
        assertFalse(fix(lat = null).usableForGuidance)
        assertFalse(fix(lat = null).usableForPrecisePin)
    }

    @Test fun lastKnownFixObeysTheSameRule() {
        assertEquals(
            FixState.STALE,
            fix(ageMs = 3_600_000L, source = FixSource.LAST_KNOWN).state
        )
        assertEquals(
            FixState.CURRENT,
            fix(ageMs = 5_000L, source = FixSource.LAST_KNOWN).state
        )
    }
}
