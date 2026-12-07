// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Unit tests for Piece 1 of the shared GGUF store: adopt-vs-create, grant
 * persistence/loss, `*.gguf` enumeration filtering, and scan wiring.
 *
 * Pure JVM only: the tests drive [SharedGgufStoreLogic] through a fake
 * [SharedGgufNode] tree — no `ContentResolver`, no `DocumentFile`, no Android
 * imports anywhere in this file. The Android shell ([SharedGgufStore]) that
 * adapts a real SAF tree into this logic cannot run on plain JVM; it is
 * covered by device tests (fd load, grant loss) per spec §13.
 */
class SharedGgufStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ---- adopt-vs-create ----

    @Test fun existingFolderIsAdoptedNeverDuplicated() {
        val existing = FakeNode(SHARED_GGUF_FOLDER_NAME, isDirectory = true)
        val parent = FakeNode("Documents", isDirectory = true, children = mutableListOf(existing))
        val result = SharedGgufStoreLogic.resolveStoreFolder(parent)
        assertSame(existing, result.folder)
        assertTrue(result.adopted)
        assertEquals(0, parent.createCalls)
    }

    @Test fun missingFolderIsCreatedOnceWithExactName() {
        val parent = FakeNode("Documents", isDirectory = true)
        val result = SharedGgufStoreLogic.resolveStoreFolder(parent)
        assertNotNull(result.folder)
        assertFalse(result.adopted)
        assertEquals(1, parent.createCalls)
        assertEquals(".Sovereign_GGUFs", parent.createdName)
        assertSame(result.folder, parent.findChild(".Sovereign_GGUFs"))
    }

    @Test fun failedCreateYieldsNull() {
        val parent = FakeNode("Documents", isDirectory = true, failCreate = true)
        val result = SharedGgufStoreLogic.resolveStoreFolder(parent)
        assertNull(result.folder)
        assertFalse(result.adopted)
        assertEquals(1, parent.createCalls)
    }

    @Test fun sameNamedFileIsNeitherAdoptedNorOverwritten() {
        val blocker = FakeNode(SHARED_GGUF_FOLDER_NAME, isDirectory = false)
        val parent = FakeNode("Documents", isDirectory = true, children = mutableListOf(blocker))
        val result = SharedGgufStoreLogic.resolveStoreFolder(parent)
        assertNull(result.folder)
        assertFalse(result.adopted)
        assertEquals(0, parent.createCalls)
    }

    @Test fun folderNameIsCaseSensitive() {
        // ".sovereign_ggufs" is a different folder; the exact name is created.
        val wrongCase = FakeNode(".sovereign_ggufs", isDirectory = true)
        val parent = FakeNode("Documents", isDirectory = true, children = mutableListOf(wrongCase))
        val result = SharedGgufStoreLogic.resolveStoreFolder(parent)
        assertNotNull(result.folder)
        assertFalse(result.adopted)
        assertEquals(1, parent.createCalls)
        assertEquals(".Sovereign_GGUFs", parent.createdName)
    }

    // ---- grant persistence / loss ----

    @Test fun hasGrantWhenStoredUriIsPersisted() {
        assertTrue(SharedGgufStoreLogic.hasGrant(TREE_URI, listOf(TREE_URI)))
    }

    @Test fun hasGrantFalseWhenNothingStored() {
        assertFalse(SharedGgufStoreLogic.hasGrant(null, listOf(TREE_URI)))
        assertFalse(SharedGgufStoreLogic.hasGrant("", listOf(TREE_URI)))
        assertFalse(SharedGgufStoreLogic.hasGrant("   ", listOf(TREE_URI)))
    }

    @Test fun hasGrantFalseWhenStoredButNotPersisted() {
        assertFalse(SharedGgufStoreLogic.hasGrant(TREE_URI, emptyList()))
        assertFalse(SharedGgufStoreLogic.hasGrant(TREE_URI, listOf(OTHER_TREE_URI)))
    }

    @Test fun grantLostWhenStoredButNotPersisted() {
        assertTrue(SharedGgufStoreLogic.isGrantLost(TREE_URI, emptyList()))
        assertTrue(SharedGgufStoreLogic.isGrantLost(TREE_URI, listOf(OTHER_TREE_URI)))
    }

    @Test fun grantNotLostWhenHeldOrNeverStored() {
        assertFalse(SharedGgufStoreLogic.isGrantLost(TREE_URI, listOf(TREE_URI)))
        assertFalse(SharedGgufStoreLogic.isGrantLost(null, emptyList()))
        assertFalse(SharedGgufStoreLogic.isGrantLost("", emptyList()))
    }

    @Test fun treeUriStringValidation() {
        assertTrue(SharedGgufStoreLogic.isTreeUriString(TREE_URI))
        assertFalse(SharedGgufStoreLogic.isTreeUriString(null))
        assertFalse(SharedGgufStoreLogic.isTreeUriString(""))
        assertFalse(SharedGgufStoreLogic.isTreeUriString("file:///sdcard/Documents"))
        assertFalse(SharedGgufStoreLogic.isTreeUriString("/storage/emulated/0/Documents"))
    }

    @Test fun grantStoreRoundTripThroughRealFiles() {
        val dir = tempFolder.newFolder()
        assertNull(SharedGgufGrantStore.load(dir))
        SharedGgufGrantStore.save(dir, TREE_URI)
        assertEquals(TREE_URI, SharedGgufGrantStore.load(dir))
        SharedGgufGrantStore.save(dir, OTHER_TREE_URI)
        assertEquals(OTHER_TREE_URI, SharedGgufGrantStore.load(dir))
        SharedGgufGrantStore.clear(dir)
        assertNull(SharedGgufGrantStore.load(dir))
    }

    @Test fun grantStoreDecodeRejectsGarbage() {
        assertEquals(TREE_URI, SharedGgufGrantStore.decode("$TREE_URI\n"))
        assertNull(SharedGgufGrantStore.decode(null))
        assertNull(SharedGgufGrantStore.decode(""))
        assertNull(SharedGgufGrantStore.decode("not a uri"))
        assertNull(SharedGgufGrantStore.decode("file:///sdcard/Documents"))
        assertEquals("", SharedGgufGrantStore.encode(null))
        assertEquals("", SharedGgufGrantStore.encode("   "))
    }

    // ---- enumeration filtering ----

    @Test fun ggufExtensionMatchesCaseInsensitively() {
        assertTrue(SharedGgufStoreLogic.isGgufFilename("model.gguf"))
        assertTrue(SharedGgufStoreLogic.isGgufFilename("model.GGUF"))
        assertTrue(SharedGgufStoreLogic.isGgufFilename("model.Gguf"))
        assertTrue(SharedGgufStoreLogic.isGgufFilename("qwen3.5-0.8b-q4_k_m.gguf"))
    }

    @Test fun nonGgufNamesAreRejected() {
        assertFalse(SharedGgufStoreLogic.isGgufFilename("models.json"))
        assertFalse(SharedGgufStoreLogic.isGgufFilename("model.gguf.tmp"))
        assertFalse(SharedGgufStoreLogic.isGgufFilename("model.txt"))
        assertFalse(SharedGgufStoreLogic.isGgufFilename("model"))
        assertFalse(SharedGgufStoreLogic.isGgufFilename(".gguf")) // no stem
        assertFalse(SharedGgufStoreLogic.isGgufFilename(null))
        assertFalse(SharedGgufStoreLogic.isGgufFilename(""))
        assertFalse(SharedGgufStoreLogic.isGgufFilename("sub/model.gguf")) // a path, not a name
        assertFalse(SharedGgufStoreLogic.isGgufFilename("sub\\model.gguf"))
    }

    @Test fun enumerationKeepsOnlyGgufFiles() {
        val children = listOf(
            FakeNode("a.gguf", length = 10),
            FakeNode("b.GGUF", length = 20),
            FakeNode("c.Gguf", length = 30),
            FakeNode("models.json", length = 40),
            FakeNode("d.gguf.tmp", length = 50),
            FakeNode("e.txt", length = 60),
            FakeNode("dir.gguf", isDirectory = true, length = 0), // dir, not a file
            FakeNode(null, length = 70)
        )
        val found = SharedGgufStoreLogic.filterGgufFiles(children)
        assertEquals(listOf("a.gguf", "b.GGUF", "c.Gguf"), found.map { it.name })
    }

    // ---- scan wiring ----

    @Test fun scanParsesHeaderAndReportsUnverifiedWithoutIndex() {
        val node = FakeNode("qwen3.5-0.8b-q4_k_m.gguf", length = 596_000_000)
        var hashCalls = 0
        val scanned = SharedGgufStoreLogic.scan(
            children = listOf(node),
            index = SharedModelsIndex(),
            openStream = { ggufBytes("Qwen3.5-0.8B", "qwen3", fileType = 15, elements = 800_000_000).inputStream() },
            hashFile = { hashCalls++; null } // hashing unavailable: sha stays unknown
        )
        assertEquals(1, scanned.size)
        val info = scanned[0]
        assertEquals("qwen3.5-0.8b-q4_k_m.gguf", info.file)
        assertEquals("Qwen3.5-0.8B", info.name)
        assertEquals("qwen3", info.arch)
        assertEquals("Q4_K", info.quant) // header carries only the coarse family
        assertEquals(0.8, info.paramsB, 1e-9)
        assertEquals("header", info.paramsSource)
        assertEquals(596_000_000L, info.bytes)
        assertEquals("", info.sha256)
        assertFalse(info.verified)
        assertEquals(SharedModelSource.HEADER, info.source)
        assertTrue(info.recognized)
        assertEquals(1, hashCalls) // no index entry -> hashed (or attempted)
    }

    @Test fun scanVerifiedWhenIndexEntryMatchesFilenameAndIsMarkedVerified() {
        val node = FakeNode("lfm3-1.7b-q4_k_m.gguf", length = 1_100_000_000)
        var hashCalls = 0
        val index = SharedModelsIndex(
            models = listOf(
                SharedModelEntry(
                    file = "lfm3-1.7b-q4_k_m.gguf", name = "LFM3-1.7B",
                    sha256 = SHA_A, paramsB = 1.7, quant = "Q4_K_M",
                    verifiedAt = "2026-12-06T12:00:00Z"
                )
            )
        )
        val scanned = SharedGgufStoreLogic.scan(
            children = listOf(node),
            index = index,
            openStream = { ggufBytes("LFM3-1.7B", "lfm3", fileType = 15, elements = 1_700_000_000).inputStream() },
            hashFile = { hashCalls++; SHA_A }
        )
        val info = scanned[0]
        assertEquals(SHA_A, info.sha256)
        assertTrue(info.verified)
        assertEquals(SharedModelSource.BOTH, info.source)
        assertTrue(info.recognized)
        assertEquals("Q4_K_M", info.quant) // verified: precise index quant wins over coarse header
        assertEquals(0, hashCalls) // filename match -> no re-hash
    }

    @Test fun scanNotVerifiedWhenIndexEntryHasNoVerifiedAt() {
        val node = FakeNode("lfm3-1.7b-q4_k_m.gguf", length = 1_100_000_000)
        val index = SharedModelsIndex(
            models = listOf(
                SharedModelEntry(
                    file = "lfm3-1.7b-q4_k_m.gguf", name = "LFM3-1.7B",
                    sha256 = SHA_A, paramsB = 1.7, quant = "Q4_K_M",
                    verifiedAt = "" // listed, never marked verified
                )
            )
        )
        val scanned = SharedGgufStoreLogic.scan(
            children = listOf(node),
            index = index,
            openStream = { ggufBytes("LFM3-1.7B", "lfm3", fileType = 15, elements = 1_700_000_000).inputStream() },
            hashFile = { SHA_A }
        )
        assertEquals(SHA_A, scanned[0].sha256)
        assertFalse(scanned[0].verified)
        assertEquals(SharedModelSource.BOTH, scanned[0].source)
        assertTrue(scanned[0].recognized)
    }

    @Test fun scanFindsIndexEntryByHashWhenFilenameDiffers() {
        val node = FakeNode("renamed-model.gguf", length = 596_000_000)
        val index = SharedModelsIndex(
            models = listOf(
                SharedModelEntry(
                    file = "qwen3.5-0.8b-q4_k_m.gguf", name = "Qwen3.5-0.8B",
                    sha256 = SHA_A, paramsB = 0.8, quant = "Q4_K_M",
                    verifiedAt = "2026-12-06T12:00:00Z"
                )
            )
        )
        val scanned = SharedGgufStoreLogic.scan(
            children = listOf(node),
            index = index,
            openStream = { ggufBytes("Qwen3.5-0.8B", "qwen3", fileType = 15, elements = 800_000_000).inputStream() },
            hashFile = { SHA_A }
        )
        assertEquals(SHA_A, scanned[0].sha256)
        assertTrue(scanned[0].verified)
        assertEquals(SharedModelSource.BOTH, scanned[0].source)
    }

    @Test fun scanHashWithNoIndexEntryIsRecordedButUnverified() {
        val node = FakeNode("unknown-model.gguf", length = 100)
        val scanned = SharedGgufStoreLogic.scan(
            children = listOf(node),
            index = SharedModelsIndex(),
            openStream = { ggufBytes("Unknown", "qwen3", fileType = 15, elements = 800_000_000).inputStream() },
            hashFile = { SHA_B }
        )
        assertEquals(SHA_B, scanned[0].sha256)
        assertFalse(scanned[0].verified) // unknown to any index/catalog
        assertEquals(SharedModelSource.HEADER, scanned[0].source)
        assertTrue(scanned[0].recognized)
    }

    @Test fun scanUnparseableFileIsListedUnrecognizedNeverVerified() {
        val node = FakeNode("broken.gguf", length = 42)
        val scanned = SharedGgufStoreLogic.scan(
            children = listOf(node),
            index = SharedModelsIndex(),
            openStream = { "not a gguf file".toByteArray(Charsets.UTF_8).inputStream() },
            hashFile = { SHA_B }
        )
        assertEquals(1, scanned.size)
        val info = scanned[0]
        assertFalse(info.recognized)
        assertFalse(info.verified)
        assertEquals("unknown", info.quant)
        assertEquals(0.0, info.paramsB, 0.0)
        assertEquals("catalog", info.paramsSource)
        assertEquals("broken", info.name) // falls back to the filename stem
        assertEquals(SharedModelSource.HEADER, info.source)
    }

    @Test fun scanUnparseableFileKeepsIndexDataButStaysUnrecognized() {
        val node = FakeNode("broken.gguf", length = 42)
        val index = SharedModelsIndex(
            models = listOf(
                SharedModelEntry(
                    file = "broken.gguf", name = "Broken?", sha256 = SHA_B,
                    paramsB = 0.8, quant = "Q4_K_M",
                    verifiedAt = "2026-12-06T12:00:00Z"
                )
            )
        )
        val scanned = SharedGgufStoreLogic.scan(
            children = listOf(node),
            index = index,
            openStream = { "not a gguf file".toByteArray(Charsets.UTF_8).inputStream() },
            hashFile = { SHA_B }
        )
        val info = scanned[0]
        assertFalse(info.recognized) // header unreadable: never suggested/loaded
        assertEquals(SHA_B, info.sha256)
        assertEquals("Q4_K_M", info.quant) // index quant is the only one available
        assertEquals(SharedModelSource.INDEX, info.source)
    }

    @Test fun scanSkipsNonGgufAndDirectoryChildren() {
        val scanned = SharedGgufStoreLogic.scan(
            children = listOf(
                FakeNode("models.json"),
                FakeNode("folder.gguf", isDirectory = true),
                FakeNode("real.gguf")
            ),
            index = SharedModelsIndex(),
            openStream = { ggufBytes("Real", "qwen3", fileType = 15, elements = 1).inputStream() },
            hashFile = { null }
        )
        assertEquals(listOf("real.gguf"), scanned.map { it.file })
    }

    @Test fun scanFallsBackToCatalogParamsWhenHeaderHasNoTensors() {
        val node = FakeNode("qwen3.5-0.8b-q4_k_m.gguf", length = 10)
        val index = SharedModelsIndex(
            models = listOf(
                SharedModelEntry(
                    file = "qwen3.5-0.8b-q4_k_m.gguf", name = "Qwen3.5-0.8B",
                    sha256 = SHA_A, paramsB = 0.8, quant = "Q4_K_M",
                    verifiedAt = "2026-12-06T12:00:00Z"
                )
            )
        )
        val scanned = SharedGgufStoreLogic.scan(
            children = listOf(node),
            index = index,
            openStream = { ggufBytes("Qwen3.5-0.8B", "qwen3", fileType = 15, elements = 0).inputStream() },
            hashFile = { SHA_A }
        )
        assertEquals(0.8, scanned[0].paramsB, 1e-9)
        assertEquals("catalog", scanned[0].paramsSource)
    }

    // ---- fakes + minimal GGUF builder ----

    private class FakeNode(
        override var name: String?,
        override var isDirectory: Boolean = false,
        override var length: Long = 0,
        private val children: MutableList<FakeNode> = mutableListOf(),
        private val failCreate: Boolean = false
    ) : SharedGgufNode {
        var createCalls = 0
        var createdName: String? = null

        override fun findChild(name: String): SharedGgufNode? =
            children.firstOrNull { it.name == name }

        override fun createDirectory(name: String): SharedGgufNode? {
            createCalls++
            createdName = name
            if (failCreate) return null
            val child = FakeNode(name, isDirectory = true)
            children.add(child)
            return child
        }

        override fun listChildren(): List<SharedGgufNode> = children.toList()
    }

    /**
     * Minimal GGUF v3: general.name / general.architecture / general.file_type
     * plus one tensor with [elements] params. Mirrors the builder in
     * [GgufHeaderParserTest]; kept local because that builder is private.
     */
    private fun ggufBytes(name: String, arch: String, fileType: Long, elements: Long): ByteArray {
        val out = ByteArrayOutputStream()
        fun u32(v: Long) = repeat(4) { out.write(((v shr (8 * it)) and 0xFF).toInt()) }
        fun u64(v: Long) = repeat(8) { out.write(((v shr (8 * it)) and 0xFF).toInt()) }
        fun string(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            u64(bytes.size.toLong())
            out.write(bytes)
        }
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        u32(3); u64(1); u64(3)
        string("general.name"); u32(8); string(name)
        string("general.architecture"); u32(8); string(arch)
        string("general.file_type"); u32(4); u32(fileType)
        string("token_embd.weight"); u32(1); u64(elements); u32(0); u64(0)
        return out.toByteArray()
    }

    private companion object {
        const val TREE_URI = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        const val OTHER_TREE_URI = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
        const val SHA_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val SHA_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}
