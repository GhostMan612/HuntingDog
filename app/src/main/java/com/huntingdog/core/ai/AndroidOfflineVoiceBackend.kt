// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import android.content.Context
import android.content.Intent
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
import java.util.Locale

class AndroidOfflineVoiceBackend(context: Context) : OfflineVoiceBackend {
    private val application = context.applicationContext
    private val audio = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var focus: AudioFocusRequest? = null
    private var generation = 0
    // Utterance callbacks arrive off the main thread; posted so the
    // generation check and the state write stay atomic with speak/stop.
    private val mainHandler = Handler(Looper.getMainLooper())
    override val resourcesActive: Boolean get() = recognizer != null || tts != null || focus != null

    private fun requestFocus(onUnavailable: (String) -> Unit): Boolean {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { change ->
                if (change < 0) onUnavailable("Audio focus lost. Audio stopped; use text.")
            }.build()
        focus = request
        return audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    override fun startListening(onTranscript: (String) -> Unit, onUnavailable: (String) -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(application)) return false
        if (!requestFocus(onUnavailable)) return false
        val current = ++generation
        return try {
            val session = SpeechRecognizer.createOnDeviceSpeechRecognizer(application)
            recognizer = session
            session.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onError(error: Int) {
                    if (generation == current) onUnavailable("On-device recognition unavailable (code $error). Install a compatible offline pack or use text.")
                }
                override fun onResults(results: Bundle?) {
                    if (generation == current) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (text.isNullOrBlank()) onUnavailable("No offline transcript. Use text or try again.")
                        else onTranscript(text)
                    }
                }
            })
            session.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            })
            true
        } catch (_: Exception) {
            onUnavailable("On-device speech service unavailable. Use text.")
            false
        }
    }

    override fun finishListening() { recognizer?.stopListening() }

    override fun speak(text: String, onUnavailable: (String) -> Unit): Boolean =
        speak(text, {}, onUnavailable)

    override fun speak(text: String, onComplete: () -> Unit, onUnavailable: (String) -> Unit): Boolean {
        val current = ++generation
        if (!requestFocus { message -> if (generation == current) onUnavailable(message) }) return false
        return try {
            tts = TextToSpeech(application) { status ->
                if (generation == current) {
                    val engine = tts
                    val voice = engine?.voices?.filter {
                        !it.isNetworkConnectionRequired &&
                            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() &&
                            it.locale.language == Locale.getDefault().language
                    }?.sortedBy { it.name }?.firstOrNull()
                    if (status != TextToSpeech.SUCCESS || engine == null || voice == null) {
                        releaseTts()
                        onUnavailable("Installed offline TTS voice unavailable. Read the response instead.")
                    } else {
                        engine.voice = voice
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit
                            override fun onDone(utteranceId: String?) {
                                mainHandler.post {
                                    if (generation == current) {
                                        releaseTts()
                                        onComplete()
                                    }
                                }
                            }
                            override fun onError(utteranceId: String?) {
                                mainHandler.post {
                                    if (generation == current) {
                                        releaseTts()
                                        onUnavailable("Offline TTS playback failed. Read the response instead.")
                                    }
                                }
                            }
                        })
                        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hound-local") == TextToSpeech.ERROR) {
                            releaseTts()
                            onUnavailable("Offline TTS playback failed. Read the response instead.")
                        }
                    }
                }
            }
            true
        } catch (_: Exception) {
            onUnavailable("Offline TTS unavailable. Read the response instead.")
            false
        }
    }

    private fun releaseTts() {
        tts?.let { runCatching { it.stop() }; runCatching { it.shutdown() } }
        tts = null
        focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        focus = null
    }

    override fun close() {
        generation++
        recognizer?.let { runCatching { it.cancel() }; runCatching { it.destroy() } }
        recognizer = null
        releaseTts()
    }
}
