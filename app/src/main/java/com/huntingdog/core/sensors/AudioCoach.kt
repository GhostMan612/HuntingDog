// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import java.util.Locale
import kotlin.math.floor

/**
 * Voice audio-coach trigger engine (REA wave 2, item 12 — Locus Map 9B,
 * ideas-only).
 *
 * Behavioral spec only: Locus Map's audio coach announces workout
 * performance by voice on three trigger shapes — on distance
 * (`EventNotifyOnDistance`), on time (`EventNotifyOnTime`), and on value
 * (`EventNotifyOnValue`) — plus training events. This is a fresh Kotlin
 * reimplementation of those trigger shapes: the engine decides *when* to
 * announce and *what* to say; it never touches audio itself.
 *
 * The engine is pure Kotlin and side-effect free: [onProgress] takes the
 * current workout progress and returns the announcements that are due.
 * Speaking is a separate concern — a [CoachSpeaker] implementation (Android
 * TextToSpeech) consumes the returned announcements. That wiring is a
 * follow-up; this slice proves the trigger logic.
 *
 * Trigger rules (exact):
 * - Distance: fires once per multiple of [CoachTrigger.Distance.everyMeters]
 *   crossed (1 km, 2 km, …). A jump over several multiples fires once, for
 *   the latest multiple — the readout always reports current totals.
 * - Time: same shape, once per multiple of [CoachTrigger.Time.everyMs].
 * - Value: fires when the watched metric crosses into a new band of
 *   [CoachTrigger.Value.step] (e.g. heart rate crossing 140, then 150).
 *   The first observation only arms the band — it never fires, so the coach
 *   does not announce the moment a workout starts. A band change in either
 *   direction fires.
 * - A trigger never fires twice for the same multiple / band. [reset]
 *   re-arms every trigger (new workout).
 */
enum class CoachMetric {
    HEART_RATE_BPM,
    CADENCE_RPM,
    POWER_WATTS,
    SPEED_MPS,
}

sealed interface CoachTrigger {
    /** Fire once per multiple of [everyMeters] of distance covered. */
    data class Distance(val everyMeters: Double) : CoachTrigger {
        init { require(everyMeters > 0 && everyMeters.isFinite()) { "everyMeters must be positive: $everyMeters" } }
    }

    /** Fire once per multiple of [everyMs] of elapsed time. */
    data class Time(val everyMs: Long) : CoachTrigger {
        init { require(everyMs > 0) { "everyMs must be positive: $everyMs" } }
    }

    /**
     * Fire when [metric] crosses into a new band of [step] (e.g. heart rate
     * crossing a 10 bpm band boundary). First observation arms, never fires.
     */
    data class Value(val metric: CoachMetric, val step: Double) : CoachTrigger {
        init { require(step > 0 && step.isFinite()) { "step must be positive: $step" } }
    }
}

/** Current workout progress, as the coach sees it. All fields optional except distance/time. */
data class CoachProgress(
    val distanceMeters: Double,
    val elapsedMs: Long,
    val heartRateBpm: Int? = null,
    val cadenceRpm: Double? = null,
    val powerWatts: Int? = null,
    val speedMps: Double? = null,
) {
    init {
        require(distanceMeters.isFinite() && distanceMeters >= 0) { "distanceMeters invalid: $distanceMeters" }
        require(elapsedMs >= 0) { "elapsedMs must not be negative: $elapsedMs" }
        heartRateBpm?.let { require(it in 20..250) { "heartRateBpm out of range: $it" } }
        cadenceRpm?.let { require(it.isFinite() && it in 0.0..300.0) { "cadenceRpm out of range: $it" } }
        powerWatts?.let { require(it in 0..4000) { "powerWatts out of range: $it" } }
        speedMps?.let { require(it.isFinite() && it in 0.0..40.0) { "speedMps out of range: $it" } }
    }

    fun valueFor(metric: CoachMetric): Double? = when (metric) {
        CoachMetric.HEART_RATE_BPM -> heartRateBpm?.toDouble()
        CoachMetric.CADENCE_RPM -> cadenceRpm
        CoachMetric.POWER_WATTS -> powerWatts?.toDouble()
        CoachMetric.SPEED_MPS -> speedMps
    }
}

/** One announcement the coach owes the speaker, with the trigger that fired it. */
data class CoachAnnouncement(
    val text: String,
    val trigger: CoachTrigger,
    val atMs: Long,
)

/** Speaks announcements. Android TextToSpeech is the intended implementation (follow-up). */
interface CoachSpeaker {
    fun speak(text: String)
}

class AudioCoachEngine(private val triggers: List<CoachTrigger>) {
    // Last multiple / band announced per trigger index; null = not yet armed.
    private val distanceMarks = MutableList<Long?>(triggers.size) { null }
    private val timeMarks = MutableList<Long?>(triggers.size) { null }
    private val valueBands = MutableList<Long?>(triggers.size) { null }

    /**
     * Returns the announcements due at this progress point, in trigger order.
     * Call on every progress update; the engine remembers what it already
     * announced, so repeated calls with unchanged progress return empty.
     */
    fun onProgress(progress: CoachProgress): List<CoachAnnouncement> {
        val due = ArrayList<CoachAnnouncement>()
        triggers.forEachIndexed { index, trigger ->
            when (trigger) {
                is CoachTrigger.Distance -> {
                    val mark = floor(progress.distanceMeters / trigger.everyMeters).toLong()
                    if (mark > 0 && mark != distanceMarks[index]) {
                        distanceMarks[index] = mark
                        due.add(CoachAnnouncement(readout(progress), trigger, progress.elapsedMs))
                    }
                }
                is CoachTrigger.Time -> {
                    val mark = progress.elapsedMs / trigger.everyMs
                    if (mark > 0 && mark != timeMarks[index]) {
                        timeMarks[index] = mark
                        due.add(CoachAnnouncement(readout(progress), trigger, progress.elapsedMs))
                    }
                }
                is CoachTrigger.Value -> {
                    val value = progress.valueFor(trigger.metric) ?: return@forEachIndexed
                    val band = floor(value / trigger.step).toLong()
                    val previous = valueBands[index]
                    if (previous == null) {
                        valueBands[index] = band
                    } else if (band != previous) {
                        valueBands[index] = band
                        due.add(CoachAnnouncement(readout(progress), trigger, progress.elapsedMs))
                    }
                }
            }
        }
        return due
    }

    /** Re-arms every trigger (new workout). Announcements already spoken are not repeated. */
    fun reset() {
        for (i in triggers.indices) {
            distanceMarks[i] = null
            timeMarks[i] = null
            valueBands[i] = null
        }
    }

    /**
     * The spoken readout: distance, time, then whichever live metrics are
     * present. Always current totals — a trigger that fired late still reads
     * out where the workout is now, not where the trigger boundary was.
     */
    internal fun readout(progress: CoachProgress): String {
        val parts = ArrayList<String>()
        parts.add(formatDistance(progress.distanceMeters))
        parts.add(formatElapsed(progress.elapsedMs))
        progress.heartRateBpm?.let { parts.add("heart rate $it beats per minute") }
        progress.cadenceRpm?.let { parts.add("cadence ${it.toInt()} revolutions per minute") }
        progress.powerWatts?.let { parts.add("power $it watts") }
        progress.speedMps?.let { parts.add("speed ${"%.1f".format(Locale.US, it)} metres per second") }
        return parts.joinToString(", ") + "."
    }

    internal fun formatDistance(distanceMeters: Double): String =
        if (distanceMeters >= 1000.0) "distance ${"%.1f".format(Locale.US, distanceMeters / 1000.0)} kilometres"
        else "distance ${distanceMeters.toInt()} metres"

    internal fun formatElapsed(elapsedMs: Long): String {
        val totalSeconds = elapsedMs / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) "time $hours hours $minutes minutes"
        else "time $minutes minutes $seconds seconds"
    }
}
