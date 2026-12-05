// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import com.huntingdog.core.mesh.DiscoveredMeshPeer
import com.huntingdog.core.mesh.MeshBearer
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
    val ledger: List<MeshLedgerEntity> = emptyList(),
    val decodedLedger: Map<String, String> = emptyMap(),
    val discoveredPeers: List<DiscoveredMeshPeer> = emptyList(),
    val activeBearers: Set<MeshBearer> = emptySet(),
    val transportMessage: String = "Mesh radios are stopped.",
    val generatedPack: String = "",
    val generatedForPeerId: String = "",
    val lastDecoded: String = "",
    val message: String = "Sovereign Mantle identity/trust initialization is pending."
)
