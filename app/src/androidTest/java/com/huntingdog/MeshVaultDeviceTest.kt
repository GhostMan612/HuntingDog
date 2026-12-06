// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.mesh.MantlePacketCodec
import com.huntingdog.core.mesh.MantlePayload
import com.huntingdog.core.mesh.MeshBearer
import com.huntingdog.core.mesh.MeshIdentity
import com.huntingdog.core.mesh.PinSharePayload
import com.huntingdog.core.mesh.SosBeaconPayload
import com.huntingdog.core.mesh.StandStatusPayload
import com.huntingdog.core.mesh.TextMessagePayload
import com.huntingdog.data.vault.JournalEntry
import com.huntingdog.data.vault.MeshLedgerEntity
import com.huntingdog.data.vault.MeshPeerEntity
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultRepository
import com.huntingdog.ui.FieldViewModel
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MeshVaultDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val sender = MeshIdentity.fromSeeds("Mesh Sender", seed(21), seed(80))
    private val recipient = MeshIdentity.fromSeeds("Mesh Recipient", seed(120), seed(180))
    private val secretPin = VaultPin(
        "mesh-secret", PinType.SECRET_FISHING_SPOT, "Never shared",
        45.0, -93.0, createdAtUtc = 1, updatedAtUtc = 1
    )
    private val sharedPin = VaultPin(
        "mesh-shared", PinType.CAMP, "Partner camp",
        46.0, -94.5, visibility = PinVisibility.TRUSTED_MESH,
        createdAtUtc = 1, updatedAtUtc = 1
    )

    @Test fun versionTwoMigrationToThreePreservesDataAndPersistsMesh() = runBlocking {
        val name = "mesh_migration_${UUID.randomUUID()}.db"
        val peer = sender.trust.toEntity()
        val ledger = ledgerFor(sharedPin)
        VaultDatabase.open(context, name).useVault { db ->
            val repository = VaultRepository(db.dao())
            repository.addPin(secretPin)
            db.dao().insertJournal(JournalEntry("mesh-entry", "Retained", "encrypted-mesh-sentinel", 1))
            db.dao().insertPeer(peer)
            db.dao().insertLedger(ledger)
            db.openHelper.writableDatabase.execSQL("DROP TABLE mesh_ledger")
            db.openHelper.writableDatabase.execSQL("DROP TABLE mesh_peers")
            // v2 had no tombstone columns (Plan D, vault v5); a genuine v2
            // forge drops them so Migration(4,5) can add them back.
            db.openHelper.writableDatabase.execSQL("ALTER TABLE tactical_pins DROP COLUMN deleted")
            db.openHelper.writableDatabase.execSQL("ALTER TABLE tactical_pins DROP COLUMN deleted_at_utc")
            db.openHelper.writableDatabase.execSQL("PRAGMA user_version=2")
            db.openHelper.writableDatabase.execSQL(
                "UPDATE room_master_table SET identity_hash='6a101cb48601ea5ee99dd1cdf52ec4fa' WHERE id=42"
            )
        }
        VaultDatabase.open(context, name).useVault { db ->
            assertEquals("mesh-secret", db.dao().pins().single().id)
            assertEquals("encrypted-mesh-sentinel", db.dao().journal().single().body)
            assertTrue(db.dao().peers().isEmpty())
            assertTrue(db.dao().ledger().isEmpty())
            val repository = VaultRepository(db.dao())
            repository.pairMeshPeer(peer)
            assertTrue(repository.recordReceivedMeshPacket(ledger, listOf(sharedPin)))
            assertFalse(repository.recordReceivedMeshPacket(ledger, listOf(sharedPin)))
        }
        VaultDatabase.open(context, name).useVault { db ->
            assertEquals(listOf(peer.copy(lastSeenUtc = 1000)), db.dao().peers())
            assertEquals(1, db.dao().ledger().size)
            assertEquals(2, db.dao().pins().size)
            assertEquals(1, db.dao().pins().count { it.visibility == PinVisibility.TRUSTED_MESH })
        }
    }

    @Test fun meshSecretOutboundRejectedAndReceivedPinsStayEncrypted() = runBlocking {
        val name = "mesh_device_${UUID.randomUUID()}.db"
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.encodePinShare(listOf(sharedPin.copy(type = PinType.SECRET_FISHING_SPOT)), sender, recipient.trust)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MantlePacketCodec.encodePinShare(listOf(secretPin.copy(visibility = PinVisibility.TRUSTED_MESH)), sender, recipient.trust)
        }
        val encoded = MantlePacketCodec.encodePinShare(listOf(sharedPin), sender, recipient.trust)
        val decoded = MantlePacketCodec.decode(encoded, recipient, mapOf(sender.peerId to sender.trust))
        assertEquals(PinSharePayload(listOf(sharedPin)), decoded.payload)
        VaultDatabase.open(context, name).useVault { db ->
            val repository = VaultRepository(db.dao())
            repository.pairMeshPeer(sender.trust.toEntity())
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.recordReceivedMeshPacket(
                        ledgerFor(secretPin.copy(visibility = PinVisibility.TRUSTED_MESH)),
                        listOf(secretPin.copy(visibility = PinVisibility.TRUSTED_MESH))
                    )
                }
            }
            assertTrue(
                repository.recordReceivedMeshPacket(
                    ledgerFor(sharedPin, encoded),
                    (decoded.payload as PinSharePayload).pins
                )
            )
            assertTrue(repository.meshLedgerContains(decoded.header.packetId))
            assertEquals(1, db.dao().pins().size)
        }
        val raw = context.getDatabasePath(name).readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("Partner camp"))
        VaultDatabase.open(context, name).useVault { db ->
            assertEquals("Partner camp", db.dao().pins().single().title)
            assertEquals(PinVisibility.TRUSTED_MESH, db.dao().pins().single().visibility)
        }
    }

    @Test fun receivedTextSosAndStandPayloadsPersistAndDecodeAfterReopen() = runBlocking {
        val name = "ledger_persist_${UUID.randomUUID()}.db"
        val payloads = listOf<MantlePayload>(
            TextMessagePayload("Meet at the landing"),
            SosBeaconPayload(latitude = 46.1, longitude = -94.6, message = "Need help at camp", atUtc = 1000),
            StandStatusPayload("OCCUPIED", 999999)
        )
        val entries = payloads.map { payload ->
            val encoded = MantlePacketCodec.encode(payload, sender, recipient.trust)
            ledgerFor(sharedPin, encoded)
        }
        VaultDatabase.open(context, name).useVault { db ->
            val repository = VaultRepository(db.dao())
            repository.pairMeshPeer(sender.trust.toEntity())
            entries.forEach { entry ->
                assertTrue(repository.recordReceivedMeshPacket(entry, emptyList()))
            }
        }
        VaultDatabase.open(context, name).useVault { db ->
            val stored = VaultRepository(db.dao()).ledgerEntries()
            assertEquals(3, stored.size)
            val decoded = stored.map { entry ->
                MantlePacketCodec.decode(entry.cborPayload, recipient, mapOf(sender.peerId to sender.trust)) { false }.payload
            }
            assertEquals(payloads.toSet(), decoded.toSet())
        }
    }

    // Plan D, A-P2-15: a tombstone wins locally. A second PIN_SHARE of the
    // same pin from the peer (new packetId, so not a replay) is recorded in
    // the ledger but the pin itself is dropped, not resurrected.
    @Test fun deletedPinIsNotResurrectedByReshare() = runBlocking {
        val name = "tombstone_reshare_${UUID.randomUUID()}.db"
        val encoded = MantlePacketCodec.encodePinShare(listOf(sharedPin), sender, recipient.trust)
        VaultDatabase.open(context, name).useVault { db ->
            val repository = VaultRepository(db.dao())
            repository.pairMeshPeer(sender.trust.toEntity())
            assertTrue(repository.recordReceivedMeshPacket(ledgerFor(sharedPin, encoded), listOf(sharedPin)))
            repository.deletePin(sharedPin.id)
            assertTrue(db.dao().pins().single().deleted)
            val reshare = MantlePacketCodec.encodePinShare(listOf(sharedPin), sender, recipient.trust)
            assertTrue(repository.recordReceivedMeshPacket(ledgerFor(sharedPin, reshare), listOf(sharedPin)))
            assertEquals(1, db.dao().pins().size)
            assertTrue(db.dao().pins().single().deleted)
            assertTrue(db.dao().observePins().first().isEmpty())
            assertEquals(2, db.dao().ledger().size)
        }
    }

    @Test fun meshSheetReachableAndFreeIsReceiveOnly() {
        compose.onNodeWithText("Vault").performClick()
        compose.onNodeWithText("Open Sovereign Mantle Mesh").assertIsDisplayed().performClick()
        compose.onNodeWithText("Sovereign Mantle Mesh").assertIsDisplayed()
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("NO GNSS FIX", substring = true).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText("SOS will include coordinates", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        if (BuildConfig.IS_PRO_EDITION) {
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Create text pack").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Create text pack").assertExists()
        } else {
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Free receive-only", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Free receive-only", substring = true).performScrollTo().assertExists()
        }
    }

    @Test fun meshDiscoveryCleanupOnActivityStop() {
        val reference = AtomicReference<FieldViewModel>()
        compose.activityRule.scenario.onActivity { activity ->
            reference.set(ViewModelProvider(activity)[FieldViewModel::class.java])
        }
        val model = reference.get()
        val transport = model.meshTransport
        val isEmulator = Build.FINGERPRINT.startsWith("generic") || Build.PRODUCT.startsWith("sdk")
        runBlocking {
            transport.setForeground(true)
            if (!isEmulator) {
                transport.startDiscovery(setOf(MeshBearer.BLE, MeshBearer.WIFI_DIRECT))
            }
        }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        runBlocking {
            withTimeout(5000) { transport.activeBearers.filter { it.isEmpty() }.first() }
        }
        assertTrue(transport.activeBearers.value.isEmpty())
    }

    private fun ledgerFor(pin: VaultPin, encoded: ByteArray? = null): MeshLedgerEntity {
        val envelopeBytes = encoded ?: MantlePacketCodec.encodePinShare(listOf(sharedPin), sender, recipient.trust)
        val envelope = MantlePacketCodec.decodeHeader(envelopeBytes)
        return MeshLedgerEntity(
            packetId = envelope.header.packetId,
            senderPeerId = envelope.header.senderPeerId,
            packetType = envelope.header.packetType.name,
            cborPayload = envelopeBytes,
            signatureHex = com.huntingdog.core.mesh.MeshKeyMaterial.hex(envelope.signature),
            receivedAtUtc = 1000
        )
    }

    private fun com.huntingdog.core.mesh.PeerTrust.toEntity() = MeshPeerEntity(
        peerId = peerId,
        displayName = displayName,
        ed25519PubkeyHex = ed25519PublicKeyHex,
        x25519PubkeyHex = x25519PublicKeyHex,
        lastSeenUtc = null,
        trustLevel = "VERIFIED"
    )

    private fun seed(start: Int): ByteArray = ByteArray(32) { index -> (start + index).toByte() }
}
