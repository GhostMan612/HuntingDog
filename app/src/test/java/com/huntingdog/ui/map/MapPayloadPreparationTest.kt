// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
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
}
