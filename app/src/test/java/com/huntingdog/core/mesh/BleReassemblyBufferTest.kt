// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BleReassemblyBufferTest {
    private fun bytes(text: String) = text.toByteArray(Charsets.UTF_8)

    @Test fun outOfOrderChunksAssembleInSequenceOrder() {
        val buffer = BleReassemblyBuffer()
        assertNull(buffer.offer("AA", 1, 2, bytes("B"), 0L))
        assertEquals("AB", buffer.offer("AA", 0, 2, bytes("A"), 1L)?.toString(Charsets.UTF_8))
    }

    @Test fun duplicateChunkReplacesWithoutDoubleCounting() {
        val buffer = BleReassemblyBuffer()
        assertNull(buffer.offer("AA", 0, 2, bytes("A"), 0L))
        assertNull(buffer.offer("AA", 0, 2, bytes("Z"), 1L))
        assertEquals("ZB", buffer.offer("AA", 1, 2, bytes("B"), 2L)?.toString(Charsets.UTF_8))
    }

    @Test fun assemblyCapRejectsNewAddressesUntilSlotFrees() {
        val buffer = BleReassemblyBuffer(maxAssemblies = 1)
        assertNull(buffer.offer("AA", 0, 2, bytes("A"), 0L))
        assertNull(buffer.offer("BB", 0, 2, bytes("X"), 1L))
        assertEquals("AB", buffer.offer("AA", 1, 2, bytes("B"), 2L)?.toString(Charsets.UTF_8))
        assertNull(buffer.offer("BB", 1, 2, bytes("Y"), 3L))
        assertEquals("XY", buffer.offer("BB", 0, 2, bytes("X"), 4L)?.toString(Charsets.UTF_8))
    }

    @Test fun fullBufferRefusalIsCounted() {
        // A-P3-12: a full buffer refused a new sender with a bare null and no
        // signal anywhere. The refusal is now counted.
        val buffer = BleReassemblyBuffer(maxAssemblies = 1)
        assertEquals(0, buffer.refusedFullCount)
        assertNull(buffer.offer("AA", 0, 2, bytes("A"), 0L))
        assertNull(buffer.offer("BB", 0, 2, bytes("X"), 1L))
        assertEquals(1, buffer.refusedFullCount)
        assertNull(buffer.offer("CC", 0, 2, bytes("Y"), 2L))
        assertEquals(2, buffer.refusedFullCount)
        // An invalid offer (bad sequence) is not a full-buffer refusal.
        assertNull(buffer.offer("DD", 2, 2, bytes("Z"), 3L))
        assertEquals(2, buffer.refusedFullCount)
    }

    @Test fun staleAssembliesAreDropped() {
        val buffer = BleReassemblyBuffer(ttlNanos = 100L)
        assertNull(buffer.offer("AA", 0, 2, bytes("A"), 0L))
        assertNull(buffer.offer("AA", 1, 2, bytes("B"), 200L))
        assertEquals("AB", buffer.offer("AA", 0, 2, bytes("A"), 201L)?.toString(Charsets.UTF_8))
    }

    @Test fun oversizedChunksAreRejectedWithoutCorruptingAssembly() {
        val buffer = BleReassemblyBuffer(maxBytes = 3)
        assertNull(buffer.offer("AA", 0, 2, bytes("AB"), 0L))
        assertNull(buffer.offer("AA", 1, 2, bytes("CD"), 1L))
        assertEquals("ABC", buffer.offer("AA", 1, 2, bytes("C"), 2L)?.toString(Charsets.UTF_8))
    }

    @Test fun invalidSequenceTotalAndEmptyChunkAreRejected() {
        val buffer = BleReassemblyBuffer()
        assertNull(buffer.offer("AA", 2, 2, bytes("A"), 0L))
        assertNull(buffer.offer("AA", 0, 0, bytes("A"), 0L))
        assertNull(buffer.offer("AA", 0, 4097, bytes("A"), 0L))
        assertNull(buffer.offer("AA", 0, 1, ByteArray(0), 0L))
        assertEquals("A", buffer.offer("AA", 0, 1, bytes("A"), 1L)?.toString(Charsets.UTF_8))
    }
}
