// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BleAdvertisedKeyTest {
    @Test fun blankPeerHasNoAdvertisedKey() {
        assertTrue(BleAdvertisedKey.bytesForPeer("").isEmpty())
        assertEquals("", BleAdvertisedKey.hexForPeer(""))
        assertEquals("", BleAdvertisedKey.hexForPeer("   "))
    }

    @Test fun hexKeyIsSixBytesOfSha256InLowercaseHex() {
        val peerId = "0123456789abcdef0123456789abcdef"
        val expectedBytes = MessageDigest.getInstance("SHA-256")
            .digest(peerId.toByteArray(Charsets.UTF_8)).copyOf(6)
        val expectedHex = expectedBytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        assertTrue(BleAdvertisedKey.bytesForPeer(peerId).contentEquals(expectedBytes))
        assertEquals(expectedHex, BleAdvertisedKey.hexForPeer(peerId))
        assertEquals(12, BleAdvertisedKey.hexForPeer(peerId).length)
    }

    @Test fun mappingIsDeterministicAndPeerSpecific() {
        val first = BleAdvertisedKey.hexForPeer("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        assertEquals(first, BleAdvertisedKey.hexForPeer("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"))
        assertNotEquals(first, BleAdvertisedKey.hexForPeer("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"))
    }
}
