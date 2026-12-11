// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// REA auto-copy, Gaia GPS pattern 7D (ideas-only — see docs/rea/gaia-routing-packs.md):
// the shipped routing config as the routing contract. Gaia GPS 2025.5 ships
// a full Valhalla config (assets/valhalla.json) — tile cache, snap
// tolerances, map-matching parameters, per-mode service limits — in one JSON
// file. This is the same shape with HuntingDog's own field names and no
// Valhalla dependency: one shipped JSON file (app/src/main/assets/
// routing-config.json) that a future routing engine must satisfy, parsed and
// range-checked here. `engine` stays null until an engine is evaluated and
// selected; the config is a contract, not a Valhalla config.

package com.huntingdog.core.map

import java.io.InputStream
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Routing modes with per-mode service limits. Serial names are the JSON keys. */
@Serializable
enum class RoutingMode {
    @SerialName("auto") AUTO,
    @SerialName("bicycle") BICYCLE,
    @SerialName("pedestrian") PEDESTRIAN,
    @SerialName("multimodal") MULTIMODAL,
    @SerialName("truck") TRUCK,
    @SerialName("transit") TRANSIT,
}

/** Per-mode limits: how far, how many stops, how many alternates a route may use. */
@Serializable
data class RoutingModeLimits(
    val maxDistanceMeters: Long = 500_000L,
    val maxLocations: Int = 20,
    val maxAlternates: Int = 2,
)

/** Isochrone (reachability-area) limits. */
@Serializable
data class IsochroneLimits(
    val maxContours: Int = 4,
    val maxTimeMinutes: Int = 120,
)

/** Snap-to-trail tolerances: how far a GPS fix may be pulled onto the network. */
@Serializable
data class SnappingParams(
    val nodeSnapToleranceMeters: Double = 5.0,
    val radiusMeters: Double = 50.0,
    val searchCutoffMeters: Double = 35_000.0,
)

/**
 * Map-matching parameters: how raw GPS traces are fitted to the route
 * network. The per-mode turn penalties say how strongly the matcher avoids
 * turns for each mode.
 */
@Serializable
data class MapMatchingParams(
    val sigmaZ: Double = 4.07,
    val gpsAccuracyMeters: Double = 4.07,
    val beta: Double = 3.0,
    val breakageDistanceMeters: Double = 2_000.0,
    val interpolationDistanceMeters: Double = 10.0,
    val searchRadiusMeters: Double = 40.0,
    val extendedSearchRadiusMeters: Double = 100.0,
    val turnPenaltyFactor: Map<RoutingMode, Int> = mapOf(
        RoutingMode.AUTO to 200,
        RoutingMode.PEDESTRIAN to 100,
        RoutingMode.BICYCLE to 140,
        RoutingMode.MULTIMODAL to 70,
    ),
)

/**
 * The shipped routing contract. Parsed from `assets/routing-config.json`;
 * [DEFAULT] is the same contract as code defaults, used when the shipped
 * file is missing or unparsable so routing configuration can never crash
 * the app — it can only fall back to the shipped values.
 *
 * Validation is strict on purpose: a shipped file that omits a mode, names
 * an unknown mode, or carries an out-of-range value fails loudly at load
 * time instead of silently routing with half a contract.
 */
@Serializable
data class RoutingConfig(
    val schemaVersion: Int = 1,
    /**
     * Routing engine this config was tuned for. Null until an engine is
     * evaluated and selected — no engine is bundled with this slice, and
     * nothing here may assume Valhalla or any other engine.
     */
    val engine: String? = null,
    val tileCacheBytes: Long = 1_000_000_000L,
    val snapping: SnappingParams = SnappingParams(),
    val mapMatching: MapMatchingParams = MapMatchingParams(),
    val serviceLimits: Map<RoutingMode, RoutingModeLimits> = defaultRoutingServiceLimits(),
    val isochrone: IsochroneLimits = IsochroneLimits(),
) {
    /** Limits for [mode], or null when the mode has no entry (never for a validated config). */
    fun limitFor(mode: RoutingMode): RoutingModeLimits? = serviceLimits[mode]

    /** Range-checks every field; returns this config so parsing can chain. */
    fun validated(): RoutingConfig {
        require(schemaVersion == 1) { "Unsupported routing-config schemaVersion $schemaVersion" }
        require(engine == null || engine.isNotBlank()) { "engine must be null or a non-blank name" }
        require(tileCacheBytes in 1_000_000L..16L * 1024 * 1024 * 1024) {
            "tileCacheBytes out of range: $tileCacheBytes"
        }
        require(snapping.nodeSnapToleranceMeters in 0.1..100.0) { "nodeSnapToleranceMeters out of range" }
        require(snapping.radiusMeters in 1.0..1_000.0) { "radiusMeters out of range" }
        require(snapping.searchCutoffMeters in 100.0..1_000_000.0) { "searchCutoffMeters out of range" }
        require(snapping.searchCutoffMeters >= snapping.radiusMeters) {
            "searchCutoffMeters must be >= radiusMeters"
        }
        require(mapMatching.sigmaZ in 0.1..100.0) { "sigmaZ out of range" }
        require(mapMatching.gpsAccuracyMeters in 0.1..100.0) { "gpsAccuracyMeters out of range" }
        require(mapMatching.beta in 0.1..100.0) { "beta out of range" }
        require(mapMatching.breakageDistanceMeters in 10.0..100_000.0) { "breakageDistanceMeters out of range" }
        require(mapMatching.interpolationDistanceMeters in 0.0..1_000.0) {
            "interpolationDistanceMeters out of range"
        }
        require(mapMatching.searchRadiusMeters in 1.0..1_000.0) { "searchRadiusMeters out of range" }
        require(
            mapMatching.extendedSearchRadiusMeters in mapMatching.searchRadiusMeters..10_000.0,
        ) { "extendedSearchRadiusMeters must be >= searchRadiusMeters" }
        require(mapMatching.turnPenaltyFactor.keys == TURN_PENALTY_MODES) {
            "turnPenaltyFactor must cover exactly $TURN_PENALTY_MODES"
        }
        require(mapMatching.turnPenaltyFactor.values.all { it in 0..10_000 }) {
            "turnPenaltyFactor values out of range"
        }
        require(serviceLimits.keys == RoutingMode.entries.toSet()) {
            "serviceLimits must cover every RoutingMode, missing: " +
                (RoutingMode.entries.toSet() - serviceLimits.keys)
        }
        serviceLimits.forEach { (mode, limits) ->
            require(limits.maxDistanceMeters in 1_000L..10_000_000L) {
                "maxDistanceMeters out of range for $mode"
            }
            require(limits.maxLocations in 1..100) { "maxLocations out of range for $mode" }
            require(limits.maxAlternates in 0..10) { "maxAlternates out of range for $mode" }
        }
        require(isochrone.maxContours in 1..10) { "maxContours out of range" }
        require(isochrone.maxTimeMinutes in 1..600) { "maxTimeMinutes out of range" }
        return this
    }

    companion object {
        private val TURN_PENALTY_MODES = setOf(
            RoutingMode.AUTO, RoutingMode.PEDESTRIAN, RoutingMode.BICYCLE, RoutingMode.MULTIMODAL,
        )

        /** The shipped contract as code defaults; used when the asset cannot be read. */
        val DEFAULT: RoutingConfig = RoutingConfig().validated()

        /** Parses and validates a routing-config JSON document. */
        fun parse(json: String): RoutingConfig = Json.decodeFromString<RoutingConfig>(json).validated()

        /** Loads the shipped config from an opened asset stream (e.g. `assets.open(...)`). */
        fun load(input: InputStream): RoutingConfig =
            parse(input.readBytes().toString(Charsets.UTF_8))

        /**
         * Loads the shipped config, falling back to [DEFAULT] when the asset
         * is missing or unparsable. The fallback is the shipped values, not
         * a degraded config — only the file's presence differs.
         */
        fun loadOrDefault(input: () -> InputStream): RoutingConfig =
            runCatching { load(input()) }.getOrElse { DEFAULT }
    }
}

/** Default per-mode limits. Values sit inside the ranges observed in Gaia's shipped config. */
fun defaultRoutingServiceLimits(): Map<RoutingMode, RoutingModeLimits> = mapOf(
    RoutingMode.AUTO to RoutingModeLimits(maxDistanceMeters = 5_000_000L, maxLocations = 50, maxAlternates = 2),
    RoutingMode.BICYCLE to RoutingModeLimits(maxDistanceMeters = 1_000_000L, maxLocations = 30, maxAlternates = 2),
    RoutingMode.PEDESTRIAN to RoutingModeLimits(maxDistanceMeters = 500_000L, maxLocations = 20, maxAlternates = 2),
    RoutingMode.MULTIMODAL to RoutingModeLimits(maxDistanceMeters = 2_000_000L, maxLocations = 50, maxAlternates = 2),
    RoutingMode.TRUCK to RoutingModeLimits(maxDistanceMeters = 5_000_000L, maxLocations = 20, maxAlternates = 2),
    RoutingMode.TRANSIT to RoutingModeLimits(maxDistanceMeters = 2_000_000L, maxLocations = 50, maxAlternates = 2),
)
