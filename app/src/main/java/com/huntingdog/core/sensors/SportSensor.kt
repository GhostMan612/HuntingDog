// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge

/**
 * Minimal sport-sensor abstraction (REA wave 2, item 12 — Locus Map 9B, ideas-only).
 *
 * Behavioral spec only: Locus Map 4.37.1 treats sport sensors as a first-class
 * subsystem with a category registry (heart-rate monitor, bike speed/cadence,
 * power meter, bike radar) and named device types behind it. This file is a
 * fresh Kotlin reimplementation of that *shape* — no Locus code was read,
 * decompiled, or reconstructed.
 *
 * What this slice is: one [SportSensorReading] value model, one
 * [SportSensorSource] interface every sensor source implements, and a
 * [SportSensorRegistry] that holds sources and merges their readings. It fits
 * the existing package: [FieldSensorRepository] keeps owning the built-in
 * sensors (barometer, GNSS, heading); this covers the *external* sport
 * sensors Locus adds on top.
 *
 * Explicitly NOT in this slice (follow-up): the ANT+ Dynastream SDK path, any
 * BLE GATT client (heart-rate / cycling-speed-and-cadence / cycling-power
 * services), Polar / Zephyr device specifics, bike-radar vehicle detection
 * wiring, survey-GNSS tilt compensation, and the disconnect notification.
 * Those need real hardware and a device gate before merge.
 */
enum class SportSensorCategory {
    /** Heart-rate monitor (BLE HR service, ANT+ HRM, Polar / Zephyr class). */
    HEART_RATE,
    /** Bike speed and/or cadence sensor. */
    SPEED_CADENCE,
    /** Bike power meter. */
    POWER,
    /** Bike radar (vehicle detection, e.g. Garmin Varia class). */
    RADAR,
}

/**
 * One reading from a sport sensor. Values are validated on construction and
 * fail closed: a reading outside its plausible range cannot be built, so a
 * corrupt sensor value can never reach the coach or a track.
 *
 * [atMs] is milliseconds since the source started emitting (relative clock,
 * not wall time) — sources do not need a wall clock to be testable.
 */
sealed interface SportSensorReading {
    val category: SportSensorCategory
    val atMs: Long

    data class HeartRate(val bpm: Int, override val atMs: Long) : SportSensorReading {
        override val category: SportSensorCategory = SportSensorCategory.HEART_RATE
        init {
            require(bpm in 20..250) { "Heart rate out of range: $bpm bpm" }
            require(atMs >= 0) { "Negative timestamp: $atMs" }
        }
    }

    data class Cadence(val rpm: Double, override val atMs: Long) : SportSensorReading {
        override val category: SportSensorCategory = SportSensorCategory.SPEED_CADENCE
        init {
            require(rpm.isFinite() && rpm in 0.0..300.0) { "Cadence out of range: $rpm rpm" }
            require(atMs >= 0) { "Negative timestamp: $atMs" }
        }
    }

    data class Speed(val speedMps: Double, override val atMs: Long) : SportSensorReading {
        override val category: SportSensorCategory = SportSensorCategory.SPEED_CADENCE
        init {
            require(speedMps.isFinite() && speedMps in 0.0..40.0) { "Speed out of range: $speedMps m/s" }
            require(atMs >= 0) { "Negative timestamp: $atMs" }
        }
    }

    data class Power(val watts: Int, override val atMs: Long) : SportSensorReading {
        override val category: SportSensorCategory = SportSensorCategory.POWER
        init {
            require(watts in 0..4000) { "Power out of range: $watts W" }
            require(atMs >= 0) { "Negative timestamp: $atMs" }
        }
    }

    data class RadarVehicle(
        val distanceMeters: Double,
        val approaching: Boolean,
        override val atMs: Long,
    ) : SportSensorReading {
        override val category: SportSensorCategory = SportSensorCategory.RADAR
        init {
            require(distanceMeters.isFinite() && distanceMeters in 0.0..500.0) {
                "Radar distance out of range: $distanceMeters m"
            }
            require(atMs >= 0) { "Negative timestamp: $atMs" }
        }
    }
}

/**
 * One connected sport sensor. Transport-agnostic on purpose: a BLE GATT
 * client, an ANT+ plugin source, and the simulated source all implement this
 * same interface, so the coach and the dashboard never learn which radio a
 * reading came from.
 */
interface SportSensorSource {
    /** Stable id, unique inside a [SportSensorRegistry] (e.g. a BLE address). */
    val id: String
    val category: SportSensorCategory
    /** Human-readable device name shown in the sensor list. */
    val deviceName: String
    /** True while the source believes it is connected to its device. */
    val connected: StateFlow<Boolean>
    /** Cold flow of readings; collecting starts delivery, cancelling stops it. */
    fun readings(): Flow<SportSensorReading>
    fun start()
    fun stop()
}

/**
 * Holds the connected sport sensors and merges their readings into one flow.
 * Registration is id-keyed: registering a source with an id that already
 * exists replaces it (a reconnect replaces the stale source, it does not
 * duplicate it).
 */
class SportSensorRegistry {
    private val sources = LinkedHashMap<String, SportSensorSource>()

    fun register(source: SportSensorSource) {
        sources[source.id] = source
    }

    /** Returns true when a source with this id was present. */
    fun unregister(id: String): Boolean = sources.remove(id) != null

    fun sources(): List<SportSensorSource> = sources.values.toList()

    fun sourcesFor(category: SportSensorCategory): List<SportSensorSource> =
        sources.values.filter { it.category == category }

    fun sourceById(id: String): SportSensorSource? = sources[id]

    /**
     * Merged readings from every registered source, in arrival order. Empty
     * when nothing is registered — never null, never an error.
     */
    fun readings(): Flow<SportSensorReading> {
        val flows = sources.values.map { it.readings() }
        return if (flows.isEmpty()) flowOf() else merge(*flows.toTypedArray())
    }
}
