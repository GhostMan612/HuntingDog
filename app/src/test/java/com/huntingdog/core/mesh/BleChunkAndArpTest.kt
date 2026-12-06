// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleChunkAndArpTest {
    @Test fun chunkingRoundTripsThroughReassembly() {
        val payload = ByteArray(1000) { (it % 251).toByte() }
        val chunks = chunkBlePacket(payload, mtu = 247)
        assertEquals(5, chunks.size)
        chunks.forEachIndexed { index, chunk ->
            val sequence = ((chunk[0].toInt() and 0xFF) shl 8) or (chunk[1].toInt() and 0xFF)
            val total = ((chunk[2].toInt() and 0xFF) shl 8) or (chunk[3].toInt() and 0xFF)
            assertEquals(index, sequence)
            assertEquals(5, total)
        }
        val buffer = BleReassemblyBuffer()
        var reassembled: ByteArray? = null
        chunks.forEachIndexed { index, chunk ->
            val result = buffer.offer("AA:BB", index, chunks.size, chunk.copyOfRange(4, chunk.size), index.toLong())
            if (result != null) reassembled = result
        }
        assertArrayEquals(payload, reassembled)
    }

    @Test fun chunkingClampsPayloadAndHandlesEmptyInput() {
        val tiny = chunkBlePacket(ByteArray(40), mtu = 23)
        assertEquals(3, tiny.size)
        tiny.forEach { chunk -> assertTrue(chunk.size <= 20) }
        val empty = chunkBlePacket(ByteArray(0), mtu = 247)
        assertEquals(1, empty.size)
        assertArrayEquals(byteArrayOf(0, 0, 0, 1), empty.single())
    }

    @Test fun arpP2pFallbackFindsSoleP2pEntry() {
        val lines = listOf(
            "IP address       HW type     Flags       HW address            Mask     Device",
            "192.168.49.1     0x1         0x2         aa:bb:cc:dd:ee:ff     *        wlan0",
            "192.168.49.77    0x1         0x2         11:22:33:44:55:66     *        p2p0"
        )
        assertEquals("192.168.49.77", parseArpP2pIpv4(lines))
        val twoClients = lines + "192.168.49.78    0x1         0x2         22:33:44:55:66:77     *        p2p0"
        assertNull(parseArpP2pIpv4(twoClients))
        assertNull(parseArpP2pIpv4(lines.subList(0, 2)))
    }

    @Test fun p2pCandidateIpsDeriveLegacyClientAddresses() {
        assertEquals(listOf("192.168.49.2", "192.168.49.3"), p2pCandidateIps("192.168.49.1"))
        assertEquals(emptyList<String>(), p2pCandidateIps(null))
        assertEquals(emptyList<String>(), p2pCandidateIps("not-an-ip"))
        assertEquals(emptyList<String>(), p2pCandidateIps("192.168.49.999"))
        assertEquals(emptyList<String>(), p2pCandidateIps("192.168.49"))
    }

    @Test fun arpParsingFindsIpv4ForMacCaseInsensitively() {
        val lines = listOf(
            "IP address       HW type     Flags       HW address            Mask     Device",
            "192.168.49.1     0x1         0x2         aa:bb:cc:dd:ee:ff     *        wlan0",
            "192.168.49.77    0x1         0x2         11:22:33:44:55:66     *        wlan0"
        )
        assertEquals("192.168.49.77", parseArpIpv4(lines, "11:22:33:44:55:66"))
        assertEquals("192.168.49.1", parseArpIpv4(lines, "AA:BB:CC:DD:EE:FF"))
        assertNull(parseArpIpv4(lines, "00:00:00:00:00:00"))
        assertNull(parseArpIpv4(lines, ""))
        assertNull(parseArpIpv4(emptyList(), "11:22:33:44:55:66"))
    }
}
