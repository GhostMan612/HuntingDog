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
        SharedGgufGrantStore.save(dir, SharedGgufGrantStore.StoredGrant(TREE_URI, FOLDER_DOC_ID))
        assertEquals(
            SharedGgufGrantStore.StoredGrant(TREE_URI, FOLDER_DOC_ID),
            SharedGgufGrantStore.load(dir)
        )
        SharedGgufGrantStore.save(dir, SharedGgufGrantStore.StoredGrant(OTHER_TREE_URI))
        assertEquals(
            SharedGgufGrantStore.StoredGrant(OTHER_TREE_URI, null),
            SharedGgufGrantStore.load(dir)
        )
        SharedGgufGrantStore.clear(dir)
        assertNull(SharedGgufGrantStore.load(dir))
    }

    @Test fun grantStoreOldOneLineFileDecodesWithoutFolderId() {
        // Pre-D10 files hold only the tree URI: the folder is re-adopted
        // by name on next resolve, and the ID is stored then.
        val dir = tempFolder.newFolder()
        java.io.File(dir, SharedGgufGrantStore.FILE_NAME).writeText("$TREE_URI\n", Charsets.UTF_8)
        assertEquals(
            SharedGgufGrantStore.StoredGrant(TREE_URI, null),
            SharedGgufGrantStore.load(dir)
        )
    }

    @Test fun grantStoreDecodeRejectsGarbage() {
        assertEquals(
            SharedGgufGrantStore.StoredGrant(TREE_URI, null),
            SharedGgufGrantStore.decode("$TREE_URI\n")
        )
        assertEquals(
            SharedGgufGrantStore.StoredGrant(TREE_URI, FOLDER_DOC_ID),
            SharedGgufGrantStore.decode("$TREE_URI\n$FOLDER_DOC_ID\n")
        )
        // A bad second line degrades to "no folder ID", not "no grant".
        assertEquals(
            SharedGgufGrantStore.StoredGrant(TREE_URI, null),
            SharedGgufGrantStore.decode("$TREE_URI\nnot a doc id\n")
        )
        assertNull(SharedGgufGrantStore.decode(null))
        assertNull(SharedGgufGrantStore.decode(""))
        assertNull(SharedGgufGrantStore.decode("not a uri"))
        assertNull(SharedGgufGrantStore.decode("file:///sdcard/Documents"))
        assertEquals("", SharedGgufGrantStore.encode(null))
        assertEquals("", SharedGgufGrantStore.encode(SharedGgufGrantStore.StoredGrant("   ")))
        assertEquals(TREE_URI, SharedGgufGrantStore.encode(SharedGgufGrantStore.StoredGrant(TREE_URI)))
        assertEquals(
            "$TREE_URI\n$FOLDER_DOC_ID",
            SharedGgufGrantStore.encode(SharedGgufGrantStore.StoredGrant(TREE_URI, FOLDER_DOC_ID))
        )
    }

    @Test fun folderDocumentIdValidation() {
        assertTrue(SharedGgufGrantStore.isValidFolderDocumentId(FOLDER_DOC_ID))
        assertTrue(SharedGgufGrantStore.isValidFolderDocumentId("primary:Documents"))
        assertFalse(SharedGgufGrantStore.isValidFolderDocumentId(null))
        assertFalse(SharedGgufGrantStore.isValidFolderDocumentId(""))
        assertFalse(SharedGgufGrantStore.isValidFolderDocumentId("has space"))
        assertFalse(SharedGgufGrantStore.isValidFolderDocumentId("has\ttab"))
    }

    // ---- convergence hint (spec D9) ----

    @Test fun canonicalInitialUriPointsAtDocumentsDotSovereignGgufs() {
        assertEquals(
            "content://com.android.externalstorage.documents/document/primary%3ADocuments%2F.Sovereign_GGUFs",
            SharedGgufStoreLogic.canonicalFolderInitialUriString()
        )
    }

    // ---- document IDs (spec D10) ----

    @Test fun documentIdOfTreeAndDocumentUris() {
        assertEquals("primary:Documents", SharedGgufStoreLogic.documentIdOf(TREE_URI))
        assertEquals(
            "primary:Documents/.Sovereign_GGUFs",
            SharedGgufStoreLogic.documentIdOf(
                "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2F.Sovereign_GGUFs"
            )
        )
        assertEquals(
            "primary:Documents/.Sovereign_GGUFs",
            SharedGgufStoreLogic.documentIdOf(
                SharedGgufStoreLogic.canonicalFolderInitialUriString()
            )
        )
        assertNull(SharedGgufStoreLogic.documentIdOf(null))
        assertNull(SharedGgufStoreLogic.documentIdOf(""))
        assertNull(SharedGgufStoreLogic.documentIdOf("content://com.example.provider/other"))
        assertNull(SharedGgufStoreLogic.documentIdOf("not a uri"))
    }

    @Test fun buildDocumentUriUsingTreeRoundTrips() {
        val built = SharedGgufStoreLogic.buildDocumentUriUsingTree(TREE_URI, FOLDER_DOC_ID)
        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2F.Sovereign_GGUFs",
            built
        )
        assertEquals(FOLDER_DOC_ID, SharedGgufStoreLogic.documentIdOf(built))
        assertNull(SharedGgufStoreLogic.buildDocumentUriUsingTree("not a uri", FOLDER_DOC_ID))
        assertNull(SharedGgufStoreLogic.buildDocumentUriUsingTree(TREE_URI, ""))
    }

    @Test fun percentEncodeDecodeRoundTrip() {
        val id = "primary:Documents/.Sovereign_GGUFs"
        assertEquals("primary%3ADocuments%2F.Sovereign_GGUFs", SharedGgufStoreLogic.percentEncode(id))
        assertEquals(id, SharedGgufStoreLogic.percentDecode(SharedGgufStoreLogic.percentEncode(id)))
        assertEquals("plain", SharedGgufStoreLogic.percentDecode("plain"))
        assertEquals("a+b", SharedGgufStoreLogic.percentDecode("a+b")) // '+' stays '+'
    }

    @Test fun resolveByIdWinsOverNameLookup() {
        // The folder was renamed: the parent no longer has a child with the
        // canonical name, but the document ID still resolves it — no second
        // empty folder is created.
        val renamed = FakeNode("my-models", isDirectory = true)
        val parent = FakeNode("Documents", isDirectory = true)
        val result = SharedGgufStoreLogic.resolveStoreFolderById(
            FOLDER_DOC_ID,
            resolveById = { if (it == FOLDER_DOC_ID) renamed else null },
            parent = parent
        )
        assertSame(renamed, result.folder)
        assertTrue(result.adopted)
        assertTrue(result.resolvedById)
        assertEquals(0, parent.createCalls)
    }

    @Test fun resolveByIdFallsBackToNameWhenIdMisses() {
        val existing = FakeNode(SHARED_GGUF_FOLDER_NAME, isDirectory = true)
        val parent = FakeNode("Documents", isDirectory = true, children = mutableListOf(existing))
        val result = SharedGgufStoreLogic.resolveStoreFolderById(
            FOLDER_DOC_ID,
            resolveById = { null }, // ID no longer resolves (folder moved out of the tree)
            parent = parent
        )
        assertSame(existing, result.folder)
        assertTrue(result.adopted)
        assertFalse(result.resolvedById)
        assertEquals(0, parent.createCalls)
    }

    @Test fun resolveByIdFallsBackToNameWhenIdPointsAtAFile() {
        val blocker = FakeNode("not-a-folder", isDirectory = false)
        val existing = FakeNode(SHARED_GGUF_FOLDER_NAME, isDirectory = true)
        val parent = FakeNode("Documents", isDirectory = true, children = mutableListOf(existing))
        val result = SharedGgufStoreLogic.resolveStoreFolderById(
            FOLDER_DOC_ID,
            resolveById = { blocker },
            parent = parent
        )
        assertSame(existing, result.folder)
        assertFalse(result.resolvedById)
    }

    @Test fun resolveByIdWithNoStoredIdUsesNameLookup() {
        val parent = FakeNode("Documents", isDirectory = true)
        val result = SharedGgufStoreLogic.resolveStoreFolderById(null, { null }, parent)
        assertNotNull(result.folder)
        assertFalse(result.adopted)
        assertFalse(result.resolvedById)
        assertEquals(1, parent.createCalls)
    }

    // ---- grant recovery (spec D11) ----

    @Test fun recoveryCandidateRequiresExactlyOnePersistedTree() {
        // Stored URI present: nothing to recover.
        assertNull(SharedGgufStoreLogic.recoveryCandidate(TREE_URI, listOf(TREE_URI)))
        // No stored URI, one persisted tree: recover it.
        assertEquals(TREE_URI, SharedGgufStoreLogic.recoveryCandidate(null, listOf(TREE_URI)))
        assertEquals(TREE_URI, SharedGgufStoreLogic.recoveryCandidate("", listOf(TREE_URI)))
        // None persisted: re-prompt.
        assertNull(SharedGgufStoreLogic.recoveryCandidate(null, emptyList()))
        // Two persisted trees: ambiguous, never guess.
        assertNull(
            SharedGgufStoreLogic.recoveryCandidate(null, listOf(TREE_URI, OTHER_TREE_URI))
        )
        // A single-file (document) grant does not count as a tree grant.
        assertNull(
            SharedGgufStoreLogic.recoveryCandidate(
                null,
                listOf("content://com.android.externalstorage.documents/document/primary%3ADocuments%2Ffile.gguf")
            )
        )
    }

    // ---- deletion-guard check (spec D13) ----

    private fun scannedInfo(file: String, sha256: String) = SharedModelInfo(
        file = file, name = file, arch = "qwen3", quant = "Q4_K_M", paramsB = 0.8,
        paramsSource = "header", bytes = 596_000_000, sha256 = sha256,
        verified = true, source = SharedModelSource.BOTH, recognized = true
    )

    private val checkNow = java.time.Instant.parse("2026-12-07T00:00:00Z")

    @Test fun checkDeletionAllowedWhenAnotherCopyExists() {
        val check = SharedGgufStoreLogic.checkDeletion(
            SharedModelsIndex(),
            "a.gguf", SHA_A,
            listOf(scannedInfo("a.gguf", SHA_A), scannedInfo("a-copy.gguf", SHA_A)),
            checkNow
        )
        assertEquals(SharedDeletionCheck.Allowed, check)
    }

    @Test fun checkDeletionBlockedByLiveLeaseNamingPackages() {
        val index = SharedModelsIndex(
            leases = listOf(
                SharedModelLease("com.other", "a.gguf", "2026-12-06T00:00:00Z"),
                SharedModelLease("com.huntingdog", "a.gguf", "2026-12-06T00:00:00Z")
            )
        )
        val check = SharedGgufStoreLogic.checkDeletion(
            index, "a.gguf", SHA_A,
            listOf(scannedInfo("a.gguf", SHA_A), scannedInfo("a-copy.gguf", SHA_A)),
            checkNow
        )
        // A live lease blocks even when another copy exists.
        assertEquals(
            SharedDeletionCheck.BlockedByLease(listOf("com.huntingdog", "com.other")),
            check
        )
    }

    @Test fun checkDeletionStaleLeaseDoesNotBlock() {
        val index = SharedModelsIndex(
            leases = listOf(
                SharedModelLease("com.other", "a.gguf", "2026-10-01T00:00:00Z") // stale
            )
        )
        val check = SharedGgufStoreLogic.checkDeletion(
            index, "a.gguf", SHA_A,
            listOf(scannedInfo("a.gguf", SHA_A), scannedInfo("a-copy.gguf", SHA_A)),
            checkNow
        )
        assertEquals(SharedDeletionCheck.Allowed, check)
    }

    @Test fun checkDeletionSoleCopyNeedsConfirmation() {
        val check = SharedGgufStoreLogic.checkDeletion(
            SharedModelsIndex(), "a.gguf", SHA_A,
            listOf(scannedInfo("a.gguf", SHA_A)),
            checkNow
        )
        assertEquals(SharedDeletionCheck.ConfirmOnlyCopy, check)
    }

    @Test fun checkDeletionUnknownHashIsSoleCopy() {
        // No hash to prove another copy exists: confirm.
        val check = SharedGgufStoreLogic.checkDeletion(
            SharedModelsIndex(), "a.gguf", "",
            listOf(scannedInfo("a.gguf", ""), scannedInfo("b.gguf", SHA_B)),
            checkNow
        )
        assertEquals(SharedDeletionCheck.ConfirmOnlyCopy, check)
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
        const val FOLDER_DOC_ID = "primary:Documents/.Sovereign_GGUFs"
        const val SHA_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val SHA_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}
