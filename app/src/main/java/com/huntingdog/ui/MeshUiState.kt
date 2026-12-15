// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import com.huntingdog.core.mesh.DiscoveredMeshPeer
import com.huntingdog.core.mesh.MeshBearer
import com.huntingdog.core.mesh.SosBroadcastPack
import com.huntingdog.data.vault.MeshLedgerEntity
import com.huntingdog.data.vault.MeshPeerEntity

/** Ledger rows per page in the paginated mesh ledger UI (Plan D, A-P2-9). */
const val MESH_LEDGER_PAGE_SIZE = 20

data class MeshUiState(
    val ready: Boolean = false,
    val canSend: Boolean = false,
    val busy: Boolean = false,
    val peerId: String = "",
    val fingerprint: String = "",
    val localTrustCard: String = "",
    val peers: List<MeshPeerEntity> = emptyList(),
    // Plan A (A-P2-13): peer selection lives in the VM, not in a
    // remember(state.peers) in the sheet, so a peers-list refresh can no longer
    // silently re-address the next pack to the first paired peer. It is
    // initialised once (first peer) and falls back to the first peer only when
    // the selected id disappears from the list.
    val selectedPeerId: String = "",
    /** Current ledger page only (newest first) — never the whole table (Plan D, A-P2-1/A-P2-9). */
    val ledger: List<MeshLedgerEntity> = emptyList(),
    /** Total stored ledger entries across all pages. */
    val ledgerTotal: Int = 0,
    /** Zero-based index of the page in [ledger]. */
    val ledgerPage: Int = 0,
    /** Decoded summaries for the current page only, keyed by packetId. */
    val decodedLedger: Map<String, String> = emptyMap(),
    /** PacketIds on the current page whose payload was stored but could not be decoded. */
    val undecodableLedgerIds: Set<String> = emptySet(),
    val discoveredPeers: List<DiscoveredMeshPeer> = emptyList(),
    val activeBearers: Set<MeshBearer> = emptySet(),
    val transportMessage: String = "Mesh radios are stopped.",
    // A-P3-10: receive-queue drops, counted by the transport. The count is
    // also carried in the transport message text; this field lets the UI
    // render it without parsing the message.
    val droppedPackets: Int = 0,
    val generatedPack: String = "",
    val generatedForPeerId: String = "",
    // REA 8I: one generated SOS pack per paired peer from activateMeshSos().
    // The mesh has no broadcast primitive, so a broadcast is one pack per peer.
    val sosPacks: List<SosBroadcastPack> = emptyList(),
    // HD-05: preparing packs is not sending them. Each recipient has its own
    // state; no state claims acknowledged delivery - the mesh has no ack.
    val sosSendStates: Map<String, SosSendState> = emptyMap(),
    val lastDecoded: String = "",
    val message: String = "Sovereign Mantle identity/trust initialization is pending."
)
/** Per-recipient state of one prepared SOS pack. */
enum class SosSendState {
    /** Pack created, nothing transmitted. */
    PREPARED,
    /** Handed to the send path, result not yet known. */
    SENDING,
    /** Transport accepted the packet. Delivery is NOT acknowledged. */
    SENT,
    /** The last send attempt failed; the pack is still usable. */
    FAILED
}
