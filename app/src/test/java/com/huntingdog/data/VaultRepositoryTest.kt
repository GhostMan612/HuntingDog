// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.core.vault.TransferGeofence
import com.huntingdog.core.vault.TransferJournal
import com.huntingdog.core.vault.TransferPin
import com.huntingdog.core.vault.VaultTransferPayload
import com.huntingdog.data.vault.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class VaultRepositoryTest {
    private val dao = FakeVaultDao()
    private val vault = VaultRepository(dao)

    private fun secretSpot() = VaultPin(
        id = "secret-1", type = PinType.SECRET_FISHING_SPOT, title = "quiet water",
        lat = 46.0, lon = -94.5, createdAtUtc = 1, updatedAtUtc = 1
    )

    @Test fun secretSpotCannotBeReclassified() = runTest {
        vault.addPin(secretSpot())
        val failure = runCatching {
            vault.editPin(secretSpot().copy(type = PinType.TRAIL_MARKER, title = "retyped"))
        }
        assertTrue(failure.isFailure)
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        assertTrue(failure.exceptionOrNull()!!.message!!.contains("cannot be reclassified"))
        assertEquals(PinType.SECRET_FISHING_SPOT, dao.pins().single().type)
        assertEquals("quiet water", dao.pins().single().title)
    }

    @Test fun secretSpotEditKeepingTypeSucceeds() = runTest {
        vault.addPin(secretSpot())
        vault.editPin(secretSpot().copy(title = "quieter water"))
        assertEquals("quieter water", dao.pins().single().title)
        assertEquals(PinType.SECRET_FISHING_SPOT, dao.pins().single().type)
    }

    @Test fun nonSecretPinCanBeRetyped() = runTest {
        val pin = VaultPin("camp-1", PinType.CAMP, "camp", 46.0, -94.5, createdAtUtc = 1, updatedAtUtc = 1)
        vault.addPin(pin)
        vault.editPin(pin.copy(type = PinType.TRAIL_MARKER))
        assertEquals(PinType.TRAIL_MARKER, dao.pins().single().type)
    }

    @Test fun vaultTransferImportIsIdempotentAndSkipsSecretRetype() = runTest {
        vault.addPin(secretSpot())
        val payload = VaultTransferPayload(
            formatVersion = 1,
            exportedAtUtc = 100L,
            sourceEdition = "free",
            itemCounts = mapOf("pins" to 2, "journal" to 1),
            pins = listOf(
                TransferPin(
                    id = "secret-1", type = "TRAIL_MARKER", title = "retyped secret",
                    lat = 46.0, lon = -94.5, visibility = "EXPORTABLE",
                    createdAtUtc = 1, updatedAtUtc = 2
                ),
                TransferPin(
                    id = "stand-1", type = "STAND_BLIND", title = "North Stand",
                    lat = 46.1, lon = -94.6, visibility = "TRUSTED_MESH",
                    createdAtUtc = 3, updatedAtUtc = 3
                )
            ),
            journal = listOf(
                TransferJournal(id = "entry-1", title = "Wind", body = "NW wind", createdAtUtc = 50L)
            )
        )
        val first = vault.importVaultTransfer(payload)
        assertEquals(1, first.pins)
        assertEquals(1, first.journal)
        assertEquals(1, first.skippedRetypes)
        val second = vault.importVaultTransfer(payload)
        assertEquals(first, second)
        assertEquals(2, dao.pins().size)
        assertEquals(PinType.SECRET_FISHING_SPOT, dao.pins().single { it.id == "secret-1" }.type)
    }

    // HD-10: a tombstone is merge history, not a visible pin - it must not
    // hold a Free slot.
    @Test fun pinLimitCountsLivePinsNotTombstones() = runTest {
        vault.addPin(VaultPin("live-1", PinType.CAMP, "camp", 46.0, -94.5, createdAtUtc = 1, updatedAtUtc = 1))
        vault.addPin(VaultPin("gone-1", PinType.CAMP, "old camp", 46.1, -94.6, createdAtUtc = 1, updatedAtUtc = 1))
        vault.deletePin("gone-1")
        assertEquals(1, dao.pinCount())
        assertEquals(listOf("gone-1"), dao.deletedPinIds())
    }

    // HD-03: a local tombstone wins over an archive - a deleted private
    // location must never come back as a normal pin.
    @Test fun importSkipsLocallyDeletedPinsAndCountsThem() = runTest {
        vault.addPin(VaultPin("stand-1", PinType.STAND_BLIND, "Stand", 46.0, -94.5, createdAtUtc = 1, updatedAtUtc = 1))
        vault.deletePin("stand-1")
        val payload = VaultTransferPayload(
            formatVersion = 1,
            exportedAtUtc = 100L,
            sourceEdition = "free",
            itemCounts = mapOf("pins" to 1),
            pins = listOf(
                TransferPin(
                    id = "stand-1", type = "STAND_BLIND", title = "Stand (archive)",
                    lat = 46.0, lon = -94.5, visibility = "PRIVATE_VAULT",
                    createdAtUtc = 1, updatedAtUtc = 2
                )
            )
        )
        val counts = vault.importVaultTransfer(payload)
        assertEquals(0, counts.pins)
        assertEquals(1, counts.skippedTombstones)
        assertTrue(dao.pins().single().deletedFlag)
    }

    // HD-03: a journal entry whose pin is not reachable after the import is
    // detached, never restored as a dangling reference.
    @Test fun importDetachesJournalReferencesToMissingPins() = runTest {
        val payload = VaultTransferPayload(
            formatVersion = 1,
            exportedAtUtc = 100L,
            sourceEdition = "free",
            itemCounts = mapOf("journal" to 1),
            journal = listOf(
                TransferJournal(id = "entry-1", title = "Wind", body = "NW", createdAtUtc = 50L, pinId = "missing-pin")
            )
        )
        vault.importVaultTransfer(payload)
        assertNull(dao.journal().single().pinId)
    }

    // HD-11: an archive without a zone keeps the destination's boundary.
    @Test fun importKeepsDestinationZoneWhenArchiveHasNone() = runTest {
        val zone = PinGeofence(circleRadiusM = 250)
        vault.addPin(
            VaultPin("stand-1", PinType.STAND_BLIND, "Stand", 46.0, -94.5, createdAtUtc = 1, updatedAtUtc = 1, geofence = zone)
        )
        val payload = VaultTransferPayload(
            formatVersion = 1,
            exportedAtUtc = 100L,
            sourceEdition = "free",
            itemCounts = mapOf("pins" to 1),
            pins = listOf(
                TransferPin(
                    id = "stand-1", type = "STAND_BLIND", title = "Stand", lat = 46.0, lon = -94.5,
                    visibility = "PRIVATE_VAULT", createdAtUtc = 1, updatedAtUtc = 2
                )
            )
        )
        vault.importVaultTransfer(payload)
        assertEquals(zone, dao.pins().single { it.id == "stand-1" }.geofence)
    }

    // HD-11: a zone carried by the archive is restored.
    @Test fun importRestoresArchiveZone() = runTest {
        val payload = VaultTransferPayload(
            formatVersion = 1,
            exportedAtUtc = 100L,
            sourceEdition = "free",
            itemCounts = mapOf("pins" to 1),
            pins = listOf(
                TransferPin(
                    id = "stand-2", type = "STAND_BLIND", title = "Stand", lat = 46.0, lon = -94.5,
                    visibility = "PRIVATE_VAULT", createdAtUtc = 1, updatedAtUtc = 2,
                    geofence = TransferGeofence(circleRadiusM = 400, notifyExit = true)
                )
            )
        )
        vault.importVaultTransfer(payload)
        assertEquals(
            PinGeofence(circleRadiusM = 400, notifyExit = true),
            dao.pins().single { it.id == "stand-2" }.geofence
        )
    }

    @Test fun editOfMissingPinStillFails() = runTest {
        val failure = runCatching {
            vault.editPin(secretSpot().copy(id = "missing"))
        }
        assertTrue(failure.isFailure)
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
    }

    // A-P3-4: imports are new private records. The invariant used to live only
    // at the single production caller; the repository now forces it.
    @Test fun spatialImportForcesPrivateVisibility() = runTest {
        val exported = VaultPin(
            "imp-1", PinType.CAMP, "camp", 46.0, -94.5,
            visibility = PinVisibility.EXPORTABLE, createdAtUtc = 1, updatedAtUtc = 1
        )
        vault.importSpatial(listOf(exported), emptyList())
        assertEquals(PinVisibility.PRIVATE_VAULT, dao.pins().single().visibility)
    }

    // G5: lastSeenUtc was only updated on receive. A successful send is
    // contact too.
    @Test fun notePeerContactUpdatesLastSeen() = runTest {
        val peer = MeshPeerEntity("peer-1", "Partner", "a".repeat(64), "b".repeat(64))
        vault.pairMeshPeer(peer)
        assertNull(dao.peers().single().lastSeenUtc)
        vault.notePeerContact("peer-1", 12345L)
        assertEquals(12345L, dao.peers().single().lastSeenUtc)
    }

    private class FakeVaultDao : VaultDao {
        private val pinFlow = MutableStateFlow<List<VaultPin>>(emptyList())
        private val journalFlow = MutableStateFlow<List<JournalEntry>>(emptyList())
        private val trackFlow = MutableStateFlow<List<BreadcrumbTrack>>(emptyList())
        private val peerFlow = MutableStateFlow<List<MeshPeerEntity>>(emptyList())
        private val ledgerList = mutableListOf<MeshLedgerEntity>()
        private val droneFlow = MutableStateFlow<List<DroneMissionEntity>>(emptyList())
        override fun observePins() = pinFlow
        override suspend fun pins() = pinFlow.value
    override suspend fun visiblePins() = pins().filter { !it.deletedFlag }
        override suspend fun meshCandidates() = VaultPolicy.meshExport(pins())
        override suspend fun insertPin(pin: VaultPin) {
            check(pins().none { it.id == pin.id })
            pinFlow.value += pin
        }
        override suspend fun updatePin(pin: VaultPin): Int {
            if (pins().none { it.id == pin.id }) return 0
            pinFlow.value = pins().map { if (it.id == pin.id) pin else it }
            return 1
        }
        override suspend fun pinCount() = pinFlow.value.count { !it.deletedFlag }
        override suspend fun deletePin(id: String, deletedAtUtc: Long) {
            pinFlow.value = pins().map {
                if (it.id == id) it.copy(deletedFlag = true, deletedAtUtc = deletedAtUtc) else it
            }
        }

        override suspend fun hardDeletePin(id: String) {
            pinFlow.value = pins().filterNot { it.id == id }
        }
        override suspend fun deletedPinIds() = pins().filter { it.deletedFlag }.map { it.id }
        override suspend fun ledgerPage(limit: Int, offset: Int) =
            ledgerList.sortedWith(
                compareByDescending<MeshLedgerEntity> { it.receivedAtUtc }.thenBy { it.packetId }
            ).drop(offset).take(limit)
        override suspend fun ledgerTotalCount() = ledgerList.size
        override suspend fun pruneLedger(senderPeerId: String, cutoffUtc: Long): Int {
            val before = ledgerList.size
            val newestFirst = ledgerList.sortedWith(
                compareByDescending<MeshLedgerEntity> { it.receivedAtUtc }.thenBy { it.packetId })
            val keepGlobal = newestFirst.take(MESH_LEDGER_MAX_ENTRIES).map { it.packetId }.toSet()
            val keepSender = newestFirst.filter { it.senderPeerId == senderPeerId }
                .take(MESH_LEDGER_MAX_PER_SENDER).map { it.packetId }.toSet()
            ledgerList.removeAll { entry ->
                entry.receivedAtUtc < cutoffUtc || entry.packetId !in keepGlobal ||
                    (entry.senderPeerId == senderPeerId && entry.packetId !in keepSender)
            }
            return before - ledgerList.size
        }
        override fun observeTracks() = trackFlow
        override suspend fun trackById(id: String) = trackFlow.value.firstOrNull { it.id == id }
        override suspend fun insertTrack(track: BreadcrumbTrack) { trackFlow.value += track }
        override suspend fun updateTrack(track: BreadcrumbTrack): Int {
            if (trackFlow.value.none { it.id == track.id }) return 0
            trackFlow.value = trackFlow.value.map { if (it.id == track.id) track else it }
            return 1
        }
        override suspend fun deleteTrack(id: String) { trackFlow.value = trackFlow.value.filterNot { it.id == id } }
        override fun observeJournal() = journalFlow
        override suspend fun journal() = journalFlow.value
        override suspend fun insertJournal(entry: JournalEntry) { journalFlow.value += entry }
        override suspend fun upsertPin(pin: VaultPin) {
            pinFlow.value = pins().filterNot { it.id == pin.id } + pin
        }
        override suspend fun upsertTrack(track: BreadcrumbTrack) {
            trackFlow.value = trackFlow.value.filterNot { it.id == track.id } + track
        }
        override suspend fun upsertJournal(entry: JournalEntry) {
            journalFlow.value = journal().filterNot { it.id == entry.id } + entry
        }
        override suspend fun deleteJournal(id: String) { journalFlow.value = journal().filterNot { it.id == id } }
        override fun observePeers() = peerFlow
        override suspend fun peers() = peerFlow.value
        override suspend fun peerById(peerId: String) = peerFlow.value.firstOrNull { it.peerId == peerId }
        override suspend fun peerByEd25519PublicKey(publicKeyHex: String) =
            peerFlow.value.firstOrNull { it.ed25519PubkeyHex == publicKeyHex }
        override suspend fun insertPeer(peer: MeshPeerEntity) {
            check(peers().none { it.peerId == peer.peerId || it.ed25519PubkeyHex == peer.ed25519PubkeyHex })
            peerFlow.value += peer
        }
        override suspend fun updatePeerLastSeen(peerId: String, seenAtUtc: Long): Int {
            if (peers().none { it.peerId == peerId }) return 0
            peerFlow.value = peers().map { if (it.peerId == peerId) it.copy(lastSeenUtc = seenAtUtc) else it }
            return 1
        }
        override fun observeLedger(): Flow<List<MeshLedgerEntity>> = MutableStateFlow(ledgerList.toList())
        override suspend fun ledger() = ledgerList.toList()
        override suspend fun ledgerCount(packetId: String) = ledgerList.count { it.packetId == packetId }
        override suspend fun insertLedger(entry: MeshLedgerEntity) {
            check(ledgerList.none { it.packetId == entry.packetId })
            ledgerList += entry
        }
        override fun observeDroneMissions() = droneFlow
        override suspend fun droneMissions() = droneFlow.value
        override suspend fun insertDroneMission(mission: DroneMissionEntity) {
            check(droneFlow.value.none { it.id == mission.id })
            droneFlow.value += mission
        }
        override suspend fun deleteDroneMission(id: String) {
            droneFlow.value = droneFlow.value.filterNot { it.id == id }
        }
    }
}
