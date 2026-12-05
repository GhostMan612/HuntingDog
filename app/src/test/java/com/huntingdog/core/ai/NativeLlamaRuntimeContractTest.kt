// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLlamaRuntimeContractTest {
    @Test fun threadCountIsClampedToOneThroughFour() {
        assertEquals(1, clampLlamaThreads(0))
        assertEquals(1, clampLlamaThreads(-3))
        assertEquals(1, clampLlamaThreads(1))
        assertEquals(3, clampLlamaThreads(3))
        assertEquals(4, clampLlamaThreads(4))
        assertEquals(4, clampLlamaThreads(12))
    }

    @Test fun unavailableLibraryDegradesGracefullyOnHostJvm() = runBlocking {
        val runtime = NativeLlamaRuntime()
        assertFalse(runtime.available)
        assertFalse(runtime.loaded)
        assertThrows(IllegalStateException::class.java) { runtime.encode("hello") }
        assertTrue(runCatching { runtime.load("/missing/model.gguf", 1024) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { runtime.replaceStaticPrefix(intArrayOf(1, 2, 3)) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { runtime.complete("hello", 8) }.exceptionOrNull() is IllegalStateException)
        assertFalse(runtime.loaded)
    }

    @Test fun doubleUnloadIsIdempotentWhenUnavailable() = runBlocking {
        val runtime = NativeLlamaRuntime()
        runtime.unload()
        runtime.unload()
        assertFalse(runtime.loaded)
        assertEquals(0L, runtime.lastStaticPrefixPrefillMs)
        assertEquals(0L, runtime.lastCompletePrefillMs)
    }
}
