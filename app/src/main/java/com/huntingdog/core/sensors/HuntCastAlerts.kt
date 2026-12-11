// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * HuntCast alerts — rating-threshold alerts scoped to species + hunt area + dates
 * (REA auto-copy wave 4, item 18).
 *
 * Fresh HuntingDog reimplementation from the *described behavior* of HuntWise
 * 9.3.1 HuntCast alerts (pass-2 report §12 pattern 12I;
 * `~/workspace/huntingdog/rea/pass2-workers/huntwise-decomp.md`): a user
 * creates an alert with a rating threshold ("When rating is above %d%%"), a
 * species, a hunt area, and a start/end date range (validated: end after
 * start, area and species required); alerts are listed with add/edit/delete
 * (delete is confirmed, "This action cannot be undone"); the empty state
 * reads "Setup your first alert and never miss the perfect opportunity
 * again." HuntWise is proprietary — no HuntWise code was read, decompiled,
 * or reconstructed, and no decompiled code appears here. Ideas-only.
 *
 * What this file is: the pure alert model + validation + create/edit/delete
 * repository + the threshold evaluator that decides when an alert fires
 * against a [HuntCastRating] feed. No Android, Room, or notification APIs.
 *
 * What is NOT wired yet (follow-up work, see the PR body):
 * - Persistence: [InMemoryHuntCastAlertRepository] is the wireable slice.
 *   A Room-backed implementation is a Vault v7 migration (main is v6;
 *   `VaultDatabase` version 6, migrations 1→2 … 5→6) plus a schema JSON.
 *   The Room implementation should tombstone on delete like
 *   `VaultDao.deletePin` (Plan D) instead of the hard delete used here.
 * - UI: list / add / edit screens and the delete-confirmation dialog that
 *   shows [HuntCastAlertStrings.DELETE_CONFIRMATION].
 * - Delivery: HuntWise delivers by push (FCM + Braze,
 *   `POST /forecast/notification`). HuntingDog delivery is a local
 *   notification, not push — the publisher that turns a
 *   [HuntCastAlertFired] into a local notification is follow-up.
 * - Rating feed: [HuntCastRatingFeed] is the seam. `FieldSensorRepository`
 *   has no HuntCast rating yet — the fused 0–100% score is wave-4 item 11
 *   (HuntWise 12B); once it lands, its adapter implements this interface.
 *   The evaluator takes ratings as plain values, so it is testable now.
 * - Hunt areas: an alert stores an opaque [HuntCastAlert.huntAreaId] plus
 *   a display-name snapshot. The hunt-area model itself is wave-4 item 14
 *   (HuntWise 12E); this slice does not depend on it.
 */
enum class HuntSpecies(val displayName: String) {
    WHITETAIL("Whitetail"),
    TURKEY("Turkey"),
    WATERFOWL("Waterfowl"),
    BIG_GAME("Big Game"),
    OTHER("Other");
}

/**
 * One validation failure on a [HuntCastAlertDraft]. Messages are the
 * user-facing strings: the species / area / date-range wordings are
 * HuntWise's own strings from the 12I spec, kept verbatim.
 */
enum class HuntCastAlertError(val message: String) {
    THRESHOLD_OUT_OF_RANGE("Rating threshold must be between 1% and 100%"),
    SPECIES_REQUIRED("Select a species before saving"),
    HUNT_AREA_REQUIRED("Pick a hunt area first"),
    START_DATE_REQUIRED("Pick a start date"),
    END_DATE_REQUIRED("Pick an end date"),
    END_NOT_AFTER_START("End date must be after the start date");
}

/**
 * The create/edit form state: every field nullable because the form can be
 * incomplete. [validate] reports every problem at once so the form can show
 * them together; [toAlert] throws on the first problem.
 */
data class HuntCastAlertDraft(
    val ratingThresholdPct: Int? = null,
    val species: HuntSpecies? = null,
    val huntAreaId: String? = null,
    val huntAreaName: String? = null,
    val startEpochDay: Long? = null,
    val endEpochDay: Long? = null
) {
    fun validate(): List<HuntCastAlertError> {
        val errors = mutableListOf<HuntCastAlertError>()
        if (ratingThresholdPct == null || ratingThresholdPct !in 1..100) {
            errors += HuntCastAlertError.THRESHOLD_OUT_OF_RANGE
        }
        if (species == null) errors += HuntCastAlertError.SPECIES_REQUIRED
        if (huntAreaId.isNullOrBlank() || huntAreaName.isNullOrBlank()) {
            errors += HuntCastAlertError.HUNT_AREA_REQUIRED
        }
        if (startEpochDay == null) errors += HuntCastAlertError.START_DATE_REQUIRED
        if (endEpochDay == null) errors += HuntCastAlertError.END_DATE_REQUIRED
        val start = startEpochDay
        val end = endEpochDay
        if (start != null && end != null && end <= start) {
            errors += HuntCastAlertError.END_NOT_AFTER_START
        }
        return errors
    }

    fun isValid(): Boolean = validate().isEmpty()

    /** Builds a stored alert; throws [IllegalArgumentException] on the first validation error. */
    fun toAlert(
        id: String = UUID.randomUUID().toString(),
        nowUtcMs: Long = System.currentTimeMillis()
    ): HuntCastAlert {
        val errors = validate()
        require(errors.isEmpty()) { errors.first().message }
        return HuntCastAlert(
            id = id,
            ratingThresholdPct = ratingThresholdPct!!,
            species = species!!,
            huntAreaId = huntAreaId!!,
            huntAreaName = huntAreaName!!,
            startEpochDay = startEpochDay!!,
            endEpochDay = endEpochDay!!,
            enabled = true,
            createdAtUtcMs = nowUtcMs,
            updatedAtUtcMs = nowUtcMs
        )
    }
}

/**
 * A stored HuntCast alert. Dates are epoch days (`LocalDate.toEpochDay()`):
 * the alert is active for whole days, start through end inclusive. The
 * threshold is a strict "above": a rating equal to it does not fire.
 */
data class HuntCastAlert(
    val id: String,
    val ratingThresholdPct: Int,
    val species: HuntSpecies,
    val huntAreaId: String,
    val huntAreaName: String,
    val startEpochDay: Long,
    val endEpochDay: Long,
    val enabled: Boolean = true,
    val createdAtUtcMs: Long,
    val updatedAtUtcMs: Long
) {
    init {
        require(id.isNotBlank()) { "Alert id is required" }
        require(ratingThresholdPct in 1..100) {
            HuntCastAlertError.THRESHOLD_OUT_OF_RANGE.message
        }
        require(huntAreaId.isNotBlank()) { HuntCastAlertError.HUNT_AREA_REQUIRED.message }
        require(huntAreaName.isNotBlank()) { HuntCastAlertError.HUNT_AREA_REQUIRED.message }
        require(endEpochDay > startEpochDay) { HuntCastAlertError.END_NOT_AFTER_START.message }
        require(createdAtUtcMs >= 0) { "createdAt must not be negative" }
        require(updatedAtUtcMs >= createdAtUtcMs) { "updatedAt must not be before createdAt" }
    }

    /** True when the alert is enabled and [epochDay] falls inside its date range. */
    fun isActiveOn(epochDay: Long): Boolean =
        enabled && epochDay in startEpochDay..endEpochDay

    fun toDraft(): HuntCastAlertDraft = HuntCastAlertDraft(
        ratingThresholdPct = ratingThresholdPct,
        species = species,
        huntAreaId = huntAreaId,
        huntAreaName = huntAreaName,
        startEpochDay = startEpochDay,
        endEpochDay = endEpochDay
    )

    /**
     * Applies an edited [draft], keeping the id and creation time and
     * bumping [updatedAtUtcMs]. Throws [IllegalArgumentException] when the
     * draft is invalid; the enabled flag is preserved (toggling is a
     * separate [copy] by the caller).
     */
    fun withEdits(draft: HuntCastAlertDraft, nowUtcMs: Long): HuntCastAlert {
        val errors = draft.validate()
        require(errors.isEmpty()) { errors.first().message }
        return copy(
            ratingThresholdPct = draft.ratingThresholdPct!!,
            species = draft.species!!,
            huntAreaId = draft.huntAreaId!!,
            huntAreaName = draft.huntAreaName!!,
            startEpochDay = draft.startEpochDay!!,
            endEpochDay = draft.endEpochDay!!,
            updatedAtUtcMs = nowUtcMs
        )
    }
}

/** User-facing copy for the alerts UI, from the 12I spec, kept verbatim. */
object HuntCastAlertStrings {
    /** "When rating is above %d%%" — the threshold line on the alert form. */
    fun thresholdLabel(ratingThresholdPct: Int): String = "When rating is above $ratingThresholdPct%"

    /** Shown on the delete-confirmation dialog before an alert is removed. */
    const val DELETE_CONFIRMATION: String = "This action cannot be undone"

    /** Empty state for the alerts list. */
    const val EMPTY_STATE: String = "Setup your first alert and never miss the perfect opportunity again."
}

/**
 * One HuntCast rating for a species in a hunt area on one day — the input
 * the evaluator compares against an alert's threshold. The 0–100% score
 * itself comes from wave-4 item 11 (HuntWise 12B); this is only its shape.
 */
data class HuntCastRating(
    val species: HuntSpecies,
    val huntAreaId: String,
    val epochDay: Long,
    val ratingPct: Int
) {
    init {
        require(ratingPct in 0..100) { "HuntCast rating must be between 0% and 100%" }
        require(huntAreaId.isNotBlank()) { "Hunt area id is required" }
    }
}

/**
 * The rating feed the evaluator reads. The seam a `FieldSensorRepository`
 * adapter implements once the HuntCast score (wave-4 item 11) exists:
 * one rating per species + hunt area + day, or null when no rating is
 * available for that day (no rating means no alert fires that day).
 */
fun interface HuntCastRatingFeed {
    fun ratingFor(species: HuntSpecies, huntAreaId: String, epochDay: Long): HuntCastRating?
}

/** An alert that fired, with the rating that crossed its threshold. */
data class HuntCastAlertFired(
    val alert: HuntCastAlert,
    val rating: HuntCastRating,
    val firedAtUtcMs: Long
)

/**
 * Pure threshold evaluator: no I/O, no clock beyond the caller-supplied
 * [nowUtcMs] stamp on the result. An alert fires on the earliest day in
 * its range whose rating for its species + area is strictly above its
 * threshold. A disabled alert, a missing rating, a rating at or below the
 * threshold, and a rating outside the date range never fire.
 */
object HuntCastAlertEvaluator {

    fun fires(alert: HuntCastAlert, rating: HuntCastRating): Boolean {
        if (!alert.enabled) return false
        if (rating.species != alert.species) return false
        if (rating.huntAreaId != alert.huntAreaId) return false
        if (rating.epochDay !in alert.startEpochDay..alert.endEpochDay) return false
        return rating.ratingPct > alert.ratingThresholdPct
    }

    fun evaluate(
        alerts: List<HuntCastAlert>,
        ratings: List<HuntCastRating>,
        nowUtcMs: Long
    ): List<HuntCastAlertFired> {
        return alerts.mapNotNull { alert ->
            ratings.filter { fires(alert, it) }.minByOrNull { it.epochDay }
                ?.let { HuntCastAlertFired(alert, it, nowUtcMs) }
        }
    }
}

/**
 * Create / edit / delete for HuntCast alerts. Validation runs on every
 * create and edit; delete is the caller's responsibility to confirm first
 * (the UI shows [HuntCastAlertStrings.DELETE_CONFIRMATION]).
 */
interface HuntCastAlertRepository {
    fun observeAlerts(): Flow<List<HuntCastAlert>>

    suspend fun alerts(): List<HuntCastAlert>

    suspend fun alertById(id: String): HuntCastAlert?

    /** Validates [draft]; throws [IllegalArgumentException] on the first error. */
    suspend fun create(
        draft: HuntCastAlertDraft,
        nowUtcMs: Long = System.currentTimeMillis()
    ): HuntCastAlert

    /**
     * Replaces the stored alert with [alert]; throws
     * [IllegalArgumentException] when no alert with that id exists. The
     * data-class init re-validates the fields.
     */
    suspend fun update(alert: HuntCastAlert): HuntCastAlert

    /** Removes the alert; false when no alert with that id exists. */
    suspend fun delete(id: String): Boolean
}

/**
 * In-memory [HuntCastAlertRepository] — the wireable slice. The list is
 * sorted by start day, then id, so the order is deterministic. Delete here
 * is a hard delete; a Room-backed implementation should tombstone instead
 * (Plan D, like `VaultDao.deletePin`) so a future mesh sync cannot
 * resurrect a deleted alert.
 */
class InMemoryHuntCastAlertRepository : HuntCastAlertRepository {
    private val mutex = Mutex()
    private val byId = LinkedHashMap<String, HuntCastAlert>()
    private val alertsFlow = MutableStateFlow<List<HuntCastAlert>>(emptyList())

    override fun observeAlerts(): Flow<List<HuntCastAlert>> = alertsFlow.asStateFlow()

    override suspend fun alerts(): List<HuntCastAlert> = mutex.withLock { alertsFlow.value }

    override suspend fun alertById(id: String): HuntCastAlert? = mutex.withLock { byId[id] }

    override suspend fun create(
        draft: HuntCastAlertDraft,
        nowUtcMs: Long
    ): HuntCastAlert {
        val alert = draft.toAlert(nowUtcMs = nowUtcMs)
        mutex.withLock {
            check(alert.id !in byId) { "Alert already exists" }
            byId[alert.id] = alert
            publishLocked()
        }
        return alert
    }

    override suspend fun update(alert: HuntCastAlert): HuntCastAlert = mutex.withLock {
        val existing = byId[alert.id] ?: throw IllegalArgumentException("Alert no longer exists")
        require(alert.createdAtUtcMs == existing.createdAtUtcMs) { "Alert createdAt must not change" }
        require(alert.updatedAtUtcMs >= existing.updatedAtUtcMs) {
            "Alert updatedAt must not move backwards"
        }
        byId[alert.id] = alert
        publishLocked()
        alert
    }

    override suspend fun delete(id: String): Boolean = mutex.withLock {
        val removed = byId.remove(id) != null
        if (removed) publishLocked()
        removed
    }

    private fun publishLocked() {
        alertsFlow.value = byId.values.sortedWith(compareBy({ it.startEpochDay }, { it.id }))
    }
}
