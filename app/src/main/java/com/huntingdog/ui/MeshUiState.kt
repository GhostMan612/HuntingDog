// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import com.huntingdog.core.mesh.DiscoveredMeshPeer
import com.huntingdog.core.mesh.MeshBearer
import com.huntingdog.core.mesh.SosBroadcastPack
import com.huntingdog.data.vault.MeshLedgerEntity
import com.huntingdog.data.vault.MeshPeerEntity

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
    val ledger: List<MeshLedgerEntity> = emptyList(),
    val decodedLedger: Map<String, String> = emptyMap(),
    val discoveredPeers: List<DiscoveredMeshPeer> = emptyList(),
    val activeBearers: Set<MeshBearer> = emptySet(),
    val transportMessage: String = "Mesh radios are stopped.",
    val generatedPack: String = "",
    val generatedForPeerId: String = "",
    // REA 8I: one generated SOS pack per paired peer from activateMeshSos().
    // The mesh has no broadcast primitive, so a broadcast is one pack per peer.
    val sosPacks: List<SosBroadcastPack> = emptyList(),
    val lastDecoded: String = "",
    val message: String = "Sovereign Mantle identity/trust initialization is pending."
)
