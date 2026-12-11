// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import kotlin.math.roundToInt

/**
 * HuntCast — one fused 0–100% movement score from four named inputs
 * (REA auto-copy, wave 4 item 11).
 *
 * Fresh HuntingDog reimplementation from the *described behavior* of
 * HuntWise HuntCast (pass-2 report §12 pattern 12B, from
 * `~/workspace/huntingdog/rea/pass2-workers/huntwise-decomp.md`):
 * HuntWise scores each species' movement likelihood as one number,
 * 0 to 100%, explicitly blended from four inputs — Wind ("Direction and
 * speed decide where deer can smell you"), Moon ("Phase and moonrise
 * shift when deer feed"), Pressure ("A falling barometer before a front
 * gets deer moving"), and Rut ("In fall, breeding activity can override
 * almost everything") — per species, per day and per hour, with coach
 * marks explaining the score in-app ("%d%% is the chance %s are moving
 * right now").
 *
 * HuntWise is proprietary and its percent formula is computed
 * server-side, so it is **not recoverable from the binary and is not
 * reproduced here**. Everything below is HuntingDog's own design, built
 * from the four-input shape plus HuntingDog's own sensor pieces:
 * [WindCast] for wind, [SolunarCalculator] for moon, and
 * [BarometerTrendAnalyzer] for pressure. The weights, the component
 * curves, and the bands are documented here and nowhere else — do not
 * present them as "HuntWise's rule".
 *
 * ## The four inputs (each a 0–1 component score, nullable when unknown)
 *
 * - **Wind** ([windScore]): [WindCast.score] when the pin/stand has a
 *   known approach bearing, else [WindCast.speedFactor] alone (direction
 *   means nothing without a stand to be downwind of).
 * - **Moon** ([moonScore]): from [SolunarResult.illuminationPct],
 *   `0.5 + 0.5 * illumination` — full moon scores highest, new moon
 *   neutral. Moonrise timing is not modelled yet: [SolunarCalculator]
 *   does not compute moonrise (follow-up).
 * - **Pressure** ([pressureScore]): from [PressureAnalysis.hPaPerHour],
 *   `0.5 - slope * 0.25`, clamped to [0, 1] — a falling barometer
 *   (negative slope) scores high, a rising one scores low. When the
 *   slope is unknown the trend falls back to FALLING_FAST 0.85 /
 *   STEADY 0.5 / RISING_FAST 0.15. UNAVAILABLE contributes nothing.
 * - **Rut** ([rutScore]): from a supplied [RutPhase] — RUT_PEAK 1.0,
 *   PRE_RUT 0.7, POST_RUT 0.5. Only species whose [HuntSpecies.rutApplies]
 *   is true carry a rut component; OUT_OF_SEASON / NOT_APPLICABLE
 *   contributes nothing. There is no rut-phase provider on-device yet —
 *   the caller supplies the phase (a county rut calendar is follow-up,
 *   cf. HuntWise RutCast, pattern 12C).
 *
 * ## Fusion
 *
 * Weighted mean of the components that are present, with weights
 * WIND 0.25 / MOON 0.15 / PRESSURE 0.25 / RUT 0.35 (rut heaviest, so a
 * peak rut lifts a poor-wind day — "breeding activity can override
 * almost everything"). A missing component drops out and the remaining
 * weights renormalize, so a score is always honest about what fed it
 * (see [HuntCastResult.missingInputs]). With no usable input at all the
 * percent is null and the band is UNKNOWN — never a fabricated number.
 * Percent is the weighted mean × 100, rounded to the nearest integer.
 *
 * ## Per-species, per-day / per-hour
 *
 * Call [score] once per species per hour with that hour's inputs (the
 * hour's wind observation/forecast, the day's solunar result, the
 * current pressure trend, the date's rut phase). This file holds no
 * forecast fetch and no clock: HuntWise's data is server-side, and
 * HuntingDog has no weather-forecast feed yet — the server-data
 * question is follow-up. The on-device inputs come from
 * [FieldSensorRepository.telemetry] via [FieldTelemetry.toHuntCastInput].
 *
 * Pure scorer: no Android, Room, or sensor APIs. NOT wired into the UI
 * or notifications — MapScreen display, the "how the score works"
 * explainer sheet, and rating-threshold alerts (pattern 12I) are
 * follow-up work. No Room migration: nothing is persisted.
 */
enum class HuntSpecies(
    /** Display name used in the coach mark ("whitetail deer", "turkey", …). */
    val displayName: String,
    /** Whether a rut phase can move this species' score. */
    val rutApplies: Boolean
) {
    WHITETAIL("whitetail deer", true),
    TURKEY("turkey", false),
    WATERFOWL("waterfowl", false),
    BIG_GAME("big game", false),
    OTHER("other", false)
}

enum class RutPhase {
    PRE_RUT,
    RUT_PEAK,
    POST_RUT,
    OUT_OF_SEASON,
    NOT_APPLICABLE
}

enum class HuntCastBand { EXCELLENT, GOOD, FAIR, POOR, UNKNOWN }

/** One named input's contribution to a [HuntCastResult]. */
data class HuntCastComponent(
    val name: String,
    /** Component score in [0, 1]. */
    val score: Double,
    /** Effective weight after renormalizing over the present components. */
    val weight: Double,
    /** Short qualitative note ("favourable", "workable", "poor", …). */
    val note: String
)

data class HuntCastResult(
    val species: HuntSpecies,
    /** Fused score in [0, 100]; null when no input was usable (see [band]). */
    val percent: Int?,
    val band: HuntCastBand,
    val components: List<HuntCastComponent>,
    /** Names of the four inputs that contributed nothing ("Wind", "Moon", …). */
    val missingInputs: List<String>,
    /** Coach-mark headline, e.g. "73% is the chance whitetail deer are moving right now". */
    val coachMark: String,
    /** One line per input, present or missing, explaining the score. */
    val explainerLines: List<String>
)

/**
 * The four named inputs as 0–1 component scores. Any component may be
 * null (unknown / not applicable); [HuntCast.score] renormalizes over
 * the ones that are present. Build one with [HuntCast.inputFrom] or
 * [FieldTelemetry.toHuntCastInput] instead of hand-filling scores.
 */
data class HuntCastInput(
    val species: HuntSpecies,
    val wind: Double? = null,
    val moon: Double? = null,
    val pressure: Double? = null,
    val rut: Double? = null,
    /** Rut phase behind [rut], for the explainer; null when rut is absent. */
    val rutPhase: RutPhase? = null
)

object HuntCast {

    const val WIND_WEIGHT = 0.25
    const val MOON_WEIGHT = 0.15
    const val PRESSURE_WEIGHT = 0.25
    const val RUT_WEIGHT = 0.35

    /** Pressure slope (hPa/hour) that saturates the pressure component. */
    const val PRESSURE_SATURATION_HPA_PER_HOUR = 2.0

    /** Coach-mark headline shape: "%d%% is the chance %s are moving right now". */
    fun coachMark(percent: Int, species: HuntSpecies): String =
        "$percent% is the chance ${species.displayName} are moving right now"

    /** One-line "how the score works" shape for the explainer sheet. */
    const val HOW_IT_WORKS =
        "One number from wind, moon, pressure and rut — per species, per day and per hour. Higher is better."

    /**
     * Wind component from a [WindObservation] and the stand's approach
     * bearing. Null when there is no observation. With a bearing this is
     * [WindCast.score] (direction × speed); without one it is
     * [WindCast.speedFactor] alone.
     */
    fun windScore(observation: WindObservation?, approachBearingDeg: Double?): Double? {
        if (observation == null) return null
        return if (approachBearingDeg != null) {
            WindCast.score(observation.windFromDeg, approachBearingDeg, observation.speedMps)
        } else {
            WindCast.speedFactor(observation.speedMps)
        }
    }

    /** Moon component from a solunar result: full moon 1.0, new moon 0.5. */
    fun moonScore(solunar: SolunarResult?): Double? =
        solunar?.let { (0.5 + 0.5 * it.illuminationPct).coerceIn(0.0, 1.0) }

    /** Moon component from raw illumination in [0, 1] (for forecast use). */
    fun moonScore(illuminationPct: Double): Double {
        require(illuminationPct in 0.0..1.0) { "illuminationPct must be in [0, 1]" }
        return 0.5 + 0.5 * illuminationPct
    }

    /**
     * Pressure component from a [PressureAnalysis]. Null when the trend
     * is UNAVAILABLE. Slope-driven when [PressureAnalysis.hPaPerHour]
     * is known, trend-fallback otherwise.
     */
    fun pressureScore(analysis: PressureAnalysis?): Double? {
        if (analysis == null || analysis.trend == PressureTrend.UNAVAILABLE) return null
        val slope = analysis.hPaPerHour
        if (slope != null) {
            return (0.5 - slope * 0.25).coerceIn(0.0, 1.0)
        }
        return when (analysis.trend) {
            PressureTrend.FALLING_FAST -> 0.85
            PressureTrend.STEADY -> 0.5
            PressureTrend.RISING_FAST -> 0.15
            PressureTrend.UNAVAILABLE -> null
        }
    }

    /** Rut component for a species + phase. Null when rut does not apply. */
    fun rutScore(phase: RutPhase?, species: HuntSpecies): Double? {
        if (!species.rutApplies) return null
        return when (phase) {
            RutPhase.RUT_PEAK -> 1.0
            RutPhase.PRE_RUT -> 0.7
            RutPhase.POST_RUT -> 0.5
            RutPhase.OUT_OF_SEASON, RutPhase.NOT_APPLICABLE, null -> null
        }
    }

    /**
     * Build an input from the raw on-device pieces. Wind needs an
     * observation (null when none); moon needs the day's solunar result;
     * pressure needs the current analysis; rut needs the date's phase
     * (null when unknown — the caller owns the rut calendar).
     */
    fun inputFrom(
        species: HuntSpecies,
        windObservation: WindObservation?,
        approachBearingDeg: Double?,
        solunar: SolunarResult?,
        pressure: PressureAnalysis?,
        rutPhase: RutPhase?
    ): HuntCastInput = HuntCastInput(
        species = species,
        wind = windScore(windObservation, approachBearingDeg),
        moon = moonScore(solunar),
        pressure = pressureScore(pressure),
        rut = rutScore(rutPhase, species),
        rutPhase = if (rutScore(rutPhase, species) != null) rutPhase else null
    )

    fun bandFor(percent: Int?): HuntCastBand = when {
        percent == null -> HuntCastBand.UNKNOWN
        percent >= 80 -> HuntCastBand.EXCELLENT
        percent >= 60 -> HuntCastBand.GOOD
        percent >= 40 -> HuntCastBand.FAIR
        else -> HuntCastBand.POOR
    }

    private fun qualitative(score: Double): String = when {
        score >= 0.75 -> "favourable"
        score >= 0.5 -> "workable"
        score >= 0.25 -> "poor"
        else -> "unfavourable"
    }

    fun score(input: HuntCastInput): HuntCastResult {
        val candidates = listOf(
            Triple("Wind", input.wind, WIND_WEIGHT),
            Triple("Moon", input.moon, MOON_WEIGHT),
            Triple("Pressure", input.pressure, PRESSURE_WEIGHT),
            Triple("Rut", input.rut, RUT_WEIGHT)
        )
        for ((name, value, _) in candidates) {
            require(value == null || value in 0.0..1.0) { "$name component must be in [0, 1]" }
        }
        val present = candidates.filter { it.second != null }
        val missing = candidates.filter { it.second == null }.map { it.first }
        if (present.isEmpty()) {
            return HuntCastResult(
                species = input.species,
                percent = null,
                band = HuntCastBand.UNKNOWN,
                components = emptyList(),
                missingInputs = missing,
                coachMark = "Not enough data to score ${input.species.displayName} movement yet",
                explainerLines = missing.map { "$it: no data — scored without it" }
            )
        }
        val totalWeight = present.sumOf { it.third }
        val components = present.map { (name, value, weight) ->
            val componentScore = value!!
            HuntCastComponent(name, componentScore, weight / totalWeight, qualitative(componentScore))
        }
        val fused = components.sumOf { it.score * it.weight }
        val percent = (fused * 100).roundToInt().coerceIn(0, 100)
        val lines = components.map {
            "${it.name}: ${(it.score * 100).roundToInt()}% — ${it.note}"
        } + missing.map { "$it: no data — scored without it" }
        return HuntCastResult(
            species = input.species,
            percent = percent,
            band = bandFor(percent),
            components = components,
            missingInputs = missing,
            coachMark = coachMark(percent, input.species),
            explainerLines = lines
        )
    }
}

/**
 * Repository wiring point: build a [HuntCastInput] from the live
 * [FieldTelemetry] the repository already publishes (pressure trend +
 * solunar for the current fix) plus the two pieces telemetry does not
 * carry — a wind component score (from [HuntCast.windScore] over a
 * [WindObservation]) and the date's [RutPhase]. A future collector can
 * map `telemetry` through this and [HuntCast.score] to publish a live
 * per-species score; no UI or notification is wired yet.
 */
fun FieldTelemetry.toHuntCastInput(
    species: HuntSpecies,
    wind: Double?,
    rutPhase: RutPhase?
): HuntCastInput {
    val rut = HuntCast.rutScore(rutPhase, species)
    return HuntCastInput(
        species = species,
        wind = wind,
        moon = HuntCast.moonScore(solunar),
        pressure = HuntCast.pressureScore(pressure),
        rut = rut,
        rutPhase = if (rut != null) rutPhase else null
    )
}
