// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.mesh

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrPayloadTest {
    @Test fun validationTrimsAndBoundsPayloads() {
        assertEquals("HDTRUST1.abc", validateScannedQrText("  HDTRUST1.abc  ", 4096))
        assertNull(validateScannedQrText("", 4096))
        assertNull(validateScannedQrText("   ", 4096))
        assertNull(validateScannedQrText(null, 4096))
        assertNull(validateScannedQrText("x".repeat(4097), 4096))
        assertEquals("x".repeat(4096), validateScannedQrText("x".repeat(4096), 4096))
    }

    @Test fun luminanceDecoderReadsRenderedQr() {
        val text = "HDTRUST1." + "Ab3_-xY9".repeat(12)
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 256, 256)
        val width = matrix.width
        val height = matrix.height
        val luminance = ByteArray(width * height) { index ->
            val x = index % width
            val y = index / width
            if (matrix.get(x, y)) 0 else 0xFF.toByte()
        }
        assertEquals(text, decodeQrLuminance(luminance, width, height, width))
    }

    @Test fun luminanceDecoderRejectsBlankFrames() {
        assertNull(decodeQrLuminance(ByteArray(64 * 64) { 0xFF.toByte() }, 64, 64, 64))
        assertNull(decodeQrLuminance(ByteArray(0), 0, 0, 0))
    }

    @Test fun trustCardSizedPayloadFitsQrCapacity() {
        val text = "HDTRUST1." + "a".repeat(300)
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 384, 384)
        assertTrue(matrix.width > 0)
    }
}
