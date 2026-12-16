// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.mesh

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButton
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButtonStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal fun validateScannedQrText(text: String?, maxChars: Int): String? {
    val trimmed = text?.trim().orEmpty()
    return trimmed.takeIf { it.isNotEmpty() && it.length <= maxChars }
}

internal fun decodeQrLuminance(yPlane: ByteArray, width: Int, height: Int, rowStride: Int): String? {
    if (width <= 0 || height <= 0 || rowStride < width || yPlane.isEmpty()) return null
    return try {
        val source = PlanarYUVLuminanceSource(yPlane, rowStride, height, 0, 0, width, height, false)
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true
        )
        val binary = BinaryBitmap(HybridBinarizer(source))
        // NB: MultiFormatReader.decode(BinaryBitmap) resets hints to null
        // (zxing-core 3.5.3), so hints passed via setHints() are silently
        // discarded and every format is tried — a QR module row can then
        // parse as a valid UPC-E (8 digits) and win over the QR reader.
        // Pass the hints to decode() so only QR codes are attempted.
        MultiFormatReader().decode(binary, hints).text
    } catch (_: Exception) {
        null
    }
}

internal class QrCodeAnalyzer(
    private val maxChars: Int,
    private val resultExecutor: Executor = Executor { command -> command.run() },
    private val onDecoded: (String) -> Unit
) : ImageAnalysis.Analyzer {
    private val delivered = AtomicBoolean(false)

    override fun analyze(image: ImageProxy) {
        try {
            if (delivered.get()) return
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer.duplicate()
            val tight = ByteArray(image.width * image.height)
            for (row in 0 until image.height) {
                val start = row * plane.rowStride
                if (start >= buffer.capacity()) break
                val count = minOf(buffer.capacity() - start, image.width)
                buffer.position(start)
                buffer.get(tight, row * image.width, count)
            }
            val decoded = decodeQrLuminance(tight, image.width, image.height, image.width)
            val valid = validateScannedQrText(decoded, maxChars)
            if (valid != null && delivered.compareAndSet(false, true)) {
                resultExecutor.execute { onDecoded(valid) }
            }
        } catch (_: Exception) {
            Unit
        } finally {
            image.close()
        }
    }
}

@Composable
fun QrScannerScreen(
    maxChars: Int,
    onDecoded: (String) -> Unit,
    onClose: () -> Unit,
    onManualEntry: (() -> Unit)? = null
) {
    val context: Context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var status by remember { mutableStateOf("Point the camera at a Hunting Dog QR code") }
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }
    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val analyzer = QrCodeAnalyzer(maxChars, ContextCompat.getMainExecutor(context)) { text ->
            status = "QR code captured"
            onDecoded(text)
        }
        cameraProviderFuture.addListener(
            {
                try {
                    val provider = cameraProviderFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { it.setAnalyzer(executor, analyzer) }
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                } catch (_: Exception) {
                    // A live camera scan can fail where a rendered QR test would
                    // pass; say so and keep the manual path one tap away.
                    status = "Camera unavailable on this device. Use manual entry or paste the QR text into the sheet instead."
                }
            },
            ContextCompat.getMainExecutor(context)
        )
        onDispose {
            runCatching { cameraProviderFuture.get().unbindAll() }
            executor.shutdown()
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().weight(1f))
        Text(status)
        Row(Modifier.padding(top = 8.dp)) {
            CyberdeckButton(onClick = onClose) {
                Text("Close scanner")
            }
            if (onManualEntry != null) {
                CyberdeckButton(
                    style = CyberdeckButtonStyle.Ghost,
                    onClick = onManualEntry,
                    modifier = Modifier.padding(start = 8.dp)
                ) { Text("Enter text manually") }
            }
        }
    }
}
