// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.TrackPoint
import java.util.UUID

/**
 * Live breadcrumb recording: the pure-Kotlin recorder behind [TrackRecordingService].
 *
 * The service owns the single location listener (the recording must survive the
 * activity being backgrounded — [FieldSensorRepository] only publishes while a
 * tab holds it foreground), and this class owns the recording state: every
 * accepted fix extends the track, every rejected fix is dropped before it can
 * become a breadcrumb. Fixes pass through the same [acceptFix] gate the sensor
 * repository uses (accuracy ≤ 25 m, 5 m movement filter, 55 m/s speed cap,
 * monotonic timestamps), so a spike fix can never land in a saved track or an
 * SOS pack built from one.
 *
 * Pure Kotlin, no Android imports: the state machine and its statistics are
 * JVM-testable ([TrackRecordingStateMachineTest]). The service is a thin
 * Android shell around it — location subscription, foreground notification,
 * and the [TrackRecordingService.isRecording] / statistics streams the UI
 * observes instead of assuming.
 *
 * A finished track is a [BreadcrumbTrack], the same model
 * [com.huntingdog.data.map.SpatialExchangeCodec] already imports and exports
 * (GeoJSON / GPX); recording stops being import/export-only and starts
 * producing tracks the codec can carry.
 *
 * REA pass 2, pattern 8G (onX Hunt 26.44.0, ideas-only fresh reimplementation
 * — proprietary, no source copied): the accuracy filter, the accepted /
 * skipped counters, the Discarded phase, and the typed start result below
 * follow onX's TrackService behavior as a spec. The smoothing itself lives
 * in [com.huntingdog.data.map.SpatialExchangeCodec.replaceUnsmoothedPoints];
 * the service applies it when a track is saved.
 */
data class TrackRecordingStatistics(
    val startedAtUtc: Long,
    val pointCount: Int,
    val distanceMeters: Double,
    val durationMs: Long,
    val currentSpeedMps: Double?,
    val averageSpeedMps: Double?,
    val maxSpeedMps: Double?,
    val maxAltitudeM: Double?,
    val minAltitudeM: Double?,
    val lastFixAtUtc: Long?,
    val locationsAccepted: Int = 0,
    val locationsSkipped: Int = 0
)

/**
 * Typed result of starting a recording (onX 8G `StartTrackingResult`).
 * The service maps its pre-flight checks onto this instead of a bare
 * Boolean, so the UI can tell "GPS is off" from "permission missing" from
 * "the service itself failed to start".
 */
enum class StartTrackingResult { Started, GpsDisabled, LocationPermissionRequired, ServiceNotStarted }

enum class TrackRecordingPhase { IDLE, RECORDING, DISCARDED }

class TrackRecordingStateMachine(
    /**
     * Minimum-accuracy filter (onX 8G `currentMinAccuracy`): a fix whose
     * reported accuracy is worse than this is skipped before it can reach
     * the track, and counts toward [locationsSkipped]. Defaults to the
     * shared [ACCEPT_FIX_MAX_ACCURACY_METERS] cap; a stricter value narrows
     * the gate, a looser one cannot widen it past the shared cap because
     * [acceptFix] still enforces 25 m (a spike fix must never reach an SOS
     * pack built from a saved track).
     */
    private val minAccuracyMeters: Float = ACCEPT_FIX_MAX_ACCURACY_METERS
) {
    init {
        require(minAccuracyMeters.isFinite() && minAccuracyMeters > 0) {
            "minAccuracyMeters must be a finite positive distance"
        }
    }

    var phase: TrackRecordingPhase = TrackRecordingPhase.IDLE
        private set

    val isRecording: Boolean get() = phase == TrackRecordingPhase.RECORDING

    /** True after [discard] until the next [start]. */
    val isDiscarded: Boolean get() = phase == TrackRecordingPhase.DISCARDED

    /** Fixes accepted into the current session (onX `locationsAccepted`). */
    var locationsAccepted: Int = 0
        private set

    /** Fixes offered while recording and rejected (onX `locationsSkipped`). */
    var locationsSkipped: Int = 0
        private set

    /** Null when idle or before the first accepted fix. */
    var statistics: TrackRecordingStatistics? = null
        private set

    private var startedAtUtc: Long = 0
    private var firstElapsedNanos: Long = 0
    private var lastElapsedNanos: Long = 0
    private var lastAccepted: FixSample? = null
    private var lastFixAtUtc: Long? = null
    private var distanceMeters: Double = 0.0
    private var maxSpeedMps: Double = 0.0
    private var lastSpeedMps: Double? = null
    private var maxAltitudeM: Double? = null
    private var minAltitudeM: Double? = null
    private val points = mutableListOf<TrackPoint>()

    /** Starts a session. Returns false when a session is already recording. */
    fun start(nowUtcMs: Long, nowElapsedNanos: Long): Boolean {
        if (isRecording) return false
        startedAtUtc = nowUtcMs
        firstElapsedNanos = nowElapsedNanos
        lastElapsedNanos = nowElapsedNanos
        lastAccepted = null
        lastFixAtUtc = null
        distanceMeters = 0.0
        maxSpeedMps = 0.0
        lastSpeedMps = null
        maxAltitudeM = null
        minAltitudeM = null
        locationsAccepted = 0
        locationsSkipped = 0
        points.clear()
        statistics = null
        phase = TrackRecordingPhase.RECORDING
        return true
    }

    /**
     * Offers a fix to the recording. Returns true when the fix was accepted
     * into the track; false when idle, or when the accuracy filter or the
     * [acceptFix] gate rejected it (jitter, spike, stale, or missing
     * accuracy). Every rejection while recording counts toward
     * [locationsSkipped]; every acceptance toward [locationsAccepted].
     * Late fixes arriving after [stop] are ignored, never resurrected, and
     * never counted.
     */
    internal fun onFix(sample: FixSample, altitudeM: Double?, nowUtcMs: Long): Boolean {
        if (!isRecording) return false
        val accuracy = sample.accuracyMeters
        if (accuracy == null || !accuracy.isFinite() || accuracy > minAccuracyMeters) {
            locationsSkipped++
            // Refresh the published snapshot so its skip count matches the
            // machine's; statistics stays null until the first accepted fix.
            if (statistics != null) publishStatistics()
            return false
        }
        if (!acceptFix(lastAccepted, sample)) {
            locationsSkipped++
            if (statistics != null) publishStatistics()
            return false
        }
        val prev = lastAccepted
        if (prev != null) {
            val segmentMeters = haversineDistanceMeters(prev.latitude, prev.longitude, sample.latitude, sample.longitude)
            val dtSeconds = (sample.elapsedRealtimeNanos - prev.elapsedRealtimeNanos) / 1_000_000_000.0
            distanceMeters += segmentMeters
            if (dtSeconds > 0) {
                val speedMps = segmentMeters / dtSeconds
                lastSpeedMps = speedMps
                if (speedMps > maxSpeedMps) maxSpeedMps = speedMps
            }
        } else {
            firstElapsedNanos = sample.elapsedRealtimeNanos
        }
        lastAccepted = sample
        lastElapsedNanos = sample.elapsedRealtimeNanos
        lastFixAtUtc = nowUtcMs
        altitudeM?.takeIf { it.isFinite() }?.let {
            maxAltitudeM = maxOf(maxAltitudeM ?: it, it)
            minAltitudeM = minOf(minAltitudeM ?: it, it)
        }
        points += TrackPoint(sample.latitude, sample.longitude, altitudeM?.takeIf { it.isFinite() }, nowUtcMs)
        locationsAccepted++
        publishStatistics()
        return true
    }

    /**
     * Ends the session and returns the finished track, or null when idle or
     * when fewer than two points were recorded (nothing to save — a track
     * needs a segment). The machine is idle afterwards either way.
     */
    fun stop(nowUtcMs: Long, name: String = DEFAULT_TRACK_NAME): BreadcrumbTrack? {
        if (!isRecording) return null
        phase = TrackRecordingPhase.IDLE
        val track = if (points.size >= 2) {
            BreadcrumbTrack(
                id = UUID.randomUUID().toString(),
                name = name,
                points = points.toList(),
                startedAtUtc = startedAtUtc,
                endedAtUtc = nowUtcMs,
                visibility = PinVisibility.PRIVATE_VAULT
            )
        } else {
            null
        }
        points.clear()
        lastAccepted = null
        statistics = null
        return track
    }

    /**
     * Discards the session without saving: the recorded points are dropped,
     * no track is returned, and the machine lands in [TrackRecordingPhase.DISCARDED]
     * (onX 8G `TrackState.Discarded`) instead of IDLE, so the UI can tell a
     * deliberate discard from a session that never started. Returns false
     * when idle or already discarded. A later [start] begins a clean
     * session; [stop] after a discard returns null.
     */
    fun discard(): Boolean {
        if (!isRecording) return false
        points.clear()
        lastAccepted = null
        statistics = null
        locationsAccepted = 0
        locationsSkipped = 0
        phase = TrackRecordingPhase.DISCARDED
        return true
    }

    private fun publishStatistics() {
        val durationMs = ((lastElapsedNanos - firstElapsedNanos) / 1_000_000).coerceAtLeast(0)
        statistics = TrackRecordingStatistics(
            startedAtUtc = startedAtUtc,
            pointCount = points.size,
            distanceMeters = distanceMeters,
            durationMs = durationMs,
            currentSpeedMps = lastSpeedMps,
            averageSpeedMps = if (durationMs > 0) distanceMeters / (durationMs / 1000.0) else null,
            maxSpeedMps = if (maxSpeedMps > 0) maxSpeedMps else null,
            maxAltitudeM = maxAltitudeM,
            minAltitudeM = minAltitudeM,
            lastFixAtUtc = lastFixAtUtc,
            locationsAccepted = locationsAccepted,
            locationsSkipped = locationsSkipped
        )
    }

    companion object {
        const val DEFAULT_TRACK_NAME = "Breadcrumb track"
    }
}
