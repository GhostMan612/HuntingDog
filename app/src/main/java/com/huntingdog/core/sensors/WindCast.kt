// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.core.map.GeoCoordinate
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * WindCast — per-pin wind ranking (REA auto-copy C7).
 *
 * Fresh HuntingDog reimplementation from the *described behavior* of
 * HuntWise WindCast (Play listing copy only: it "tracks wind speed and
 * direction at each of the user's tree stands and pinpoints the best spot
 * to hunt each time you head to the woods"). HuntWise is proprietary and
 * its APK was unobtainable, so no HuntWise code was read, decompiled, or
 * reconstructed — the scoring rule below is HuntingDog's own design, built
 * from the one-sentence behavior plus standard scent/wind hunting logic.
 * See `~/workspace/huntingdog/rea/pass2-workers/huntwise-decomp.md` and
 * the HuntWise row of `rea-pass-2-2026-12-07.md`.
 *
 * Pure scorer: no Android, Room, or sensor APIs. It takes saved stands
 * (pins) plus local wind observations and ranks which stand to hunt now,
 * best wind first. NOT wired into the UI or the sensor pipeline — the
 * wiring point is follow-up work (see the PR body): a
 * [FieldSensorRepository] adapter supplies [WindObservation]s and
 * `MapScreen` shows the ranking.
 *
 * ## Scoring rule (explicit)
 *
 * A stand is favorable when the wind blows **from the stand toward the
 * expected game-approach area** — i.e. the stand sits *downwind* of the
 * game, so the hunter's scent is carried away from where game approaches.
 * Each stand carries [WindCastStand.approachBearingDeg]: the bearing from
 * the stand toward the area game is expected to approach from (a wiring
 * adapter can map `VaultPin.facingBearingDeg` onto it).
 *
 * - Direction: `windTowardDeg = (windFromDeg + 180) % 360`. Let `d` be the
 *   smallest angle between `windTowardDeg` and `approachBearingDeg`.
 *   `directionScore = (cos(d) + 1) / 2`, so 1.0 when the wind blows
 *   exactly from stand to approach area, 0.5 for a crosswind, 0.0 when it
 *   blows straight from the approach area onto the stand.
 * - Speed: scent only carries if there is wind, and a gale ruins the
 *   hunt. `speedFactor` is 0 below [WindCastConfig.calmSpeedMps], ramps
 *   linearly to 1.0 at [WindCastConfig.idealMinSpeedMps], stays 1.0
 *   through [WindCastConfig.idealMaxSpeedMps], then tapers linearly to 0
 *   at [WindCastConfig.galeSpeedMps] and above.
 * - `score = directionScore * speedFactor` (multiplicative: calm air or
 *   a gale scores ~0 whatever the direction, because the direction
 *   carries no scent then). Scores live in [0, 1].
 *
 * Each stand is scored against its **nearest fresh** wind observation
 * (haversine distance, within
 * [WindCastConfig.maxObservationDistanceMeters] and no older than
 * [WindCastConfig.staleAfterMs]); a stand with no usable observation, or
 * no known approach bearing, is unscored and ranks last with a
 * [WindCastReason] saying why. Ranking is scored stands first by score
 * descending, ties broken by nearer observation then stand id, so the
 * order is fully deterministic.
 */
data class WindCastStand(
    val id: String,
    val title: String,
    val lat: Double,
    val lon: Double,
    /** Bearing from this stand toward the expected game-approach area, degrees clockwise from north; null when unknown. */
    val approachBearingDeg: Double? = null
)

data class WindObservation(
    val lat: Double,
    val lon: Double,
    /** Direction the wind blows FROM, degrees clockwise from north. */
    val windFromDeg: Double,
    /** Wind speed in metres per second. */
    val speedMps: Double,
    val observedAtUtcMs: Long
)

enum class WindCastReason {
    FAVORABLE,
    MARGINAL,
    UNFAVORABLE,
    NO_WIND_DATA,
    STALE_WIND_DATA,
    NO_APPROACH_BEARING
}

data class RankedStand(
    val stand: WindCastStand,
    /** Score in [0, 1]; null when the stand could not be scored (see [reason]). */
    val score: Double?,
    val windFromDeg: Double?,
    val windSpeedMps: Double?,
    val observationDistanceMeters: Double?,
    val reason: WindCastReason
)

data class WindCastConfig(
    val maxObservationDistanceMeters: Double = 50_000.0,
    val staleAfterMs: Long = 3 * 60 * 60 * 1000L,
    val calmSpeedMps: Double = 0.5,
    val idealMinSpeedMps: Double = 2.0,
    val idealMaxSpeedMps: Double = 8.0,
    val galeSpeedMps: Double = 15.0
) {
    init {
        require(maxObservationDistanceMeters.isFinite() && maxObservationDistanceMeters > 0) {
            "maxObservationDistanceMeters must be finite and > 0"
        }
        require(staleAfterMs > 0) { "staleAfterMs must be > 0" }
        require(calmSpeedMps.isFinite() && calmSpeedMps >= 0) { "calmSpeedMps must be finite and >= 0" }
        require(idealMinSpeedMps.isFinite() && idealMinSpeedMps > calmSpeedMps) {
            "idealMinSpeedMps must be finite and > calmSpeedMps"
        }
        require(idealMaxSpeedMps.isFinite() && idealMaxSpeedMps >= idealMinSpeedMps) {
            "idealMaxSpeedMps must be finite and >= idealMinSpeedMps"
        }
        require(galeSpeedMps.isFinite() && galeSpeedMps > idealMaxSpeedMps) {
            "galeSpeedMps must be finite and > idealMaxSpeedMps"
        }
    }
}

object WindCast {

    /** Normalizes any finite bearing into [0, 360). */
    fun normalizeDeg(deg: Double): Double {
        require(deg.isFinite()) { "Bearing must be finite" }
        return ((deg % 360.0) + 360.0) % 360.0
    }

    /**
     * Direction component of the score, in [0, 1]. 1.0 when the wind blows
     * exactly from the stand toward [approachBearingDeg], 0.5 for a
     * crosswind, 0.0 when it blows straight from the approach area onto
     * the stand.
     */
    fun directionScore(windFromDeg: Double, approachBearingDeg: Double): Double {
        val windTowardDeg = normalizeDeg(windFromDeg + 180.0)
        val approach = normalizeDeg(approachBearingDeg)
        val diff = abs(windTowardDeg - approach).let { if (it > 180.0) 360.0 - it else it }
        return ((cos(Math.toRadians(diff)) + 1.0) / 2.0).coerceIn(0.0, 1.0)
    }

    /**
     * Speed component of the score, in [0, 1]. 0 in calm air, ramping to
     * 1.0 across the ideal band, tapering back to 0 at gale force.
     */
    fun speedFactor(speedMps: Double, config: WindCastConfig = WindCastConfig()): Double {
        require(speedMps.isFinite() && speedMps >= 0.0) { "Wind speed must be finite and >= 0" }
        return when {
            speedMps < config.calmSpeedMps -> 0.0
            speedMps < config.idealMinSpeedMps ->
                (speedMps - config.calmSpeedMps) / (config.idealMinSpeedMps - config.calmSpeedMps)
            speedMps <= config.idealMaxSpeedMps -> 1.0
            speedMps < config.galeSpeedMps ->
                (config.galeSpeedMps - speedMps) / (config.galeSpeedMps - config.idealMaxSpeedMps)
            else -> 0.0
        }.coerceIn(0.0, 1.0)
    }

    /** Full per-stand score in [0, 1]: direction × speed. */
    fun score(
        windFromDeg: Double,
        approachBearingDeg: Double,
        speedMps: Double,
        config: WindCastConfig = WindCastConfig()
    ): Double = directionScore(windFromDeg, approachBearingDeg) * speedFactor(speedMps, config)

    /**
     * The nearest observation to [stand] that is fresh at [nowUtcMs] and
     * within [WindCastConfig.maxObservationDistanceMeters], or null.
     * Observations dated in the future are never usable.
     */
    fun nearestObservation(
        stand: WindCastStand,
        observations: List<WindObservation>,
        nowUtcMs: Long,
        config: WindCastConfig = WindCastConfig()
    ): WindObservation? {
        GeoCoordinate(stand.lat, stand.lon)
        return observations
            .filter { it.observedAtUtcMs <= nowUtcMs && nowUtcMs - it.observedAtUtcMs <= config.staleAfterMs }
            .mapNotNull { observation ->
                GeoCoordinate(observation.lat, observation.lon)
                require(observation.windFromDeg.isFinite()) { "Wind direction must be finite" }
                require(observation.speedMps.isFinite() && observation.speedMps >= 0.0) {
                    "Wind speed must be finite and >= 0"
                }
                val distance = haversineMeters(stand.lat, stand.lon, observation.lat, observation.lon)
                if (distance <= config.maxObservationDistanceMeters) observation to distance else null
            }
            .minByOrNull { it.second }
            ?.first
    }

    /**
     * Ranks [stands] best wind first. Scored stands come first (score
     * descending, ties by nearer observation then stand id); unscored
     * stands follow in input order with the reason they could not be
     * scored.
     */
    fun rank(
        stands: List<WindCastStand>,
        observations: List<WindObservation>,
        nowUtcMs: Long,
        config: WindCastConfig = WindCastConfig()
    ): List<RankedStand> {
        val ranked = stands.mapIndexed { index, stand ->
            require(stand.id.isNotBlank()) { "Stand id is required" }
            GeoCoordinate(stand.lat, stand.lon)
            val approach = stand.approachBearingDeg
            if (approach == null) {
                return@mapIndexed index to RankedStand(stand, null, null, null, null, WindCastReason.NO_APPROACH_BEARING)
            }
            require(approach.isFinite()) { "Approach bearing must be finite" }
            val observation = nearestObservation(stand, observations, nowUtcMs, config)
            if (observation == null) {
                val anyInRange = observations.any { obs ->
                    GeoCoordinate(obs.lat, obs.lon)
                    haversineMeters(stand.lat, stand.lon, obs.lat, obs.lon) <= config.maxObservationDistanceMeters
                }
                val reason = if (anyInRange) WindCastReason.STALE_WIND_DATA else WindCastReason.NO_WIND_DATA
                return@mapIndexed index to RankedStand(stand, null, null, null, null, reason)
            }
            val distance = haversineMeters(stand.lat, stand.lon, observation.lat, observation.lon)
            val value = score(observation.windFromDeg, approach, observation.speedMps, config)
            val reason = when {
                value >= 0.66 -> WindCastReason.FAVORABLE
                value >= 0.33 -> WindCastReason.MARGINAL
                else -> WindCastReason.UNFAVORABLE
            }
            index to RankedStand(stand, value, normalizeDeg(observation.windFromDeg), observation.speedMps, distance, reason)
        }
        // Scored stands first; unscored keep input order (their index).
        return ranked.sortedWith(
            compareByDescending<Pair<Int, RankedStand>> { it.second.score != null }
                .thenByDescending { it.second.score ?: Double.NEGATIVE_INFINITY }
                .thenBy { it.second.observationDistanceMeters ?: Double.POSITIVE_INFINITY }
                // Id breaks ties only among scored stands; unscored stands
                // keep input order via the index key below.
                .thenBy { if (it.second.score != null) it.second.stand.id else "" }
                .thenBy { it.first }
        ).map { it.second }
    }

    private fun haversineMeters(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Double {
        val earthRadiusMeters = 6_371_000.0
        val dLat = Math.toRadians(toLat - fromLat)
        val dLon = Math.toRadians(toLon - fromLon)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(fromLat)) * cos(Math.toRadians(toLat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * earthRadiusMeters * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}
