// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import org.junit.Assert.*
import org.junit.Test

class SharedModelSuggesterTest {
    private val gib = HardwareTierAdvisor.GIB

    /** Moto G 2025 profile: 4 GiB RAM, plenty of free /data, arm64. */
    private fun motoG() = HoundHardware(4 * gib, 8 * gib, listOf("arm64-v8a"))

    private fun present(
        name: String,
        paramsB: Double,
        verified: Boolean = true,
        recognized: Boolean = true,
        file: String = "model.gguf"
    ) = SharedModelInfo(
        file = file, name = name, arch = "qwen3", quant = "Q4_K_M", paramsB = paramsB,
        paramsSource = "header", bytes = 596_000_000, sha256 = "a".repeat(64),
        verified = verified, source = SharedModelSource.BOTH, recognized = recognized
    )

    private val threeB = SharedCatalogEntry(
        "Qwen2.5-3B", "qwen2.5-3b-q4_k_m.gguf", 3.0, "Q4_K_M", 1_900_000_000, "", null
    )

    @Test fun motoGPresentVerified08BSuggested() {
        val suggestion = SharedModelSuggester.suggest(motoG(), listOf(present("Qwen3.5-0.8B", 0.8)))
        assertTrue(suggestion.fits)
        assertEquals("Qwen3.5-0.8B", suggestion.info?.name)
        assertNull(suggestion.catalog)
        assertTrue(suggestion.expectedRamBytes > 0)
        assertTrue(suggestion.reason.isNotBlank())
    }

    @Test fun smallestFittingPresentWins() {
        val suggestion = SharedModelSuggester.suggest(
            motoG(), listOf(present("LFM3-1.7B", 1.7), present("Qwen3.5-0.8B", 0.8))
        )
        assertTrue(suggestion.fits)
        assertEquals("Qwen3.5-0.8B", suggestion.info?.name)
    }

    @Test fun present17BSuggestedWhen08BAbsent() {
        val suggestion = SharedModelSuggester.suggest(motoG(), listOf(present("LFM3-1.7B", 1.7)))
        assertTrue(suggestion.fits)
        assertEquals("LFM3-1.7B", suggestion.info?.name)
    }

    @Test fun catalog08BSuggestedWhenNothingPresent() {
        val suggestion = SharedModelSuggester.suggest(motoG(), emptyList())
        assertTrue(suggestion.fits)
        assertNull(suggestion.info)
        assertEquals("Qwen3.5-0.8B", suggestion.catalog?.name)
    }

    @Test fun threeBNeverSuggestedOn4GB() {
        // The 3B model would squeak under the half-RAM limit
        // (3.0 x 0.58 GiB + 256 MiB ~= 1.99 GiB < 2 GiB), so the LITE tier cap
        // of 2.0B params is what must exclude it — assert that, not just the outcome.
        assertTrue(SharedModelSuggester.estimatedRamBytes(3.0) < 2 * gib)
        val catalogOnly = SharedModelSuggester.suggest(motoG(), emptyList(), listOf(threeB))
        assertFalse(catalogOnly.fits)
        assertNull(catalogOnly.info)
        assertNull(catalogOnly.catalog)
        assertTrue(catalogOnly.reason.contains("Qwen2.5-3B"))
        assertTrue(catalogOnly.reason.contains("2.0"))

        // A 3B entry must not displace a fitting one when both are catalogued.
        val mixed = SharedModelSuggester.suggest(motoG(), emptyList(), listOf(threeB, SharedModelCatalog.entries[0]))
        assertTrue(mixed.fits)
        assertEquals("Qwen3.5-0.8B", mixed.catalog?.name)

        // A present-but-unfitting 3B model must not block the catalog fallback.
        val present3B = SharedModelSuggester.suggest(motoG(), listOf(present("Qwen2.5-3B", 3.0)))
        assertTrue(present3B.fits)
        assertNull(present3B.info)
        assertEquals("Qwen3.5-0.8B", present3B.catalog?.name)
    }

    @Test fun threeBFitsOnAn8GBPhone() {
        // The cap is tier-based, not a blanket ban: STANDARD tier allows 3.5B.
        val bigPhone = HoundHardware(8 * gib, 16 * gib, listOf("arm64-v8a"))
        val suggestion = SharedModelSuggester.suggest(bigPhone, emptyList(), listOf(threeB))
        assertTrue(suggestion.fits)
        assertEquals("Qwen2.5-3B", suggestion.catalog?.name)
    }

    @Test fun nothingFitsReturnsFitsFalseWithReason() {
        val noCandidate = SharedModelSuggester.suggest(motoG(), emptyList(), listOf(threeB))
        assertFalse(noCandidate.fits)
        assertEquals(0L, noCandidate.expectedRamBytes)
        assertTrue(noCandidate.reason.isNotBlank())

        val emptyWorld = SharedModelSuggester.suggest(motoG(), emptyList(), emptyList())
        assertFalse(emptyWorld.fits)
        assertTrue(emptyWorld.reason.isNotBlank())
    }

    @Test fun unsupportedHardwareReturnsAdvisorReason() {
        val oneGb = HoundHardware(1 * gib, 8 * gib, listOf("arm64-v8a"))
        val suggestion = SharedModelSuggester.suggest(oneGb, emptyList())
        assertFalse(suggestion.fits)
        assertEquals(HardwareTierAdvisor.advise(oneGb).reason, suggestion.reason)

        val x86 = HoundHardware(4 * gib, 8 * gib, listOf("x86_64"))
        assertFalse(SharedModelSuggester.suggest(x86, emptyList()).fits)
    }

    @Test fun unrecognizedOrUnverifiedPresentModelsAreNeverSuggested() {
        val untrusted = listOf(
            present("Qwen3.5-0.8B", 0.8, verified = false),
            present("Mystery-0.8B", 0.8, recognized = false)
        )
        // With an empty catalog there is nothing trustworthy to suggest.
        val none = SharedModelSuggester.suggest(motoG(), untrusted, emptyList())
        assertFalse(none.fits)
        assertNull(none.info)
        // With the default catalog the download suggestion wins, not the present files.
        val fallback = SharedModelSuggester.suggest(motoG(), untrusted)
        assertTrue(fallback.fits)
        assertNull(fallback.info)
        assertEquals("Qwen3.5-0.8B", fallback.catalog?.name)
    }

    @Test fun presentModelWithUnknownSizeIsNeverSuggested() {
        val unknownSize = SharedModelSuggester.suggest(motoG(), listOf(present("Qwen3.5-0.8B", 0.0)), emptyList())
        assertFalse(unknownSize.fits)
        assertNull(unknownSize.info)
    }

    // ---- Part B.4: display inputs for the picker rows / recommendation card ----

    @Test fun motoGDeviceProfileLineShowsLiteCapAndContext() {
        // Moto G 2025 profile: 4 GiB RAM, plenty of free /data, arm64.
        val line = SharedModelSuggester.deviceProfileLine(motoG())
        assertTrue(line, line.contains("4.0 GiB RAM"))
        assertTrue(line, line.contains("LITE_1B_Q4"))
        assertTrue(line, line.contains("2.0B params"))
        assertTrue(line, line.contains("1024 context tokens"))
        assertTrue(line, line.contains("8.0 GiB free /data"))
    }

    @Test fun standardDeviceProfileLineShowsStandardCapAndContext() {
        val bigPhone = HoundHardware(8 * gib, 16 * gib, listOf("arm64-v8a"))
        val line = SharedModelSuggester.deviceProfileLine(bigPhone)
        assertTrue(line, line.contains("8.0 GiB RAM"))
        assertTrue(line, line.contains("STANDARD_3B_Q4"))
        assertTrue(line, line.contains("3.5B params"))
        assertTrue(line, line.contains("2048 context tokens"))
        assertTrue(line, line.contains("16.0 GiB free /data"))
    }

    @Test fun deviceProfileLineStillShowsMeasurementsWhenNoTierFits() {
        val oneGb = HoundHardware(1 * gib, 8 * gib, listOf("arm64-v8a"))
        val line = SharedModelSuggester.deviceProfileLine(oneGb)
        assertTrue(line, line.contains("1.0 GiB RAM"))
        assertTrue(line, line.contains("no supported tier"))
        assertTrue(line, line.contains("8.0 GiB free /data"))
    }

    @Test fun suggestedButAbsentReturnsCatalogEntryForDownload() {
        // Nothing present: the suggestion names a catalog entry with no
        // present model — that is the download affordance (Part B.3): the
        // card shows a Download action for it, never a bare name.
        val suggestion = SharedModelSuggester.suggest(motoG(), emptyList())
        assertTrue(suggestion.fits)
        assertNull(suggestion.info)
        assertNotNull(suggestion.catalog)
        assertEquals("Qwen3.5-0.8B", suggestion.catalog?.name)
    }

    @Test fun nothingFitsUnderTwoGiBRamNamesBlocker() {
        val oneGb = HoundHardware(1 * gib, 8 * gib, listOf("arm64-v8a"))
        val suggestion = SharedModelSuggester.suggest(oneGb, emptyList())
        assertFalse(suggestion.fits)
        assertNull(suggestion.info)
        assertNull(suggestion.catalog)
        assertTrue(suggestion.reason, suggestion.reason.contains("Insufficient RAM"))
    }

    @Test fun nothingFitsForNonArm64AbiNamesBlocker() {
        val x86 = HoundHardware(4 * gib, 8 * gib, listOf("x86_64"))
        val suggestion = SharedModelSuggester.suggest(x86, emptyList())
        assertFalse(suggestion.fits)
        assertNull(suggestion.info)
        assertNull(suggestion.catalog)
        assertTrue(suggestion.reason, suggestion.reason.contains("arm64-v8a"))
    }

    @Test fun fitMathMatchesSpec() {
        // estimated RAM = paramsB x 0.58 GiB + 256 MiB. The implementation holds
        // 0.58 GiB as a rounded Long constant, so assert within a few bytes of
        // the spec formula rather than exact double equality.
        for (paramsB in listOf(0.8, 1.7, 3.0)) {
            val expected = (paramsB * 0.58 * gib + 256 * 1024 * 1024).toLong()
            val actual = SharedModelSuggester.estimatedRamBytes(paramsB)
            assertTrue("estimated RAM for $paramsB differs from spec formula by ${actual - expected}",
                kotlin.math.abs(actual - expected) <= 4L)
        }
        assertTrue(SharedModelSuggester.estimatedRamBytes(0.8) <= 2 * gib)
        assertTrue(SharedModelSuggester.estimatedRamBytes(1.7) <= 2 * gib)
    }
}
