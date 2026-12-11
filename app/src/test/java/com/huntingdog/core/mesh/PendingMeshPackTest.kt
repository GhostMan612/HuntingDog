// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.*
import org.junit.Test

/** Plan D, A-P2-4: the sent pack is cleared after a successful send. */
class PendingMeshPackTest {
    @Test fun createThenClearAfterSend() {
        val pack = PendingMeshPack()
        assertFalse(pack.hasPack())
        assertThrows(IllegalStateException::class.java) { pack.bytesOrThrow() }
        pack.create(byteArrayOf(1, 2, 3), "peer-1")
        assertTrue(pack.hasPack())
        assertEquals("peer-1", pack.generatedForPeerId)
        assertArrayEquals(byteArrayOf(1, 2, 3), pack.bytesOrThrow())
        pack.clearAfterSend()
        assertFalse(pack.hasPack())
        assertEquals("", pack.generatedForPeerId)
        assertThrows(IllegalStateException::class.java) { pack.bytesOrThrow() }
    }

    @Test fun createReplacesThePreviousPack() {
        val pack = PendingMeshPack()
        pack.create(byteArrayOf(1), "peer-1")
        pack.create(byteArrayOf(2), "peer-2")
        assertArrayEquals(byteArrayOf(2), pack.bytesOrThrow())
        assertEquals("peer-2", pack.generatedForPeerId)
    }

    @Test fun storedBytesAreCopiedOnCreate() {
        val pack = PendingMeshPack()
        val bytes = byteArrayOf(1, 2, 3)
        pack.create(bytes, "peer-1")
        bytes[0] = 9
        assertArrayEquals(byteArrayOf(1, 2, 3), pack.bytesOrThrow())
    }
}
