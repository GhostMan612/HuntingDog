// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Unit tests for Piece 2 of the shared GGUF store: the fd-path load gate
 * (spec §2 D4–D5, §8, §11) and the loader orchestration.
 *
 * Pure JVM only: the loader's Android seams (SAF resolution, fd open,
 * stream hash, index write) are constructor lambdas, so every test here
 * drives [SharedGgufLoader] with fakes — including a fake
 * [LlamaRuntimeBridge] that records `nativeLoad` calls, which is how the
 * "mismatch never calls nativeLoad" tests are proved rather than asserted
 * from code inspection. The real seams live in [SharedGgufLoader.create]
 * and are covered by the device test.
 */
class SharedGgufLoaderTest {

    companion object {
        private const val HASH_A = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1"
        private const val HASH_B = "b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2"
        private const val FILE_LFM = "lfm3-1.7b-q4_k_m.gguf"
        private const val FILE_CUSTOM = "custom-1b-q4_k_m.gguf"
    }

    private fun info(
        file: String = FILE_LFM,
        sha256: String = "",
        verified: Boolean = false,
        recognized: Boolean = true
    ) = SharedModelInfo(
        file = file, name = "LFM3-1.7B", arch = "lfm3", quant = "Q4_K_M",
        paramsB = 1.7, paramsSource = "header", bytes = 1_099_627_808,
        sha256 = sha256, verified = verified, source = SharedModelSource.BOTH,
        recognized = recognized
    )

    private fun indexWithVerifiedEntry(file: String = FILE_LFM, sha256: String = HASH_A) =
        SharedModelsIndex(
            models = listOf(
                SharedModelEntry(
                    file = file, name = "LFM3-1.7B", sha256 = sha256,
                    paramsB = 1.7, quant = "Q4_K_M", bytes = 1_099_627_808,
                    verifiedAt = "2026-12-06T00:00:00Z"
                )
            )
        )

    private fun noConfirm(file: String, sha256: String): Boolean {
        fail("confirmation must not be asked for a verified or catalog-known file")
        return false
    }

    // ---- pure gate: decide() ----

    @Test fun verifiedIndexEntryLoadsWithoutRehash() {
        var hashCalls = 0
        val gate = SharedGgufLoaderLogic.decide(
            info(sha256 = HASH_A, verified = true),
            expectedSha256 = HASH_A,
            hashFile = { hashCalls++; HASH_B },
            confirmUnknownHash = ::noConfirm
        )
        assertEquals(SharedLoadGate.Allow(HASH_A, needsIndexUpdate = false), gate)
        assertEquals(0, hashCalls)
    }

    @Test fun unmarkedFileIsHashedAndLoadsOnMatch() {
        var hashCalls = 0
        val gate = SharedGgufLoaderLogic.decide(
            info(),
            expectedSha256 = HASH_A,
            hashFile = { hashCalls++; HASH_A },
            confirmUnknownHash = ::noConfirm
        )
        assertEquals(SharedLoadGate.Allow(HASH_A, needsIndexUpdate = true), gate)
        assertEquals(1, hashCalls)
    }

    @Test fun mismatchedHashRefusesWithFilenameInError() {
        val gate = SharedGgufLoaderLogic.decide(
            info(),
            expectedSha256 = HASH_A,
            hashFile = { HASH_B },
            confirmUnknownHash = ::noConfirm
        )
        assertTrue(gate is SharedLoadGate.Refuse)
        val refuse = gate as SharedLoadGate.Refuse
        assertEquals(SharedLoadRefusal.HASH_MISMATCH, refuse.reason)
        assertTrue(refuse.message.contains("model failed verification"))
        assertTrue(refuse.message.contains(FILE_LFM))
    }

    @Test fun unknownHashRequiresExplicitConfirmation() {
        val asked = mutableListOf<Pair<String, String>>()
        val refused = SharedGgufLoaderLogic.decide(
            info(file = FILE_CUSTOM),
            expectedSha256 = null,
            hashFile = { HASH_B },
            confirmUnknownHash = { file, hash -> asked.add(file to hash); false }
        )
        assertTrue(refused is SharedLoadGate.Refuse)
        assertEquals(SharedLoadRefusal.UNKNOWN_HASH_NOT_CONFIRMED, (refused as SharedLoadGate.Refuse).reason)
        assertTrue(refused.message.contains(FILE_CUSTOM))
        assertEquals(listOf(FILE_CUSTOM to HASH_B), asked)

        val allowed = SharedGgufLoaderLogic.decide(
            info(file = FILE_CUSTOM),
            expectedSha256 = null,
            hashFile = { HASH_B },
            confirmUnknownHash = { _, _ -> true }
        )
        assertEquals(SharedLoadGate.Allow(HASH_B, needsIndexUpdate = true), allowed)
    }

    @Test fun unrecognizedFileRefusesWithoutHashing() {
        var hashCalls = 0
        val gate = SharedGgufLoaderLogic.decide(
            info(recognized = false),
            expectedSha256 = HASH_A,
            hashFile = { hashCalls++; HASH_A },
            confirmUnknownHash = ::noConfirm
        )
        assertTrue(gate is SharedLoadGate.Refuse)
        assertEquals(SharedLoadRefusal.UNRECOGNIZED, (gate as SharedLoadGate.Refuse).reason)
        assertEquals(0, hashCalls)
    }

    @Test fun unhashableFileRefuses() {
        val gate = SharedGgufLoaderLogic.decide(
            info(),
            expectedSha256 = HASH_A,
            hashFile = { null },
            confirmUnknownHash = ::noConfirm
        )
        assertTrue(gate is SharedLoadGate.Refuse)
        assertEquals(SharedLoadRefusal.HASH_UNAVAILABLE, (gate as SharedLoadGate.Refuse).reason)
    }

    // ---- expected-hash resolution ----

    @Test fun expectedHashPrefersIndexOverCatalog() {
        val index = indexWithVerifiedEntry(sha256 = HASH_A)
        val catalog = listOf(
            SharedCatalogEntry("LFM3-1.7B", FILE_LFM, 1.7, "Q4_K_M", 1_099_627_808, "", HASH_B)
        )
        assertEquals(HASH_A, SharedGgufLoaderLogic.expectedSha256(info(), index, catalog))
    }

    @Test fun expectedHashFallsBackToCatalogAndMatchesCaseInsensitively() {
        // The catalog pins a lowercase filename; the file on disk may be mixed case.
        val catalog = listOf(
            SharedCatalogEntry("LFM3-1.7B", FILE_LFM, 1.7, "Q4_K_M", 1_099_627_808, "", HASH_A)
        )
        assertEquals(
            HASH_A,
            SharedGgufLoaderLogic.expectedSha256(info(file = "LFM3-1.7B-Q4_K_M.gguf"), SharedModelsIndex(), catalog)
        )
        assertEquals(null, SharedGgufLoaderLogic.expectedSha256(info(file = FILE_CUSTOM), SharedModelsIndex(), catalog))
    }

    @Test fun verifiedCatalogHashIsPinnedForLfm() {
        // Open point (b): the LFM3-1.7B Q4_K_M hash was verified 2026-12-06 from
        // the publisher repo LiquidAI/LFM3-1.7B-GGUF (HF LFS oid). Guard it.
        val entry = SharedModelCatalog.entries.single { it.name == "LFM3-1.7B" }
        assertEquals("3793e1e6e2266919d6e015287221b41100175a98eddaba92e111aed3b05c93c4", entry.expectedSha256)
        assertTrue(entry.sourceUrl.startsWith("https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF/"))
    }

    @Test fun qwenCatalogHashStaysUnverifiedEmpty() {
        // Open point (b): Qwen ships no GGUF build, so no publisher hash exists
        // to pin — the field must stay empty rather than carry an invented hash.
        val entry = SharedModelCatalog.entries.single { it.name == "Qwen3.5-0.8B" }
        assertEquals(null, entry.expectedSha256)
        assertEquals("", entry.sourceUrl)
    }

    // ---- index update ----

    @Test fun withVerifiedEntryRecordsVerifiedAtAndPreservesMetadata() {
        val base = SharedModelsIndex(
            models = listOf(
                SharedModelEntry(
                    file = FILE_LFM, name = "LFM3-1.7B",
                    sourceUrl = "https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF",
                    sha256 = HASH_A, paramsB = 1.7, quant = "Q4_K_M",
                    bytes = 1_099_627_808, addedBy = "com.huntingdog",
                    addedAt = "2026-12-06T00:00:00Z", verifiedAt = ""
                )
            )
        )
        val updated = SharedGgufLoaderLogic.withVerifiedEntry(
            base, info(), HASH_A, "2026-12-06T19:00:00Z", "com.huntingdog"
        )
        assertEquals(1, updated.models.size)
        val entry = updated.models.single()
        assertEquals(HASH_A, entry.sha256)
        assertEquals("2026-12-06T19:00:00Z", entry.verifiedAt)
        assertEquals("https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF", entry.sourceUrl)
        assertEquals("com.huntingdog", entry.addedBy)
        assertEquals("com.huntingdog", updated.updatedBy)
    }

    @Test fun withVerifiedEntryReplacesStaleSameFileEntryInsteadOfDuplicating() {
        val base = indexWithVerifiedEntry(sha256 = HASH_B)
        val updated = SharedGgufLoaderLogic.withVerifiedEntry(
            base, info(), HASH_A, "2026-12-06T19:00:00Z", "com.huntingdog"
        )
        assertEquals(1, updated.models.size)
        assertEquals(HASH_A, updated.models.single().sha256)
    }

    // ---- loader orchestration with fakes ----

    private class FakeRuntime : LlamaRuntimeBridge {
        override val available = true
        private var loadedPath: String? = null
        override val loaded: Boolean get() = loadedPath != null
        val loadCalls = mutableListOf<String>()
        var unloadCalls = 0
        var failLoad: Exception? = null
        override fun encode(text: String): IntArray = intArrayOf()
        override suspend fun load(modelPath: String, contextTokens: Int) {
            failLoad?.let { throw it }
            loadCalls.add(modelPath)
            loadedPath = modelPath
        }
        override suspend fun replaceStaticPrefix(tokens: IntArray) = Unit
        override suspend fun complete(prompt: String, maxOutputTokens: Int) =
            LlamaReply("ok", 0, false)
        override suspend fun unload() {
            unloadCalls++
            loadedPath = null
        }
    }

    private class FakeFd(override val fdPath: String) : SharedModelFd {
        var closed = false
        var closeCalls = 0
        override fun close() {
            closed = true
            closeCalls++
        }
    }

    private class Harness(
        var resolve: (SharedModelInfo) -> String? = { "content://fake/${it.file}" },
        var open: (String) -> SharedModelFd? = { FakeFd("/proc/self/fd/42") },
        var hash: (String) -> String? = { HASH_A },
        var index: SharedModelsIndex = SharedModelsIndex(),
        var catalog: List<SharedCatalogEntry> = SharedModelCatalog.entries,
        val runtime: FakeRuntime = FakeRuntime()
    ) {
        val fds = mutableListOf<FakeFd>()
        val marked = mutableListOf<Pair<SharedModelInfo, String>>()
        val leased = mutableListOf<SharedModelInfo>()
        var resolveCalls = 0
        var hashCalls = 0
        var openCalls = 0
        val loader = SharedGgufLoader(
            resolveUri = { resolveCalls++; resolve(it) },
            openFd = { uri ->
                openCalls++
                val fd = open(uri)
                (fd as? FakeFd)?.let { fds.add(it) }
                fd
            },
            hashUri = { hashCalls++; hash(it) },
            readIndex = { index },
            markVerified = { info, sha -> marked.add(info to sha) },
            refreshLease = { info -> leased.add(info) },
            catalog = catalog,
            runtime = runtime
        )
    }

    @Test fun verifiedLoadUsesFdPathAndHoldsFdAcrossLoad() = runBlocking {
        val harness = Harness(index = indexWithVerifiedEntry())
        val loaded = harness.loader.loadSharedModel(
            info(sha256 = HASH_A, verified = true), 1024, ::noConfirm
        )
        assertEquals("/proc/self/fd/42", loaded.fdPath)
        assertEquals(HASH_A, loaded.sha256)
        assertEquals(listOf("/proc/self/fd/42"), harness.runtime.loadCalls)
        assertTrue(harness.loader.loaded)
        assertEquals(0, harness.hashCalls) // verified: no re-hash
        assertEquals(0, harness.marked.size) // already verified: no index write
        assertFalse(harness.fds.single().closed)
    }

    @Test fun unloadClosesFdAndUnloadsRuntime() = runBlocking {
        val harness = Harness(index = indexWithVerifiedEntry())
        harness.loader.loadSharedModel(info(sha256 = HASH_A, verified = true), 1024, ::noConfirm)
        harness.loader.unload()
        assertTrue(harness.fds.single().closed)
        assertEquals(1, harness.runtime.unloadCalls)
        assertFalse(harness.loader.loaded)
        harness.loader.unload() // idempotent
        assertEquals(1, harness.fds.single().closeCalls)
    }

    @Test fun mismatchRefusesAndNeverCallsNativeLoad() = runBlocking {
        val harness = Harness(hash = { HASH_B }) // catalog expects the pinned LFM3 hash, not HASH_B
        val failure = runCatching {
            harness.loader.loadSharedModel(info(), 1024, ::noConfirm)
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(failure!!.message!!.contains("model failed verification"))
        assertTrue(failure.message!!.contains(FILE_LFM))
        assertEquals(emptyList<String>(), harness.runtime.loadCalls)
        assertEquals(0, harness.openCalls)
        assertFalse(harness.loader.loaded)
    }

    @Test fun unknownHashWithoutConfirmationRefusesAndNeverLoads() = runBlocking {
        val harness = Harness(index = SharedModelsIndex(), catalog = emptyList(), hash = { HASH_B })
        val failure = runCatching {
            harness.loader.loadSharedModel(info(file = FILE_CUSTOM), 1024) { _, _ -> false }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(failure!!.message!!.contains(FILE_CUSTOM))
        assertEquals(emptyList<String>(), harness.runtime.loadCalls)
        assertFalse(harness.loader.loaded)
    }

    @Test fun unknownHashWithConfirmationLoadsAndMarksVerified() = runBlocking {
        val harness = Harness(index = SharedModelsIndex(), catalog = emptyList(), hash = { HASH_B })
        var confirmed: Pair<String, String>? = null
        val loaded = harness.loader.loadSharedModel(info(file = FILE_CUSTOM), 1024) { file, hash ->
            confirmed = file to hash
            true
        }
        assertEquals(FILE_CUSTOM to HASH_B, confirmed)
        assertEquals(HASH_B, loaded.sha256)
        assertEquals(listOf("/proc/self/fd/42"), harness.runtime.loadCalls)
        assertEquals(listOf(info(file = FILE_CUSTOM) to HASH_B), harness.marked)
    }

    @Test fun hashVerifiedLoadMarksIndexVerified() = runBlocking {
        // §4.1, orchestration level: a hash-verified load (catalog match,
        // not the unknown-hash path) must record verified_at in the index
        // — the gate-level tests prove Allow(needsIndexUpdate = true), this
        // proves the loader actually performs the write-back. The LFM3
        // catalog hash is the pinned publisher hash, not a test constant.
        val pinnedLfmHash = "3793e1e6e2266919d6e015287221b41100175a98eddaba92e111aed3b05c93c4"
        val harness = Harness(hash = { pinnedLfmHash })
        val loaded = harness.loader.loadSharedModel(info(), 1024, ::noConfirm)
        assertEquals(pinnedLfmHash, loaded.sha256)
        assertEquals(listOf("/proc/self/fd/42"), harness.runtime.loadCalls)
        assertEquals(listOf(info() to pinnedLfmHash), harness.marked)
    }

    @Test fun missingFileRefusesBeforeHashingOrLoading() = runBlocking {
        val harness = Harness(resolve = { null })
        val failure = runCatching {
            harness.loader.loadSharedModel(info(), 1024, ::noConfirm)
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(failure!!.message!!.contains(FILE_LFM))
        assertEquals(0, harness.hashCalls)
        assertEquals(emptyList<String>(), harness.runtime.loadCalls)
    }

    @Test fun failedNativeLoadClosesFdAndLeavesLoaderUnloaded() = runBlocking {
        val harness = Harness(index = indexWithVerifiedEntry())
        harness.runtime.failLoad = IllegalStateException("native load failed")
        val failure = runCatching {
            harness.loader.loadSharedModel(info(sha256 = HASH_A, verified = true), 1024, ::noConfirm)
        }.exceptionOrNull()
        assertEquals("native load failed", failure?.message)
        assertTrue(harness.fds.single().closed)
        assertFalse(harness.loader.loaded)
    }

    @Test fun secondLoadClosesPreviousFd() = runBlocking {
        val harness = Harness(index = indexWithVerifiedEntry())
        harness.loader.loadSharedModel(info(sha256 = HASH_A, verified = true), 1024, ::noConfirm)
        val first = harness.fds.single()
        harness.loader.loadSharedModel(info(sha256 = HASH_A, verified = true), 1024, ::noConfirm)
        assertTrue(first.closed)
        assertEquals(2, harness.runtime.loadCalls.size)
        assertFalse(harness.fds.last().closed)
    }

    // ---- deletion-guard lease (spec D13) ----

    @Test fun successfulLoadRefreshesLeaseOnce() = runBlocking {
        val harness = Harness(index = indexWithVerifiedEntry())
        harness.loader.loadSharedModel(info(sha256 = HASH_A, verified = true), 1024, ::noConfirm)
        assertEquals(listOf(FILE_LFM), harness.leased.map { it.file })
    }

    @Test fun refusedLoadNeverRefreshesLease() = runBlocking {
        val harness = Harness(hash = { HASH_B }) // catalog expects the pinned LFM3 hash, not HASH_B
        runCatching { harness.loader.loadSharedModel(info(), 1024, ::noConfirm) }
        assertTrue(harness.leased.isEmpty())
        assertEquals(emptyList<String>(), harness.runtime.loadCalls)
    }

    @Test fun failedNativeLoadNeverRefreshesLease() = runBlocking {
        val harness = Harness(index = indexWithVerifiedEntry())
        harness.runtime.failLoad = IllegalStateException("native load failed")
        runCatching {
            harness.loader.loadSharedModel(info(sha256 = HASH_A, verified = true), 1024, ::noConfirm)
        }
        assertTrue(harness.leased.isEmpty())
    }

    @Test fun withVerifiedEntryPreservesLeases() {
        val lease = SharedModelLease(
            packageName = "com.other", file = "a.gguf", lastOpen = "2026-12-06T00:00:00Z"
        )
        val index = SharedModelsIndex(leases = listOf(lease))
        val updated = SharedGgufLoaderLogic.withVerifiedEntry(
            index, info(sha256 = HASH_A, verified = true), HASH_A,
            "2026-12-07T00:00:00Z", "com.huntingdog"
        )
        // A verification write-back must never drop another app's lease.
        assertEquals(listOf(lease), updated.leases)
    }
}
