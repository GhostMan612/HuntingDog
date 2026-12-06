// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class GgufModelStoreTest {
    private val root = Files.createTempDirectory("hound-model-test").toFile()
    private val bytes = ByteArray(64).apply { "GGUF".toByteArray().copyInto(this); this[4] = 3 }
    private var allowed = true
    private var free = 128L
    private fun spec(
        data: ByteArray = bytes,
        tier: HoundModelTier = HoundModelTier.LITE_1B_Q4,
        weightLicense: String = "UNKNOWN",
        commercialOk: Boolean = false
    ) = GgufModelSpec(tier, data.size.toLong(), GgufModelStore.hex(MessageDigest.getInstance("SHA-256").digest(data)), weightLicense, commercialOk)
    private fun store(
        connection: HttpsURLConnection? = null,
        pro: Boolean = false,
        totalTimeoutMs: Long = GgufModelStore.TOTAL_DOWNLOAD_TIMEOUT_MS,
        now: () -> Long = System::currentTimeMillis
    ) = GgufModelStore(root,
        { HoundHardware(3 * HardwareTierAdvisor.GIB, free, listOf("arm64-v8a")) },
        { check(allowed) }, { requireNotNull(connection) }, { pro }, totalTimeoutMs, now)
    @After fun clean() { root.deleteRecursively() }

    @Test fun verifiedLocalImportIsAtomicAndContentAddressed() {
        val file = store().importLocal(spec(), bytes.inputStream())
        assertEquals(spec().filename, file.name)
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(listOf(spec()), store().installed())
        assertEquals(file, store().verifiedFile(spec()))
        assertEquals(1, root.listFiles()!!.size)
    }
    @Test fun wrongMagicCannotBeInstalledEvenWithMatchingHash() {
        val data = bytes.copyOf().apply { this[0] = 0 }
        assertThrows(IllegalArgumentException::class.java) { store().importLocal(spec(data), data.inputStream()) }
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }
    @Test fun hashFailurePreservesPreviouslyInstalledModel() {
        val valid = store().importLocal(spec(), bytes.inputStream())
        assertThrows(IllegalArgumentException::class.java) {
            store().importLocal(spec(), bytes.copyOf().apply { this[63] = 1 }.inputStream())
        }
        assertArrayEquals(bytes, valid.readBytes())
        assertEquals(1, root.listFiles()!!.size)
    }
    @Test fun truncatedAndOverlongInputsNeverInstall() {
        for (data in listOf(bytes.copyOf(63), bytes.copyOf(65))) {
            assertThrows(IllegalArgumentException::class.java) { store().importLocal(spec(), data.inputStream()) }
            assertTrue(root.listFiles().orEmpty().isEmpty())
        }
    }
    @Test fun readFailureClosesSourceAndCleansPartial() {
        var closed = false
        val input = object : InputStream() {
            override fun read(): Int = throw IOException("read failed")
            override fun close() { closed = true }
        }
        assertThrows(IOException::class.java) { store().importLocal(spec(), input) }
        assertTrue(closed)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }
    @Test fun headroomAndTierCannotBeBypassed() {
        free = 127
        assertThrows(IllegalArgumentException::class.java) { store().importLocal(spec(), bytes.inputStream()) }
        free = 128
        assertThrows(IllegalArgumentException::class.java) { store().importLocal(spec(tier = HoundModelTier.STANDARD_3B_Q4), bytes.inputStream()) }
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }
    @Test fun entitlementIsEnforcedBeforeWriting() {
        allowed = false
        assertThrows(IllegalStateException::class.java) { store().importLocal(spec(), bytes.inputStream()) }
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }
    @Test fun progressUsesResponseContentLengthAndPerReadTimeouts() {
        val connection = ModelConnection(bytes)
        val progress = mutableListOf<ModelTransferProgress>()
        store(connection).download(spec(), "https://models.test/model.gguf", progress::add)
        assertEquals(ModelTransferProgress(64, 64), progress.last())
        assertEquals(30_000, connection.readTimeout)
        assertEquals(30_000, connection.connectTimeout)
        assertFalse(connection.instanceFollowRedirects)
        assertTrue(connection.disconnected)
    }
    @Test fun unknownContentLengthStillUsesExpectedSizeAndHash() {
        val connection = ModelConnection(bytes, length = -1)
        val progress = mutableListOf<ModelTransferProgress>()
        store(connection).download(spec(), "https://models.test/model.gguf", progress::add)
        assertNull(progress.last().contentLength)
        assertEquals(64L, progress.last().receivedBytes)
    }
    @Test fun redirectsAndMismatchedLengthAreRejected() {
        for (connection in listOf(ModelConnection(bytes, code = 302), ModelConnection(bytes, length = 1))) {
            assertThrows(IllegalArgumentException::class.java) { store(connection).download(spec(), "https://models.test/model.gguf") }
            assertTrue(connection.disconnected)
            assertTrue(root.listFiles().orEmpty().isEmpty())
        }
    }
    @Test fun onlyCredentialFreeHttpsIsAccepted() {
        for (url in listOf("http://models.test/a", "file:///a", "https://user:pass@models.test/a", "https://models.test/a#fragment")) {
            assertThrows(IllegalArgumentException::class.java) { GgufModelStore.requireHttps(url) }
        }
    }
    @Test fun changedInstalledFileFailsReverification() {
        val file = store().importLocal(spec(), bytes.inputStream())
        file.writeBytes(bytes.copyOf().apply { this[60] = 1 })
        assertThrows(IllegalArgumentException::class.java) { store().verifiedFile(spec()) }
    }
    @Test fun invalidExpectedHashAndSizeFailBeforeTransfer() {
        assertThrows(IllegalArgumentException::class.java) { GgufModelSpec(HoundModelTier.LITE_1B_Q4, 64, "../model") }
        assertThrows(IllegalArgumentException::class.java) { GgufModelSpec(HoundModelTier.LITE_1B_Q4, 0, "0".repeat(64)) }
    }
    @Test fun explicitModelRemovalWorksWithoutAccessAndDoesNotTouchOtherFiles() {
        store().importLocal(spec(), bytes.inputStream())
        val keep = File(root, "keep.md").apply { writeText("keep") }
        allowed = false
        store().remove(spec())
        assertTrue(store().installed().isEmpty())
        assertEquals("keep", keep.readText())
    }

    // A-P2-18: the Pro flavour refuses a non-commercial weight licence before
    // any network connection is opened.
    @Test fun proRejectsNonCommercialLicenceBeforeAnyConnection() {
        var connectionsOpened = 0
        val noNetwork = GgufModelStore(root,
            { HoundHardware(3 * HardwareTierAdvisor.GIB, free, listOf("arm64-v8a")) },
            { check(allowed) },
            { connectionsOpened++; error("connection must not be opened") },
            { true })
        assertThrows(IllegalArgumentException::class.java) {
            noNetwork.download(spec(weightLicense = "CC-BY-NC-4.0", commercialOk = false), "https://models.test/model.gguf")
        }
        assertEquals(0, connectionsOpened)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }
    @Test fun proRejectsUnlicensedWeightsBeforeAnyConnection() {
        var connectionsOpened = 0
        val noNetwork = GgufModelStore(root,
            { HoundHardware(3 * HardwareTierAdvisor.GIB, free, listOf("arm64-v8a")) },
            { check(allowed) },
            { connectionsOpened++; error("connection must not be opened") },
            { true })
        assertThrows(IllegalArgumentException::class.java) {
            noNetwork.download(spec(), "https://models.test/model.gguf")
        }
        assertEquals(0, connectionsOpened)
    }
    @Test fun proAcceptsCommercialLicenceAndFreeAcceptsUnknownLicence() {
        val commercial = ModelConnection(bytes)
        store(commercial, pro = true)
            .download(spec(weightLicense = "Apache-2.0", commercialOk = true), "https://models.test/model.gguf")
        assertEquals(listOf(spec(weightLicense = "Apache-2.0", commercialOk = true).filename),
            root.listFiles().orEmpty().map { it.name })
        val unknown = ModelConnection(bytes)
        store(unknown, pro = false).download(spec(), "https://models.test/model.gguf")
    }
    @Test fun commercialOkRequiresANamedLicence() {
        assertThrows(IllegalArgumentException::class.java) {
            GgufModelSpec(HoundModelTier.LITE_1B_Q4, 64, "a".repeat(64), "UNKNOWN", true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            GgufModelSpec(HoundModelTier.LITE_1B_Q4, 64, "a".repeat(64), "  ", false)
        }
    }

    // A-P2-20: Range resume re-hashes the stored `.partial` prefix from disk
    // and only appends bytes the server serves from exactly that offset.
    @Test fun rangeResumeRehashesStoredOffsetAndInstalls() {
        val partial = File(root, spec().filename + ".partial").apply { writeBytes(bytes.copyOf(24)) }
        val connection = ModelConnection(bytes.copyOfRange(24, 64), length = 40, code = 206,
            contentRange = "bytes 24-63/64")
        val progress = mutableListOf<ModelTransferProgress>()
        val file = store(connection).download(spec(), "https://models.test/model.gguf", progress::add)
        assertArrayEquals(bytes, file.readBytes())
        assertEquals("bytes=24-", connection.getRequestProperty("Range"))
        assertEquals(ModelTransferProgress(24, 64), progress.first())
        assertEquals(ModelTransferProgress(64, 64), progress.last())
        assertFalse(partial.exists())
    }
    @Test fun rangeResumeRejectsServerOffsetMismatch() {
        File(root, spec().filename + ".partial").apply { writeBytes(bytes.copyOf(24)) }
        val connection = ModelConnection(bytes.copyOfRange(24, 64), length = 40, code = 206,
            contentRange = "bytes 0-39/64")
        assertThrows(IllegalArgumentException::class.java) {
            store(connection).download(spec(), "https://models.test/model.gguf")
        }
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".gguf") })
    }
    @Test fun tamperedPartialPrefixFailsFinalHashInsteadOfInstalling() {
        val tampered = bytes.copyOf(24).apply { this[10] = 0x7f }
        File(root, spec().filename + ".partial").apply { writeBytes(tampered) }
        val connection = ModelConnection(bytes.copyOfRange(24, 64), length = 40, code = 206,
            contentRange = "bytes 24-63/64")
        assertThrows(IllegalArgumentException::class.java) {
            store(connection).download(spec(), "https://models.test/model.gguf")
        }
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".gguf") })
    }
    @Test fun serverIgnoringRangeRestartsFromZero() {
        File(root, spec().filename + ".partial").apply { writeBytes(bytes.copyOf(24)) }
        val connection = ModelConnection(bytes, code = 200)
        val file = store(connection).download(spec(), "https://models.test/model.gguf")
        assertArrayEquals(bytes, file.readBytes())
        assertEquals("bytes=24-", connection.getRequestProperty("Range"))
    }
    @Test fun completePartialInstallsWithoutAnyNetwork() {
        File(root, spec().filename + ".partial").apply { writeBytes(bytes) }
        var connectionsOpened = 0
        val noNetwork = GgufModelStore(root,
            { HoundHardware(3 * HardwareTierAdvisor.GIB, free, listOf("arm64-v8a")) },
            { check(allowed) },
            { connectionsOpened++; error("connection must not be opened") })
        val file = noNetwork.download(spec(), "https://models.test/model.gguf")
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(0, connectionsOpened)
    }
    @Test fun failedDownloadKeepsPartialForResume() {
        val failing = ModelConnection(bytes, length = 64, stream = FailingInputStream(bytes, failAfterBytes = 10))
        assertThrows(IOException::class.java) {
            store(failing).download(spec(), "https://models.test/model.gguf")
        }
        val partial = File(root, spec().filename + ".partial")
        assertTrue(partial.isFile)
        assertArrayEquals(bytes.copyOf(10), partial.readBytes())
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".gguf") })
    }
    @Test fun totalDeadlineAbortsTricklingDownload() {
        val clockValues = listOf(0L, 0L, 10_000L).iterator()
        val clock = { if (clockValues.hasNext()) clockValues.next() else 10_000L }
        val connection = ModelConnection(bytes, length = 64)
        assertThrows(InterruptedIOException::class.java) {
            store(connection, totalTimeoutMs = 1_000L, now = clock)
                .download(spec(), "https://models.test/model.gguf")
        }
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".gguf") })
    }

    private class FailingInputStream(private val data: ByteArray, private val failAfterBytes: Int) : InputStream() {
        private var position = 0
        override fun read(): Int = throw UnsupportedOperationException("use read(byte[], int, int)")
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= failAfterBytes) throw IOException("connection dropped")
            val count = minOf(length, failAfterBytes - position)
            data.copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }
    }

    private class ModelConnection(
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
