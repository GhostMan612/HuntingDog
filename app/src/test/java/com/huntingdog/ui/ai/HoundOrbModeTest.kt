// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class HoundOrbModeTest {
    @Test fun modePrecedenceIsListeningSpeakingThinkingIdle() {
        assertEquals(HoundOrbMode.IDLE, houndOrbMode(busy = false, listening = false, speaking = false))
        assertEquals(HoundOrbMode.THINKING, houndOrbMode(busy = true, listening = false, speaking = false))
        assertEquals(HoundOrbMode.SPEAKING, houndOrbMode(busy = true, listening = false, speaking = true))
        assertEquals(HoundOrbMode.LISTENING, houndOrbMode(busy = true, listening = true, speaking = true))
        assertEquals(HoundOrbMode.LISTENING, houndOrbMode(busy = false, listening = true, speaking = false))
    }
}
