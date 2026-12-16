// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Voice navigation as a maneuver-observation service (REA pass 2, pattern 8J).
 *
 * Behavioral reimplementation (ideas-only, from the onX Hunt 26.44.0 spec):
 * onX runs turn-by-turn navigation voice-led through a `NavigationVoiceService`
 * that observes maneuvers and speaks them. HuntingDog has no router, so the
 * maneuvers it can observe are the bearing-guidance transitions produced by
 * [BearingGuidanceCalculator]: guidance start, turn-hint changes, and
 * arrival. This service observes a [BearingGuidance] stream (or single
 * snapshots via [onGuidance]) and speaks each maneuver once, through an
 * injected [speaker] — it owns no TTS engine of its own. The production
 * speaker is the shared offline TTS backend
 * ([com.huntingdog.core.ai.AndroidOfflineVoiceBackend]); the service itself
 * is pure Kotlin + kotlinx-coroutines and JVM-testable.
 *
 * Speaking rules:
 * - START is spoken once per target, when guidance first appears for it.
 * - TURN is spoken when the turn hint changes, and re-spoken while the same
 *   hint holds only after [repeatCooldownMs] has passed.
 * - ARRIVED is spoken once per target, when the observer comes within
 *   [BearingGuidance.isAtTarget] range; it supersedes START and TURN.
 * - A failed speak (speaker returns false, or throws) is never counted and
 *   the maneuver is retried after the cooldown — never on the next snapshot,
 *   so a dead TTS engine cannot spam the speaker. A changed turn hint is
 *   spoken as soon as the speaker is healthy again; the cooldown never
 *   suppresses a genuine maneuver change, only a repeat of the same hint.
 *   The failure is also reported as text through [lastFailure] / [onFailure].
 * - A null guidance snapshot resets the per-target state, so selecting a new
 *   target (or dismissing guidance) always starts fresh. It also releases
 *   playback this service started via [stopSpeaker] (mute / dismiss / target
 *   exit), so muting never leaves a long utterance playing.
 * - Speech is opt-in: nothing is spoken until the caller feeds guidance. The
 *   service never restarts audio by itself after a mute, stop or focus loss.
 *
 * Out of scope for this slice (pattern 8J follow-up): the Wear OS tracker
 * remote, Android Auto, trail-camera accounts, the Insights Hub, and the
 * Deer Movement Forecast — the forecast is server-side aggregate statistics
 * over a proprietary image corpus and is not reproducible on-device.
 */
enum class VoicePromptKind { START, TURN, ARRIVED }

data class VoicePrompt(val text: String, val kind: VoicePromptKind)

/** Speech-friendly prompt text for bearing-guidance maneuvers. Pure; no I/O. */
object VoiceNavigationPrompts {
    /** "Guiding to North Stand, 340 meters northeast." */
    fun start(guidance: BearingGuidance): VoicePrompt =
        VoicePrompt(
            "Guiding to ${guidance.targetName}, ${speechDistance(guidance.distanceMeters)} ${cardinalWord(guidance.cardinal)}.",
            VoicePromptKind.START
        )

    /**
     * Turn prompt from the guidance turn hint, or null when no heading is
     * known (there is no turn to speak — the START prompt already carried
     * the absolute bearing).
     */
    fun turn(guidance: BearingGuidance): VoicePrompt? {
        val hint = guidance.turnHint ?: return null
        val distance = speechDistance(guidance.distanceMeters)
        val text = when (hint) {
            "Ahead" -> "Straight ahead toward ${guidance.targetName}, $distance away."
            "Turn left" -> "Turn left toward ${guidance.targetName}, $distance away."
            "Turn right" -> "Turn right toward ${guidance.targetName}, $distance away."
            else -> "Turn around. ${guidance.targetName} is behind you, $distance away."
        }
        return VoicePrompt(text, VoicePromptKind.TURN)
    }

    /** "Arrived at North Stand." */
    fun arrived(guidance: BearingGuidance): VoicePrompt =
        VoicePrompt("Arrived at ${guidance.targetName}.", VoicePromptKind.ARRIVED)

    /** "340 meters" / "1.2 kilometers" — TTS reads units, not abbreviations. */
    internal fun speechDistance(meters: Double): String = when {
        !meters.isFinite() || meters < 0.0 -> "an unknown distance"
        meters < 1000.0 -> "${meters.toInt()} meters"
        else -> {
            val km = meters / 1000.0
            val rounded = (km * 10).toInt() / 10.0
            val text = if (rounded == rounded.toInt().toDouble()) "${rounded.toInt()}" else "$rounded"
            "$text kilometer${if (rounded == 1.0) "" else "s"}"
        }
    }

    internal fun cardinalWord(cardinal: String): String = when (cardinal) {
        "N" -> "north"
        "NE" -> "northeast"
        "E" -> "east"
        "SE" -> "southeast"
        "S" -> "south"
        "SW" -> "southwest"
        "W" -> "west"
        "NW" -> "northwest"
        else -> cardinal
    }
}

class VoiceNavigationService(
    /** Speaks the prompt text; returns true when speech started. */
    private val speaker: (String) -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Minimum gap between repeated prompts for the same maneuver. */
    private val repeatCooldownMs: Long = 30_000,
    /**
     * Stops playback this service started. Called on mute, dismiss, target
     * exit and [stop]; must be idempotent and must not restart audio. The
     * production wiring is the shared offline TTS backend; the default is a
     * no-op so a test speaker needs no cleanup.
     */
    private val stopSpeaker: () -> Unit = {},
    /** Reports a failed prompt as text instead of dropping it silently. */
    private val onFailure: (String) -> Unit = {}
) {
    private val lastPromptMutable = MutableStateFlow<VoicePrompt?>(null)
    /** The most recent prompt actually spoken; null before the first one. */
    val lastPrompt: StateFlow<VoicePrompt?> = lastPromptMutable.asStateFlow()

    private val spokenCountMutable = MutableStateFlow(0)
    /** Prompts the speaker accepted, across all targets. */
    val spokenCount: StateFlow<Int> = spokenCountMutable.asStateFlow()

    private val failureMutable = MutableStateFlow<String?>(null)
    /** The most recent prompt failure for a text fallback; cleared by a success. */
    val lastFailure: StateFlow<String?> = failureMutable.asStateFlow()

    private var observeJob: Job? = null
    private var currentTarget: String? = null
    private var startSpokenFor: String? = null
    private var arrivedSpokenFor: String? = null
    private var lastSpokenHint: String? = null
    private var lastSpokenAtMs: Long? = null
    private var lastFailedAttemptAtMs: Long? = null
    /** True after a speak was accepted and until playback is released. */
    private var ownsPlayback = false

    /**
     * Observes one guidance snapshot — the maneuver-observation entry point.
     * Safe to call on every telemetry tick; dedupe and cooldown decide
     * whether anything is spoken.
     */
    fun onGuidance(guidance: BearingGuidance?) {
        val now = clock()
        if (guidance == null) {
            // Mute, dismiss or target exit: stop owned audio before the
            // prompt bookkeeping is forgotten, so a long utterance cannot
            // keep playing after the UI says it is silent.
            releaseOwnedPlayback()
            reset()
            return
        }
        if (guidance.targetName != currentTarget) {
            currentTarget = guidance.targetName
            startSpokenFor = null
            arrivedSpokenFor = null
            lastSpokenHint = null
            lastSpokenAtMs = null
        }
        if (guidance.isAtTarget) {
            if (arrivedSpokenFor != guidance.targetName && canAttempt(now)) {
                attempt(VoiceNavigationPrompts.arrived(guidance), now) {
                    arrivedSpokenFor = guidance.targetName
                }
            }
            return
        }
        if (startSpokenFor != guidance.targetName) {
            if (canAttempt(now)) {
                attempt(VoiceNavigationPrompts.start(guidance), now) {
                    startSpokenFor = guidance.targetName
                }
            }
            return
        }
        val hint = guidance.turnHint ?: return
        val lastSpokenAt = lastSpokenAtMs
        val repeatDue = lastSpokenAt != null && now - lastSpokenAt >= repeatCooldownMs
        if ((hint != lastSpokenHint || repeatDue) && canAttempt(now)) {
            val prompt = VoiceNavigationPrompts.turn(guidance) ?: return
            attempt(prompt, now) {
                lastSpokenHint = hint
                lastSpokenAtMs = now
            }
        }
    }

    /**
     * Collects a guidance flow and observes each snapshot. Replaces any
     * previous observation. Cancel via [stop].
     */
    fun observe(guidance: Flow<BearingGuidance?>, scope: CoroutineScope): Job {
        stop()
        return scope.launch { guidance.collect { onGuidance(it) } }.also { observeJob = it }
    }

    /** Cancels observation, releases owned playback and resets per-target state. */
    fun stop() {
        observeJob?.cancel()
        observeJob = null
        releaseOwnedPlayback()
        reset()
    }

    private fun canAttempt(now: Long): Boolean {
        // The cooldown gates retries after a failed speak, never a genuine
        // maneuver change: a changed hint is spoken as soon as the speaker
        // is healthy again.
        val lastFailed = lastFailedAttemptAtMs ?: return true
        return now - lastFailed >= repeatCooldownMs
    }

    private fun attempt(prompt: VoicePrompt, now: Long, onSpoken: () -> Unit) {
        val outcome = runCatching { speaker(prompt.text) }
        if (outcome.getOrDefault(false)) {
            lastFailedAttemptAtMs = null
            ownsPlayback = true
            failureMutable.value = null
            onSpoken()
            lastPromptMutable.value = prompt
            spokenCountMutable.value += 1
        } else {
            lastFailedAttemptAtMs = now
            ownsPlayback = false
            val detail = outcome.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.take(120)
            val message = if (detail == null) {
                "Voice prompt could not be spoken. Text guidance remains available."
            } else {
                "Voice prompt could not be spoken ($detail). Text guidance remains available."
            }
            failureMutable.value = message
            runCatching { onFailure(message) }
        }
    }

    /**
     * Stops playback this service started, once. Repeated null guidance
     * snapshots (MapScreen feeds null while voice is off) do not keep
     * calling the speaker after the first release.
     */
    private fun releaseOwnedPlayback() {
        if (!ownsPlayback) return
        ownsPlayback = false
        runCatching { stopSpeaker() }
    }

    private fun reset() {
        currentTarget = null
        startSpokenFor = null
        arrivedSpokenFor = null
        lastSpokenHint = null
        lastSpokenAtMs = null
        lastFailedAttemptAtMs = null
    }
}
