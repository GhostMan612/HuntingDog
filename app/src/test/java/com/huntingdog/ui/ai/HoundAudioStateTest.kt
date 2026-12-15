// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.ai

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * HD-41: the label next to Stop must describe the active audio state with a
 * stable precedence, so the state and Stop stay readable above model details.
 */
class HoundAudioStateTest {

    @Test fun listeningWinsOverSpeakingAndHeldResources() {
        assertEquals("Listening", houndAudioStateLabel(listening = true, speaking = true, resourcesActive = true))
    }

    @Test fun speakingWinsOverHeldResources() {
        assertEquals("Speaking", houndAudioStateLabel(listening = false, speaking = true, resourcesActive = true))
    }

    @Test fun heldResourcesWithoutListeningOrSpeaking() {
        assertEquals("Audio active", houndAudioStateLabel(listening = false, speaking = false, resourcesActive = true))
    }

    @Test fun idleWhenNothingIsActive() {
        assertEquals("Audio idle", houndAudioStateLabel(listening = false, speaking = false, resourcesActive = false))
    }
}
