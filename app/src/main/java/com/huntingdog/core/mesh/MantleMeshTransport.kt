// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import kotlinx.coroutines.flow.Flow

enum class MeshBearer {
    BLE,
    WIFI_DIRECT,
    MESHTASTIC_LORA,
    QR_OFFLINE
}

data class SignedMeshPacket(
    val packetId: String,
    val senderPeerId: String,
    val packetType: String,
    val cborPayload: ByteArray,
    val signatureHex: String,
    val bearer: MeshBearer
)

interface MantleMeshTransport {
    val incomingPackets: Flow<SignedMeshPacket>
    suspend fun startDiscovery(bearers: Set<MeshBearer>)
    suspend fun stopDiscovery()
    suspend fun sendEncrypted(peerId: String, packet: SignedMeshPacket): Result<Unit>
}
