// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

interface OfflineVoiceBackend {
    val resourcesActive: Boolean
    fun startListening(onTranscript: (String) -> Unit, onUnavailable: (String) -> Unit): Boolean
    fun finishListening()
    fun speak(text: String, onUnavailable: (String) -> Unit): Boolean

    /**
     * Speaks [text] and reports the end of this playback session: [onComplete] when it finishes,
     * [onUnavailable] when it fails. A backend must never deliver either callback for a session it
     * has already superseded (a later speak or [close]), so an obsolete callback cannot clear a
     * newer session's state. The default delegates to the two-argument speak, so a
     * backend that does not override this can never report completion: the bridge
     * keeps speaking/resourcesActive until stop() or close(). Every production
     * backend must override it.
     */
    fun speak(text: String, onComplete: () -> Unit, onUnavailable: (String) -> Unit): Boolean =
        speak(text, onUnavailable)
    fun close()
}

data class HoundVoiceState(
    val listening: Boolean = false,
    val speaking: Boolean = false,
    val resourcesActive: Boolean = false,
    val transcript: String = "",
    val status: String = "Push to talk uses on-device speech only. Text is always available."
)

class HoundVoiceBridge(private val backend: OfflineVoiceBackend, private val requireAccess: () -> Unit) {
    private val mutable = MutableStateFlow(HoundVoiceState())
    val state = mutable.asStateFlow()
    val audioResourcesHeld: Boolean get() = backend.resourcesActive
    private var foreground = false
    private var generation = 0

    fun setForeground(active: Boolean) {
        foreground = active
        if (!active) stop()
    }

    fun startPushToTalk(permissionGranted: Boolean) {
        if (!allowed()) return
        if (!foreground || !permissionGranted) {
            stop()
            mutable.value = mutable.value.copy(status = "Foreground microphone permission required. Use text instead.")
            return
        }
        stop()
        val current = ++generation
        mutable.value = mutable.value.copy(listening = true, resourcesActive = true, status = "Listening offline; release to transcribe.")
        val started = try { backend.startListening(
            { text ->
                if (generation == current && foreground) {
                    generation++
                    backend.close()
                    mutable.value = HoundVoiceState(transcript = text.take(16_384), status = "Review the transcript, then Send. No tool was run.")
                }
            },
            { message -> unavailable(current, message) }
        ) } catch (_: Exception) { false }
        if (!started) unavailable(current, "Offline recognition pack unavailable. Type your request instead.")
    }

    fun finishPushToTalk() {
        if (mutable.value.listening) {
            try {
                backend.finishListening()
                mutable.value = mutable.value.copy(listening = false, status = "Transcribing offline; review before sending.")
            } catch (_: Exception) { unavailable(generation, "Offline speech stopped unexpectedly. Use text.") }
        }
    }

    fun speak(text: String) {
        if (!allowed()) return
        if (!foreground) return
        stop()
        val current = ++generation
        mutable.value = mutable.value.copy(speaking = true, resourcesActive = true, status = "Offline speech playback.")
        val started = try {
            backend.speak(text.take(4000), { playbackCompleted(current) }) { unavailable(current, it) }
        } catch (_: Exception) { false }
        if (!started) {
            unavailable(current, "Offline voice pack unavailable. Read the text response instead.")
        }
    }

    /** Engine completion for [current] only: a callback from an older session must not clear a newer one. */
    private fun playbackCompleted(current: Int) {
        if (generation != current) return
        generation++
        mutable.value = mutable.value.copy(
            speaking = false,
            resourcesActive = false,
            status = "Playback finished. Text remains available."
        )
    }

    private fun unavailable(current: Int, message: String) {
        if (generation != current) return
        generation++
        backend.close()
        mutable.value = mutable.value.copy(listening = false, speaking = false, resourcesActive = false, status = message)
    }

    private fun allowed(): Boolean = try {
        requireAccess()
        true
    } catch (_: IllegalStateException) {
        stop()
        mutable.value = mutable.value.copy(status = HoundToolRouter.CAPABILITY_SUMMARY)
        false
    }

    fun stop() {
        generation++
        backend.close()
        mutable.value = mutable.value.copy(listening = false, speaking = false, resourcesActive = false, status = "Audio stopped. Text remains available.")
    }
}
