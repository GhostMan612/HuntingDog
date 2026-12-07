// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class SharedMissingModelTest {
    private val gib = HardwareTierAdvisor.GIB
    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)

    /** Moto G 2025 profile: 4 GiB RAM, plenty of free /data, arm64. */
    private fun motoG() = HoundHardware(4 * gib, 8 * gib, listOf("arm64-v8a"))

    private fun fit(hardware: HoundHardware = motoG()): (SharedCatalogEntry) -> SharedMissingFit =
        { entry ->
            SharedMissingFit(
                expectedRamBytes = SharedModelSuggester.estimatedRamBytes(entry.paramsB),
                fits = SharedModelSuggester.fitsDevice(hardware, entry.paramsB)
            )
        }

    private fun entry1B(
        file: String = "test-1b-q4_k_m.gguf",
        approxBytes: Long = 1_000_000_000,
        expectedSha256: String? = hashA,
        exactBytes: Boolean = true
    ) = SharedCatalogEntry(
        "Test-1B", file, 1.0, "Q4_K_M", approxBytes,
        "https://example.com/test-1b.gguf", expectedSha256,
        weightLicense = "MIT", exactBytes = exactBytes
    )

    private fun entryApprox(
        file: String = "test-2b.gguf",
        approxBytes: Long = 2_000_000_000
    ) = SharedCatalogEntry(
        "Test-2B", file, 2.0, "Q4_K_M", approxBytes, "", null,
        weightLicense = "", exactBytes = false
    )

    private fun scanned(
        file: String,
        bytes: Long = 1_000_000_000,
        sha256: String = hashA,
        verified: Boolean = true,
        recognized: Boolean = true,
        paramsB: Double = 1.0
    ) = SharedModelInfo(
        file = file, name = file.substringBeforeLast('.'), arch = "test", quant = "Q4_K_M",
        paramsB = paramsB, paramsSource = "header", bytes = bytes, sha256 = sha256,
        verified = verified, source = SharedModelSource.BOTH, recognized = recognized
    )

    // ---- missing-model diff (spec D14) ----

    @Test fun emptyFolderListsEverythingAbsent() {
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entry1B(), entryApprox()), emptyList(), fit()
        )
        assertEquals(2, missing.size)
        assertTrue(missing.all { it.reason == SharedMissingReason.Absent })
        assertTrue(missing.all { it.presentFile == null })
        assertTrue(missing.all { it.expectedRamBytes > 0 })
    }

    @Test fun presentByNameAndHashIsNotMissing() {
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entry1B()), listOf(scanned("test-1b-q4_k_m.gguf")), fit()
        )
        assertTrue(missing.isEmpty())
    }

    @Test fun presentByHashUnderADifferentNameIsNotMissing() {
        // The hash verifies bytes, not the local name (spec §4): a renamed
        // or differently-cased file still counts.
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entry1B()),
            listOf(scanned("TEST-1B-Q4_K_M.GGUF", sha256 = hashA)),
            fit()
        )
        assertTrue(missing.isEmpty())
    }

    @Test fun presentByHashUnderAnUnrelatedNameIsNotMissing() {
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entry1B()),
            listOf(scanned("renamed-model.gguf", sha256 = hashA)),
            fit()
        )
        assertTrue(missing.isEmpty())
    }

    @Test fun sameNameWrongHashIsMissing() {
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entry1B()),
            listOf(scanned("test-1b-q4_k_m.gguf", sha256 = hashB)),
            fit()
        )
        assertEquals(1, missing.size)
        val reason = missing[0].reason
        assertTrue(reason is SharedMissingReason.WrongHash)
        reason as SharedMissingReason.WrongHash
        assertEquals(hashB, reason.actualSha256)
        assertEquals(hashA, reason.expectedSha256)
        assertEquals("test-1b-q4_k_m.gguf", missing[0].presentFile?.file)
    }

    @Test fun sameNameUnhashableFileWithPinnedHashIsMissing() {
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entry1B()),
            listOf(scanned("test-1b-q4_k_m.gguf", sha256 = "")),
            fit()
        )
        assertEquals(1, missing.size)
        val reason = missing[0].reason as SharedMissingReason.WrongHash
        assertEquals("unknown", reason.actualSha256)
    }

    @Test fun sameNameWrongSizeWithExactCatalogSizeIsMissing() {
        val entry = entry1B(expectedSha256 = null, exactBytes = true)
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entry),
            listOf(scanned("test-1b-q4_k_m.gguf", bytes = 999_000_000, sha256 = "")),
            fit()
        )
        assertEquals(1, missing.size)
        val reason = missing[0].reason as SharedMissingReason.WrongSize
        assertEquals(999_000_000, reason.actualBytes)
        assertEquals(1_000_000_000, reason.expectedBytes)
    }

    @Test fun approximateCatalogSizeNeverProvesAFileWrong() {
        // A round estimate (Qwen-style) must not flag a legitimate file
        // whose exact bytes differ by a few hundred KB.
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entryApprox()),
            listOf(scanned("test-2b.gguf", bytes = 2_000_123_456, sha256 = "")),
            fit()
        )
        assertTrue(missing.isEmpty())
    }

    @Test fun sameNameDifferentCaseWithNothingToDisproveIsPresent() {
        val entry = entry1B(expectedSha256 = null, exactBytes = true)
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entry),
            listOf(scanned("Test-1B-Q4_K_M.GGUF", bytes = 1_000_000_000, sha256 = "")),
            fit()
        )
        assertTrue(missing.isEmpty())
    }

    @Test fun unrecognizedFileWithMatchingHashIsPresent() {
        val missing = SharedGgufStoreLogic.missingModels(
            listOf(entry1B()),
            listOf(scanned("test-1b-q4_k_m.gguf", recognized = false)),
            fit()
        )
        assertTrue(missing.isEmpty())
    }

    @Test fun fitIsComputedOnlyForMissingEntries() {
        var calls = 0
        val countingFit: (SharedCatalogEntry) -> SharedMissingFit = {
            calls++
            SharedMissingFit(0, true)
        }
        SharedGgufStoreLogic.missingModels(
            listOf(entry1B(), entryApprox()),
            listOf(scanned("test-1b-q4_k_m.gguf")),
            countingFit
        )
        assertEquals(1, calls)
    }

    // ---- free-space gate (spec D6) ----

    @Test fun gateAllowsExactlyTwiceTheModelSize() {
        assertEquals(
            SharedGgufStoreLogic.SharedDownloadSpaceCheck.Allowed,
            SharedGgufStoreLogic.checkDownloadSpace(2_000_000_000, 1_000_000_000)
        )
    }

    @Test fun gateBlocksOneByteUnderTwiceAndNamesTheNumbers() {
        val check = SharedGgufStoreLogic.checkDownloadSpace(1_999_999_999, 1_000_000_000)
        assertTrue(check is SharedGgufStoreLogic.SharedDownloadSpaceCheck.Blocked)
        check as SharedGgufStoreLogic.SharedDownloadSpaceCheck.Blocked
        assertEquals(2_000_000_000, check.neededBytes)
        assertEquals(1_999_999_999, check.availableBytes)
    }

    @Test fun gateBlocksZeroFreeSpace() {
        val check = SharedGgufStoreLogic.checkDownloadSpace(0, 1_000_000_000)
        assertTrue(check is SharedGgufStoreLogic.SharedDownloadSpaceCheck.Blocked)
        check as SharedGgufStoreLogic.SharedDownloadSpaceCheck.Blocked
        assertEquals(2_000_000_000, check.neededBytes)
        assertEquals(0, check.availableBytes)
    }

    @Test fun gateAllowsZeroSizeModel() {
        assertEquals(
            SharedGgufStoreLogic.SharedDownloadSpaceCheck.Allowed,
            SharedGgufStoreLogic.checkDownloadSpace(8 * gib, 0)
        )
    }

    @Test fun gateBlocksOversizedModelWithoutOverflowing() {
        val check = SharedGgufStoreLogic.checkDownloadSpace(Long.MAX_VALUE, Long.MAX_VALUE)
        assertTrue(check is SharedGgufStoreLogic.SharedDownloadSpaceCheck.Blocked)
        check as SharedGgufStoreLogic.SharedDownloadSpaceCheck.Blocked
        assertEquals(Long.MAX_VALUE, check.neededBytes)
    }

    // ---- device fit (spec §6) ----

    @Test fun fitsDeviceOnMotoG() {
        assertTrue(SharedModelSuggester.fitsDevice(motoG(), 0.8))
        assertTrue(SharedModelSuggester.fitsDevice(motoG(), 1.7))
        assertFalse(SharedModelSuggester.fitsDevice(motoG(), 3.0))
        assertFalse(SharedModelSuggester.fitsDevice(motoG(), 0.0))
        assertFalse(SharedModelSuggester.fitsDevice(motoG(), -1.0))
    }

    @Test fun fitsDeviceRefusesOneGiBRamAndX86() {
        val oneGb = HoundHardware(1 * gib, 8 * gib, listOf("arm64-v8a"))
        assertFalse(SharedModelSuggester.fitsDevice(oneGb, 0.8))
        val x86 = HoundHardware(4 * gib, 8 * gib, listOf("x86_64"))
        assertFalse(SharedModelSuggester.fitsDevice(x86, 0.8))
    }

    @Test fun fitsDeviceOnBigPhoneFollowsTheStandardCap() {
        val bigPhone = HoundHardware(8 * gib, 16 * gib, listOf("arm64-v8a"))
        assertTrue(SharedModelSuggester.fitsDevice(bigPhone, 3.0))
        assertTrue(SharedModelSuggester.fitsDevice(bigPhone, 3.5))
        assertFalse(SharedModelSuggester.fitsDevice(bigPhone, 3.6))
    }

    // ---- index entry upsert (spec §7/D12) ----

    private fun modelEntry(file: String, sha256: String) = SharedModelEntry(
        file = file, name = file, sha256 = sha256, bytes = 100
    )

    @Test fun withModelEntryAppendsAndStamps() {
        val now = Instant.parse("2026-12-07T12:00:00Z")
        val updated = SharedGgufIndex.withModelEntry(
            SharedModelsIndex(), modelEntry("a.gguf", hashA), "com.huntingdog", now
        )
        assertEquals(listOf("a.gguf"), updated.models.map { it.file })
        assertEquals("2026-12-07T12:00:00Z", updated.updatedAt)
        assertEquals("com.huntingdog", updated.updatedBy)
    }

    @Test fun withModelEntryReplacesByFileCaseInsensitive() {
        val now = Instant.parse("2026-12-07T12:00:00Z")
        val base = SharedModelsIndex(models = listOf(modelEntry("A.GGUF", hashA)))
        val updated = SharedGgufIndex.withModelEntry(
            base, modelEntry("a.gguf", hashA).copy(bytes = 200), "com.huntingdog", now
        )
        assertEquals(1, updated.models.size)
        assertEquals(200, updated.models[0].bytes)
        assertEquals("a.gguf", updated.models[0].file)
    }

    @Test fun withModelEntryReplacesByHashUnderANewName() {
        val now = Instant.parse("2026-12-07T12:00:00Z")
        val base = SharedModelsIndex(models = listOf(modelEntry("old.gguf", hashA)))
        val updated = SharedGgufIndex.withModelEntry(
            base, modelEntry("new.gguf", hashA), "com.huntingdog", now
        )
        assertEquals(listOf("new.gguf"), updated.models.map { it.file })
    }

    @Test fun withModelEntryAppendsDistinctKeepsOrder() {
        val now = Instant.parse("2026-12-07T12:00:00Z")
        val base = SharedModelsIndex(models = listOf(modelEntry("a.gguf", hashA)))
        val updated = SharedGgufIndex.withModelEntry(
            base, modelEntry("b.gguf", hashB), "com.huntingdog", now
        )
        assertEquals(listOf("a.gguf", "b.gguf"), updated.models.map { it.file })
    }

    // ---- composition: suggestion + missing list (spec D14 highlight rule) ----

    @Test fun recommendedModelIsInTheMissingListWhenTheFolderIsEmpty() {
        val suggestion = SharedModelSuggester.suggest(motoG(), emptyList())
        assertTrue(suggestion.fits)
        assertEquals("Qwen3.5-0.8B", suggestion.catalog?.name)
        val missing = SharedGgufStoreLogic.missingModels(
            SharedModelCatalog.entries, emptyList(), fit()
        )
        assertEquals(2, missing.size)
        assertTrue(missing.any { it.entry.name == suggestion.catalog?.name })
    }

    @Test fun presentLfm3IsSuggestedAndOnlyQwenIsMissing() {
        val lfm3Hash = SharedModelCatalog.entries.first { it.name == "LFM3-1.7B" }.expectedSha256!!
        val present = scanned(
            "lfm3-1.7b-q4_k_m.gguf", bytes = 1_099_627_808, sha256 = lfm3Hash, paramsB = 1.7
        )
        val suggestion = SharedModelSuggester.suggest(motoG(), listOf(present))
        assertTrue(suggestion.fits)
        // Identity is the file + hash, not the display name: SharedModelInfo.name
        // is the header/filename-derived name ("lfm3-1.7b-q4_k_m"), never the
        // catalog display name ("LFM3-1.7B"). The suggester returns the present
        // model as scanned; the catalog name is not its contract.
        assertEquals("lfm3-1.7b-q4_k_m.gguf", suggestion.info?.file)
        assertEquals(lfm3Hash, suggestion.info?.sha256)
        val missing = SharedGgufStoreLogic.missingModels(
            SharedModelCatalog.entries, listOf(present), fit()
        )
        assertEquals(listOf("Qwen3.5-0.8B"), missing.map { it.entry.name })
    }

    @Test fun qwenFileWithAnyHashIsPresentBecauseNothingIsPinned() {
        // Qwen has no pinned hash and an approximate size: a same-name
        // file cannot be disproved, so it is present, not missing.
        val missing = SharedGgufStoreLogic.missingModels(
            SharedModelCatalog.entries,
            listOf(scanned("qwen3.5-0.8b-q4_k_m.gguf", bytes = 596_123_456, sha256 = hashB, paramsB = 0.8)),
            fit()
        )
        assertEquals(listOf("LFM3-1.7B"), missing.map { it.entry.name })
    }
}
