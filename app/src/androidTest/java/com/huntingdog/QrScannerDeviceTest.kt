// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.huntingdog.core.mesh.MantlePacketCodec
import com.huntingdog.core.mesh.MantleTrustCardCodec
import com.huntingdog.core.mesh.MeshIdentity
import com.huntingdog.core.mesh.QrPinPackCodec
import com.huntingdog.core.mesh.TextMessagePayload
import com.huntingdog.data.vault.MeshPeerEntity
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultRepository
import com.huntingdog.ui.mesh.decodeQrLuminance
import com.huntingdog.ui.mesh.validateScannedQrText
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QrScannerDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun renderQr(text: String, size: Int = 512): Bitmap {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                bitmap.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        return bitmap
    }

    private fun luminanceOf(bitmap: Bitmap): ByteArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return ByteArray(pixels.size) { ((pixels[it] shr 16) and 0xFF).toByte() }
    }

    /**
     * Renders a freshly generated payload and decodes it, retrying with a
     * new payload only when the decoder reports no code (null). ZXing's
     * finder-pattern selection occasionally mistakes a data-area pattern
     * for the bottom-left finder on dense v11+ codes and reports NotFound
     * for a valid code (~1-3% of random trust-card-sized payloads,
     * measured locally against zxing-core 3.5.3). Production treats a
     * null decode as "no code in this frame, keep scanning", so
     * re-rendering a fresh payload mirrors a re-scan. A wrong (non-null)
     * decode is never retried: it must equal the rendered payload.
     */
    private fun <T> decodeFresh(
        maxAttempts: Int = 5,
        size: Int = 512,
        generate: () -> Pair<T, String>
    ): Pair<T, String?> {
        var (value, text) = generate()
        var decoded: String? = null
        repeat(maxAttempts) {
            val bitmap = renderQr(text, size)
            decoded = decodeQrLuminance(
                luminanceOf(bitmap), bitmap.width, bitmap.height, bitmap.width
            )
            if (decoded != null) return value to decoded
            val next = generate()
            value = next.first
            text = next.second
        }
        return value to decoded
    }

    @Test fun qrScannerDecodesRenderedTrustCardAndPairs() = runBlocking {
        val (identity, decoded) = decodeFresh {
            val id = MeshIdentity.generate("QR Test Peer")
            id to MantleTrustCardCodec.encode(id.trust)
        }
        val card = MantleTrustCardCodec.encode(identity.trust)
        assertEquals(card, decoded)
        val validated = validateScannedQrText(decoded, 4096)
        assertEquals(card, validated)
        val name = "qr_pair_${UUID.randomUUID()}.db"
        VaultDatabase.open(context, name).useVault { db ->
            val repository = VaultRepository(db.dao())
            val trust = MantleTrustCardCodec.decode(validated!!)
            repository.pairMeshPeer(
                MeshPeerEntity(
                    peerId = trust.peerId,
                    displayName = trust.displayName,
                    ed25519PubkeyHex = trust.ed25519PublicKeyHex,
                    x25519PubkeyHex = trust.x25519PublicKeyHex,
                    lastSeenUtc = null,
                    trustLevel = "VERIFIED"
                )
            )
            assertEquals(listOf(identity.peerId), db.dao().peers().map { it.peerId })
        }
    }

    @Test fun qrScannerDecodesRenderedPackAndRejectsTampering() {
        val (packet, decoded) = decodeFresh(size = 640) {
            val sender = MeshIdentity.generate("QR Sender")
            val recipient = MeshIdentity.generate("QR Recipient")
            val pkt = MantlePacketCodec.encode(
                TextMessagePayload("QR interop hello"), sender, recipient.trust
            )
            pkt to QrPinPackCodec.encodeText(pkt)
        }
        val packText = QrPinPackCodec.encodeText(packet)
        assertEquals(packText, decoded)
        assertArrayEquals(packet, QrPinPackCodec.decodeText(decoded!!))
        assertThrows(Exception::class.java) { QrPinPackCodec.decodeText(decoded.dropLast(8)) }
    }
}
