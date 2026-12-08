// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the shared-folder downloader (Part D, spec §7 + D6/D7):
 * the pure [SharedGgufDownloaderLogic] decisions and the
 * [SharedGgufDownloader] transport, driven with a fake
 * [HttpsURLConnection] serving bytes from memory (same pattern as
 * [GgufModelStoreTest]) — no network, no SAF, no real 1.1 GB file.
 *
 * The "shared folder" here is a plain temp dir behind the copy-in /
 * index lambdas; the real SAF copy-in ([SharedGgufStore.copyIntoSharedFolder])
 * is covered by the device leg (§G). A real download is never run in CI.
 */
class SharedGgufDownloaderTest {
    private val root = Files.createTempDirectory("shared-gguf-download-test").toFile()
    private val cacheDir = File(root, "cache").apply { mkdirs() }
    private val sharedDir = File(root, "shared").apply { mkdirs() }
    private val bytes = ByteArray(64).apply { "GGUF".toByteArray().copyInto(this); this[4] = 3 }

    private fun sha(data: ByteArray): String =
        GgufModelStore.hex(MessageDigest.getInstance("SHA-256").digest(data))

    private fun entry(
        data: ByteArray = bytes,
        url: String = "https://models.test/model.gguf"
    ) = SharedCatalogEntry("Test-0.1B", "test-0.1b-q4_k_m.gguf", 0.1, "Q4_K_M", data.size.toLong(), url, sha(data))

    private fun present(
        file: String = "test-0.1b-q4_k_m.gguf",
        sha256: String = sha(bytes)
    ) = SharedModelInfo(
        file = file, name = "Test-0.1B", arch = "test", quant = "Q4_K_M",
        paramsB = 0.1, paramsSource = "header", bytes = 64,
        sha256 = sha256, verified = false, source = SharedModelSource.BOTH,
        recognized = true
    )

    private inner class Harness(connection: HttpsURLConnection? = null) {
        val copies = mutableListOf<Pair<File, String>>()
        val indexed = mutableListOf<SharedModelEntry>()
        val downloader = SharedGgufDownloader(
            cacheDir = cacheDir,
            packageName = "com.huntingdog",
            connectionFactory = { requireNotNull(connection) },
            copyIntoSharedFolder = { temp, filename ->
                copies.add(temp to filename)
                temp.copyTo(File(sharedDir, filename), overwrite = true)
                true
            },
            appendIndexEntry = { indexed.add(it) }
        )
    }

    @After fun clean() { root.deleteRecursively() }

    // ---- pure decisions (SharedGgufDownloaderLogic) ----

    @Test fun dedupeBySha256AdoptsWithoutDownloading() {
        val decision = SharedGgufDownloaderLogic.decide(entry(), listOf(present(file = "other-name.gguf")))
        assertTrue(decision is SharedDownloadDecision.AlreadyPresent)
        assertEquals("other-name.gguf", (decision as SharedDownloadDecision.AlreadyPresent).file)
        assertEquals(sha(bytes), decision.sha256)
    }

    @Test fun filenameCollisionWithDifferentHashSurfacesWithoutOverwrite() {
        val decision = SharedGgufDownloaderLogic.decide(entry(), listOf(present(sha256 = sha("other".toByteArray()))))
        assertTrue(decision is SharedDownloadDecision.FilenameCollision)
        val collision = decision as SharedDownloadDecision.FilenameCollision
        assertEquals("test-0.1b-q4_k_m.gguf", collision.file)
        assertEquals(sha(bytes), collision.expectedSha256)
    }

    @Test fun unpinnedEntryNeedsUserSuppliedHash() {
        val qwen = SharedModelCatalog.entries.single { it.name == "Qwen3.5-0.8B" }
        val decision = SharedGgufDownloaderLogic.decide(qwen, emptyList())
        assertTrue(decision is SharedDownloadDecision.Unpinned)
    }

    @Test fun pinnedAbsentEntryNeedsDownload() {
        val decision = SharedGgufDownloaderLogic.decide(entry(), emptyList())
        assertTrue(decision is SharedDownloadDecision.NeedsDownload)
        assertEquals(entry(), (decision as SharedDownloadDecision.NeedsDownload).entry)
    }

    @Test fun withDownloadedEntryReplacesStaleSameFileEntry() {
        val base = SharedModelsIndex(
            models = listOf(
                SharedModelEntry(file = "test-0.1b-q4_k_m.gguf", name = "Test-0.1B", sha256 = sha("old".toByteArray()))
            )
        )
        val downloaded = SharedGgufDownloaderLogic.indexEntryForDownload(
            entry(), "2026-12-06T19:00:00Z", "com.huntingdog"
        )
        val updated = SharedGgufDownloaderLogic.withDownloadedEntry(
            base, downloaded, "2026-12-06T19:00:00Z", "com.huntingdog"
        )
        assertEquals(1, updated.models.size)
        assertEquals(sha(bytes), updated.models.single().sha256)
        assertEquals("com.huntingdog", updated.models.single().addedBy)
    }

    // ---- transport: verified download ----

    @Test fun verifiedDownloadCopiesToSharedFolderAndIndexes() = runBlocking {
        val connection = SharedDownloadConnection(bytes)
        val progress = mutableListOf<ModelTransferProgress>()
        val harness = Harness(connection)
        val downloaded = harness.downloader.download(entry(), progress::add)
        assertEquals("test-0.1b-q4_k_m.gguf", downloaded.file)
        assertEquals(sha(bytes), downloaded.sha256)
        assertEquals("com.huntingdog", downloaded.addedBy)
        assertTrue(downloaded.verifiedAt.isNotBlank())
        assertEquals(downloaded.verifiedAt, downloaded.addedAt)
        assertEquals(bytes.toList(), File(sharedDir, "test-0.1b-q4_k_m.gguf").readBytes().toList())
        assertEquals(1, harness.copies.size)
        assertEquals(listOf(downloaded), harness.indexed)
        assertEquals(ModelTransferProgress(0, 64), progress.first())
        assertEquals(ModelTransferProgress(64, 64), progress.last())
        assertEquals(30_000, connection.readTimeout)
        assertEquals(30_000, connection.connectTimeout)
        assertFalse(connection.instanceFollowRedirects)
        assertTrue(connection.disconnected)
        // No temp or resume file left in the cache after a verified copy-in.
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test fun unpinnedEntryRefusesWithoutAnyNetwork() = runBlocking {
        var connectionsOpened = 0
        val noNetwork = SharedGgufDownloader(
            cacheDir = cacheDir, packageName = "com.huntingdog",
            connectionFactory = { connectionsOpened++; error("connection must not be opened") },
            copyIntoSharedFolder = { _, _ -> error("copy must not be attempted") },
            appendIndexEntry = { error("index must not be written") }
        )
        val qwen = SharedModelCatalog.entries.single { it.name == "Qwen3.5-0.8B" }
        val failure = runCatching { noNetwork.download(qwen) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(0, connectionsOpened)
        assertTrue(sharedDir.listFiles().orEmpty().isEmpty())
    }

    @Test fun hashMismatchDeletesTempAndLeavesNoSharedFile() = runBlocking {
        val tampered = bytes.copyOf().apply { this[63] = 1 }
        val connection = SharedDownloadConnection(tampered)
        val harness = Harness(connection)
        val failure = runCatching { harness.downloader.download(entry()) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(failure!!.message!!.contains("failed verification"))
        assertTrue(failure.message!!.contains(sha(bytes)))
        assertTrue(harness.copies.isEmpty())
        assertTrue(harness.indexed.isEmpty())
        assertTrue(sharedDir.listFiles().orEmpty().isEmpty())
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test fun wrongMagicCannotBeInstalledEvenWithMatchingHash() = runBlocking {
        val data = bytes.copyOf().apply { this[0] = 0 }
        val connection = SharedDownloadConnection(data)
        val harness = Harness(connection)
        val failure = runCatching { harness.downloader.download(entry(data)) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(harness.copies.isEmpty())
        assertTrue(sharedDir.listFiles().orEmpty().isEmpty())
    }

    @Test fun cancelLeavesNoPartialInSharedFolder() = runBlocking {
        val latch = CountDownLatch(1)
        val connection = SharedDownloadConnection(
            bytes, stream = BlockingInputStream(bytes, latch)
        )
        val harness = Harness(connection)
        val job = launch(Dispatchers.IO) { harness.downloader.download(entry()) }
        delay(200)
        job.cancel()
        latch.countDown()
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(harness.copies.isEmpty())
        assertTrue(harness.indexed.isEmpty())
        assertTrue(sharedDir.listFiles().orEmpty().isEmpty())
        // The cache .partial is kept for resume — it is NOT in the shared folder.
        assertTrue(File(cacheDir, entry().file + ".partial").isFile)
    }

    // ---- transport: Range resume (legacy core cases, adapted) ----

    @Test fun rangeResumeRehashesStoredOffsetAndInstalls() = runBlocking {
        File(cacheDir, entry().file + ".partial").apply { writeBytes(bytes.copyOf(24)) }
        val connection = SharedDownloadConnection(bytes.copyOfRange(24, 64), length = 40, code = 206,
            contentRange = "bytes 24-63/64")
        val progress = mutableListOf<ModelTransferProgress>()
        val harness = Harness(connection)
        harness.downloader.download(entry(), progress::add)
        assertEquals(bytes.toList(), File(sharedDir, "test-0.1b-q4_k_m.gguf").readBytes().toList())
        assertEquals("bytes=24-", connection.getRequestProperty("Range"))
        assertEquals(ModelTransferProgress(24, 64), progress.first())
        assertEquals(ModelTransferProgress(64, 64), progress.last())
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test fun rangeResumeRejectsServerOffsetMismatch() = runBlocking {
        File(cacheDir, entry().file + ".partial").apply { writeBytes(bytes.copyOf(24)) }
        val connection = SharedDownloadConnection(bytes.copyOfRange(24, 64), length = 40, code = 206,
            contentRange = "bytes 0-39/64")
        val harness = Harness(connection)
        val failure = runCatching { harness.downloader.download(entry()) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(harness.copies.isEmpty())
        assertTrue(sharedDir.listFiles().orEmpty().isEmpty())
    }

    @Test fun serverIgnoringRangeRestartsFromZero() = runBlocking {
        File(cacheDir, entry().file + ".partial").apply { writeBytes(bytes.copyOf(24)) }
        val connection = SharedDownloadConnection(bytes, code = 200)
        val harness = Harness(connection)
        harness.downloader.download(entry())
        assertEquals(bytes.toList(), File(sharedDir, "test-0.1b-q4_k_m.gguf").readBytes().toList())
        assertEquals("bytes=24-", connection.getRequestProperty("Range"))
    }

    @Test fun completePartialInstallsWithoutAnyNetwork() = runBlocking {
        File(cacheDir, entry().file + ".partial").apply { writeBytes(bytes) }
        var connectionsOpened = 0
        val noNetwork = SharedGgufDownloader(
            cacheDir = cacheDir, packageName = "com.huntingdog",
            connectionFactory = { connectionsOpened++; error("connection must not be opened") },
            copyIntoSharedFolder = { temp, filename ->
                temp.copyTo(File(sharedDir, filename), overwrite = true)
                true
            },
            appendIndexEntry = {}
        )
        noNetwork.download(entry())
        assertEquals(0, connectionsOpened)
        assertEquals(bytes.toList(), File(sharedDir, "test-0.1b-q4_k_m.gguf").readBytes().toList())
    }

    @Test fun totalDeadlineAbortsTricklingDownload() = runBlocking {
        val clockValues = listOf(0L, 0L, 10_000L).iterator()
        val clock = { if (clockValues.hasNext()) clockValues.next() else 10_000L }
        val connection = SharedDownloadConnection(bytes, length = 64)
        val harness = SharedGgufDownloader(
            cacheDir = cacheDir, packageName = "com.huntingdog",
            connectionFactory = { connection },
            copyIntoSharedFolder = { _, _ -> error("copy must not be attempted") },
            appendIndexEntry = { error("index must not be written") },
            totalTimeoutMs = 1_000L, nowMillis = clock
        )
        val failure = runCatching { harness.download(entry()) }.exceptionOrNull()
        assertTrue(failure is InterruptedIOException)
        assertTrue(sharedDir.listFiles().orEmpty().isEmpty())
    }

    private class BlockingInputStream(private val data: ByteArray, private val latch: CountDownLatch) : InputStream() {
        private var position = 0
        override fun read(): Int = throw UnsupportedOperationException("use read(byte[], int, int)")
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= 10) {
                latch.await(10, TimeUnit.SECONDS)
                return -1
            }
            val count = minOf(length, 10 - position)
            data.copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }
    }

    private class SharedDownloadConnection(
        private val data: ByteArray, private val length: Long = data.size.toLong(), private val code: Int = 200,
        private val contentRange: String? = null, private val stream: InputStream? = null
    ) : HttpsURLConnection(URL("https://models.test/model.gguf")) {
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getContentLengthLong() = length
        override fun getHeaderField(name: String): String? =
            if (name.equals("Content-Range", ignoreCase = true)) contentRange else super.getHeaderField(name)
        override fun getInputStream(): InputStream = stream ?: ByteArrayInputStream(data)
        override fun getCipherSuite() = "test-fixture"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }
}
