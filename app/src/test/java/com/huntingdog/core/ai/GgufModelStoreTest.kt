// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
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
    private fun spec(data: ByteArray = bytes, tier: HoundModelTier = HoundModelTier.LITE_1B_Q4) =
        GgufModelSpec(tier, data.size.toLong(), GgufModelStore.hex(MessageDigest.getInstance("SHA-256").digest(data)))
    private fun store(connection: HttpsURLConnection? = null) = GgufModelStore(root,
        { HoundHardware(3 * HardwareTierAdvisor.GIB, free, listOf("arm64-v8a")) },
        { check(allowed) }, { requireNotNull(connection) })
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
    @Test fun explicitModelRemovalIsGatedAndDoesNotTouchOtherFiles() {
        store().importLocal(spec(), bytes.inputStream())
        val keep = File(root, "keep.md").apply { writeText("keep") }
        allowed = false
        assertThrows(IllegalStateException::class.java) { store().remove(spec()) }
        assertEquals(1, store().installed().size)
        allowed = true
        store().remove(spec())
        assertTrue(store().installed().isEmpty())
        assertEquals("keep", keep.readText())
    }

    private class ModelConnection(
        private val data: ByteArray, private val length: Long = data.size.toLong(), private val code: Int = 200
    ) : HttpsURLConnection(URL("https://models.test/model.gguf")) {
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getContentLengthLong() = length
        override fun getInputStream(): InputStream = ByteArrayInputStream(data)
        override fun getCipherSuite() = "test-fixture"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }
}
