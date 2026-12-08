// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.util.Locale

/**
 * Device-fit suggester (spec §6). Pure logic; the SAF store, loader, and UI
 * live with the other builders. It never downloads anything — it only says
 * which model fits and why.
 *
 * Fit math: estimated RAM = paramsB × 0.58 GiB + 256 MiB flat KV reserve.
 * The 0.58 GiB-per-1B-params rule of thumb is spec §6 (Q4_K_M ≈ 0.58 GB per
 * 1B params). The KV reserve is flat because per-model layer/hidden catalog
 * values are not available in v1, so the true per-model KV term
 * (n_ctx × layers × hidden × 2 bytes) cannot be computed — 256 MiB covers a
 * 1K–2K context on the catalog models with margin, and is documented here
 * rather than hidden.
 *
 * The tier cap comes from [HardwareTierAdvisor]: LITE_1B_Q4 caps at 2.0B
 * params, STANDARD_3B_Q4 at 3.5B. A model fits when estimated RAM is at most
 * half of total RAM AND paramsB is at most the tier cap. The cap is what
 * keeps a 3B model off a 4 GB phone: 3.0B × 0.58 GiB + 256 MiB ≈ 1.99 GiB
 * would squeak under the half-RAM limit, but 3.0B exceeds the 2.0B LITE cap.
 *
 * Preference order: smallest fitting VERIFIED present model, else smallest
 * fitting catalog entry, else fits=false with a plain reason naming the
 * blocker. Unrecognized or unverified present models are never suggested.
 * A verified present model whose paramsB is unknown (<= 0) is never
 * suggested either — fit cannot be proven for it.
 */
object SharedModelSuggester {
    /** Q4_K_M bytes per 1B params (spec §6 rule of thumb). */
    const val BYTES_PER_BILLION_PARAMS = 622_770_258L // 0.58 GiB, rounded
    const val KV_RESERVE_BYTES = 256L * 1024 * 1024
    const val LITE_MAX_PARAMS_B = 2.0
    const val STANDARD_MAX_PARAMS_B = 3.5

    /** Param cap for a tier (spec §6): LITE caps at 2.0B, STANDARD at 3.5B. */
    fun paramCap(tier: HoundModelTier): Double = when (tier) {
        HoundModelTier.LITE_1B_Q4 -> LITE_MAX_PARAMS_B
        HoundModelTier.STANDARD_3B_Q4 -> STANDARD_MAX_PARAMS_B
    }

    /**
     * The fit predicate (spec §6): paramsB > 0, within the tier cap, and
     * estimated RAM at most half of total RAM. One definition — [suggest]
     * and [fitsDevice] both use it.
     */
    private fun fitsWith(paramsB: Double, cap: Double, ramLimit: Long): Boolean =
        paramsB > 0 && paramsB <= cap && estimatedRamBytes(paramsB) <= ramLimit

    /**
     * True when a model of [paramsB] billion params fits [hardware]
     * (RAM + tier cap). Free disk space is NOT part of fit: a full disk
     * is the download gate's job (spec D6), and a model that fits RAM
     * must not be reported as not fitting just because the disk is full
     * — the gate message names the numbers instead. The tier rule here
     * mirrors [HardwareTierAdvisor.advise] (arm64 + ≥ 2 GiB RAM, LITE at
     * or under [HardwareTierAdvisor.LITE_THRESHOLD_BYTES]) without its
     * free-space headroom check.
     */
    fun fitsDevice(hardware: HoundHardware, paramsB: Double): Boolean {
        if ("arm64-v8a" !in hardware.abis) return false
        if (hardware.totalRamBytes < 2 * HardwareTierAdvisor.GIB) return false
        val tier = if (hardware.totalRamBytes <= HardwareTierAdvisor.LITE_THRESHOLD_BYTES) {
            HoundModelTier.LITE_1B_Q4
        } else {
            HoundModelTier.STANDARD_3B_Q4
        }
        return fitsWith(paramsB, paramCap(tier), hardware.totalRamBytes / 2)
    }

    /** Estimated runtime RAM for a model of [paramsB] billion params. */
    fun estimatedRamBytes(paramsB: Double): Long =
        (paramsB * BYTES_PER_BILLION_PARAMS + KV_RESERVE_BYTES).toLong()


    /**
     * Device-profile line for the recommendation card (Part B.2): the
     * measured device facts the recommendation rests on — total RAM, tier
     * with its param cap and context tokens, and free `/data`. The measured
     * RAM and free space are always shown, even when no tier fits, so the
     * card stays auditable from the screen instead of naming a bare model.
     * e.g. "4.0 GiB RAM • LITE_1B_Q4 tier (≤ 2.0B params, 1024 context
     * tokens) • 8.0 GiB free /data".
     */
    fun deviceProfileLine(hardware: HoundHardware): String {
        val advice = HardwareTierAdvisor.advise(hardware)
        val tierText = advice.tier?.let { tier ->
            "${tier.name} tier (≤ ${paramCap(tier)}B params, ${tier.contextTokens} context tokens)"
        } ?: "no supported tier (${advice.reason})"
        return "${formatGiB(hardware.totalRamBytes)} RAM • $tierText • ${formatGiB(hardware.freeDataBytes)} free /data"
    }

    fun suggest(
        hardware: HoundHardware,
        present: List<SharedModelInfo>,
        catalog: List<SharedCatalogEntry> = SharedModelCatalog.entries
    ): SharedSuggestion {
        val advice = HardwareTierAdvisor.advise(hardware)
        val tier = advice.tier
            ?: return SharedSuggestion(info = null, catalog = null, expectedRamBytes = 0, reason = advice.reason, fits = false)
        val cap = paramCap(tier)
        val ramLimit = hardware.totalRamBytes / 2
        fun fits(paramsB: Double): Boolean = fitsWith(paramsB, cap, ramLimit)

        val fittingPresent = present
            .filter { it.recognized && it.verified && fits(it.paramsB) }
            .minWithOrNull(compareBy({ it.paramsB }, { it.name }))
        if (fittingPresent != null) {
            return SharedSuggestion(
                info = fittingPresent,
                catalog = null,
                expectedRamBytes = estimatedRamBytes(fittingPresent.paramsB),
                reason = "${fittingPresent.name} is already in the shared folder and verified; " +
                    "estimated ${formatGiB(estimatedRamBytes(fittingPresent.paramsB))} RAM on this device.",
                fits = true
            )
        }

        val fittingCatalog = catalog
            .filter { fits(it.paramsB) }
            .minWithOrNull(compareBy({ it.paramsB }, { it.name }))
        if (fittingCatalog != null) {
            return SharedSuggestion(
                info = null,
                catalog = fittingCatalog,
                expectedRamBytes = estimatedRamBytes(fittingCatalog.paramsB),
                reason = "${fittingCatalog.name} fits this device " +
                    "(estimated ${formatGiB(estimatedRamBytes(fittingCatalog.paramsB))} RAM); " +
                    "not present in the shared folder — download it.",
                fits = true
            )
        }

        val candidates = present
            .filter { it.recognized && it.verified && it.paramsB > 0 }
            .map { it.name to it.paramsB } + catalog.map { it.name to it.paramsB }
        val smallest = candidates.minByOrNull { it.second }
        val reason = if (smallest == null) {
            "No model is available to suggest on this device."
        } else {
            val blockers = buildList {
                if (smallest.second > cap) add("its ${smallest.second}B params exceed the ${tier.name} tier cap of ${cap}B")
                if (estimatedRamBytes(smallest.second) > ramLimit) {
                    add("it needs about ${formatGiB(estimatedRamBytes(smallest.second))} RAM, over the ${formatGiB(ramLimit)} limit")
                }
            }
            "No model fits this device: the smallest available model, ${smallest.first}, " +
                blockers.joinToString(" and ") + "."
        }
        return SharedSuggestion(info = null, catalog = null, expectedRamBytes = 0, reason = reason, fits = false)
    }

    private fun formatGiB(bytes: Long): String =
        String.format(Locale.US, "%.1f GiB", bytes.toDouble() / HardwareTierAdvisor.GIB)
}
