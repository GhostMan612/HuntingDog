// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.core.map.CompassTapeMath
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * Configurable dashboard (REA pass 2, pattern 9C — Locus Map).
 *
 * Source: Locus Map 4.37.1, proprietary — ideas-only, fresh Kotlin
 * reimplementation from the behavioral spec in
 * `huntingdog/rea/pass2-workers/locus-map-decomp.md` (pattern 9C). No
 * decompiled code, no Locus strings, no Locus layouts were copied; only the
 * shape was stolen: a cell grid where each cell is one stat (Basic) or one
 * graph (Chart), each cell has a changeable data source, and every
 * track-accumulated stat exists in both whole-track and lap scopes.
 *
 * HuntingDog's sources are its own field sensors instead of Locus's
 * cadence / heart-rate cells: barometer, solunar light window, wind-adjacent
 * heading, GNSS state, and the breadcrumb track's own statistics.
 *
 * Pure Kotlin, no Android imports: the model, the layout validation, the
 * lap tracker and the resolver are JVM-testable. The Compose rendering
 * lives in [com.huntingdog.ui.sensors.DashboardOverlay]; the feed from the
 * live recorder ([TrackRecordingService] statistics into a [LapTracker]) is
 * follow-up wiring, not in this PR.
 */

/** Whole-track accumulations vs the current lap. Sensor (live) sources are scope-independent. */
enum class DashboardScope(val label: String) {
    WHOLE_TRACK("Whole track"),
    LAP("Lap")
}

/** A cell shows one stat ([BASIC]) or one graph ([CHART]). */
enum class DashboardItemKind { BASIC, CHART }

/**
 * Where the dashboard sits, mirroring the Locus positions: an overlay at
 * the top / bottom / center of the map, a detached screen, or inserted at
 * the bottom of the map view.
 */
enum class DashboardPlacement(val label: String) {
    TOP("Top overlay"),
    BOTTOM("Bottom overlay"),
    CENTER("Center overlay"),
    DETACHED("Detached screen"),
    BOTTOM_INSERTED("Bottom, inserted")
}

/**
 * One changeable data source for a cell. [supportsLap] is true only for
 * track-accumulated stats; live sensor readings (heading, pressure, light
 * window, GNSS) read the same in either scope. [supportsChart] is true
 * only for sources with a sampled series behind them.
 */
enum class DashboardSourceId(
    val label: String,
    val unit: String,
    val supportsLap: Boolean,
    val supportsChart: Boolean
) {
    HEADING("Heading", "°", supportsLap = false, supportsChart = false),
    CURRENT_SPEED("Speed", "m/s", supportsLap = false, supportsChart = true),
    DISTANCE("Distance", "m", supportsLap = true, supportsChart = false),
    DURATION("Time", "", supportsLap = true, supportsChart = false),
    AVERAGE_SPEED("Avg speed", "m/s", supportsLap = true, supportsChart = false),
    MAX_SPEED("Max speed", "m/s", supportsLap = true, supportsChart = false),
    ELEVATION_GAIN("Elev gain", "m", supportsLap = true, supportsChart = false),
    ELEVATION_LOSS("Elev loss", "m", supportsLap = true, supportsChart = false),
    PRESSURE("Pressure", "hPa", supportsLap = false, supportsChart = true),
    PRESSURE_TREND("Pressure trend", "", supportsLap = false, supportsChart = false),
    LIGHT_WINDOW("Light window", "", supportsLap = false, supportsChart = false),
    MOON_PHASE("Moon", "", supportsLap = false, supportsChart = false),
    GNSS_STATE("GNSS", "", supportsLap = false, supportsChart = false),
    SATELLITES("Satellites", "", supportsLap = false, supportsChart = false)
}

/** One cell of the grid: a kind, a source, a scope, and a column span. */
data class DashboardCell(
    val id: String = UUID.randomUUID().toString(),
    val kind: DashboardItemKind,
    val sourceId: DashboardSourceId,
    val scope: DashboardScope = DashboardScope.WHOLE_TRACK,
    /** Columns this cell spans; must be 1..[DashboardLayout.columns]. */
    val columnSpan: Int = 1
)

/**
 * The grid itself: a column count, a placement, and the cells in reading
 * order. Validation is explicit ([validate]) rather than enforced in the
 * constructor, so a stored or edited layout can report every problem at
 * once instead of failing on the first.
 */
data class DashboardLayout(
    val columns: Int,
    val placement: DashboardPlacement,
    val cells: List<DashboardCell>
) {
    /** Every problem with this layout, empty when the layout is usable. */
    fun validate(): List<String> {
        val problems = mutableListOf<String>()
        if (columns < 1 || columns > 4) problems += "columns must be 1–4, got $columns"
        if (cells.isEmpty()) problems += "layout has no cells"
        val ids = cells.map { it.id }
        ids.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { problems += "duplicate cell id: $it" }
        cells.forEach { cell ->
            if (cell.columnSpan < 1 || cell.columnSpan > columns) {
                problems += "cell ${cell.id} spans ${cell.columnSpan} of $columns columns"
            }
            if (cell.kind == DashboardItemKind.CHART && !cell.sourceId.supportsChart) {
                problems += "cell ${cell.id}: ${cell.sourceId.label} has no chart series"
            }
        }
        return problems
    }

    fun isValid(): Boolean = validate().isEmpty()

    companion object {
        /**
         * The shipped default: a 2-column top overlay of live sensor cells
         * only. HD-07: track-accumulated cells (distance, duration, speeds,
         * elevation) are hidden until the recorder feed is wired in - they
         * always read "—" and the scope switch changed nothing. Use
         * [withTrackScopes] once that feed exists.
         */
        fun default(): DashboardLayout = liveOnly()

        /**
         * HD-07: live, scope-independent cells only. Every value resolves
         * from the current telemetry snapshot, so nothing here is a scope
         * the user can switch without a data source behind it.
         */
        fun liveOnly(): DashboardLayout = DashboardLayout(
            columns = 2,
            placement = DashboardPlacement.TOP,
            cells = listOf(
                DashboardCell(kind = DashboardItemKind.BASIC, sourceId = DashboardSourceId.HEADING),
                DashboardCell(kind = DashboardItemKind.BASIC, sourceId = DashboardSourceId.PRESSURE),
                DashboardCell(kind = DashboardItemKind.BASIC, sourceId = DashboardSourceId.LIGHT_WINDOW),
                DashboardCell(kind = DashboardItemKind.BASIC, sourceId = DashboardSourceId.GNSS_STATE),
                DashboardCell(kind = DashboardItemKind.BASIC, sourceId = DashboardSourceId.MOON_PHASE),
                DashboardCell(kind = DashboardItemKind.BASIC, sourceId = DashboardSourceId.SATELLITES)
            )
        )

        /**
         * The layout to restore when the recorder feed lands: live cells plus
         * whole-track and lap accumulations.
         */
        fun withTrackScopes(): DashboardLayout = DashboardLayout(
            columns = 2,
            placement = DashboardPlacement.TOP,
            cells = liveOnly().cells + listOf(
                DashboardCell(kind = DashboardItemKind.BASIC, sourceId = DashboardSourceId.DISTANCE),
                DashboardCell(kind = DashboardItemKind.BASIC, sourceId = DashboardSourceId.DURATION),
                DashboardCell(
                    kind = DashboardItemKind.BASIC,
                    sourceId = DashboardSourceId.MAX_SPEED,
                    scope = DashboardScope.LAP
                )
            )
        )
    }
}

/** HD-07: true when any cell accumulates over the track or a lap instead of a live sensor. */
fun DashboardLayout.hasTrackScopes(): Boolean = cells.any { it.sourceId.supportsLap }

/**
 * HD-07: a scope is only offered once its data source is wired in. The map
 * keeps the scope selector hidden while both feeds are null instead of
 * showing chips that can never change a value.
 */
object DashboardScopePolicy {
    fun wiredScopes(track: DashboardTrackData?, lap: DashboardTrackData?): List<DashboardScope> {
        val scopes = mutableListOf<DashboardScope>()
        if (track != null) scopes += DashboardScope.WHOLE_TRACK
        if (lap != null) scopes += DashboardScope.LAP
        return scopes
    }

    fun isWired(scope: DashboardScope, track: DashboardTrackData?, lap: DashboardTrackData?): Boolean =
        when (scope) {
            DashboardScope.WHOLE_TRACK -> track != null
            DashboardScope.LAP -> lap != null
        }
}

/**
 * Track-accumulated stats in one scope — the whole session or one lap.
 * Produced by [LapTracker]; the UI-side resolver takes one of these per
 * scope instead of reaching into the recorder, so the dashboard never
 * assumes a recording is running.
 */
data class DashboardTrackData(
    val distanceMeters: Double,
    val durationMs: Long,
    val averageSpeedMps: Double?,
    val maxSpeedMps: Double?,
    /** Live speed at the last fix; scope-independent, null when not recording. */
    val currentSpeedMps: Double?,
    val elevationGainM: Double,
    val elevationLossM: Double,
    val pointCount: Int
)

/**
 * Lap splitting for the dashboard's LAP scope, fed per accepted fix.
 *
 * One tracker holds two accumulators: the session (whole-track scope) and
 * the current lap. [markLap] snapshots the lap and resets only the lap
 * accumulators, so lap N+1 starts clean while the session keeps counting.
 * Altitude deltas larger than [MAX_ALTITUDE_STEP_M] in one fix are ignored
 * as implausible spikes — the same fail-closed instinct as the acceptFix
 * gate, applied to elevation gain/loss.
 *
 * Pure Kotlin; the recorder feed (one [onFix] per accepted breadcrumb) is
 * follow-up wiring.
 */
class LapTracker {
    companion object {
        /** An altitude jump bigger than this in a single fix is a spike, not a climb. */
        const val MAX_ALTITUDE_STEP_M = 100.0
    }

    data class LapResult(val lapIndex: Int, val stats: DashboardTrackData)

    private var lapIndex = 0
    private var sessionStartNanos: Long? = null
    private var lapStartNanos: Long? = null
    private var lastNanos: Long? = null
    private var lastAltitudeM: Double? = null
    private var sessionDistanceM = 0.0
    private var sessionGainM = 0.0
    private var sessionLossM = 0.0
    private var sessionMaxSpeedMps: Double? = null
    private var sessionCurrentSpeedMps: Double? = null
    private var sessionPoints = 0
    private var lapDistanceM = 0.0
    private var lapGainM = 0.0
    private var lapLossM = 0.0
    private var lapMaxSpeedMps: Double? = null
    private var lapPoints = 0

    val isRunning: Boolean get() = sessionStartNanos != null
    val currentLapIndex: Int get() = lapIndex + 1

    /** One accepted fix: its distance delta, altitude, speed, and clock. */
    fun onFix(distanceDeltaMeters: Double, altitudeM: Double?, speedMps: Double?, nowElapsedNanos: Long) {
        if (!distanceDeltaMeters.isFinite() || distanceDeltaMeters < 0.0) return
        if (sessionStartNanos == null) {
            sessionStartNanos = nowElapsedNanos
            lapStartNanos = nowElapsedNanos
        }
        lastNanos = nowElapsedNanos
        sessionDistanceM += distanceDeltaMeters
        lapDistanceM += distanceDeltaMeters
        sessionPoints++
        lapPoints++
        speedMps?.takeIf { it.isFinite() && it >= 0.0 }?.let { speed ->
            sessionCurrentSpeedMps = speed
            sessionMaxSpeedMps = maxOf(sessionMaxSpeedMps ?: 0.0, speed)
            lapMaxSpeedMps = maxOf(lapMaxSpeedMps ?: 0.0, speed)
        }
        if (altitudeM != null && altitudeM.isFinite()) {
            val previous = lastAltitudeM
            if (previous != null) {
                val delta = altitudeM - previous
                if (abs(delta) <= MAX_ALTITUDE_STEP_M) {
                    if (delta > 0) {
                        sessionGainM += delta
                        lapGainM += delta
                    } else {
                        sessionLossM -= delta
                        lapLossM -= delta
                    }
                }
            }
            lastAltitudeM = altitudeM
        }
    }

    /** Ends the current lap, returns its stats, and starts lap [currentLapIndex] + 1. */
    fun markLap(nowElapsedNanos: Long): LapResult {
        val result = LapResult(lapIndex + 1, lapStats(nowElapsedNanos))
        lapIndex++
        lapDistanceM = 0.0
        lapGainM = 0.0
        lapLossM = 0.0
        lapMaxSpeedMps = null
        lapPoints = 0
        lapStartNanos = nowElapsedNanos
        return result
    }

    fun sessionStats(nowElapsedNanos: Long): DashboardTrackData {
        val start = sessionStartNanos ?: nowElapsedNanos
        val durationMs = ((nowElapsedNanos - start) / 1_000_000).coerceAtLeast(0)
        val durationSeconds = durationMs / 1000.0
        return DashboardTrackData(
            distanceMeters = sessionDistanceM,
            durationMs = durationMs,
            averageSpeedMps = if (durationSeconds > 0) sessionDistanceM / durationSeconds else null,
            maxSpeedMps = sessionMaxSpeedMps,
            currentSpeedMps = sessionCurrentSpeedMps,
            elevationGainM = sessionGainM,
            elevationLossM = sessionLossM,
            pointCount = sessionPoints
        )
    }

    fun lapStats(nowElapsedNanos: Long): DashboardTrackData {
        val start = lapStartNanos ?: nowElapsedNanos
        val durationMs = ((nowElapsedNanos - start) / 1_000_000).coerceAtLeast(0)
        val durationSeconds = durationMs / 1000.0
        return DashboardTrackData(
            distanceMeters = lapDistanceM,
            durationMs = durationMs,
            averageSpeedMps = if (durationSeconds > 0) lapDistanceM / durationSeconds else null,
            maxSpeedMps = lapMaxSpeedMps,
            currentSpeedMps = sessionCurrentSpeedMps,
            elevationGainM = lapGainM,
            elevationLossM = lapLossM,
            pointCount = lapPoints
        )
    }

    fun reset() {
        lapIndex = 0
        sessionStartNanos = null
        lapStartNanos = null
        lastNanos = null
        lastAltitudeM = null
        sessionDistanceM = 0.0
        sessionGainM = 0.0
        sessionLossM = 0.0
        sessionMaxSpeedMps = null
        sessionCurrentSpeedMps = null
        sessionPoints = 0
        lapDistanceM = 0.0
        lapGainM = 0.0
        lapLossM = 0.0
        lapMaxSpeedMps = null
        lapPoints = 0
    }
}

/** A capped sample series behind a [DashboardItemKind.CHART] cell. */
class DashboardSeries(val maxSamples: Int = 60) {
    private val backing = ArrayDeque<Pair<Long, Double>>()

    val samples: List<Pair<Long, Double>> get() = backing.toList()
    val latest: Double? get() = backing.lastOrNull()?.second
    val size: Int get() = backing.size

    fun append(value: Double, timestampMs: Long) {
        if (!value.isFinite()) return
        backing.addLast(timestampMs to value)
        while (backing.size > maxSamples) backing.removeFirst()
    }

    fun clear() = backing.clear()
}

/** What one cell renders: label, value, an optional sub-line, and whether a value exists at all. */
data class DashboardCellValue(
    val label: String,
    val valueText: String,
    val subText: String? = null,
    val available: Boolean = true
) {
    companion object {
        fun unavailable(source: DashboardSourceId, reason: String) =
            DashboardCellValue(source.label, "—", reason, available = false)
    }
}

fun formatDashboardDuration(durationMs: Long): String {
    if (durationMs < 0) return "—"
    val totalSeconds = durationMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
    else "%d:%02d".format(Locale.ROOT, minutes, seconds)
}

fun formatDashboardSpeed(speedMps: Double?): String =
    speedMps?.takeIf { it.isFinite() && it >= 0.0 }
        ?.let { String.format(Locale.ROOT, "%.1f m/s", it) } ?: "—"

/**
 * Turns a cell + the current snapshot into display text. Track-accumulated
 * sources resolve against [track] in [DashboardScope.WHOLE_TRACK] and
 * against [lap] in [DashboardScope.LAP]; a null scope source means "not
 * recording" (whole track) or "no lap yet" (lap), never an invented zero.
 * Live sensor sources ignore scope — a barometer reading has no lap.
 */
object DashboardResolver {
    fun resolve(
        cell: DashboardCell,
        telemetry: FieldTelemetry,
        track: DashboardTrackData?,
        lap: DashboardTrackData?,
        series: DashboardSeries? = null
    ): DashboardCellValue {
        val source = cell.sourceId
        return when (source) {
            DashboardSourceId.HEADING -> {
                val heading = telemetry.trueHeadingDeg ?: telemetry.magneticHeadingDeg
                if (heading == null) DashboardCellValue.unavailable(source, "no heading")
                else DashboardCellValue(
                    source.label,
                    CompassTapeMath.formatHeadingBadge(heading),
                    if (telemetry.trueHeadingDeg != null) "true" else "magnetic · ${telemetry.headingAccuracy.lowercase()}"
                )
            }
            DashboardSourceId.CURRENT_SPEED -> {
                // Live speed, scope-independent: the current fix's speed,
                // not a lap accumulation.
                val speed = track?.currentSpeedMps
                if (speed == null) DashboardCellValue.unavailable(source, "not recording")
                else DashboardCellValue(source.label, formatDashboardSpeed(speed))
            }
            DashboardSourceId.PRESSURE -> {
                val pressure = telemetry.pressureHpa
                if (pressure == null) DashboardCellValue.unavailable(source, "no barometer")
                else DashboardCellValue(
                    source.label,
                    String.format(Locale.ROOT, "%.1f hPa", pressure),
                    when (telemetry.pressure.trend) {
                        PressureTrend.FALLING_FAST -> "falling fast"
                        PressureTrend.RISING_FAST -> "rising fast"
                        PressureTrend.STEADY -> "steady"
                        PressureTrend.UNAVAILABLE -> telemetry.pressure.reason.lowercase()
                    }
                )
            }
            DashboardSourceId.PRESSURE_TREND -> DashboardCellValue(
                source.label,
                when (telemetry.pressure.trend) {
                    PressureTrend.FALLING_FAST -> "Falling fast"
                    PressureTrend.RISING_FAST -> "Rising fast"
                    PressureTrend.STEADY -> "Steady"
                    PressureTrend.UNAVAILABLE -> "—"
                },
                telemetry.pressure.reason,
                available = telemetry.pressure.trend != PressureTrend.UNAVAILABLE
            )
            DashboardSourceId.LIGHT_WINDOW -> {
                val solar = telemetry.solunar
                if (solar?.legalShootingStartUtc == null || solar.legalShootingEndUtc == null) {
                    DashboardCellValue.unavailable(source, "no fix — light estimate unavailable")
                } else {
                    val formatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
                        .withZone(java.time.ZoneId.systemDefault())
                    DashboardCellValue(
                        source.label,
                        "${formatter.format(java.time.Instant.ofEpochMilli(solar.legalShootingStartUtc))}–" +
                            formatter.format(java.time.Instant.ofEpochMilli(solar.legalShootingEndUtc)),
                        "verify with MN DNR"
                    )
                }
            }
            DashboardSourceId.MOON_PHASE -> {
                val solar = telemetry.solunar
                if (solar == null) DashboardCellValue.unavailable(source, "no fix — moon unavailable")
                else DashboardCellValue(
                    source.label,
                    solar.moonPhaseName,
                    "${solar.illuminationPct.times(100).toInt()}% lit"
                )
            }
            DashboardSourceId.GNSS_STATE -> DashboardCellValue(
                source.label,
                telemetry.gnssState.lowercase().replace('_', ' '),
                telemetry.accuracyMeters?.let { "±%.0f m".format(Locale.ROOT, it) }
            )
            DashboardSourceId.SATELLITES -> DashboardCellValue(
                source.label,
                "${telemetry.satellitesUsed}",
                if (telemetry.satellitesUsed == 0) "no fix" else "in fix"
            )
            DashboardSourceId.DISTANCE,
            DashboardSourceId.DURATION,
            DashboardSourceId.AVERAGE_SPEED,
            DashboardSourceId.MAX_SPEED,
            DashboardSourceId.ELEVATION_GAIN,
            DashboardSourceId.ELEVATION_LOSS -> {
                val scoped = (if (cell.scope == DashboardScope.LAP) lap else track)
                    ?: return DashboardCellValue.unavailable(
                        source,
                        if (cell.scope == DashboardScope.LAP) "no lap yet" else "not recording"
                    )
                when (source) {
                    DashboardSourceId.DISTANCE -> DashboardCellValue(
                        source.label,
                        CompassTapeMath.formatDistanceMeters(scoped.distanceMeters),
                        "${scoped.pointCount} points"
                    )
                    DashboardSourceId.DURATION -> DashboardCellValue(
                        source.label, formatDashboardDuration(scoped.durationMs)
                    )
                    DashboardSourceId.AVERAGE_SPEED -> DashboardCellValue(
                        source.label, formatDashboardSpeed(scoped.averageSpeedMps)
                    )
                    DashboardSourceId.MAX_SPEED -> DashboardCellValue(
                        source.label, formatDashboardSpeed(scoped.maxSpeedMps)
                    )
                    DashboardSourceId.ELEVATION_GAIN -> DashboardCellValue(
                        source.label,
                        String.format(Locale.ROOT, "%.0f m", scoped.elevationGainM)
                    )
                    DashboardSourceId.ELEVATION_LOSS -> DashboardCellValue(
                        source.label,
                        String.format(Locale.ROOT, "%.0f m", scoped.elevationLossM)
                    )
                    else -> error("unreachable")
                }
            }
        }
    }

    /** The series a CHART cell draws, or null when the cell is not a chartable one. */
    fun resolveSeries(cell: DashboardCell, series: DashboardSeries?): DashboardSeries? =
        if (cell.kind == DashboardItemKind.CHART && cell.sourceId.supportsChart) series else null
}
