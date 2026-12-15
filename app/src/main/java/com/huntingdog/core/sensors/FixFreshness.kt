// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

/**
 * Where a coordinate came from. Pin entry shows this next to the fields so a
 * remembered or last-known point is never presented as a live GPS fix
 * (field audit HD-01).
 */
enum class FixSource {
    /** Live GNSS fix from [FieldSensorRepository]. */
    GNSS,
    /** Android last-known location - may be hours old. */
    LAST_KNOWN,
    /** Explicit user choice on the map (long-press). */
    MAP_SELECTION
}

/** What a coordinate is currently good for (field audit HD-02). */
enum class FixState {
    /** Fresh and precise: may seed a pin and a bearing. */
    CURRENT,
    /** Fresh but coarse (or accuracy unknown): may guide, never seeds a precise pin. */
    APPROXIMATE,
    /** Too old, or age unknown: may be shown, must not guide or seed. */
    STALE,
    /** No coordinate at all. */
    ABSENT
}

/** One rule for every consumer: a fix older than this at the moment of use is stale. */
const val MAX_USABLE_FIX_AGE_MS = 120_000L

/** The shared [acceptFix] accuracy cap: a fix worse than this is approximate. */
const val PRECISE_FIX_MAX_ACCURACY_METERS = 25f

/**
 * A location plus the metadata the freshness rule needs. Pure values, so the
 * rule is JVM-testable without android.location.
 */
data class FixReading(
    val latitude: Double?,
    val longitude: Double?,
    val accuracyMeters: Float?,
    val ageMs: Long?,
    val source: FixSource
) {
    val state: FixState = when {
        latitude == null || longitude == null -> FixState.ABSENT
        // Unknown age fails closed: never guide on a fix whose age is unproven.
        ageMs == null || ageMs > MAX_USABLE_FIX_AGE_MS -> FixState.STALE
        accuracyMeters == null || !accuracyMeters.isFinite() ||
            accuracyMeters > PRECISE_FIX_MAX_ACCURACY_METERS -> FixState.APPROXIMATE
        else -> FixState.CURRENT
    }

    /** Guidance and measurement may use CURRENT or APPROXIMATE. */
    val usableForGuidance: Boolean get() = state == FixState.CURRENT || state == FixState.APPROXIMATE

    /** Only a CURRENT fix may seed a precise pin. */
    val usableForPrecisePin: Boolean get() = state == FixState.CURRENT
}
