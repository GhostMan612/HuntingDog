// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Progress of an in-flight shared-folder download (Part D), for the UI. */
data class SharedDownloadProgress(
    val file: String,
    val receivedBytes: Long,
    val totalBytes: Long?,
    /** "Queued" | "Downloading" | "Verifying" | "Copying into shared folder". */
    val phase: String
)

/**
 * Shared-folder downloader (Part D, spec §7 + D6/D7): catalog-entry in,
 * verified shared-folder file out, with the index entry to prove it.
 *
 * Transport — the in-repo legacy core, adapted, not re-invented: the HTTP
 * rules are [GgufModelStore]'s (`HttpsURLConnection`, Range resume onto a
 * deterministic `.partial` file, strict `Content-Range` start validation,
 * discard of the prefix when the server ignores Range, SHA-256 + GGUF
 * magic verification, 30 s per-read timeouts with a 10-minute total
 * deadline, no redirects, identity encoding, credential-free HTTPS only).
 * The two deliberate divergences from the legacy core are stated here:
 *
 * 1. The temp file lives in the app cache, NOT in the shared folder
 *    (spec D6), and the final install is a SAF `ContentResolver` stream
 *    copy-in — `DocumentFile` has no atomic rename into the folder, so
 *    "atomic rename" applies to `models.json` (spec D7, via
 *    [SharedGgufStore.writeIndex]), not to the model file. That is why
 *    this is the D6 + `.partial` core, not ".part/atomic rename".
 * 2. A hash mismatch deletes the cache temp (the bytes are wrong, so
 *    keeping them for resume is useless); the legacy core keeps its
 *    `.partial` on every failure. A complete-but-wrong-hash `.partial`
 *    is likewise deleted instead of failing forever on the next attempt.
 *    A cancelled or interrupted download keeps its `.partial` in the
 *    cache for resume — but no partial ever lands in the shared folder,
 *    because the copy-in happens only after the hash verifies.
 *
 * The tier/headroom check lives with the caller ([com.huntingdog.ui.FieldViewModel],
 * mirroring `loadSharedModel`): this class only downloads what it is told
 * to, for a pinned catalog entry ([SharedCatalogEntry.sourceUrl] +
 * [SharedCatalogEntry.expectedSha256] — an unpinned entry is refused
 * before any network opens). The index write is best effort (the index
 * is advisory, spec D7) and never fails a completed download.
 */
class SharedGgufDownloader internal constructor(
    private val cacheDir: File,
    private val packageName: String,
    private val connectionFactory: (URI) -> HttpsURLConnection = { it.toURL().openConnection() as HttpsURLConnection },
    private val copyIntoSharedFolder: (tempFile: File, filename: String) -> Boolean,
    private val appendIndexEntry: (SharedModelEntry) -> Unit,
    private val totalTimeoutMs: Long = GgufModelStore.TOTAL_DOWNLOAD_TIMEOUT_MS,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val nowIso: () -> String = { Instant.now().toString() }
) {
    /**
     * Downloads [entry] into the shared folder and returns the index entry
     * written for it. [progress] reports received bytes against the
     * expected size; [onPhase] reports the phase transitions. Throws on
     * any failure: a hash mismatch deletes the cache temp and leaves no
     * file in the shared folder; a failed copy-in deletes any partial
     * shared file the copy created. Cancellation keeps the cache
     * `.partial` for resume and leaves no file in the shared folder.
     */
    suspend fun download(
        entry: SharedCatalogEntry,
        progress: (ModelTransferProgress) -> Unit = {},
        onPhase: (String) -> Unit = {}
    ): SharedModelEntry {
        val expectedSha = entry.expectedSha256?.lowercase()
            ?.takeIf { SharedGgufIndex.isValidSha256(it) }
            ?: throw IllegalArgumentException(
                "Model ${entry.name} has no pinned SHA-256; download needs a user-supplied expected hash (supply the publisher URL and expected SHA-256 in the shared-folder download dialog)."
            )
        val uri = GgufModelStore.requireHttps(entry.sourceUrl)
        val expectedBytes = entry.approxBytes
        require(expectedBytes > 0) { "Model ${entry.name} has no expected size" }
        check(cacheDir.isDirectory || cacheDir.mkdirs()) { "Download cache unavailable" }
        val deadlineMs = nowMillis() + totalTimeoutMs
        val partial = File(cacheDir, entry.file + GgufModelStore.PARTIAL_SUFFIX)
        val magic = ByteArray(4)
        var resumed = 0L
        var digest = MessageDigest.getInstance("SHA-256")
        if (partial.isFile) {
            val seeded = hashPartial(partial, expectedBytes, magic)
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
        if (resumed == expectedBytes) {
            // The whole model is already in the cache from an interrupted
            // transfer; verify it locally and copy it in without any network.
            require(magic.contentEquals("GGUF".toByteArray(Charsets.US_ASCII))) { "Invalid GGUF magic" }
            if (GgufModelStore.hex(digest.digest()) != expectedSha) {
                partial.delete()
                throw IllegalStateException("Model SHA-256 mismatch")
            }
            onPhase("Copying into shared folder")
            return finishDownload(entry, partial)
        }
        if (nowMillis() > deadlineMs) {
            throw InterruptedIOException("Model download exceeded the total deadline of ${totalTimeoutMs}ms")
        }
        onPhase("Downloading")
        val connection = connectionFactory(uri)
        connection.connectTimeout = GgufModelStore.READ_TIMEOUT_MS
        connection.readTimeout = GgufModelStore.READ_TIMEOUT_MS
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (resumed > 0) connection.setRequestProperty("Range", "bytes=$resumed-")
        val count: Long
        try {
            val code = connection.responseCode
            require(connection.contentEncoding == null || connection.contentEncoding.equals("identity", true)) {
                "Encoded model response rejected"
            }
            count = if (resumed > 0 && code == 206) {
                val rangeStart = parseContentRangeStart(connection.getHeaderField("Content-Range"))
                require(rangeStart == resumed) {
                    "Server resumed at ${rangeStart ?: "unknown"}, expected $resumed; refusing to trust the offset"
                }
                val remaining = connection.contentLengthLong.takeIf { it >= 0 }
                require(remaining == null || remaining == expectedBytes - resumed) {
                    "Content-Length does not match the remaining model size"
                }
                connection.inputStream.use {
                    streamIntoPartial(it, partial, expectedBytes, resumed, digest, magic, deadlineMs, progress)
                }
            } else {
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
                require(length == null || length == expectedBytes) {
                    "Content-Length does not match expected model size"
                }
                connection.inputStream.use {
                    streamIntoPartial(it, partial, expectedBytes, resumed, digest, magic, deadlineMs, progress)
                }
            }
        } finally {
            connection.disconnect()
        }
        onPhase("Verifying")
        require(count == expectedBytes) { "Model truncated" }
        require(magic.contentEquals("GGUF".toByteArray(Charsets.US_ASCII))) { "Invalid GGUF magic" }
        if (GgufModelStore.hex(digest.digest()) != expectedSha) {
            partial.delete()
            throw IllegalStateException(
                "Model ${entry.name} failed verification: the downloaded SHA-256 does not match the expected $expectedSha. No file was left in the shared folder."
            )
        }
        onPhase("Copying into shared folder")
        return finishDownload(entry, partial)
    }

    private fun finishDownload(entry: SharedCatalogEntry, partial: File): SharedModelEntry {
        val copied = runCatching { copyIntoSharedFolder(partial, entry.file) }.getOrDefault(false)
        if (!copied) {
            throw IllegalStateException(
                "Could not copy ${entry.name} into the shared folder — the grant may have been lost. No partial file was left in the shared folder."
            )
        }
        partial.delete()
        val indexEntry = SharedGgufDownloaderLogic.indexEntryForDownload(entry, nowIso(), packageName)
        runCatching { appendIndexEntry(indexEntry) }
        return indexEntry
    }

    // Re-hashes the stored `.partial` prefix from disk and captures its GGUF
    // magic bytes. Returns the offset and the digest seeded with the stored
    // bytes, or null when the prefix is unusable (longer than the expected
    // model, or unreadable). The download continues hashing from the stored
    // offset instead of restarting — and instead of trusting any server
    // claim about what those bytes are.
    private data class PartialSeed(val offset: Long, val digest: MessageDigest)

    private fun hashPartial(partial: File, expectedBytes: Long, magic: ByteArray): PartialSeed? {
        if (partial.length() > expectedBytes) return null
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

    private suspend fun streamIntoPartial(
        source: InputStream,
        partial: File,
        expectedBytes: Long,
        startOffset: Long,
        digest: MessageDigest,
        magic: ByteArray,
        deadlineMs: Long,
        progress: (ModelTransferProgress) -> Unit
    ): Long {
        var count = startOffset
        FileOutputStream(partial, startOffset > 0).use { output ->
            val buffer = ByteArray(128 * 1024)
            progress(ModelTransferProgress(count, expectedBytes))
            while (true) {
                currentCoroutineContext().ensureActive()
                if (nowMillis() > deadlineMs) {
                    throw InterruptedIOException("Model download exceeded the total deadline of ${totalTimeoutMs}ms")
                }
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Model transfer cancelled")
                val read = source.read(buffer)
                // Re-check after the (possibly blocking) read: a cancel
                // that arrived while reading must not fall through to the
                // end-of-stream break and report a truncation instead.
                currentCoroutineContext().ensureActive()
                if (read < 0) break
                if (read == 0) continue
                require(read.toLong() <= expectedBytes - count) { "Model exceeds expected size" }
                for (index in 0 until minOf(read, (4 - count).coerceAtLeast(0).toInt())) {
                    magic[count.toInt() + index] = buffer[index]
                }
                output.write(buffer, 0, read)
                digest.update(buffer, 0, read)
                count += read
                progress(ModelTransferProgress(count, expectedBytes))
            }
            output.fd.sync()
        }
        return count
    }

    companion object {
        /**
         * Production wiring: the cache temp lives in the app cache, the
         * copy-in and index append go through [SharedGgufStore] (SAF
         * stream copy + atomic `models.json` write, spec D6/D7).
         */
        fun create(context: Context, store: SharedGgufStore): SharedGgufDownloader {
            val appContext = context.applicationContext
            return SharedGgufDownloader(
                cacheDir = appContext.cacheDir,
                packageName = appContext.packageName,
                copyIntoSharedFolder = { tempFile, filename ->
                    store.copyIntoSharedFolder(tempFile, filename)
                },
                appendIndexEntry = { entry ->
                    runCatching {
                        val updated = SharedGgufDownloaderLogic.withDownloadedEntry(
                            store.readIndex(), entry, entry.verifiedAt, appContext.packageName
                        )
                        store.writeIndex(updated)
                    }
                }
            )
        }
    }
}
