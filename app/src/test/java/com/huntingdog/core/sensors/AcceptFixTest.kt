// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plan A (A-P2-14): the book's acceptFix gate — accuracy ≤ 25 m, 5 m distance
 * filter, 55 m/s speed cap, monotonic dt. Pure-Kotlin gate, JVM-testable.
 * Offsets are built from the same spherical-earth constant the gate uses
 * (1 degree of latitude = PI / 180 * 6_371_000 m ≈ 111_195 m), so the
 * distances below are exact for the gate's own haversine.
 */
class AcceptFixTest {
    private val origin = FixSample(45.0, -93.0, 10f, 1_000_000_000L)

    private fun northOfOrigin(
        meters: Double,
        accuracy: Float? = 10f,
        elapsedRealtimeNanos: Long = 2_000_000_000L
    ): FixSample {
        val degrees = meters / 6_371_000.0 * (180.0 / Math.PI)
        return FixSample(45.0 + degrees, -93.0, accuracy, elapsedRealtimeNanos)
    }

    @Test fun firstFixWithGoodAccuracyIsAccepted() {
        assertTrue(acceptFix(null, origin))
    }

    @Test fun missingAccuracyFailsClosed() {
        assertFalse(acceptFix(null, origin.copy(accuracyMeters = null)))
    }

    @Test fun accuracyAtThe25mCapIsAccepted() {
        assertTrue(acceptFix(null, origin.copy(accuracyMeters = 25f)))
    }

    @Test fun accuracyAbove25mIsRejected() {
        assertFalse(acceptFix(null, origin.copy(accuracyMeters = 25.1f)))
        assertFalse(acceptFix(null, origin.copy(accuracyMeters = 500f)))
    }

    @Test fun nonFiniteAccuracyIsRejected() {
        assertFalse(acceptFix(null, origin.copy(accuracyMeters = Float.NaN)))
    }

    @Test fun movementUnder5mIsRejectedAsJitter() {
        assertFalse(acceptFix(origin, northOfOrigin(2.0)))
    }

    @Test fun movementOf11mInOneSecondIsAccepted() {
        assertTrue(acceptFix(origin, northOfOrigin(11.0)))
    }

    @Test fun speedAbove55mPerSecondIsRejectedAsASpike() {
        // 100 m in 1 s = 100 m/s.
        assertFalse(acceptFix(origin, northOfOrigin(100.0)))
    }

    @Test fun speedJustUnderThe55mPerSecondCapIsAccepted() {
        // 54 m in 1 s = 54 m/s.
        assertTrue(acceptFix(origin, northOfOrigin(54.0)))
    }

    @Test fun speedJustOverThe55mPerSecondCapIsRejected() {
        // 56 m in 1 s = 56 m/s.
        assertFalse(acceptFix(origin, northOfOrigin(56.0)))
    }

    @Test fun nonMonotonicTimestampsAreRejected() {
        assertFalse(acceptFix(origin, northOfOrigin(11.0, elapsedRealtimeNanos = 1_000_000_000L)))
        assertFalse(acceptFix(origin, northOfOrigin(11.0, elapsedRealtimeNanos = 999_999_999L)))
    }

    @Test fun outOfRangeCoordinatesAreRejected() {
        assertFalse(acceptFix(null, origin.copy(latitude = 91.0)))
        assertFalse(acceptFix(null, origin.copy(longitude = 181.0)))
        assertFalse(acceptFix(null, origin.copy(latitude = Double.NaN)))
    }

    @Test fun slowMovementOverALongIntervalIsAccepted() {
        // 11 m in 60 s = 0.18 m/s — a genuine slow walk, not a spike.
        assertTrue(acceptFix(origin, northOfOrigin(11.0, elapsedRealtimeNanos = 61_000_000_000L)))
    }

    @Test fun coarseCeilingAcceptsNetworkAccuracy() {
        // P3-j: the coarse (network-provider) path uses the 500 m ceiling;
        // the default 25 m gate still rejects the same fix.
        val coarse = origin.copy(accuracyMeters = 200f)
        assertFalse(acceptFix(null, coarse))
        assertTrue(acceptFix(null, coarse, ACCEPT_COARSE_FIX_MAX_ACCURACY_METERS))
        assertFalse(acceptFix(null, origin.copy(accuracyMeters = 501f), ACCEPT_COARSE_FIX_MAX_ACCURACY_METERS))
    }
}
