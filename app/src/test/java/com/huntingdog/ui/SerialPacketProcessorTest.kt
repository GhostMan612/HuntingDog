// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SerialPacketProcessorTest {
    @Test fun packetsProcessSeriallyInOrderWhileFirstIsBlocked() = runTest {
        val gate = CompletableDeferred<Unit>()
        val processed = mutableListOf<String>()
        val processor = SerialPacketProcessor { text ->
            if (text == "first") gate.await()
            processed += text
        }
        processor.start(this)
        val offered = async {
            processor.offer("first")
            processor.offer("second")
        }
        advanceUntilIdle()
        assertTrue(processed.isEmpty())
        gate.complete(Unit)
        advanceUntilIdle()
        offered.await()
        assertEquals(listOf("first", "second"), processed)
        processor.stop()
    }

    // A-P3-14: stop() used to close the channel AND cancel the consumer job,
    // discarding queued packets without processing. Closing a channel does
    // not discard buffered elements — the consumer loop drains them.
    @Test fun stopDrainsQueuedPacketsInsteadOfDiscardingThem() = runTest {
        val processed = mutableListOf<String>()
        val processor = SerialPacketProcessor { text -> processed += text }
        processor.start(this)
        processor.offer("first")
        processor.offer("second")
        processor.stop()
        advanceUntilIdle()
        assertEquals(listOf("first", "second"), processed)
    }

    @Test fun tryOfferReportsOverflowWhenQueueIsSaturated() = runTest {
        val gate = CompletableDeferred<Unit>()
        val processor = SerialPacketProcessor(capacity = 2) { gate.await() }
        processor.start(this)
        processor.offer("inflight")
        runCurrent()
        assertTrue(processor.tryOffer("a"))
        assertTrue(processor.tryOffer("b"))
        assertFalse(processor.tryOffer("overflow"))
        gate.complete(Unit)
        advanceUntilIdle()
        processor.stop()
    }

    // Plan A (A-P1-2): the manual/QR receive path routes through this same queue.
    // A packet offered while an earlier one is still being processed must queue
    // and be processed in order — never vanish the way the old meshAction
    // busy-drop silently discarded it.
    @Test fun receiveOfferedWhileBusyQueuesInsteadOfDropping() = runTest {
        val gate = CompletableDeferred<Unit>()
        val processed = mutableListOf<String>()
        val processor = SerialPacketProcessor { text ->
            if (text == "first") gate.await()
            processed += text
        }
        processor.start(this)
        val offered = async {
            processor.offer("first")
            // The receive path uses tryOffer: while the first packet is in flight
            // this must still be accepted into the queue.
            assertTrue(processor.tryOffer("second"))
        }
        advanceUntilIdle()
        assertTrue(processed.isEmpty())
        gate.complete(Unit)
        advanceUntilIdle()
        offered.await()
        assertEquals(listOf("first", "second"), processed)
        processor.stop()
    }
}
