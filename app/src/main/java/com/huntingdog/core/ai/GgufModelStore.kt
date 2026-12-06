// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import com.huntingdog.core.HeavyTransferGuard
import java.io.File
import java.io.DataInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

data class GgufModelSpec(val tier: HoundModelTier, val sizeBytes: Long, val sha256: String) {
    init {
        require(sizeBytes >= 8 && sizeBytes <= Long.MAX_VALUE / 2) { "Invalid expected model size" }
        require(sha256.matches(Regex("[a-f0-9]{64}"))) { "Expected SHA-256 must be 64 lowercase hex digits" }
    }
    val filename: String get() = "${tier.name.lowercase()}-$sha256.gguf"
}

data class ModelTransferProgress(val receivedBytes: Long, val contentLength: Long?)

class GgufModelStore(
    private val directory: File,
    private val hardware: () -> HoundHardware,
    private val requireAccess: () -> Unit,
    private val connectionFactory: (URI) -> HttpsURLConnection = { it.toURL().openConnection() as HttpsURLConnection }
) {
    @Synchronized
    fun importLocal(spec: GgufModelSpec, source: InputStream, progress: (ModelTransferProgress) -> Unit = {}): File =
        HeavyTransferGuard.runExclusive("GGUF model import") {
            source.use { install(spec, it, spec.sizeBytes, progress) }
        }

    @Synchronized
    fun download(spec: GgufModelSpec, address: String, progress: (ModelTransferProgress) -> Unit = {}): File =
        HeavyTransferGuard.runExclusive("GGUF model download") {
            requireAccess()
            val uri = requireHttps(address)
            val connection = connectionFactory(uri)
            connection.connectTimeout = READ_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            try {
                require(connection.responseCode == 200) { "Download requires a direct HTTPS 200 response; redirects are not followed" }
                require(connection.contentEncoding == null || connection.contentEncoding.equals("identity", true)) { "Encoded model response rejected" }
                val length = connection.contentLengthLong.takeIf { it >= 0 }
                require(length == null || length == spec.sizeBytes) { "Content-Length does not match expected model size" }
                return@runExclusive connection.inputStream.use { install(spec, it, length, progress) }
            } finally {
                connection.disconnect()
            }
        }

    private fun install(spec: GgufModelSpec, source: InputStream, length: Long?, progress: (ModelTransferProgress) -> Unit): File {
        requireAccess()
        val advice = HardwareTierAdvisor.advise(hardware(), spec.sizeBytes)
        require(advice.tier != null) { advice.reason }
        require(advice.tier == spec.tier) { "Model tier does not match this hardware" }
        check(directory.isDirectory || directory.mkdirs()) { "Model directory unavailable" }
        val temporary = File.createTempFile("model-", ".partial", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val magic = ByteArray(4)
            var count = 0L
            FileOutputStream(temporary).use { output ->
                val buffer = ByteArray(128 * 1024)
                progress(ModelTransferProgress(0, length))
                while (true) {
                    requireAccess()
                    if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("Model transfer cancelled")
                    val read = source.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    require(read.toLong() <= spec.sizeBytes - count) { "Model exceeds expected size" }
                    for (index in 0 until minOf(read, (4 - count).coerceAtLeast(0).toInt())) magic[count.toInt() + index] = buffer[index]
                    output.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    count += read
                    progress(ModelTransferProgress(count, length))
                }
                output.fd.sync()
            }
            require(count == spec.sizeBytes) { "Model truncated" }
            require(magic.contentEquals("GGUF".toByteArray(Charsets.US_ASCII))) { "Invalid GGUF magic" }
            require(hex(digest.digest()) == spec.sha256) { "Model SHA-256 mismatch" }
            requireAccess()
            val target = File(directory, spec.filename)
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    fun installed(): List<GgufModelSpec> = directory.listFiles().orEmpty().mapNotNull { file ->
        HoundModelTier.entries.firstNotNullOfOrNull { tier ->
            val prefix = "${tier.name.lowercase()}-"
            if (file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".gguf")) {
                runCatching { GgufModelSpec(tier, file.length(), file.name.removePrefix(prefix).removeSuffix(".gguf")) }.getOrNull()
            } else null
        }
    }.sortedBy { it.filename }

    @Synchronized
    fun remove(spec: GgufModelSpec) {
        val file = File(directory, spec.filename)
        check(!file.exists() || file.delete()) { "Model could not be removed" }
    }

    @Synchronized
    fun verifiedFile(spec: GgufModelSpec): File {
        requireAccess()
        val file = File(directory, spec.filename)
        require(file.isFile && file.length() == spec.sizeBytes) { "Installed model missing or changed" }
        file.inputStream().use { input ->
            val magic = ByteArray(4)
            DataInputStream(input).readFully(magic)
            require(magic.contentEquals("GGUF".toByteArray(Charsets.US_ASCII))) { "Invalid GGUF magic" }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        require(hex(digest.digest()) == spec.sha256) { "Installed model SHA-256 mismatch" }
        return file
    }

    companion object {
        const val READ_TIMEOUT_MS = 30_000
        fun requireHttps(address: String): URI {
            val uri = URI(address)
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawFragment == null) {
                "Only credential-free HTTPS model URLs are supported"
            }
            return uri
        }
        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
