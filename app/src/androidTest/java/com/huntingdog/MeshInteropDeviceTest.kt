// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.entitlement.EntitlementSnapshot
import com.huntingdog.core.entitlement.EntitlementTier
import com.huntingdog.core.mesh.AndroidMeshIdentityStore
import com.huntingdog.core.mesh.AndroidMeshTransport
import com.huntingdog.core.mesh.BleAdvertisedKey
import com.huntingdog.core.mesh.MantleMeshService
import com.huntingdog.core.mesh.MantlePacketCodec
import com.huntingdog.core.mesh.MantleTrustCardCodec
import com.huntingdog.core.mesh.MeshBearer
import com.huntingdog.core.mesh.MeshIdentity
import com.huntingdog.core.mesh.PeerTrust
import com.huntingdog.core.mesh.PinSharePayload
import com.huntingdog.core.mesh.QrPinPackCodec
import com.huntingdog.data.vault.MeshLedgerEntity
import com.huntingdog.data.vault.MeshPeerEntity
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

private fun interopArguments(): Bundle = InstrumentationRegistry.getArguments()

private fun emitInteropStatus(values: Map<String, String>) {
    InstrumentationRegistry.getInstrumentation().sendStatus(
        0,
        Bundle().apply { values.forEach { (key, value) -> putString(key, value) } }
    )
}

private fun PeerTrust.toEntity(): MeshPeerEntity = MeshPeerEntity(
    peerId = peerId,
    displayName = displayName,
    ed25519PubkeyHex = ed25519PublicKeyHex,
    x25519PubkeyHex = x25519PublicKeyHex,
    lastSeenUtc = null,
    trustLevel = "VERIFIED"
)

private fun MeshPeerEntity.toTrust(): PeerTrust = PeerTrust(
    peerId = peerId,
    displayName = displayName,
    ed25519PublicKey = com.huntingdog.core.mesh.MeshKeyMaterial.unhex(ed25519PubkeyHex),
    x25519PublicKey = com.huntingdog.core.mesh.MeshKeyMaterial.unhex(x25519PubkeyHex)
)

private fun bluetoothMultipleAdvertisement(context: Context): Boolean {
    val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    return manager?.adapter?.isMultipleAdvertisementSupported == true
}

@RunWith(AndroidJUnit4::class)
class InteropTrustCardTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun emitTrustCardAndCapabilities() {
        val identity: MeshIdentity = AndroidMeshIdentityStore(context).loadOrCreate("Interop Device")
        emitInteropStatus(
            mapOf(
                "interopPeerId" to identity.peerId,
                "interopTrustCard" to MantleTrustCardCodec.encode(identity.trust),
                "interopBleMultipleAdvertisement" to bluetoothMultipleAdvertisement(context).toString(),
                "interopWifiDirectFeature" to context.packageManager
                    .hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT).toString(),
                "interopCameraFeature" to context.packageManager
                    .hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY).toString(),
                "interopSourceCommit" to BuildConfig.SOURCE_COMMIT
            )
        )
        assertTrue(identity.peerId.matches(Regex("[0-9a-f]{32}")))
    }
}

@RunWith(AndroidJUnit4::class)
class InteropSendTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun sendEncryptedPacketOverRadio() = runBlocking {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val args = interopArguments()
        val bearer = if (args.getString("mode") == "WIFI") MeshBearer.WIFI_DIRECT else MeshBearer.BLE
        val token = args.getString("fixtureToken") ?: "interop"
        val expectedLabel = args.getString("expectedLabel").orEmpty()
        val recipientTrust = MantleTrustCardCodec.decode(
            requireNotNull(args.getString("peerTrustCard")) { "peerTrustCard argument is required" }
        )
        val identity = AndroidMeshIdentityStore(context).loadOrCreate("Interop Device")
        val dbName = "interop_send_${bearer.name.lowercase()}.db"
        context.deleteDatabase(dbName)
        VaultDatabase.open(context, dbName).useVault { db ->
            val repository = VaultRepository(db.dao()) { EntitlementSnapshot(EntitlementTier.LIFETIME_PRO) }
            repository.pairMeshPeer(recipientTrust.toEntity())
            val shared = VaultPin(
                "shared-$token", PinType.CAMP, "Shared-$token", 46.0, -94.5,
                visibility = PinVisibility.TRUSTED_MESH, createdAtUtc = 1, updatedAtUtc = 1
            )
            val secret = VaultPin(
                "secret-$token", PinType.SECRET_FISHING_SPOT, "Secret-$token", 46.01, -94.5,
                createdAtUtc = 1, updatedAtUtc = 1
            )
            val priv = VaultPin(
                "private-$token", PinType.TRAIL_MARKER, "Private-$token", 45.99, -94.5,
                createdAtUtc = 1, updatedAtUtc = 1
            )
            listOf(shared, secret, priv).forEach { repository.addPin(it) }
            val exported = repository.meshExport()
            assertTrue(exported.map { it.id } == listOf(shared.id))
            val service = MantleMeshService(
                { identity },
                { EntitlementSnapshot(EntitlementTier.LIFETIME_PRO) },
                { listOf(recipientTrust) },
                { false },
                { _, _, _ -> true }
            )
            val packetBytes = service.createPinShare(exported, recipientTrust)
            val header = MantlePacketCodec.decodeHeader(packetBytes).header
            assertEquals(recipientTrust.peerId, header.recipientPeerId)
            val packet = QrPinPackCodec.encode(packetBytes, bearer)
            val transport = AndroidMeshTransport(context) { identity.peerId }
            try {
                transport.setForeground(true)
                transport.startDiscovery(setOf(bearer))
                kotlinx.coroutines.delay(2000)
                emitInteropStatus(
                    mapOf(
                        "interopTransportMessage" to transport.capabilityMessage.value,
                        "interopActiveBearers" to transport.activeBearers.value.toString(),
                        "interopDiscoveredCount" to transport.discoveredPeers.value.size.toString()
                    )
                )
                val target = try {
                    when (bearer) {
                    MeshBearer.BLE -> {
                        val want = BleAdvertisedKey.hexForPeer(recipientTrust.peerId)
                        withTimeout(30_000) {
                            transport.discoveredPeers.first { list ->
                                list.any { it.bearer == MeshBearer.BLE && it.key == want }
                            }
                        }.first { it.key == want }
                    }
                    MeshBearer.WIFI_DIRECT -> {
                        withTimeout(30_000) {
                            transport.discoveredPeers.first { list ->
                                list.any {
                                    it.bearer == MeshBearer.WIFI_DIRECT &&
                                        (expectedLabel.isBlank() || it.label.contains(expectedLabel, ignoreCase = true))
                                }
                            }
                        }.first {
                            it.bearer == MeshBearer.WIFI_DIRECT &&
                                (expectedLabel.isBlank() || it.label.contains(expectedLabel, ignoreCase = true))
                        }
                    }
                    else -> error("unsupported bearer $bearer")
                }
                } catch (failure: kotlinx.coroutines.TimeoutCancellationException) {
                    val discovered = transport.discoveredPeers.value.joinToString("|") { "${it.key}@${it.label}" }
                    emitInteropStatus(
                        mapOf(
                            "interopSendError" to "discovery timeout; discovered=$discovered",
                            "interopDiscoveredCount" to transport.discoveredPeers.value.size.toString(),
                            "interopTransportMessage" to transport.capabilityMessage.value
                        )
                    )
                    throw AssertionError("discovery timeout; discovered=$discovered")
                }
                val sendTarget = if (bearer == MeshBearer.WIFI_DIRECT) target.key else recipientTrust.peerId
                val result = transport.sendEncrypted(sendTarget, packet)
                emitInteropStatus(
                    mapOf(
                        "interopTransportMessage" to transport.capabilityMessage.value,
                        "interopSendOk" to result.isSuccess.toString(),
                        "interopSendError" to (result.exceptionOrNull()?.message ?: ""),
                        "interopPacketId" to header.packetId,
                        "interopDiscoveredKey" to target.key,
                        "interopDiscoveredLabel" to target.label,
                        "interopBleMultipleAdvertisement" to bluetoothMultipleAdvertisement(context).toString(),
                        "interopSourceCommit" to BuildConfig.SOURCE_COMMIT
                    )
                )
                assertTrue("radio send failed: ${result.exceptionOrNull()?.message}", result.isSuccess)
            } finally {
                transport.stopDiscovery()
                transport.setForeground(false)
                scenario.close()
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class InteropReceiveTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun receiveEncryptedPacketOverRadio() = runBlocking {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val args = interopArguments()
        val bearer = if (args.getString("mode") == "WIFI") MeshBearer.WIFI_DIRECT else MeshBearer.BLE
        val token = args.getString("fixtureToken") ?: "interop"
        val senderTrust = MantleTrustCardCodec.decode(
            requireNotNull(args.getString("peerTrustCard")) { "peerTrustCard argument is required" }
        )
        val identity = AndroidMeshIdentityStore(context).loadOrCreate("Interop Device")
        val dbName = "interop_recv_${bearer.name.lowercase()}.db"
        context.deleteDatabase(dbName)
        VaultDatabase.open(context, dbName).useVault { db ->
            val repository = VaultRepository(db.dao()) { EntitlementSnapshot(EntitlementTier.LIFETIME_PRO) }
            repository.pairMeshPeer(senderTrust.toEntity())
            val service = MantleMeshService(
                { identity },
                { EntitlementSnapshot(EntitlementTier.LIFETIME_PRO) },
                { repository.meshPeers.first().map { it.toTrust() } },
                { packetId -> repository.meshLedgerContains(packetId) },
                { decoded, bytes, signatureHex ->
                    repository.recordReceivedMeshPacket(
                        MeshLedgerEntity(
                            packetId = decoded.header.packetId,
                            senderPeerId = decoded.header.senderPeerId,
                            packetType = decoded.header.packetType.name,
                            cborPayload = bytes.copyOf(),
                            signatureHex = signatureHex,
                            receivedAtUtc = System.currentTimeMillis()
                        ),
                        (decoded.payload as? PinSharePayload)?.pins.orEmpty()
                    )
                }
            )
            val transport = AndroidMeshTransport(context) { identity.peerId }
            try {
                transport.setForeground(true)
                emitInteropStatus(
                    mapOf(
                        "interopReceiverReady" to "true",
                        "interopPeerId" to identity.peerId,
                        "interopSourceCommit" to BuildConfig.SOURCE_COMMIT
                    )
                )
                transport.startDiscovery(setOf(bearer))
                kotlinx.coroutines.delay(2000)
                emitInteropStatus(
                    mapOf(
                        "interopTransportMessage" to transport.capabilityMessage.value,
                        "interopActiveBearers" to transport.activeBearers.value.toString(),
                        "interopDiscoveredCount" to transport.discoveredPeers.value.size.toString()
                    )
                )
                val packet = withTimeoutOrNull(90_000) { transport.incomingPackets.first() }
                    ?: run {
                        // Diagnostic: the advertised-key reassembly gate drops
                        // chunks silently when this map is empty, so record it.
                        val discovered = transport.discoveredPeers.value
                        val senderKey = BleAdvertisedKey.hexForPeer(senderTrust.peerId)
                        emitInteropStatus(
                            mapOf(
                                "interopDiscoveredAtTimeout" to discovered.size.toString(),
                                "interopDiscoveredKeysAtTimeout" to discovered.map { it.key }.toString(),
                                "interopSenderKey" to senderKey,
                                "interopSenderKeyKnown" to discovered.any { it.key.equals(senderKey, ignoreCase = true) }.toString(),
                                "interopTransportMessageAtTimeout" to transport.capabilityMessage.value
                            )
                        )
                        error("no radio packet received within 90 s")
                    }
                val decoded = service.receive(packet.cborPayload)
                val payload = decoded.payload as? PinSharePayload
                    ?: error("expected PIN_SHARE payload, got ${decoded.payload}")
                val titles = payload.pins.map { it.title }
                assertTrue("shared pin title missing: $titles", titles.contains("Shared-$token"))
                assertFalse("secret pin leaked: $titles", titles.any { it.contains("Secret-$token") })
                assertFalse("private pin leaked: $titles", titles.any { it.contains("Private-$token") })
                val storedTitles = db.dao().pins().map { it.title }
                assertTrue(storedTitles.contains("Shared-$token"))
                assertFalse(storedTitles.any { it.contains("Secret-$token") })
                assertFalse(storedTitles.any { it.contains("Private-$token") })
                emitInteropStatus(
                    mapOf(
                        "interopReceived" to "true",
                        "interopPacketId" to decoded.header.packetId,
                        "interopPinTitles" to titles.joinToString("|"),
                        "interopSecretAbsent" to (!payload.pins.any { it.title.contains("Secret-$token") }).toString(),
                        "interopSourceCommit" to BuildConfig.SOURCE_COMMIT
                    )
                )
                assertNotNull(decoded.header.packetId)
            } finally {
                transport.stopDiscovery()
                transport.setForeground(false)
                scenario.close()
            }
        }
    }
}
