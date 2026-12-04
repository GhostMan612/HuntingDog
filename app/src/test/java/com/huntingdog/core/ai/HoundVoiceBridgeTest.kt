// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import org.junit.Assert.*
import org.junit.Test

class HoundVoiceBridgeTest {
    private val backend = VoiceFixture()
    private var allowed = true
    private val voice = HoundVoiceBridge(backend) { check(allowed) }
    @Test fun stopReleasesCapturePlaybackAndRejectsLateTranscript() {
        voice.setForeground(true)
        voice.startPushToTalk(true)
        assertTrue(backend.active)
        val late = backend.transcript
        voice.setForeground(false)
        late("stale")
        assertFalse(backend.active)
        assertFalse(voice.state.value.resourcesActive)
        assertFalse(voice.state.value.listening)
        assertEquals("", voice.state.value.transcript)
        voice.setForeground(true)
        voice.speak("response")
        assertTrue(backend.active)
        voice.setForeground(false)
        assertFalse(backend.active)
    }
    @Test fun releaseTranscribesButNeverExecutesATool() {
        voice.setForeground(true)
        voice.startPushToTalk(true)
        voice.finishPushToTalk()
        assertTrue(backend.finished)
        backend.transcript("Remember a preference")
        assertEquals("Remember a preference", voice.state.value.transcript)
        assertTrue(voice.state.value.status.contains("No tool was run"))
        assertFalse(backend.active)
    }
    @Test fun unavailablePacksReleaseResourcesAndOfferText() {
        backend.available = false
        voice.setForeground(true)
        voice.startPushToTalk(true)
        assertFalse(voice.state.value.resourcesActive)
        assertTrue(voice.state.value.status.contains("Type"))
        voice.speak("text")
        assertFalse(voice.state.value.resourcesActive)
    }
    @Test fun backgroundPermissionAndEntitlementGatesNeverStartCapture() {
        voice.startPushToTalk(true)
        assertFalse(backend.active)
        voice.setForeground(true)
        voice.startPushToTalk(false)
        assertFalse(backend.active)
        voice.startPushToTalk(true)
        assertTrue(backend.active)
        voice.startPushToTalk(false)
        assertFalse(backend.active)
        allowed = false
        voice.startPushToTalk(true)
        voice.speak("no")
        assertFalse(backend.active)
    }

    private class VoiceFixture : OfflineVoiceBackend {
        var available = true
        var active = false
        var finished = false
        var transcript: (String) -> Unit = {}
        override val resourcesActive: Boolean get() = active
        override fun startListening(onTranscript: (String) -> Unit, onUnavailable: (String) -> Unit): Boolean {
            transcript = onTranscript
            active = available
            return available
        }
        override fun finishListening() { finished = true }
        override fun speak(text: String, onUnavailable: (String) -> Unit): Boolean { active = available; return available }
        override fun close() { active = false }
    }
}
