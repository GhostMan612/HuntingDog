// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

enum class HoundModelTier(val contextTokens: Int, val planningBytes: Long) {
    LITE_1B_Q4(1024, 900_000_000),
    STANDARD_3B_Q4(2048, 2_200_000_000)
}

data class HoundHardware(val totalRamBytes: Long, val freeDataBytes: Long, val abis: List<String>)
data class TierAdvice(val tier: HoundModelTier?, val reason: String)

object HardwareTierAdvisor {
    const val GIB = 1_073_741_824L
    const val LITE_THRESHOLD_BYTES = GIB * 9 / 2

    fun advise(hardware: HoundHardware, modelBytes: Long? = null): TierAdvice {
        if ("arm64-v8a" !in hardware.abis) return TierAdvice(null, "Native GGUF requires arm64-v8a; offline rules and text remain available.")
        if (hardware.totalRamBytes < 2 * GIB) return TierAdvice(null, "Insufficient RAM for a supported GGUF tier; use offline rules.")
        val tier = if (hardware.totalRamBytes <= LITE_THRESHOLD_BYTES) HoundModelTier.LITE_1B_Q4 else HoundModelTier.STANDARD_3B_Q4
        val bytes = modelBytes ?: tier.planningBytes
        if (!hasHeadroom(hardware.freeDataBytes, bytes)) return TierAdvice(null, "At least 2× model-size free /data storage is required.")
        return TierAdvice(tier, "${tier.name} • context ${tier.contextTokens}; native runtime and compatible weights required.")
    }

    fun hasHeadroom(freeBytes: Long, modelBytes: Long): Boolean =
        modelBytes > 0 && modelBytes <= Long.MAX_VALUE / 2 && freeBytes >= modelBytes * 2
}
