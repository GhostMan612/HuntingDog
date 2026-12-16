// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-48: Wi-Fi Direct failure reasons must survive into the send result.
 * The 2026-12-15 Moto/BLU receipt recorded only the generic
 * "Wi-Fi Direct group was not formed" for BLU -> Moto because every
 * onFailure(reason) discarded the reason, so the run could not be
 * diagnosed after the fact.
 */
class WifiP2pFailureTest {
    @Test fun failureReasonsAreNamed() {
        // WifiP2pManager constants: ERROR=0, P2P_UNSUPPORTED=1, BUSY=2.
        assertEquals("ERROR (0)", wifiP2pFailureReason(0))
        assertEquals("P2P_UNSUPPORTED (1)", wifiP2pFailureReason(1))
        assertEquals("BUSY (2)", wifiP2pFailureReason(2))
        assertEquals("code 7", wifiP2pFailureReason(7))
        assertEquals("code -1", wifiP2pFailureReason(-1))
    }

    @Test fun groupNotFormedMessageKeepsHistoricPrefix() {
        assertEquals(
            "Wi-Fi Direct group was not formed",
            wifiGroupNotFormedMessage(null)
        )
        assertEquals(
            "Wi-Fi Direct group was not formed",
            wifiGroupNotFormedMessage("  ")
        )
        val detailed = wifiGroupNotFormedMessage("connect failed: BUSY (2)")
        assertTrue(detailed.startsWith("Wi-Fi Direct group was not formed"))
        assertEquals(
            "Wi-Fi Direct group was not formed (connect failed: BUSY (2))",
            detailed
        )
    }
}
