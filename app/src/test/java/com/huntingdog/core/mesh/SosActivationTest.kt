// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.*
import org.junit.Test

class SosActivationTest {
    private val atUtc = 1_769_000_000_000L // 2026-01-21T12:53:20Z, fixed so the message text is exact

    @Test fun composeWithFixCarriesNameIdentityCoordinatesAndTime() {
        val activation = SosActivationComposer.compose("Glenn", "abcdef0123456789abcdef0123456789", 46.123456, -94.123456, atUtc)
        assertEquals("SOS Glenn (abcdef01) 46.123456,-94.123456 @2026-01-21T12:53:20Z", activation.message)
        assertTrue(activation.hasFix)
        assertEquals(46.123456, activation.latitude!!, 0.0)
        assertEquals(-94.123456, activation.longitude!!, 0.0)
        assertEquals(atUtc, activation.atUtc)
    }

    @Test fun composeWithoutFixSaysSoInsteadOfDroppingLocation() {
        val activation = SosActivationComposer.compose("Glenn", "abcdef0123456789abcdef0123456789", null, null, atUtc)
        assertEquals("SOS Glenn (abcdef01) NO GPS FIX @2026-01-21T12:53:20Z", activation.message)
        assertFalse(activation.hasFix)
    }

    @Test fun payloadCarriesTheSameMessageAndCoordinates() {
        val activation = SosActivationComposer.compose("Glenn", "abcdef0123456789abcdef0123456789", 46.0, -94.5, atUtc)
        assertEquals(
            SosBeaconPayload(46.0, -94.5, "SOS Glenn (abcdef01) 46.0,-94.5 @2026-01-21T12:53:20Z", atUtc),
            activation.toPayload()
        )
    }

    @Test fun latitudeWithoutLongitudeIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            SosActivationComposer.compose("Glenn", "abcdef01", 46.0, null, atUtc)
        }
    }

    @Test fun outOfRangeCoordinatesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            SosActivationComposer.compose("Glenn", "abcdef01", 91.0, -94.5, atUtc)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SosActivationComposer.compose("Glenn", "abcdef01", 46.0, 181.0, atUtc)
        }
    }

    @Test fun negativeActivationTimeIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            SosActivationComposer.compose("Glenn", "abcdef01", null, null, -1)
        }
    }

    @Test fun blankDisplayNameFallsBackToUnknown() {
        val activation = SosActivationComposer.compose("   ", "abcdef01", null, null, atUtc)
        assertTrue(activation.message.startsWith("SOS unknown (abcdef01)"))
    }

    @Test fun longDisplayNameIsTruncatedButIdentityLocationAndTimeSurvive() {
        val longName = "A".repeat(600)
        val activation = SosActivationComposer.compose(longName, "abcdef0123456789abcdef0123456789", 46.0, -94.5, atUtc)
        assertTrue(activation.message.length <= SosActivationComposer.MAX_MESSAGE_CHARS)
        assertTrue(activation.message.contains("(abcdef01)"))
        assertTrue(activation.message.contains("46.0,-94.5"))
        assertTrue(activation.message.contains("@2026-01-21T12:53:20Z"))
        assertTrue(activation.message.startsWith("SOS AAA"))
    }
}
