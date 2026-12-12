// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Ideal Wind — per-pin ideal-wind sets + Top Stands ranking (REA auto-copy
 * W4-10, HuntWise WindCast pattern 12A).
 *
 * Fresh HuntingDog reimplementation from the *behavioral spec* of HuntWise
 * WindCast, as verified by decomp (not by listing copy alone):
 * `~/workspace/huntingdog/rea/pass2-workers/huntwise-decomp.md` §12A and
 * the WindCast verification section there; HuntWise 9.3.1, package
 * `com.buoy76.huntpredictor`. HuntWise is proprietary — **no HuntWise code
 * was read, decompiled, or reconstructed; none exists in this PR.** Ideas
 * only, understanding-only.
 *
 * ## What HuntWise does (verified shape)
 *
 * Every stand/blind pin carries a **user-set set of ideal wind directions**
 * — the marker-creation flow ends with a "Set Ideal Wind" step ("Choose
 * the wind directions that make this stand huntable"), skippable, and the
 * marker sheet has an "Ideal Wind Report" tab. The per-stand report is
 * **server-scored** (percent + rank string). **WindCast Top Stands** ranks
 * all stands/blinds in a hunt area for a chosen hour ("Top WindCast
 * Prediction @<hour>", selectable forecast day) — each row is a stand name,
 * an integer **percent**, and its ideal wind directions. Weather comes from
 * Xweather; WindCast is a Pro feature.
 *
 * ## What is HuntingDog's own here (read before reusing)
 *
 * - **The percent formula is NOT HuntWise's.** HuntWise's per-stand
 *   percent is computed server-side; its exact formula is not recoverable
 *   from the binary and is recorded as cannot-verify in the decomp report.
 *   [IdealWind.matchPercent] is HuntingDog's own on-device definition:
 *   closeness of the forecast wind to the nearest ideal direction, on a
 *   piecewise-linear scale anchored to the same 22.5° / 45° band edges
 *   draft PR #99 uses for its Good / OK / Bad rating. Do NOT present it
 *   as "HuntWise's rule".
 * - **The `rank` string content is NOT HuntWise's.** The client model
 *   carries a `rank` String per stand, but its server-side content is
 *   cannot-verify. Ours is the Top Stands position ("#1", "#2", …).
 * - **The `ideal_day_level` label set is NOT HuntWise's.** Only the field
 *   name is known from the decomp. Ours (HIGH / MODERATE / LOW) is
 *   HuntingDog-defined, from the share of ideal days in the month.
 * - **No approach bearing.** Wave-1 PR #39 scores direction as cos(d)
 *   against a per-stand `approachBearingDeg`. The decomp verification
 *   CLOSED that as HuntingDog's own design: HuntWise has no
 *   approach-bearing concept and matches forecast wind against the
 *   user-set ideal-direction set instead. #39 stays as the on-device
 *   fallback scorer; this file does not rewrite it and does not use it.
 * - **No speed factor.** #39's speed curve has no counterpart in
 *   HuntWise's client (wind speed is displayed, no speed-band rule
 *   appears anywhere). This file scores direction only.
 *
 * ## Relation to draft PR #99 (onX Optimal Wind, wave 3)
 *
 * #99 is the onX leg: `PinWindSettings.optimal` (preferred directions) +
 * Good / OK / Bad rating + Wind Calendar. This PR is the HuntWise leg:
 * the ideal-direction set + integer percent + Top Stands ranking +
 * monthly Ideal Wind Report. The two sets are the *same user-entered
 * data* (preferred wind directions on a pin) with different scoring
 * surfaces; if #99 merges, both should share one persisted Room column
 * at migration time instead of storing the same directions twice. This
 * PR does not depend on #99 (draft, unmerged) and does not duplicate its
 * rating/calendar code.
 *
 * ## Storage
 *
 * The set lives on the pin as `VaultPin.idealWindDirections`
 * (`@Ignore`, in memory only — see the comment there). Persisting it
 * needs Migration(6, 7) + a regenerated `app/schemas/.../7.json`; the
 * schema JSON's identity hash cannot be hand-written (SHA-1
 * reproduction attempts against 6.json failed across canonicalizations),
 * so that migration is follow-up work for a toolchain run, not this PR.
 * The 6→7 slot is also claimed by the `groupId` persistence follow-up
 * and by #99's `windSettings` — coordinate at migration time.
 *
 * ## Pure model, NOT wired
 *
 * No Android, Room, or sensor APIs. The forecast is an input
 * (`Map<standId, windFromDeg>` per hour / `List<windFromDeg>` per day);
 * producing it is follow-up — a `FieldSensorRepository` adapter (or a
 * mesh-delivered forecast) supplies it, exactly as #39's wiring point
 * supplies `WindObservation`s. No UI: the Top Stands sheet and the
 * marker-sheet Ideal Wind Report tab are follow-up.
 */
object IdealWindSet {
    /** A 16-point compass rose is the finest set the picker offers. */
    const val MAX_DIRECTIONS = 16

    /** Half a compass step: a wind this close to an ideal direction is a dead-on match. */
    const val EXACT_MATCH_DEG = 11.25

    /** One compass step: the Good band edge (same edge draft PR #99 rates GOOD within). */
    const val GOOD_BAND_DEG = 22.5

    /** Two compass steps: the OK band edge (same edge draft PR #99 rates OK within). */
    const val OK_BAND_DEG = 45.0

    /** A wind this far from every ideal direction is not an ideal wind at all. */
    const val NO_MATCH_DEG = 90.0

    /** Normalizes any finite bearing into [0, 360). */
    fun normalizeDeg(deg: Double): Double {
        require(deg.isFinite()) { "Bearing must be finite" }
        return ((deg % 360.0) + 360.0) % 360.0
    }

    /** Smallest angular distance between two bearings, in [0, 180]. */
    fun angularDistance(aDeg: Double, bDeg: Double): Double {
        val diff = abs(normalizeDeg(aDeg) - normalizeDeg(bDeg))
        return if (diff > 180.0) 360.0 - diff else diff
    }

    /**
     * Normalizes a user-set ideal-direction set for storage: each direction
     * into [0, 360), deduped, sorted. Returns null when the set is empty
     * after normalization — an empty set is the "skipped at marker
     * creation" state (HuntWise's Set Ideal Wind step is skippable), and
     * null is how [VaultPin.idealWindDirections] represents "not set".
     */
    fun forStorage(directions: List<Double>): List<Double>? {
        val normalized = directions.map { normalizeDeg(it) }.distinct().sorted()
        require(normalized.size <= MAX_DIRECTIONS) {
            "Ideal wind set exceeds $MAX_DIRECTIONS directions"
        }
        return normalized.ifEmpty { null }
    }

    /** True when the forecast wind counts as an ideal day for this set (within the Good band). */
    fun isIdealDay(windFromDeg: Double, idealDirections: List<Double>?): Boolean {
        if (idealDirections.isNullOrEmpty()) return false
        require(windFromDeg.isFinite()) { "Wind direction must be finite" }
        return idealDirections.any { angularDistance(windFromDeg, it) <= GOOD_BAND_DEG }
    }
}

enum class IdealWindBand { IDEAL, MARGINAL, POOR }

enum class IdealWindReason {
    IDEAL,
    MARGINAL,
    POOR,
    NO_IDEAL_WIND_SET,
    NO_FORECAST
}

/** One stand as Top Stands sees it: its id, title, and user-set ideal set (null = skipped). */
data class IdealWindStand(
    val id: String,
    val title: String,
    val idealWindDirections: List<Double>? = null
)

/**
 * One Top Stands row: the stand, its integer percent for the chosen hour,
 * its rank label ("#1", "#2", … — null when unscored), the forecast wind
 * it was scored against, and why it scored that way.
 */
data class IdealWindRow(
    val stand: IdealWindStand,
    /** Integer percent in [0, 100]; null when the stand could not be scored (see [reason]). */
    val percent: Int?,
    /** Top Stands position, e.g. "#1"; null for unscored rows. */
    val rankLabel: String?,
    val windFromDeg: Double?,
    val reason: IdealWindReason
)

/** The Top Stands sheet for one chosen hour ("Top WindCast Prediction @<hour>"). */
data class TopStandsSheet(
    val hourLabel: String,
    val rows: List<IdealWindRow>
)

enum class IdealDayLevel { HIGH, MODERATE, LOW, NO_DATA }

/** One month of the Ideal Wind Report: ideal-days count + level label. */
data class IdealWindMonthReport(
    val monthName: String,
    val idealDays: Int,
    val daysCounted: Int,
    val idealDayLevel: IdealDayLevel
)

object IdealWind {

    /**
     * Integer percent (0–100) for one forecast wind against a stand's ideal
     * set — HuntingDog's own definition (HuntWise's server formula is
     * cannot-verify; see the file header). Piecewise-linear on `d`, the
     * angular distance to the nearest ideal direction: 100 while d is
     * within half a compass step (11.25°), falling to 66 at one step
     * (22.5°), 33 at two steps (45°), and 0 at 90° or beyond. Null when
     * the stand has no ideal set (skipped at creation).
     */
    fun matchPercent(windFromDeg: Double, idealDirections: List<Double>?): Int? {
        if (idealDirections.isNullOrEmpty()) return null
        require(windFromDeg.isFinite()) { "Wind direction must be finite" }
        val d = idealDirections.minOf { IdealWindSet.angularDistance(windFromDeg, it) }
        val value = when {
            d <= IdealWindSet.EXACT_MATCH_DEG -> 100.0
            d <= IdealWindSet.GOOD_BAND_DEG -> lerp(
                d, IdealWindSet.EXACT_MATCH_DEG, IdealWindSet.GOOD_BAND_DEG, 100.0, 66.0
            )
            d <= IdealWindSet.OK_BAND_DEG -> lerp(
                d, IdealWindSet.GOOD_BAND_DEG, IdealWindSet.OK_BAND_DEG, 66.0, 33.0
            )
            d < IdealWindSet.NO_MATCH_DEG -> lerp(
                d, IdealWindSet.OK_BAND_DEG, IdealWindSet.NO_MATCH_DEG, 33.0, 0.0
            )
            else -> 0.0
        }
        return value.roundToInt().coerceIn(0, 100)
    }

    /** Band for a percent: IDEAL at 66+, MARGINAL at 33+, else POOR. */
    fun band(percent: Int): IdealWindBand {
        require(percent in 0..100) { "Percent must be in [0, 100]" }
        return when {
            percent >= 66 -> IdealWindBand.IDEAL
            percent >= 33 -> IdealWindBand.MARGINAL
            else -> IdealWindBand.POOR
        }
    }

    private fun lerp(x: Double, x0: Double, x1: Double, y0: Double, y1: Double): Double =
        y0 + (y1 - y0) * (x - x0) / (x1 - x0)

    /**
     * Ranks [stands] for one chosen hour — the "Top WindCast Prediction
     * @<hour>" sheet. [forecastFromDegByStandId] carries the forecast wind
     * FROM direction for the hour, keyed by stand id (the follow-up
     * forecast adapter supplies it). Scored stands come first (percent
     * descending, ties by stand id, so the order is fully deterministic)
     * and take rank labels "#1", "#2", … in order; unscored stands follow
     * in input order with the reason they could not be scored.
     */
    fun rankTopStands(
        stands: List<IdealWindStand>,
        forecastFromDegByStandId: Map<String, Double>,
        hourLabel: String
    ): TopStandsSheet {
        val rows = stands.mapIndexed { index, stand ->
            require(stand.id.isNotBlank()) { "Stand id is required" }
            val ideal = stand.idealWindDirections
            if (ideal.isNullOrEmpty()) {
                return@mapIndexed index to IdealWindRow(
                    stand, null, null, null, IdealWindReason.NO_IDEAL_WIND_SET
                )
            }
            val forecast = forecastFromDegByStandId[stand.id]
            if (forecast == null) {
                return@mapIndexed index to IdealWindRow(
                    stand, null, null, null, IdealWindReason.NO_FORECAST
                )
            }
            val percent = matchPercent(forecast, ideal)!!
            val reason = when (band(percent)) {
                IdealWindBand.IDEAL -> IdealWindReason.IDEAL
                IdealWindBand.MARGINAL -> IdealWindReason.MARGINAL
                IdealWindBand.POOR -> IdealWindReason.POOR
            }
            index to IdealWindRow(
                stand, percent, null, IdealWindSet.normalizeDeg(forecast), reason
            )
        }
        val ordered = rows.sortedWith(
            compareByDescending<Pair<Int, IdealWindRow>> { it.second.percent != null }
                .thenByDescending { it.second.percent ?: Int.MIN_VALUE }
                .thenBy { if (it.second.percent != null) it.second.stand.id else "" }
                .thenBy { it.first }
        ).map { it.second }
        // Rank labels go to scored rows only, in ranked order.
        var rank = 0
        val labeled = ordered.map { row ->
            if (row.percent != null) row.copy(rankLabel = "#${++rank}") else row
        }
        return TopStandsSheet(hourLabel, labeled)
    }

    /**
     * One month of the Ideal Wind Report: `idealDays` counts the days whose
     * wind fell within the Good band (22.5°) of an ideal direction — the
     * same "ideal day" rule [IdealWindSet.isIdealDay] states. The level is
     * HuntingDog-defined (HuntWise's `ideal_day_level` label set is
     * cannot-verify; only the field name is known): HIGH when at least
     * half the counted days are ideal, MODERATE at a quarter, else LOW;
     * NO_DATA when no days were counted or the stand has no ideal set.
     */
    fun monthlyReport(
        monthName: String,
        dailyWindFromDeg: List<Double>,
        idealDirections: List<Double>?
    ): IdealWindMonthReport {
        require(monthName.isNotBlank()) { "Month name is required" }
        if (dailyWindFromDeg.isEmpty() || idealDirections.isNullOrEmpty()) {
            return IdealWindMonthReport(monthName, 0, dailyWindFromDeg.size, IdealDayLevel.NO_DATA)
        }
        val idealDays = dailyWindFromDeg.count { IdealWindSet.isIdealDay(it, idealDirections) }
        val share = idealDays.toDouble() / dailyWindFromDeg.size
        val level = when {
            share >= 0.5 -> IdealDayLevel.HIGH
            share >= 0.25 -> IdealDayLevel.MODERATE
            else -> IdealDayLevel.LOW
        }
        return IdealWindMonthReport(monthName, idealDays, dailyWindFromDeg.size, level)
    }
}
