// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HD-23: obsolete audio callbacks must not act on a newer session. */
class VoiceGenerationTest {
    @Test fun onlyTheNewestSessionIsCurrent() {
        val sessions = VoiceGeneration()
        val first = sessions.begin()
        assertTrue(sessions.isCurrent(first))
        val second = sessions.begin()
        assertFalse(sessions.isCurrent(first))
        assertTrue(sessions.isCurrent(second))
    }

    @Test fun invalidationRetiresTheCurrentSession() {
        val sessions = VoiceGeneration()
        val token = sessions.begin()
        sessions.invalidate()
        assertFalse(sessions.isCurrent(token))
        assertTrue(sessions.isCurrent(sessions.begin()))
    }
}
