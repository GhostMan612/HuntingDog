// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.VaultPin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

/**
 * HD-33: payload preparation is dispatched away from the caller (the
 * composition thread in production) and still goes through the per-source
 * memo, so a wind edit never rebuilds the track payload.
 */
class MapPayloadPreparationTest {

    private fun inputs() = MapPayloadInputs(
        pins = emptyList(),
        lands = emptyList(),
        tracks = emptyList(),
        activeStandId = null,
        wind = null,
        night = false,
        now = 0L
    )

    @Test
    fun preparationIsDispatchedAndFillsEverySource() = runTest {
        val cache = SourcePayloadCache()
        val dispatcher = RecordingDispatcher()
        prepareMapPayloadsOffMain(cache, inputs(), dispatcher)
        assertTrue("payload preparation must go through a dispatcher", dispatcher.dispatched)
        assertEquals(
            setOf("vault-pins", "public-lands", "vault-tracks", "scent-cone"),
            cache.cachedSources()
        )
    }

    @Test
    fun unchangedInputsReuseThePreparedPayloads() = runTest {
        val cache = SourcePayloadCache()
        val first = prepareMapPayloadsOffMain(cache, inputs(), RecordingDispatcher())
        val second = prepareMapPayloadsOffMain(cache, inputs(), RecordingDispatcher())
        assertSame(first.pins, second.pins)
        assertSame(first.lands, second.lands)
        assertSame(first.tracks, second.tracks)
        assertSame(first.scent, second.scent)
    }

    @Test
    fun aWindEditKeepsTheTrackPayloadInstance() = runTest {
        val cache = SourcePayloadCache()
        val base = inputs()
        val before = prepareMapPayloadsOffMain(cache, base, RecordingDispatcher())
        val after = prepareMapPayloadsOffMain(cache, base.copy(wind = 180.0), RecordingDispatcher())
        assertSame(before.tracks, after.tracks)
        assertSame(before.lands, after.lands)
        assertSame(before.pins, after.pins)
    }

    /**
     * The scent payload is keyed on the wind too: a cache that ignored its
     * key would hand back the same instance after the edit.
     */
    @Test
    fun aWindEditRebuildsTheScentPayload() = runTest {
        val cache = SourcePayloadCache()
        val stand = standPin()
        val base = inputs().copy(pins = listOf(stand), activeStandId = stand.id, wind = 90.0)
        val before = prepareMapPayloadsOffMain(cache, base, RecordingDispatcher())
        val after = prepareMapPayloadsOffMain(cache, base.copy(wind = 180.0), RecordingDispatcher())
        assertSame(before.tracks, after.tracks)
        assertSame(before.lands, after.lands)
        assertSame(before.pins, after.pins)
        assertNotSame("a wind edit must rebuild the scent cone", before.scent, after.scent)
    }

    /** A pins change must rebuild the pin payload, not reuse the memo. */
    @Test
    fun aPinsChangeRebuildsThePinPayload() = runTest {
        val cache = SourcePayloadCache()
        val before = prepareMapPayloadsOffMain(cache, inputs(), RecordingDispatcher())
        val pin = VaultPin(
            id = "pin-1", type = PinType.CAMP, title = "Camp", lat = 46.0, lon = -94.5,
            createdAtUtc = 1, updatedAtUtc = 1
        )
        val after = prepareMapPayloadsOffMain(
            cache, inputs().copy(pins = listOf(pin)), RecordingDispatcher()
        )
        assertNotSame("a pins change must rebuild the pin payload", before.pins, after.pins)
    }

    /**
     * The production default is Dispatchers.Default. A default argument value
     * cannot be read back directly, so a thread-context probe records the
     * interceptor of the context the preparation actually runs in.
     */
    @Test
    fun productionDefaultDispatcherIsDispatchersDefault() = runBlocking {
        val probe = DispatcherProbe()
        withContext(probe) {
            prepareMapPayloadsOffMain(SourcePayloadCache(), inputs())
        }
        assertTrue(
            "expected Dispatchers.Default, saw ${probe.observed}",
            Dispatchers.Default in probe.observed
        )
    }

    private fun standPin() = VaultPin(
        id = "stand-1", type = PinType.STAND_BLIND, title = "Stand", lat = 46.0, lon = -94.5,
        createdAtUtc = 1, updatedAtUtc = 1
    )

    /**
     * Runs the dispatched block inline after recording that a dispatch was
     * requested, so a missing withContext is a failing test, not a slow one.
     */
    private class RecordingDispatcher : CoroutineDispatcher() {
        var dispatched = false
            private set

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatched = true
            block.run()
        }
    }

    /**
     * Records every ContinuationInterceptor the coroutine context is applied
     * with. When preparation dispatches, the probe sees the production default
     * dispatcher itself, not just a worker thread name.
     */
    private class DispatcherProbe :
        ThreadContextElement<String>,
        AbstractCoroutineContextElement(DispatcherProbeKey) {

        val observed = mutableSetOf<CoroutineDispatcher>()

        override fun updateThreadContext(context: CoroutineContext): String {
            (context[ContinuationInterceptor] as? CoroutineDispatcher)?.let { observed += it }
            return ""
        }

        override fun restoreThreadContext(context: CoroutineContext, oldState: String) = Unit
    }

    private object DispatcherProbeKey : CoroutineContext.Key<DispatcherProbe>
}
