// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** HD-48: chunks held while the scan has not mapped their source address yet. */
class PendingBleChunksTest {

    @Test fun heldChunksComeBackInOrder() {
        val pending = PendingBleChunks()
        pending.hold("AA:BB", byteArrayOf(1), 0L)
        pending.hold("AA:BB", byteArrayOf(2), 1L)
        val taken = pending.take("AA:BB", 2L)
        assertEquals(2, taken.size)
        assertArrayEquals(byteArrayOf(1), taken[0])
        assertArrayEquals(byteArrayOf(2), taken[1])
        assertTrue(pending.take("AA:BB", 3L).isEmpty())
    }

    @Test fun capDiscardsTheOldestChunks() {
        val pending = PendingBleChunks(maxChunks = 2)
        pending.hold("A", byteArrayOf(1), 0L)
        pending.hold("A", byteArrayOf(2), 1L)
        pending.hold("A", byteArrayOf(3), 2L)
        assertEquals(2, pending.size(3L))
        assertEquals(1, pending.discardedCount)
        assertArrayEquals(byteArrayOf(2), pending.take("A", 4L)[0])
    }

    @Test fun ttlExpiresHeldChunks() {
        val pending = PendingBleChunks(ttlNanos = 1_000L)
        pending.hold("A", byteArrayOf(1), 0L)
        assertEquals(1, pending.size(500L))
        assertEquals(0, pending.size(1_001L))
        assertEquals(1, pending.discardedCount)
    }

    @Test fun addressesAreIndependent() {
        val pending = PendingBleChunks()
        pending.hold("A", byteArrayOf(1), 0L)
        pending.hold("B", byteArrayOf(2), 0L)
        assertArrayEquals(byteArrayOf(2), pending.take("B", 1L).single())
        assertEquals(1, pending.size(1L))
    }

    @Test fun heldValueIsCopied() {
        val pending = PendingBleChunks()
        val source = byteArrayOf(9, 9)
        pending.hold("A", source, 0L)
        source[0] = 0
        assertArrayEquals(byteArrayOf(9, 9), pending.take("A", 1L).single())
    }
}
