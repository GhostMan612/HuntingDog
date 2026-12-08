// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import com.huntingdog.core.HeavyTransferGuard
import java.io.File
import java.io.DataInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

// A-P2-18: a model spec carries its weight licence. `weightLicense` names the
// licence the publisher distributes the weights under (for example
// "Apache-2.0", "MIT", "CC-BY-4.0", "Llama 2 Community License"); "UNKNOWN"
// means no licence was recorded. `commercialOk` is true only when that licence
// permits commercial use. A commercial-use claim with no named licence is
// rejected: a nameless licence cannot be checked. The licence is enforced at
// download time (see `download`); specs reconstructed from installed files by
// `installed()` carry the defaults, because the on-disk filename is a content
// address (tier + SHA-256) and records no licence — the committed model
// manifest (`manifests/gguf_models.json`) is the licence record for known
// models, and the download UI requires a named licence for every download.
data class GgufModelSpec(
    val tier: HoundModelTier,
    val sizeBytes: Long,
    val sha256: String,
    val weightLicense: String = "UNKNOWN",
    val commercialOk: Boolean = false
) {
    init {
        require(sizeBytes >= 8 && sizeBytes <= Long.MAX_VALUE / 2) { "Invalid expected model size" }
        require(sha256.matches(Regex("[a-f0-9]{64}"))) { "Expected SHA-256 must be 64 lowercase hex digits" }
        require(weightLicense.isNotBlank() && weightLicense.length <= 128) {
            "Weight licence must name a licence (or UNKNOWN)"
        }
        require(!commercialOk || weightLicense != "UNKNOWN") {
            "A commercial-use claim requires a named weight licence"
        }
    }
    val filename: String get() = "${tier.name.lowercase()}-$sha256.gguf"
}

data class ModelTransferProgress(val receivedBytes: Long, val contentLength: Long?)

class GgufModelStore(
    private val directory: File,
    private val hardware: () -> HoundHardware,
    private val requireAccess: () -> Unit,
    private val connectionFactory: (URI) -> HttpsURLConnection = { it.toURL().openConnection() as HttpsURLConnection },
    // A-P2-18: the Pro flavour refuses non-commercial weight licences at
    // download time. Injected (rather than read from BuildConfig here) so unit
    // tests can exercise both flavours; FieldViewModel passes
    // `{ BuildConfig.IS_PRO_EDITION }`.
    private val isProEdition: () -> Boolean = { false },
    // A-P2-20 (subsumes prior I2): a total download deadline alongside the
    // 30 s per-read timeouts, so a trickling server cannot pin the
    // @Synchronized store indefinitely. Ten minutes bounds a multi-GB model
    // on a slow link while still failing a stalled transfer loudly.
    private val totalTimeoutMs: Long = TOTAL_DOWNLOAD_TIMEOUT_MS,
    private val nowMillis: () -> Long = System::currentTimeMillis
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
            // A-P2-18: the licence gate runs before any network connection is
            // opened, and before the address is fetched. A non-commercial licence
            // in the Pro flavour is refused here, not after bytes have moved.
            require(!isProEdition() || spec.commercialOk) {
                "Model licence '${spec.weightLicense}' is not cleared for commercial use; the Pro edition cannot download it"
            }
            check(directory.isDirectory || directory.mkdirs()) { "Model directory unavailable" }
            val deadlineMs = nowMillis() + totalTimeoutMs
            // A-P2-20: Range resume onto the deterministic `.partial` file for
            // this spec. The stored prefix is re-hashed from disk (see
            // `hashPartial`); the server's word for the offset is never trusted —
            // a 206 response must carry a Content-Range starting exactly at the
            // re-hashed offset, and the final SHA-256 still covers every byte.
            val partial = File(directory, spec.filename + PARTIAL_SUFFIX)
            val magic = ByteArray(4)
            var resumed = 0L
            var digest = MessageDigest.getInstance("SHA-256")
            if (partial.isFile) {
                val seeded = hashPartial(partial, spec, magic)
                if (seeded != null) {
                    resumed = seeded.offset
                    digest = seeded.digest
                } else {
                    // Unusable prefix (overlong or unreadable): discard it and
                    // restart from zero rather than trusting partial bytes.
                    partial.delete()
                    digest = MessageDigest.getInstance("SHA-256")
                }
            }
            if (resumed == spec.sizeBytes) {
                // The whole model is already on disk from an interrupted
                // transfer; verify it locally and install it without any network.
                require(magic.contentEquals("GGUF".toByteArray(Charsets.US_ASCII))) { "Invalid GGUF magic" }
                require(hex(digest.digest()) == spec.sha256) { "Model SHA-256 mismatch" }
                requireAccess()
                val target = File(directory, spec.filename)
                Files.move(partial.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                return@runExclusive target
            }
            if (nowMillis() > deadlineMs) {
                throw InterruptedIOException("Model download exceeded the total deadline of ${totalTimeoutMs}ms")
            }
            val connection = connectionFactory(uri)
            connection.connectTimeout = READ_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (resumed > 0) connection.setRequestProperty("Range", "bytes=$resumed-")
            try {
                val code = connection.responseCode
                require(connection.contentEncoding == null || connection.contentEncoding.equals("identity", true)) { "Encoded model response rejected" }
                if (resumed > 0 && code == 206) {
                    val rangeStart = parseContentRangeStart(connection.getHeaderField("Content-Range"))
                    require(rangeStart == resumed) {
                        "Server resumed at ${rangeStart ?: "unknown"}, expected $resumed; refusing to trust the offset"
                    }
                    val remaining = connection.contentLengthLong.takeIf { it >= 0 }
                    require(remaining == null || remaining == spec.sizeBytes - resumed) {
                        "Content-Length does not match the remaining model size"
                    }
                    return@runExclusive connection.inputStream.use {
                        install(spec, it, spec.sizeBytes, progress, partial, resumed, digest, magic, deadlineMs)
                    }
                }
                require(code == 200) { "Download requires a direct HTTPS 200 response; redirects are not followed" }
                if (resumed > 0) {
                    // The server ignored the Range request: discard the prefix
                    // and restart from zero rather than appending to a stale one.
                    partial.delete()
                    digest = MessageDigest.getInstance("SHA-256")
                    magic.fill(0)
                    resumed = 0
                }
                val length = connection.contentLengthLong.takeIf { it >= 0 }
                require(length == null || length == spec.sizeBytes) { "Content-Length does not match expected model size" }
                return@runExclusive connection.inputStream.use {
                    install(spec, it, length, progress, partial, resumed, digest, magic, deadlineMs)
                }
            } finally {
                connection.disconnect()
            }
        }

    // Re-hashes the stored `.partial` prefix from disk and captures its GGUF
    // magic bytes. Returns the offset and the digest seeded with the stored
    // bytes, or null when the prefix is unusable (longer than the expected
    // model, or unreadable). `install` continues hashing from the stored
    // offset instead of restarting — and instead of trusting any server claim
    // about what those bytes are.
    private data class PartialSeed(val offset: Long, val digest: MessageDigest)

    private fun hashPartial(partial: File, spec: GgufModelSpec, magic: ByteArray): PartialSeed? {
        if (partial.length() > spec.sizeBytes) return null
        val digest = MessageDigest.getInstance("SHA-256")
        return try {
            var count = 0L
            partial.inputStream().use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    for (index in 0 until minOf(read, (4 - count).coerceAtLeast(0).toInt())) {
                        magic[count.toInt() + index] = buffer[index]
                    }
                    digest.update(buffer, 0, read)
                    count += read
                }
            }
            if (count != partial.length()) null else PartialSeed(count, digest)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseContentRangeStart(header: String?): Long? {
        if (header == null) return null
        val match = Regex("""bytes (\d+)-\d+/\d+""").find(header.trim()) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    private fun install(
        spec: GgufModelSpec,
        source: InputStream,
        length: Long?,
        progress: (ModelTransferProgress) -> Unit,
        partial: File? = null,
        startOffset: Long = 0,
        seededDigest: MessageDigest? = null,
        seededMagic: ByteArray? = null,
        deadlineMs: Long = Long.MAX_VALUE
    ): File {
        requireAccess()
        val advice = HardwareTierAdvisor.advise(hardware(), spec.sizeBytes)
        require(advice.tier != null) { advice.reason }
        require(advice.tier == spec.tier) { "Model tier does not match this hardware" }
        check(directory.isDirectory || directory.mkdirs()) { "Model directory unavailable" }
        // A-P2-20: downloads write to the deterministic `.partial` file so a
        // later `download` can resume them; local imports keep a fresh temp
        // file. A failed download KEEPS its `.partial` for resume; a failed
        // import deletes its temp file as before.
        val temporary = partial ?: File.createTempFile("model-", PARTIAL_SUFFIX, directory)
        val keepOnFailure = partial != null
        try {
            val digest = seededDigest ?: MessageDigest.getInstance("SHA-256")
            val magic = seededMagic?.copyOf() ?: ByteArray(4)
            var count = startOffset
            FileOutputStream(temporary, partial != null).use { output ->
                val buffer = ByteArray(128 * 1024)
                progress(ModelTransferProgress(count, length))
                while (true) {
                    requireAccess()
                    if (nowMillis() > deadlineMs) {
                        throw InterruptedIOException("Model download exceeded the total deadline of ${totalTimeoutMs}ms")
                    }
                    if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Model transfer cancelled")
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
            if (!keepOnFailure) temporary.delete()
        }
    }

    @Synchronized
    fun discoveredGgufFiles(sharedDirectory: File?): List<File> {
        val found = mutableListOf<File>()
        directory.listFiles()?.filter { it.isFile && SovereignGgufDirs.isGgufFileName(it.name) }
            ?.let(found::addAll)
        if (sharedDirectory != null && sharedDirectory.isDirectory && sharedDirectory.canRead()) {
            runCatching {
                sharedDirectory.listFiles()
                    ?.filter { it.isFile && SovereignGgufDirs.isGgufFileName(it.name) }
                    ?.let(found::addAll)
            }
        }
        return found
            .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
            .sortedBy { it.name.lowercase() }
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
        const val TOTAL_DOWNLOAD_TIMEOUT_MS = 10 * 60 * 1000L
        const val PARTIAL_SUFFIX = ".partial"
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

object SovereignGgufDirs {
    const val SHARED_DIR_NAME = ".Sovereign_GGUFs"
    const val DEFAULT_EXTERNAL_ROOT = "/storage/emulated/0"

    fun sharedRootPath(externalRoot: String): String {
        val root = externalRoot.trim().trimEnd('/').ifBlank { DEFAULT_EXTERNAL_ROOT }
        return "$root/$SHARED_DIR_NAME"
    }

    fun isGgufFileName(name: String): Boolean =
        name.length > 5 &&
            name.lowercase().endsWith(".gguf") &&
            !name.contains('/') &&
            !name.contains('\\')

    fun ggufFileNames(names: Collection<String>): List<String> =
        names.filter { isGgufFileName(it) }.distinct().sorted()

    fun displayNames(files: List<File>): List<String> =
        files.filter { it.isFile && isGgufFileName(it.name) }
            .sortedBy { it.name.lowercase() }
            .map { "${it.name} (${it.length()} bytes)" }
}

object GgufImportGuard {
    enum class Outcome {
        COPIED,
        SKIPPED_INVALID_MAGIC,
        SKIPPED_EXISTS,
        SKIPPED_SIZE_MISMATCH,
        FAILED
    }

    private val MAGIC = byteArrayOf(0x47, 0x47, 0x55, 0x46)

    fun hasGgufMagic(header: ByteArray): Boolean =
        header.size >= 4 &&
            header[0] == MAGIC[0] && header[1] == MAGIC[1] &&
            header[2] == MAGIC[2] && header[3] == MAGIC[3]

    fun hasSufficientStorage(availableBytes: Long, requiredBytes: Long?): Boolean =
        requiredBytes == null || requiredBytes < 0 || availableBytes >= requiredBytes

    fun copyValidated(input: InputStream, target: File, expectedSize: Long?): Outcome {
        if (target.exists()) return Outcome.SKIPPED_EXISTS
        val header = ByteArray(4)
        var headerRead = 0
        try {
            while (headerRead < 4) {
                val read = input.read(header, headerRead, 4 - headerRead)
                if (read < 0) break
                headerRead += read
            }
        } catch (_: Exception) {
            return Outcome.FAILED
        }
        if (headerRead < 4 || !hasGgufMagic(header)) return Outcome.SKIPPED_INVALID_MAGIC
        val parent = target.parentFile ?: return Outcome.FAILED
        parent.mkdirs()
        val temporary = File(parent, target.name + ".tmp")
        try {
            var count = 4L
            FileOutputStream(temporary).use { output ->
                output.write(header)
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    output.write(buffer, 0, read)
                    count += read
                }
                output.fd.sync()
            }
            if (expectedSize != null && expectedSize >= 0 && count != expectedSize) {
                temporary.delete()
                return Outcome.SKIPPED_SIZE_MISMATCH
            }
            if (!temporary.renameTo(target)) {
                temporary.delete()
                return Outcome.FAILED
            }
            return Outcome.COPIED
        } catch (_: Exception) {
            runCatching { temporary.delete() }
            return Outcome.FAILED
        } finally {
            runCatching { if (temporary.exists()) temporary.delete() }
        }
    }
}
