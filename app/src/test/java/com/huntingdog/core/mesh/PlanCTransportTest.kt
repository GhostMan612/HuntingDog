// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Plan C (audit re-verification 2026-12-06) JVM tests. The transport itself
 * needs Android hardware, so these test the pure decision helpers the fixes
 * rest on, plus the two mechanisms that run on plain JVM streams/coroutines
 * (the Wi-Fi total deadline and the BLE send gate). Device behaviour — the
 * second startDiscovery call on a real radio, the GATT-failure surfacing, the
 * auto-stop firing — is covered by MeshDiscoveryIdempotenceDeviceTest and by
 * manual Moto verification (see the PR body); it cannot be asserted here.
 */
class PlanCTransportTest {

    // P1#5 / A-P2-7 — discovery idempotence (the mandatory regression test).
    // startDiscovery() itself needs a radio, so the guarantee it rests on —
    // "a second identical start has nothing left to start" — is tested here
    // through pendingBearers, and on-device through the device test.

    @Test fun secondIdenticalStartHasNothingPending() {
        val requested = setOf(MeshBearer.BLE, MeshBearer.WIFI_DIRECT)
        assertTrue(pendingBearers(requested, requested).isEmpty())
    }

    @Test fun partialActivationStartsOnlyMissingBearers() {
        assertEquals(
            setOf(MeshBearer.WIFI_DIRECT),
            pendingBearers(setOf(MeshBearer.BLE, MeshBearer.WIFI_DIRECT), setOf(MeshBearer.BLE))
        )
    }

    @Test fun freshStartPendsEveryRequestedBearer() {
        assertEquals(setOf(MeshBearer.BLE), pendingBearers(setOf(MeshBearer.BLE), emptySet()))
    }

    @Test fun alreadyActiveMessageIsStable() {
        assertEquals(
            "Mesh discovery is already active for the requested radios.",
            DISCOVERY_ALREADY_ACTIVE_MESSAGE
        )
    }

    // A-P2-3 — reassembly keyed by advertised key.

    @Test fun reassemblyKeyResolvesAdvertisedKey() {
        val known = mapOf(
            "aabbccddeeff" to "AA:BB:CC:DD:EE:FF",
            "11:22:33:44:55:66" to "11:22:33:44:55:66"
        )
        assertEquals("aabbccddeeff", resolveReassemblyKey("AA:BB:CC:DD:EE:FF", known))
    }

    @Test fun reassemblyKeyDropsAddressOnlyDevices() {
        // A device that advertised the service UUID without manufacturer data
        // only has an address -> address fallback entry: no known peer key.
        val known = mapOf("11:22:33:44:55:66" to "11:22:33:44:55:66")
        assertNull(resolveReassemblyKey("11:22:33:44:55:66", known))
    }

    @Test fun reassemblyKeyDropsUnknownAddresses() {
        assertNull(resolveReassemblyKey("AA:BB:CC:DD:EE:FF", emptyMap()))
    }

    @Test fun chunksKeyedByAdvertisedKeyAssemble() {
        val buffer = BleReassemblyBuffer()
        val key = resolveReassemblyKey(
            "AA:BB:CC:DD:EE:FF",
            mapOf("aabbcc" to "AA:BB:CC:DD:EE:FF")
        ) ?: error("expected an advertised key")
        assertNull(buffer.offer(key, 1, 2, "B".toByteArray(Charsets.UTF_8), 0L))
        assertEquals(
            "AB",
            buffer.offer(key, 0, 2, "A".toByteArray(Charsets.UTF_8), 1L)?.toString(Charsets.UTF_8)
        )
    }

    // A-P2-5 — BLE sends serialised by the gate.

    @Test fun bleSendsAreSerialised() = runBlocking {
        val gate = BleSendGate()
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val jobs = (1..4).map {
            async {
                gate.withSend {
                    val current = active.incrementAndGet()
                    maxActive.updateAndGet { maxOf(it, current) }
                    delay(50)
                    active.decrementAndGet()
                }
            }
        }
        jobs.awaitAll()
        assertEquals(1, maxActive.get())
        assertEquals(0, active.get())
    }

    // A-P2-2 — total Wi-Fi packet deadline.

    @Test fun wifiPacketReadsWithinDeadline() = runBlocking {
        val payload = "hello".toByteArray(Charsets.UTF_8)
        val framed = ByteBuffer.allocate(4 + payload.size).putInt(payload.size).put(payload).array()
        val bytes = readWifiPacket(DataInputStream(ByteArrayInputStream(framed)))
            ?: error("expected a packet")
        assertArrayEquals(payload, bytes)
    }

    @Test fun wifiPacketRejectsOversizedLength() = runBlocking {
        val framed = ByteBuffer.allocate(4).putInt(MantlePacketCodec.MAX_PACKET_BYTES + 1).array()
        assertNull(readWifiPacket(DataInputStream(ByteArrayInputStream(framed))))
    }

    @Test fun wifiPacketRejectsZeroLength() = runBlocking {
        val framed = ByteBuffer.allocate(4).putInt(0).array()
        assertNull(readWifiPacket(DataInputStream(ByteArrayInputStream(framed))))
    }

    @Test fun wifiPacketTotalDeadlineFiresOnDrippingSender() = runBlocking {
        // One byte every 100 ms; the whole 8-byte frame takes ~800 ms, but the
        // 200 ms total deadline must fire instead of waiting the drip out.
        // The deadline is checked after every blocking read chunk, so the read
        // aborts as CancellationException once 200 ms have passed —
        // (plain CancellationException, not TimeoutCancellationException:
        // its single-arg constructor is internal in coroutines 1.10.1 —
        // CI run #86; the deadline semantics are unchanged.)
        // the packet is rejected, not returned, once the deadline has passed.
        // (withTimeout cannot do this: coroutine cancellation cannot interrupt
        // a thread blocked in InputStream.read() — CI run #82.)
        val payload = ByteArray(4) { 1 }
        val framed = ByteBuffer.allocate(8).putInt(4).put(payload).array()
        try {
            readWifiPacket(DataInputStream(DripInputStream(framed, 100)), timeoutMs = 200)
            fail("Expected CancellationException for a dripping sender")
        } catch (timeout: CancellationException) {
            // Expected: the total deadline fired instead of waiting out the drip.
        }
    }

    // A-P2-8 — discovery auto-stop message and default window.

    @Test fun discoveryAutoStopMessageNamesTheWindow() {
        assertEquals(
            "Mesh discovery stopped automatically after 10 minutes. Start it again when you need to pair.",
            discoveryAutoStopMessage()
        )
        assertEquals(10 * 60 * 1000L, DISCOVERY_TIMEOUT_MS)
    }

    /** An InputStream that yields one byte per [perByteDelayMs], like a sender
     * dripping bytes just inside a per-read timeout. */
    private class DripInputStream(private val bytes: ByteArray, private val perByteDelayMs: Long) : InputStream() {
        private var index = 0
        override fun read(): Int {
            if (index >= bytes.size) return -1
            Thread.sleep(perByteDelayMs)
            return bytes[index++].toInt() and 0xFF
        }
    }
    // HD-48: the advertised-key binding is preferred, but a connection address
    // that never appears in the scan map must still reassemble (it was acked).
    @Test fun reassemblyKeyFallsBackToTheConnectionAddress() {
        val map = mapOf("aabbccddeeff" to "AA:BB:CC:DD:EE:FF")
        assertEquals("aabbccddeeff", reassemblyKeyFor("AA:BB:CC:DD:EE:FF", map))
        assertEquals("11:22:33:44:55:66", reassemblyKeyFor("11:22:33:44:55:66", map))
        assertEquals("AA:BB:CC:DD:EE:FF", reassemblyKeyFor("AA:BB:CC:DD:EE:FF", emptyMap()))
    }}
