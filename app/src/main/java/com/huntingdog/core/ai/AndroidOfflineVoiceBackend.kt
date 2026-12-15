// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Monotonic session token for one playback or capture. Only the newest
 * session may write state or deliver callbacks, so an obsolete utterance,
 * recognizer callback or audio-focus change is ignored.
 */
internal class VoiceGeneration {
    var value = 0
        private set

    fun begin(): Int = ++value
    fun isCurrent(token: Int): Boolean = token == value
    fun invalidate() { value++ }
}

/**
 * Android offline TTS/ASR backend.
 *
 * HD-23: one audio owner at a time. Starting a session releases the previous
 * engine/recognizer, callbacks are generation-gated, and audio-focus loss or
 * output loss stops owned playback instead of leaving it running behind a
 * text message. Focus is never re-requested after a loss, so audio cannot
 * restart by itself. Every failure is delivered through the caller's text
 * handler; callers that pass an empty handler still get silent audio, which
 * the navigation wiring must fix by supplying one.
 */
class AndroidOfflineVoiceBackend(context: Context) : OfflineVoiceBackend {
    private val application = context.applicationContext
    private val audio = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var focus: AudioFocusRequest? = null
    private val sessions = VoiceGeneration()
    // Utterance callbacks arrive off the main thread; posted so the
    // generation check and the state write stay atomic with speak/stop.
    private val mainHandler = Handler(Looper.getMainLooper())
    // The text handler of the current session, used to report an output loss
    // that arrives outside a callback (headset removal).
    private var unavailableHandler: ((String) -> Unit)? = null
    private var noisyRegistered = false

    override val resourcesActive: Boolean get() = recognizer != null || tts != null || focus != null

    /**
     * Headset removal / output change: stop the owned audio and report it.
     * Registered only while this backend holds audio resources.
     */
    private val becomingNoisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY || !resourcesActive) return
            val notify = unavailableHandler
            releaseAll()
            notify?.invoke("Audio output changed. Audio stopped; use text.")
        }
    }

    private fun ensureNoisyReceiver() {
        if (noisyRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        runCatching {
            ContextCompat.registerReceiver(application, becomingNoisy, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onSuccess { noisyRegistered = true }
    }

    private fun maybeReleaseNoisyReceiver() {
        if (!noisyRegistered || resourcesActive) return
        runCatching { application.unregisterReceiver(becomingNoisy) }
        noisyRegistered = false
    }

    /**
     * Requests transient focus for [token]. On loss the listener stops every
     * owned resource (including capture) and reports text; it never asks for
     * focus again, so playback cannot resume on its own.
     */
    private fun requestFocus(token: Int, onUnavailable: (String) -> Unit): Boolean {
        releaseFocus()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setOnAudioFocusChangeListener { change ->
                if (change < 0 && sessions.isCurrent(token)) {
                    val message = if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                        "Audio focus interrupted. Audio stopped; use text."
                    } else {
                        "Audio focus lost. Audio stopped; use text."
                    }
                    val notify = unavailableHandler
                    releaseAll()
                    notify?.invoke(message)
                }
            }.build()
        focus = request
        unavailableHandler = onUnavailable
        ensureNoisyReceiver()
        if (audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return true
        releaseFocus()
        maybeReleaseNoisyReceiver()
        onUnavailable("Audio focus unavailable. Audio did not start; use text.")
        return false
    }

    private fun releaseFocus() {
        focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        focus = null
    }

    private fun releaseTts() {
        tts?.let { engine ->
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
        }
        tts = null
        releaseFocus()
    }

    private fun releaseRecognition() {
        recognizer?.let { speech ->
            runCatching { speech.cancel() }
            runCatching { speech.destroy() }
        }
        recognizer = null
    }

    /** Invalidates pending callbacks and frees every audio resource this backend owns. */
    private fun releaseAll() {
        sessions.invalidate()
        unavailableHandler = null
        releaseRecognition()
        releaseTts()
        maybeReleaseNoisyReceiver()
    }

    /** Finishes one playback session so stragglers from it are ignored. */
    private fun finishPlayback() {
        sessions.invalidate()
        releaseTts()
        maybeReleaseNoisyReceiver()
    }

    override fun startListening(onTranscript: (String) -> Unit, onUnavailable: (String) -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(application)) return false
        // Listening takes over the shared output: stop any utterance first.
        releaseAll()
        val token = sessions.begin()
        if (!requestFocus(token, onUnavailable)) return false
        return try {
            val speech = SpeechRecognizer.createOnDeviceSpeechRecognizer(application)
            recognizer = speech
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onError(error: Int) {
                    if (!sessions.isCurrent(token)) return
                    releaseAll()
                    onUnavailable("On-device recognition unavailable (code $error). Install a compatible offline pack or use text.")
                }

                override fun onResults(results: Bundle?) {
                    if (!sessions.isCurrent(token)) return
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    releaseAll()
                    if (text.isNullOrBlank()) onUnavailable("No offline transcript. Use text or try again.")
                    else onTranscript(text)
                }
            })
            speech.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            })
            true
        } catch (_: Exception) {
            releaseAll()
            onUnavailable("On-device speech service unavailable. Use text.")
            false
        }
    }

    override fun finishListening() { recognizer?.stopListening() }

    /**
     * Stops only TTS playback, leaving any capture untouched. This is the
     * hook the navigation mute path should call; [close] remains the
     * full-owner teardown used by the Hound bridge.
     */
    fun stopSpeaking() {
        finishPlayback()
    }

    override fun speak(text: String, onUnavailable: (String) -> Unit): Boolean =
        speak(text, {}, onUnavailable)

    override fun speak(text: String, onComplete: () -> Unit, onUnavailable: (String) -> Unit): Boolean {
        // Hound capture owns the microphone and the output while it is
        // active; navigation speech yields instead of tearing the capture
        // down. HoundVoiceBridge stops its capture before speaking, so its
        // own playback is unaffected.
        if (recognizer != null) {
            onUnavailable("Listening is active. Audio was not started; use text.")
            return false
        }
        // A new utterance owns the output: stop any previous engine (a leaked
        // engine would keep speaking under the new one).
        releaseAll()
        val token = sessions.begin()
        if (!requestFocus(token, onUnavailable)) return false
        return try {
            tts = TextToSpeech(application) { status ->
                if (sessions.isCurrent(token)) {
                    val engine = tts
                    val voice = engine?.voices?.filter {
                        !it.isNetworkConnectionRequired &&
                            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() &&
                            it.locale.language == Locale.getDefault().language
                    }?.sortedBy { it.name }?.firstOrNull()
                    if (status != TextToSpeech.SUCCESS || engine == null || voice == null) {
                        finishPlayback()
                        onUnavailable("Installed offline TTS voice unavailable. Read the response instead.")
                    } else {
                        engine.voice = voice
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit
                            override fun onDone(utteranceId: String?) {
                                mainHandler.post {
                                    if (sessions.isCurrent(token)) {
                                        finishPlayback()
                                        onComplete()
                                    }
                                }
                            }

                            override fun onError(utteranceId: String?) {
                                mainHandler.post {
                                    if (sessions.isCurrent(token)) {
                                        finishPlayback()
                                        onUnavailable("Offline TTS playback failed. Read the response instead.")
                                    }
                                }
                            }
                        })
                        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hound-local") == TextToSpeech.ERROR) {
                            finishPlayback()
                            onUnavailable("Offline TTS playback failed. Read the response instead.")
                        }
                    }
                }
            }
            true
        } catch (_: Exception) {
            finishPlayback()
            onUnavailable("Offline TTS unavailable. Read the response instead.")
            false
        }
    }

    override fun close() {
        releaseAll()
    }
}
