// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CanonicalCborTest {
    // A-P3-2: arrays were capped only by the remaining bytes, so a crafted
    // envelope could claim ~65,536 elements (bounded by the 64 KiB packet
    // cap) where a map of the same size is rejected at MAX_ITEMS (10,000).
    @Test fun arrayClaimAboveItemCapIsRejected() {
        // CBOR array(10001): 0x9A + 4-byte count, followed by one element.
        val bytes = byteArrayOf(0x9A.toByte(), 0x00, 0x00, 0x27, 0x11, 0x01)
        assertThrows(IllegalArgumentException::class.java) { CanonicalCbor.decode(bytes) }
    }

    @Test fun arrayAtItemCapDecodes() {
        val value = CborArray(List(10_000) { CborUnsigned(1UL) })
        assertEquals(value, CanonicalCbor.decode(CanonicalCbor.encode(value)))
    }
}
