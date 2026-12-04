// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import org.junit.Assert.*
import org.junit.Test

class HardwareTierAdvisorTest {
    private fun hardware(ram: Long = HardwareTierAdvisor.GIB * 356 / 100, free: Long = HardwareTierAdvisor.GIB * 685 / 100,
        abis: List<String> = listOf("arm64-v8a")) = HoundHardware(ram, free, abis)
    @Test fun motoBaselineChoosesLite1024() {
        assertEquals(HoundModelTier.LITE_1B_Q4, HardwareTierAdvisor.advise(hardware()).tier)
        assertEquals(1024, HardwareTierAdvisor.advise(hardware()).tier!!.contextTokens)
    }
    @Test fun exactFourAndHalfGiBStillLite() {
        assertEquals(HoundModelTier.LITE_1B_Q4, HardwareTierAdvisor.advise(hardware(HardwareTierAdvisor.LITE_THRESHOLD_BYTES)).tier)
    }
    @Test fun oneByteAboveThresholdChoosesStandard2048() {
        val advice = HardwareTierAdvisor.advise(hardware(HardwareTierAdvisor.LITE_THRESHOLD_BYTES + 1))
        assertEquals(HoundModelTier.STANDARD_3B_Q4, advice.tier)
        assertEquals(2048, advice.tier!!.contextTokens)
    }
    @Test fun unsupportedAbisKeepRulesOnly() {
        for (abis in listOf(emptyList(), listOf("x86_64"), listOf("armeabi-v7a"))) assertNull(HardwareTierAdvisor.advise(hardware(abis = abis)).tier)
    }
    @Test fun arm64SecondaryAbiIsAccepted() {
        assertNotNull(HardwareTierAdvisor.advise(hardware(abis = listOf("armeabi-v7a", "arm64-v8a"))).tier)
    }
    @Test fun lowRamIsUnsupported() { assertNull(HardwareTierAdvisor.advise(hardware(HardwareTierAdvisor.GIB)).tier) }
    @Test fun freeSpaceMustBeAtLeastTwiceExpectedSize() {
        assertNull(HardwareTierAdvisor.advise(hardware(free = 199), 100).tier)
        assertNotNull(HardwareTierAdvisor.advise(hardware(free = 200), 100).tier)
    }
    @Test fun invalidAndOverflowSizesAreRejected() {
        for (size in listOf(-1L, 0L, Long.MAX_VALUE)) assertFalse(HardwareTierAdvisor.hasHeadroom(Long.MAX_VALUE, size))
        assertFalse(HardwareTierAdvisor.hasHeadroom(-1, 1))
    }
}
