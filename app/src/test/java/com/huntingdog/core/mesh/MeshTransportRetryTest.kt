// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MeshTransportRetryTest {
    @Test fun boundedRetryDefaultsAreFiveAttemptsWithOneSecondBackoff() {
        assertEquals(5, MESH_RETRY_MAX_ATTEMPTS)
        assertEquals(1_000L, MESH_RETRY_BACKOFF_MS)
    }

    @Test fun boundedRetryReturnsFirstSuccessfulAttempt() = runBlocking {
        var attempts = 0
        val value = boundedMeshRetry(maxAttempts = 5, backoffMs = 0) {
            attempts++
            if (attempts >= 3) "formed" else null
        }
        assertEquals("formed", value)
        assertEquals(3, attempts)
    }

    @Test fun boundedRetryExhaustsAttemptsAndReturnsNull() = runBlocking {
        var attempts = 0
        val value = boundedMeshRetry(maxAttempts = 5, backoffMs = 0) {
            attempts++
            null as String?
        }
        assertNull(value)
        assertEquals(5, attempts)
    }

    @Test fun boundedRetryTreatsThrownExceptionsAsFailedAttempts() = runBlocking {
        var attempts = 0
        val value = boundedMeshRetry(maxAttempts = 5, backoffMs = 0) {
            attempts++
            if (attempts < 3) throw IllegalStateException("framework busy")
            "channel"
        }
        assertEquals("channel", value)
        assertEquals(3, attempts)
    }

    @Test fun boundedRetryRethrowsCancellation() = runBlocking {
        var attempts = 0
        try {
            boundedMeshRetry(maxAttempts = 5, backoffMs = 0) {
                attempts++
                throw CancellationException("cancelled")
            }
            fail("cancellation must propagate")
        } catch (_: CancellationException) {
            assertTrue(attempts >= 1)
        }
    }
}
