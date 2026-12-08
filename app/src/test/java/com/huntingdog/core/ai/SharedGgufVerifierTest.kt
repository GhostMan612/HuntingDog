// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for "Verify installed models" (Part C): the per-file
 * three-way comparison (file vs index, file vs catalog, index vs
 * catalog) in [SharedGgufVerifierLogic].
 *
 * Pure JVM only: every test drives the logic with fake hashes — no SAF,
 * no files, no network. The Android shell (hashing real files, grant
 * checks, index write-back) lives in [com.huntingdog.ui.FieldViewModel]
 * and [SharedGgufStore].
 */
class SharedGgufVerifierTest {

    companion object {
        private const val HASH_A = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1"
        private const val HASH_B = "b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2"
        private const val HASH_C = "c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3"
        private const val FILE_LFM = "lfm3-1.7b-q4_k_m.gguf"
        private const val FILE_CUSTOM = "custom-1b-q4_k_m.gguf"
    }

    private fun info(
        file: String = FILE_LFM,
        recognized: Boolean = true
    ) = SharedModelInfo(
        file = file, name = "LFM3-1.7B", arch = "lfm3", quant = "Q4_K_M",
        paramsB = 1.7, paramsSource = "header", bytes = 1_099_627_808,
        sha256 = "", verified = false, source = SharedModelSource.BOTH,
        recognized = recognized
    )

    private fun indexWith(file: String = FILE_LFM, sha256: String = HASH_A) =
        SharedModelsIndex(
            models = listOf(
                SharedModelEntry(
                    file = file, name = "LFM3-1.7B", sha256 = sha256,
                    paramsB = 1.7, quant = "Q4_K_M", bytes = 1_099_627_808,
                    verifiedAt = "2026-12-06T00:00:00Z"
                )
            )
        )

    private fun catalogWith(file: String = FILE_LFM, sha256: String? = HASH_A) =
        listOf(
            SharedCatalogEntry("LFM3-1.7B", file, 1.7, "Q4_K_M", 1_099_627_808, "", sha256)
        )

    private fun verify(
        info: SharedModelInfo = info(),
        fileSha256: String? = HASH_A,
        index: SharedModelsIndex = indexWith(),
        catalog: List<SharedCatalogEntry> = catalogWith()
    ) = SharedGgufVerifierLogic.verifyOne(info, fileSha256, index, catalog)

    // ---- the four per-file states (+ unrecognized / unhashable) ----

    @Test fun fileMatchingIndexAndCatalogIsVerified() {
        val result = verify()
        assertEquals(SharedVerificationState.VERIFIED, result.state)
        assertEquals(HASH_A, result.fileSha256)
        assertEquals(HASH_A, result.indexSha256)
        assertEquals(HASH_A, result.catalogSha256)
    }

    @Test fun fileMatchingIndexOnlyIsVerified() {
        val result = verify(catalog = emptyList())
        assertEquals(SharedVerificationState.VERIFIED, result.state)
        assertNull(result.catalogSha256)
    }

    @Test fun fileMatchingCatalogOnlyIsVerified() {
        val result = verify(index = SharedModelsIndex())
        assertEquals(SharedVerificationState.VERIFIED, result.state)
        assertNull(result.indexSha256)
    }

    @Test fun fileMatchingNeitherIndexNorCatalogFails() {
        // Index and catalog agree on HASH_A; the file on disk is HASH_B.
        val result = verify(fileSha256 = HASH_B)
        assertEquals(SharedVerificationState.FAILED, result.state)
        assertEquals(HASH_B, result.fileSha256)
    }

    @Test fun fileMatchingNeitherWhenOnlyIndexExistsFails() {
        val result = verify(fileSha256 = HASH_B, catalog = emptyList())
        assertEquals(SharedVerificationState.FAILED, result.state)
    }

    @Test fun fileMatchingNeitherWhenOnlyCatalogExistsFails() {
        val result = verify(fileSha256 = HASH_B, index = SharedModelsIndex())
        assertEquals(SharedVerificationState.FAILED, result.state)
    }

    @Test fun noIndexOrCatalogEntryIsUnknown() {
        val result = verify(index = SharedModelsIndex(), catalog = emptyList())
        assertEquals(SharedVerificationState.UNVERIFIED, result.state)
        assertEquals(HASH_A, result.fileSha256)
        assertNull(result.indexSha256)
        assertNull(result.catalogSha256)
    }

    @Test fun unhashableFileIsUnhashable() {
        assertEquals(SharedVerificationState.UNHASHABLE, verify(fileSha256 = null).state)
        assertEquals(SharedVerificationState.UNHASHABLE, verify(fileSha256 = "not-a-hash").state)
    }

    @Test fun unrecognizedFileIsNeverVerified() {
        // A file whose header did not parse: the hash is recorded, but the
        // state stays UNRECOGNIZED even when the hash matches the index.
        val result = verify(info = info(recognized = false))
        assertEquals(SharedVerificationState.UNRECOGNIZED, result.state)
        assertEquals(HASH_A, result.fileSha256)
    }

    // ---- index/catalog disagreement ----

    @Test fun disagreementMatchingIndexIsSurfacedNotTrusted() {
        // Index says HASH_A, catalog says HASH_B, file is HASH_A: the file
        // matches one of them, but the two disagree — surface it, do not
        // silently trust the index (the PR #30 gap, WO §4.2).
        val result = verify(index = indexWith(sha256 = HASH_A), catalog = catalogWith(sha256 = HASH_B))
        assertEquals(SharedVerificationState.INDEX_CATALOG_MISMATCH, result.state)
        assertEquals(HASH_A, result.indexSha256)
        assertEquals(HASH_B, result.catalogSha256)
    }

    @Test fun disagreementMatchingCatalogIsSurfacedNotTrusted() {
        val result = verify(
            fileSha256 = HASH_B,
            index = indexWith(sha256 = HASH_A),
            catalog = catalogWith(sha256 = HASH_B)
        )
        assertEquals(SharedVerificationState.INDEX_CATALOG_MISMATCH, result.state)
    }

    @Test fun disagreementMatchingNeitherIsFileDiffers() {
        val result = verify(
            fileSha256 = HASH_C,
            index = indexWith(sha256 = HASH_A),
            catalog = catalogWith(sha256 = HASH_B)
        )
        assertEquals(SharedVerificationState.FAILED, result.state)
    }

    // ---- re-verify against the catalog hash ----

    @Test fun reverifyAgainstCatalogMatchingResolvesToVerified() {
        val before = verify(index = indexWith(sha256 = HASH_A), catalog = catalogWith(sha256 = HASH_B))
        assertEquals(SharedVerificationState.INDEX_CATALOG_MISMATCH, before.state)
        val after = SharedGgufVerifierLogic.reverifyAgainstCatalog(before, HASH_B)
        assertEquals(SharedVerificationState.VERIFIED, after.state)
        assertEquals(HASH_B, after.fileSha256)
    }

    @Test fun reverifyAgainstCatalogNonMatchingFallsThroughToFileDiffers() {
        val before = verify(index = indexWith(sha256 = HASH_A), catalog = catalogWith(sha256 = HASH_B))
        val after = SharedGgufVerifierLogic.reverifyAgainstCatalog(before, HASH_C)
        assertEquals(SharedVerificationState.FAILED, after.state)
        assertEquals(HASH_C, after.fileSha256)
    }

    @Test fun reverifyAgainstCatalogWithNoCatalogHashChangesNothing() {
        val before = verify(fileSha256 = HASH_B, index = indexWith(sha256 = HASH_A), catalog = emptyList())
        assertEquals(SharedVerificationState.FAILED, before.state)
        assertEquals(before, SharedGgufVerifierLogic.reverifyAgainstCatalog(before, HASH_B))
    }

    @Test fun reverifyAgainstCatalogWithUnhashableFileIsUnhashable() {
        val before = verify(index = indexWith(sha256 = HASH_A), catalog = catalogWith(sha256 = HASH_B))
        val after = SharedGgufVerifierLogic.reverifyAgainstCatalog(before, null)
        assertEquals(SharedVerificationState.UNHASHABLE, after.state)
        assertNull(after.fileSha256)
    }

    @Test fun reverifyAgainstCatalogIgnoresNonMismatchStates() {
        val verified = verify()
        assertEquals(verified, SharedGgufVerifierLogic.reverifyAgainstCatalog(verified, HASH_B))
    }

    // ---- verifyAll: empty folder, grant loss mid-run ----

    @Test fun emptyFolderVerifiesNothingAndDoesNotStop() {
        val report = SharedGgufVerifierLogic.verifyAll(
            infos = emptyList(), index = SharedModelsIndex(), catalog = emptyList(),
            hashFile = { error("no files to hash") }, isGrantLost = { false }
        )
        assertTrue(report.results.isEmpty())
        assertFalse(report.stoppedEarly)
        assertFalse(report.grantLost)
    }

    @Test fun grantLostMidRunStopsCleanlyAndKeepsPriorResults() {
        val infos = listOf(info(FILE_LFM), info(FILE_CUSTOM), info("third.gguf"))
        var calls = 0
        val report = SharedGgufVerifierLogic.verifyAll(
            infos = infos, index = indexWith(), catalog = catalogWith(),
            hashFile = { HASH_A },
            isGrantLost = { ++calls > 2 } // lost after the second file
        )
        assertTrue(report.stoppedEarly)
        assertTrue(report.grantLost)
        assertEquals(2, report.results.size)
        assertEquals(listOf(FILE_LFM, FILE_CUSTOM), report.results.map { it.file })
        assertEquals(SharedVerificationState.VERIFIED, report.results[0].state)
        // The custom file has no index or catalog entry: unknown, not verified.
        assertEquals(SharedVerificationState.UNVERIFIED, report.results[1].state)
    }

    @Test fun grantLostBeforeFirstFileVerifiesNothing() {
        val report = SharedGgufVerifierLogic.verifyAll(
            infos = listOf(info()), index = indexWith(), catalog = catalogWith(),
            hashFile = { error("must not hash after grant loss") }, isGrantLost = { true }
        )
        assertTrue(report.results.isEmpty())
        assertTrue(report.stoppedEarly)
        assertTrue(report.grantLost)
    }

    // ---- index write-back helper ----

    @Test fun recordedHashAppendsUnverifiedEntryAndLeavesExistingAlone() {
        val base = SharedModelsIndex()
        val updated = SharedGgufVerifierLogic.withRecordedHash(
            base, info(), HASH_A, "2026-12-06T19:00:00Z", "com.huntingdog"
        )
        assertEquals(1, updated.models.size)
        val entry = updated.models.single()
        assertEquals(HASH_A, entry.sha256)
        assertEquals("", entry.verifiedAt) // recorded, not verified
        assertEquals("2026-12-06T19:00:00Z", entry.addedAt)

        // An existing same-file entry is never overwritten by a recording.
        val again = SharedGgufVerifierLogic.withRecordedHash(
            updated, info(), HASH_B, "2026-12-06T20:00:00Z", "com.huntingdog"
        )
        assertEquals(updated, again)
    }
}
