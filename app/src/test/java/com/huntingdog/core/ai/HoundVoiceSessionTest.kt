// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import com.huntingdog.ui.ai.HoundOrbMode
import com.huntingdog.ui.ai.houndOrbMode
import org.junit.Assert.*
import org.junit.Test

/** HD-22: engine completion must return the orb to idle, and obsolete callbacks must be ignored. */
class HoundVoiceSessionTest {
    private val backend = SessionFixture()
    private val voice = HoundVoiceBridge(backend) {}

    @Test fun playbackCompletionReturnsTheOrbToIdle() {
        voice.setForeground(true)
        voice.speak("short response")
        assertEquals(HoundOrbMode.SPEAKING, orbMode())
        assertTrue(voice.state.value.resourcesActive)

        backend.completeCurrent()

        assertEquals(HoundOrbMode.IDLE, orbMode())
        assertFalse(voice.state.value.speaking)
        assertFalse(voice.state.value.listening)
        assertFalse(voice.state.value.resourcesActive)
        assertFalse(backend.active)
    }

    @Test fun lateCompletionFromAnOldPlaybackDoesNotClearANewPlayback() {
        voice.setForeground(true)
        voice.speak("first")
        val stale = backend.pendingComplete
        voice.speak("second")
        assertEquals(HoundOrbMode.SPEAKING, orbMode())

        stale()

        assertEquals(HoundOrbMode.SPEAKING, orbMode())
        assertTrue(voice.state.value.speaking)
        assertTrue(voice.state.value.resourcesActive)
        assertTrue(backend.active)
    }

    @Test fun lateCompletionFromPlaybackDoesNotClearANewCapture() {
        voice.setForeground(true)
        voice.speak("first")
        val stale = backend.pendingComplete
        voice.startPushToTalk(true)
        assertEquals(HoundOrbMode.LISTENING, orbMode())

        stale()

        assertEquals(HoundOrbMode.LISTENING, orbMode())
        assertTrue(voice.state.value.listening)
        assertFalse(voice.state.value.speaking)
        assertTrue(voice.state.value.resourcesActive)
    }

    @Test fun lateFailureFromAnOldPlaybackDoesNotClearANewSession() {
        voice.setForeground(true)
        voice.speak("first")
        val stale = backend.pendingUnavailable
        voice.speak("second")

        stale("old playback failed")

        assertTrue(voice.state.value.speaking)
        assertTrue(voice.state.value.resourcesActive)
        assertNotEquals("old playback failed", voice.state.value.status)
    }

    private fun orbMode() =
        houndOrbMode(busy = false, listening = voice.state.value.listening, speaking = voice.state.value.speaking)

    private class SessionFixture : OfflineVoiceBackend {
        var active = false
        var pendingComplete: () -> Unit = {}
        var pendingUnavailable: (String) -> Unit = {}

        override val resourcesActive: Boolean get() = active

        override fun startListening(onTranscript: (String) -> Unit, onUnavailable: (String) -> Unit): Boolean {
            active = true
            return true
        }

        override fun finishListening() = Unit

        override fun speak(text: String, onUnavailable: (String) -> Unit): Boolean =
            speak(text, {}, onUnavailable)

        override fun speak(text: String, onComplete: () -> Unit, onUnavailable: (String) -> Unit): Boolean {
            pendingComplete = onComplete
            pendingUnavailable = onUnavailable
            active = true
            return true
        }

        fun completeCurrent() {
            active = false
            pendingComplete()
        }

        override fun close() {
            active = false
        }
    }
}
