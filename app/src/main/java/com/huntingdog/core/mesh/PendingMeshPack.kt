// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

/**
 * Holds the single signed mesh pack awaiting radio send (Plan D, A-P2-4).
 *
 * A pack exists only between creation ([create]) and a successful radio send
 * ([clearAfterSend]). Clearing on send is what stops the sender re-sending
 * the same signed bytes: the peer rejects the replayed packetId while the UI
 * previously reported "Packet handed to …" success. The ViewModel also clears
 * its displayed QR text and recipient when this holder is cleared, so the
 * send button has nothing to send until a new pack is created.
 *
 * Pure Kotlin with no Android dependency, so the clear-after-send behaviour
 * is unit-tested on the JVM (PendingMeshPackTest).
 */
class PendingMeshPack {
    private var bytes: ByteArray? = null
    var generatedForPeerId: String = ""
        private set

    fun hasPack(): Boolean = bytes != null

    fun create(packBytes: ByteArray, peerId: String) {
        bytes = packBytes.copyOf()
        generatedForPeerId = peerId
    }

    fun bytesOrThrow(): ByteArray =
        bytes?.copyOf() ?: throw IllegalStateException("Create a mesh packet first")

    fun clearAfterSend() {
        bytes = null
        generatedForPeerId = ""
    }
}
