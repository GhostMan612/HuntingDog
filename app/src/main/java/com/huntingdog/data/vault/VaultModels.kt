// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.huntingdog.core.mesh.SyncFlagCarrier
import com.huntingdog.core.mesh.copySyncFlagsFrom
import com.huntingdog.core.recon.ReconMissionPlan
import com.huntingdog.core.recon.ReconWaypoint
import kotlin.math.abs
import com.huntingdog.core.sensors.IdealWindSet
import java.util.UUID

enum class PinType {
    TRAIL_CAM, STAND_BLIND, TRAP, SECRET_FISHING_SPOT, BLOOD_TRAIL, TRAIL_MARKER, CAMP, WATER_SOURCE, HAZARD
}

enum class PinVisibility { PRIVATE_VAULT, TRUSTED_MESH, EXPORTABLE }

@Serializable
@Entity(tableName = "tactical_pins", indices = [Index(value = ["pin_type", "visibility"], name = "idx_pins_type_vis")])
data class VaultPin(
    @PrimaryKey @ColumnInfo(name = "pin_id") val id: String,
    @ColumnInfo(name = "pin_type") val type: PinType,
    val title: String,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "altitude_m") val altitudeM: Double? = null,
    @ColumnInfo(name = "facing_bearing_deg") val facingBearingDeg: Double? = null,
    val visibility: PinVisibility = PinVisibility.PRIVATE_VAULT,
    @ColumnInfo(name = "trap_check_interval_hours") val trapCheckIntervalHours: Int? = null,
    @ColumnInfo(name = "last_checked_utc") val lastCheckedUtc: Long? = null,
    val notes: String = "",
    @ColumnInfo(name = "created_at_utc") val createdAtUtc: Long,
    @ColumnInfo(name = "updated_at_utc") val updatedAtUtc: Long,
    /**
     * Local tombstone (Plan D, A-P2-15). Delete keeps the row with
     * `deleted = 1` instead of a hard DELETE, so a later PIN_SHARE from a
     * peer that still holds the pin does not resurrect it locally, and the
     * row survives as the delete record for a future sync engine. Deleted
     * rows are filtered from UI, exports, GPX/GeoJSON and mesh shares — see
     * VISIBLE_PINS_SQL, MESH_CANDIDATES_SQL and [VaultPolicy.meshExport].
     * Wire propagation of deletes is NOT implemented: that awaits Glenn's
     * CRDT-scope decision (A-P2-16). Until then one-shot shares never
     * delete on the peer.
     */
    @ColumnInfo(name = "deleted") val deletedFlag: Boolean = false,
    @ColumnInfo(name = "deleted_at_utc") val deletedAtUtc: Long? = null,
    // Geofence (REA auto-copy wave 2, item 02; spec docs/rea/specs/geofence-model.md):
    // one optional geofence per pin — circle radius in whole metres centred
    // on the pin itself and/or a WSEN box, plus enter/exit notify flags.
    // Null means no geofence. Persisted as one nullable JSON column
    // (geofence_json, Migration 5->6); carried in exchange formats via
    // kotlinx.serialization like the rest of VaultPin. The single decode
    // source is GeofenceModel.decode — never parse these fields directly.
    // @EncodeDefault(NEVER): a null geofence is omitted from JSON, so
    // GeoJSON/GPX/KML exports of ungeofenced pins are byte-identical to
    // before this field existed, and old clients can still import them.
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @ColumnInfo(name = "geofence_json") val geofence: PinGeofence? = null
) : SyncFlagCarrier {
    // Pin-group membership (REA C4, Organic Maps BookmarkManager design).
    // @Ignore, declared in the class body (NOT the constructor): Room's
    // KSP processor rejects @Ignore constructor parameters ("param ...
    // unmatched" + "Cannot find setter") because no column backs them.
    // Carried in memory and in exchange formats (KML folders, GeoJSON/GPX
    // embedded JSON), NOT a Room column yet — persisting it needs a
    // Migration(6, 7) plus a regenerated app/schemas/.../7.json (v5 is the
    // delta journal, v6 the Plan D tombstones); that is the follow-up.
    // Do not remove @Ignore without landing that migration.
    // NOTE: data-class copy() does NOT carry this field — every copy() of
    // a grouped pin must re-apply it (PinGroupPolicy, VaultPolicy and
    // SpatialExchangeCodec below do).
    @Ignore var groupId: String? = null

    // Mesh-supplied glyph (REA 1C, Meshtastic ideas-only): the single
    // Unicode code point rendered for this pin when set — e.g. a mesh peer
    // sharing a waypoint with an emoji icon. @Ignore, same pattern as
    // groupId above: in-memory / exchange only, NOT a Room column yet —
    // persisting it needs a migration, which is the follow-up, not this PR.
    // Validated at render time by MapGlyphRegistry (invalid -> type
    // default); do not remove @Ignore without landing that migration.
    // NOTE: data-class copy() does NOT carry this field either — every
    // copy() of a pin with a glyph must re-apply it, same as groupId.
    @Ignore var glyph: String? = null
    // UCC sync position (REA pass 2, pattern 8H — onX Hunt UCC sync,
    // ideas-only). Same @Ignore body-var precedent as groupId above:
    // Room does not persist these, kotlinx does not serialize them, and
    // copy() does not carry them — re-apply with copySyncFlagsFrom()
    // after every copy(). The sync peer is the mesh, not a server:
    // isOnServer means a mesh peer has confirmed the pin, isAheadOfServer
    // means this device holds a newer version than any peer has confirmed,
    // isDeleted means deletion STAGED by sync (retained in the vault until
    // a peer confirms; staging never deletes), lastUpdatedOnServer is the
    // last peer-confirmed update timestamp. Persisting sync position needs
    // a Room migration plus a regenerated app/schemas/... JSON — follow-up.
    // Do not remove @Ignore without landing that migration.
    @Ignore override var isOnServer: Boolean = false
    @Ignore override var isAheadOfServer: Boolean = false
    @Ignore override var isDeleted: Boolean = false
    @Ignore override var lastUpdatedOnServer: Long? = null
    // Per-pin wind rule (REA 8C, onX Hunt Optimal Wind pattern — fresh
    // reimplementation, ideas-only; see PinWindSettings below).
    // @Ignore, declared in the class body (NOT the constructor), for the
    // same Room-KSP reason as groupId above: carried in memory and in
    // exchange formats, NOT a Room column yet — persisting it needs a
    // Migration plus a regenerated app/schemas/.../*.json, which requires
    // the Android toolchain; that is the follow-up, not this PR.
    // NOTE: data-class copy() does NOT carry this field — every copy() of
    // a pin with a wind rule must re-apply it (VaultPolicy.forStorage
    // below does).
    @Ignore var windSettings: PinWindSettings? = null
    // Ideal wind directions (REA W4-10, HuntWise WindCast pattern 12A):
    // the user-set set of wind-FROM directions that make this stand
    // huntable ("Choose the wind directions that make this stand
    // huntable", set at marker creation, skippable). Null = not set.
    // @Ignore, declared in the class body (NOT the constructor): Room's
    // KSP processor rejects @Ignore constructor parameters — same pattern
    // as groupId above. NOT a Room column yet — persisting it needs a
    // Migration(6, 7) plus a regenerated app/schemas/.../7.json; the
    // schema JSON's identity hash cannot be hand-written (SHA-1
    // reproduction attempts against 6.json failed across
    // canonicalizations), so that migration is follow-up work for a
    // toolchain run. The 6→7 slot is also claimed by the groupId
    // persistence follow-up and by draft PR #99's windSettings — the
    // three must coordinate at migration time, and the two wind sets
    // (this one and #99's optimal) are the same user-entered data and
    // should share one column. Do not remove @Ignore without landing
    // that migration. NOTE: data-class copy() does NOT carry this field
    // — VaultPolicy.forStorage re-applies it (same as groupId).
    @Ignore var idealWindDirections: List<Double>? = null
}

// Attribution: the pin-group model below (and the KML interchange in
// SpatialExchangeCodec) adapts the design of Organic Maps' BookmarkManager
// (libs/map/bookmark_manager.hpp, head 389c466, Apache License 2.0):
// groups/categories with name, description, tags, access rules and custom
// properties; bookmarks live in groups with stable ids and move/attach/
// detach between groups. This is new Kotlin code written for HuntingDog,
// not a copy of the C++ source. The Apache-2.0 notice is recorded in
// THIRD_PARTY_LICENSES.md by a follow-up consolidation PR.
//
// A group is a named set of pins — per-stand, per-season, per-party —
// with its own visibility rule. A pin's effective visibility is the more
// restrictive of its own visibility and its group's (see
// PinGroupPolicy.effectiveVisibility), so a pin in a private group never
// leaves the vault even if the pin itself is marked exportable.
//
// Groups nest (REA 2B): parentId links a group to its parent, null means
// a root group. The tree queries, the manager, and the deletions journal
// live in FavoriteGroupTree.kt; the design follows OsmAnd's
// FavouritesHelper FavoriteGroup tree (GPLv3, ideas-only — fresh Kotlin,
// no OsmAnd code). The chain rule extends here: a pin's effective
// visibility is the most restrictive visibility on the whole ancestor
// chain, and a group is only shown when it and every ancestor is visible.
@Serializable
data class PinGroup(
    val id: String,
    val name: String,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val visibility: PinVisibility = PinVisibility.PRIVATE_VAULT,
    val isVisible: Boolean = true,
    val colorArgb: Int? = null,
    val createdAtUtc: Long,
    val updatedAtUtc: Long,
    val parentId: String? = null
) : SyncFlagCarrier {
    // UCC sync position (REA pass 2, pattern 8H — same mesh-peer meaning
    // as on VaultPin above). Body vars, not constructor properties, so
    // kotlinx does not serialize them and copy() does not carry them —
    // re-apply with copySyncFlagsFrom() after every copy(). Not a Room
    // entity, so no @Ignore is needed here.
    override var isOnServer: Boolean = false
    override var isAheadOfServer: Boolean = false
    override var isDeleted: Boolean = false
    override var lastUpdatedOnServer: Long? = null
}

object PinGroupPolicy {
    const val MAX_NAME_CHARS = 256
    const val MAX_DESCRIPTION_CHARS = 4096
    const val MAX_TAGS = 32
    const val MAX_TAG_CHARS = 64

    fun forStorage(group: PinGroup): PinGroup {
        require(group.id.isNotBlank() && group.name.isNotBlank()) { "Pin group ID and name are required" }
        require(group.name.length <= MAX_NAME_CHARS) { "Pin group name exceeds $MAX_NAME_CHARS characters" }
        require(group.description.length <= MAX_DESCRIPTION_CHARS) { "Pin group description exceeds $MAX_DESCRIPTION_CHARS characters" }
        require(group.tags.size <= MAX_TAGS) { "Pin group exceeds $MAX_TAGS tags" }
        require(group.tags.all { it.isNotBlank() && it.length <= MAX_TAG_CHARS }) {
            "Pin group tags must be non-blank and at most $MAX_TAG_CHARS characters"
        }
        require(group.createdAtUtc >= 0 && group.updatedAtUtc >= group.createdAtUtc)
        // Single-group checks only: whether parentId names a real group,
        // and whether the parent chain is acyclic and within the depth cap,
        // is FavoriteGroupTree.validateTree's job — forStorage never sees
        // the rest of the tree.
        require(group.parentId == null || group.parentId.isNotBlank()) { "Pin group parent ID must be non-blank" }
        require(group.parentId != group.id) { "Pin group cannot be its own parent" }
        return group.copy(tags = group.tags.map { it.trim() }.distinct().sorted())
    }

    // The group's rule caps the pin: the more restrictive visibility wins.
    // A dangling groupId (no such group) leaves the pin's own visibility.
    fun effectiveVisibility(pin: VaultPin, group: PinGroup?): PinVisibility {
        if (group == null || pin.groupId != group.id) return pin.visibility
        return if (pin.visibility.ordinal <= group.visibility.ordinal) pin.visibility else group.visibility
    }

    fun attach(pin: VaultPin, group: PinGroup): VaultPin {
        require(group.id.isNotBlank()) { "Pin group ID is required" }
        require(pin.type != PinType.SECRET_FISHING_SPOT || group.visibility == PinVisibility.PRIVATE_VAULT) {
            "Secret fishing spots may only join private groups"
        }
        return pin.copy().also { it.groupId = group.id; it.glyph = pin.glyph }
            .copySyncFlagsFrom(pin)
    }

    fun detach(pin: VaultPin): VaultPin = pin.copy().also { it.groupId = null; it.glyph = pin.glyph }
        .copySyncFlagsFrom(pin)

    fun move(pin: VaultPin, currentGroupId: String?, newGroup: PinGroup): VaultPin {
        require(pin.groupId == currentGroupId) { "Pin is not in the expected group" }
        return attach(pin, newGroup)
    }
}

// Per-pin wind rule (REA 8C — onX Hunt Optimal Wind, fresh reimplementation).
//
// Fresh HuntingDog model from the *behavioral spec* of onX Hunt 26.44.0
// (build 1125, package onxmaps.hunt), pattern 8C in
// `~/workspace/huntingdog/rea/rea-pass-2-2026-12-07.md` and
// `~/workspace/huntingdog/rea/pass2-workers/onx-hunt-decomp.md`. onX Hunt
// is proprietary; no onX code was read, decompiled, or reconstructed —
// the shape below (a direction set + a display mode + a visibility flag
// on the pin, live conditions paired with it, a Good/OK/Bad rating, and
// a forward wind calendar) is reimplemented from the spec alone.
//
// Relation to wave-1 PR #39 (WindCast, merged): #39 is a *scorer* — it
// ranks stands by wind against an approach bearing (scent logic) and
// stores nothing on the pin. This is the *per-pin rule*: the hunter's
// own preferred wind directions, stored on the pin, rated against live
// conditions. The two compose but neither duplicates the other: a
// follow-up can feed a pin's [PinWindSettings.optimal] directions into
// [WindCast] as the approach set, and can use [PinWindRule.rate] as the
// per-pin display rating while [WindCast.rank] orders the stands.
// Vocabulary is aligned with #39 on purpose: directions are wind-FROM
// degrees clockwise from north, speeds are m/s, timestamps are UTC ms.
//
// Deliberately NOT in this PR (follow-up wiring points):
// - No wind fetch. onX fetches wind per waypoint server-side
//   (`getWaypointWind`); HuntingDog's wind source is on-device/mesh, so
//   the fetch is a separate slice: a `FieldSensorRepository` adapter (or
//   a mesh-delivered observation) supplies [PinWindConditions], exactly
//   as #39's wiring point supplies `WindObservation`s. [PinWindConditions]
//   maps 1:1 onto `WindObservation`'s wind fields.
// - No forecast provider, so [PinWindRule.buildCalendar] takes the
//   forecast as input; producing it is follow-up.
// - No UI: map wind icons and the detail-screen rating/calendar are
//   follow-up; [PinWindSettings.isVisible] is the flag the map layer
//   will read, matching onX's `OnyxWaypointWindLayer` role.
enum class WindDisplayType { CURRENT, OPTIMAL }

/**
 * A pin's wind rule. `type` CURRENT shows the live conditions as-is;
 * OPTIMAL rates them against [optimal] (see [PinWindRule.rate]) and
 * enables the wind calendar. `isVisible` is the map-layer flag: when
 * false the wind icon is hidden above the pin, but the rule and its
 * rating still compute. `optimal` holds preferred wind-FROM directions
 * in degrees clockwise from north; entries are normalized to [0, 360),
 * deduplicated, and sorted by [PinWindRule.forStorage].
 */
@Serializable
data class PinWindSettings(
    val isVisible: Boolean = true,
    val type: WindDisplayType = WindDisplayType.CURRENT,
    val optimal: List<Double> = emptyList()
)

/**
 * Live wind conditions at a pin: direction the wind blows FROM
 * (degrees clockwise from north) and speed in m/s, as observed at
 * [observedAtUtcMs]. This is the per-pin holder for what #39 calls a
 * `WindObservation` (minus the observation's own lat/lon — a pin's
 * conditions are already located by the pin).
 */
@Serializable
data class PinWindConditions(
    val windFromDeg: Double,
    val speedMps: Double,
    val observedAtUtcMs: Long
)

/** Detail-screen rating of current wind against the pin's optimal set. */
enum class WindRating {
    GOOD,
    OK,
    BAD,
    /** No rating is defined: no conditions, CURRENT display mode, or an empty optimal set. */
    NO_DATA
}

/**
 * One favorable window of the Wind Calendar: conditions are rated GOOD
 * or OK continuously from [startsAtUtcMs] to [endsAtUtcMs]. The window's
 * [windFromDeg]/[speedMps] are those of its first step. A window ends at
 * the timestamp of the first unfavorable step after it, or at the last
 * forecast step when the run reaches the end of the forecast.
 */
@Serializable
data class WindCalendarEntry(
    val startsAtUtcMs: Long,
    val endsAtUtcMs: Long,
    val rating: WindRating,
    val windFromDeg: Double,
    val speedMps: Double
)

/**
 * The pin's live wind rule paired with its current conditions — the
 * single object the detail screen reads (onX's `CombinedWind` shape).
 */
@Serializable
data class PinCombinedWind(
    val settings: PinWindSettings,
    val conditions: PinWindConditions? = null
) {
    val hasConditions: Boolean get() = conditions != null
    val rating: WindRating get() = PinWindRule.rate(settings, conditions)
}

object PinWindRule {
    /** A pin may prefer at most one direction per 16-point compass rose entry. */
    const val MAX_OPTIMAL_DIRECTIONS = 16

    /** Rating bands, in degrees off the nearest preferred direction. */
    const val GOOD_MAX_DEG = 22.5 // one 16-point compass step
    const val OK_MAX_DEG = 45.0 // two compass steps

    /** Below this speed there is no usable wind to carry scent; matches the WindCastConfig.calmSpeedMps default. */
    const val CALM_SPEED_MPS = 0.5

    /** Normalizes any finite bearing into [0, 360). */
    fun normalizeDeg(deg: Double): Double {
        require(deg.isFinite()) { "Bearing must be finite" }
        return ((deg % 360.0) + 360.0) % 360.0
    }

    /** Smallest angle between two bearings, in [0, 180]. */
    fun smallestAngleDeg(aDeg: Double, bDeg: Double): Double {
        val diff = abs(normalizeDeg(aDeg) - normalizeDeg(bDeg))
        return if (diff > 180.0) 360.0 - diff else diff
    }

    /** Validates and normalizes a wind rule for storage (directions to [0, 360), deduplicated, sorted). */
    fun forStorage(settings: PinWindSettings): PinWindSettings {
        require(settings.optimal.size <= MAX_OPTIMAL_DIRECTIONS) {
            "Optimal wind directions exceed $MAX_OPTIMAL_DIRECTIONS"
        }
        require(settings.optimal.all { it.isFinite() }) { "Optimal wind directions must be finite" }
        return settings.copy(optimal = settings.optimal.map { normalizeDeg(it) }.distinct().sorted())
    }

    /**
     * Rates [conditions] against the pin's optimal set: GOOD within
     * [GOOD_MAX_DEG] of a preferred direction, OK within [OK_MAX_DEG],
     * otherwise BAD. Calm air (below [CALM_SPEED_MPS]) rates BAD whatever
     * the direction, because no wind means no scent to carry. Returns
     * [WindRating.NO_DATA] when there are no conditions, when the pin is
     * in CURRENT display mode (nothing to rate against), or when the
     * optimal set is empty. `isVisible` does not gate the rating — it is
     * a map-display flag only.
     */
    fun rate(settings: PinWindSettings, conditions: PinWindConditions?): WindRating {
        if (conditions == null) return WindRating.NO_DATA
        if (settings.type != WindDisplayType.OPTIMAL) return WindRating.NO_DATA
        if (settings.optimal.isEmpty()) return WindRating.NO_DATA
        require(conditions.windFromDeg.isFinite()) { "Wind direction must be finite" }
        require(conditions.speedMps.isFinite() && conditions.speedMps >= 0.0) {
            "Wind speed must be finite and >= 0"
        }
        if (conditions.speedMps < CALM_SPEED_MPS) return WindRating.BAD
        val best = settings.optimal.minOf { smallestAngleDeg(conditions.windFromDeg, it) }
        return when {
            best <= GOOD_MAX_DEG -> WindRating.GOOD
            best <= OK_MAX_DEG -> WindRating.OK
            else -> WindRating.BAD
        }
    }

    /**
     * Builds the Wind Calendar: consecutive favorable (GOOD/OK) forecast
     * steps merged into windows. [forecast] is the pin's ordered forecast
     * (e.g. hourly steps, ascending by [PinWindConditions.observedAtUtcMs]);
     * producing the forecast is follow-up work — this function only shapes
     * it. BAD and NO_DATA steps break a window. An empty calendar means
     * no favorable window in the forecast (or no optimal rule to rate
     * against).
     */
    fun buildCalendar(
        settings: PinWindSettings,
        forecast: List<PinWindConditions>
    ): List<WindCalendarEntry> {
        require(forecast.zipWithNext().all { (a, b) -> a.observedAtUtcMs <= b.observedAtUtcMs }) {
            "Forecast must be in ascending time order"
        }
        val windows = mutableListOf<WindCalendarEntry>()
        var runStart: PinWindConditions? = null
        var runRating = WindRating.NO_DATA
        fun closeRun(endAtUtcMs: Long) {
            val start = runStart ?: return
            windows += WindCalendarEntry(
                startsAtUtcMs = start.observedAtUtcMs,
                endsAtUtcMs = endAtUtcMs,
                rating = runRating,
                windFromDeg = normalizeDeg(start.windFromDeg),
                speedMps = start.speedMps
            )
            runStart = null
        }
        for (step in forecast) {
            val rating = rate(settings, step)
            if (rating == WindRating.GOOD || rating == WindRating.OK) {
                if (runStart == null) {
                    runStart = step
                    runRating = rating
                } else if (rating != runRating) {
                    // Rating changed mid-run: close the old window, start a new one.
                    closeRun(step.observedAtUtcMs)
                    runStart = step
                    runRating = rating
                }
            } else {
                closeRun(step.observedAtUtcMs)
            }
        }
        if (runStart != null) {
            val last = forecast.last()
            closeRun(last.observedAtUtcMs)
        }
        return windows
    }
}

// Attribution: the Hunt Area model below adapts the *behavioral shape* of
// onX Hunt 26.44.0 (build 1125, package onxmaps.hunt), pattern 8F in
// ~/workspace/huntingdog/rea/rea-pass-2-2026-12-07.md — ideas-only fresh
// reimplementation (proprietary app; no source copied, no decompiled code
// used). A Hunt Area is assembled from private land parcels, never drawn
// freehand: "Every Hunt Area must include at least one private land
// parcel"; parcels are added by tapping them on the map, and markups can
// be added to an area too. HuntingDog has no parcel source yet, so
// LandParcelRef is an opaque reference — the parcel layer's own id plus
// the source that issued it, a display label, and an optional centroid /
// size snapshot for offline use — until a parcel layer lands. Wiring a
// real parcel source (and a Room table + migration for HuntArea, same
// follow-up as PinGroup persistence) is follow-up, not this PR.
@Serializable
data class LandParcelRef(
    val parcelId: String,
    val source: String,
    val label: String = "",
    val centroidLat: Double? = null,
    val centroidLon: Double? = null,
    val areaSqM: Double? = null
)

@Serializable
data class HuntArea(
    val id: String,
    val name: String,
    val description: String = "",
    val parcels: List<LandParcelRef> = emptyList(),
    val markupIds: List<String> = emptyList(),
    val visibility: PinVisibility = PinVisibility.PRIVATE_VAULT,
    val createdAtUtc: Long,
    val updatedAtUtc: Long
)

object HuntAreaPolicy {
    const val MAX_NAME_CHARS = 256
    const val MAX_DESCRIPTION_CHARS = 4096
    const val MAX_PARCELS = 512
    const val MAX_MARKUPS = 10_000

    fun forStorage(area: HuntArea): HuntArea {
        require(area.id.isNotBlank() && area.name.isNotBlank()) { "Hunt area ID and name are required" }
        require(area.name.length <= MAX_NAME_CHARS) { "Hunt area name exceeds $MAX_NAME_CHARS characters" }
        require(area.description.length <= MAX_DESCRIPTION_CHARS) { "Hunt area description exceeds $MAX_DESCRIPTION_CHARS characters" }
        // Minimum-one-parcel rule: an area is a parcel collection, not a
        // freehand shape — an area with no parcels is not an area.
        require(area.parcels.isNotEmpty()) { "Hunt area must include at least one parcel" }
        require(area.parcels.size <= MAX_PARCELS) { "Hunt area exceeds $MAX_PARCELS parcels" }
        require(area.parcels.all { it.parcelId.isNotBlank() && it.source.isNotBlank() }) {
            "Hunt area parcels need a parcel ID and a source"
        }
        require(area.parcels.map { it.source to it.parcelId }.distinct().size == area.parcels.size) {
            "Duplicate parcels in hunt area"
        }
        area.parcels.forEach { parcel ->
            require(parcel.centroidLat == null || parcel.centroidLat in -90.0..90.0) { "Invalid parcel centroid latitude" }
            require(parcel.centroidLon == null || parcel.centroidLon in -180.0..180.0) { "Invalid parcel centroid longitude" }
            require(parcel.areaSqM == null || (parcel.areaSqM.isFinite() && parcel.areaSqM > 0.0)) { "Invalid parcel area" }
        }
        require(area.markupIds.size <= MAX_MARKUPS) { "Hunt area exceeds $MAX_MARKUPS markups" }
        require(area.markupIds.all { it.isNotBlank() }) { "Hunt area markup IDs must be non-blank" }
        require(area.markupIds.distinct().size == area.markupIds.size) { "Duplicate markups in hunt area" }
        require(area.createdAtUtc >= 0 && area.updatedAtUtc >= area.createdAtUtc)
        return area.copy(
            parcels = area.parcels.map { it.copy(label = it.label.trim()) },
            markupIds = area.markupIds.map { it.trim() }
        )
    }

    fun addParcel(area: HuntArea, parcel: LandParcelRef): HuntArea {
        require(parcel.parcelId.isNotBlank() && parcel.source.isNotBlank()) { "Parcel needs a parcel ID and a source" }
        require(area.parcels.none { it.source == parcel.source && it.parcelId == parcel.parcelId }) {
            "Parcel is already in the hunt area"
        }
        require(area.parcels.size < MAX_PARCELS) { "Hunt area exceeds $MAX_PARCELS parcels" }
        return forStorage(area.copy(parcels = area.parcels + parcel))
    }

    fun removeParcel(area: HuntArea, source: String, parcelId: String): HuntArea {
        require(area.parcels.any { it.source == source && it.parcelId == parcelId }) { "Parcel is not in the hunt area" }
        val remaining = area.parcels.filterNot { it.source == source && it.parcelId == parcelId }
        // Removing the last parcel is refused: the minimum-one-parcel rule
        // means an area cannot be emptied, only deleted (see offline rules).
        require(remaining.isNotEmpty()) { "Hunt area must include at least one parcel" }
        return forStorage(area.copy(parcels = remaining))
    }

    fun addMarkup(area: HuntArea, pinId: String): HuntArea {
        require(pinId.isNotBlank()) { "Markup pin ID is required" }
        require(pinId !in area.markupIds) { "Markup is already in the hunt area" }
        require(area.markupIds.size < MAX_MARKUPS) { "Hunt area exceeds $MAX_MARKUPS markups" }
        return forStorage(area.copy(markupIds = area.markupIds + pinId))
    }

    fun removeMarkup(area: HuntArea, pinId: String): HuntArea {
        require(pinId in area.markupIds) { "Markup is not in the hunt area" }
        return forStorage(area.copy(markupIds = area.markupIds - pinId))
    }
}

// Offline-degradation ladder for shared objects (onX 8F): offline, a Hunt
// Area degrades deliberately — creation unavailable, boundary not editable,
// details not editable/shared/deleted — "You can still add and manage
// content." This is the template for HuntingDog's offline rules on shared
// objects: the ladder lives here so every shared-object type grades the
// same way instead of inventing its own offline behavior.
enum class HuntAreaOperation { CREATE, EDIT_BOUNDARY, EDIT_DETAILS, SHARE, DELETE, ADD_CONTENT, MANAGE_CONTENT }

data class HuntAreaOfflineCapabilities(
    val canCreate: Boolean,
    val canEditBoundary: Boolean,
    val canEditDetails: Boolean,
    val canShare: Boolean,
    val canDelete: Boolean,
    val canAddContent: Boolean,
    val canManageContent: Boolean
)

object HuntAreaOfflineRules {
    fun capabilities(offline: Boolean): HuntAreaOfflineCapabilities = if (offline) {
        HuntAreaOfflineCapabilities(
            canCreate = false,
            canEditBoundary = false,
            canEditDetails = false,
            canShare = false,
            canDelete = false,
            canAddContent = true,
            canManageContent = true
        )
    } else {
        HuntAreaOfflineCapabilities(true, true, true, true, true, true, true)
    }

    fun isAllowed(operation: HuntAreaOperation, offline: Boolean): Boolean {
        val caps = capabilities(offline)
        return when (operation) {
            HuntAreaOperation.CREATE -> caps.canCreate
            HuntAreaOperation.EDIT_BOUNDARY -> caps.canEditBoundary
            HuntAreaOperation.EDIT_DETAILS -> caps.canEditDetails
            HuntAreaOperation.SHARE -> caps.canShare
            HuntAreaOperation.DELETE -> caps.canDelete
            HuntAreaOperation.ADD_CONTENT -> caps.canAddContent
            HuntAreaOperation.MANAGE_CONTENT -> caps.canManageContent
        }
    }

    fun requireAllowed(operation: HuntAreaOperation, offline: Boolean) {
        require(isAllowed(operation, offline)) { "Hunt Area $operation is unavailable offline" }
    }
}

@Entity(
    tableName = "field_journal_entries",
    foreignKeys = [ForeignKey(
        entity = VaultPin::class, parentColumns = ["pin_id"], childColumns = ["pin_id"],
        onDelete = ForeignKey.SET_NULL
    )],
    indices = [Index("pin_id"), Index(value = ["created_at_utc"], name = "idx_journal_created")]
)
data class JournalEntry(
    @PrimaryKey @ColumnInfo(name = "entry_id") val id: String,
    val title: String,
    val body: String,
    @ColumnInfo(name = "created_at_utc") val createdAtUtc: Long,
    @ColumnInfo(name = "pin_id") val pinId: String? = null,
    @ColumnInfo(name = "voice_transcript") val voiceTranscript: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    @ColumnInfo(name = "barometer_hpa") val barometerHpa: Double? = null,
    @ColumnInfo(name = "wind_dir_deg") val windDirDeg: Double? = null,
    @ColumnInfo(name = "wind_speed_mps") val windSpeedMps: Double? = null,
    @ColumnInfo(name = "temp_c") val tempC: Double? = null,
    @ColumnInfo(name = "moon_phase") val moonPhase: String? = null,
    @ColumnInfo(name = "media_rel_path") val mediaRelPath: String? = null,
    @ColumnInfo(name = "exif_stripped") val exifStripped: Boolean = false
)

@Serializable
data class TrackPoint(val lat: Double, val lon: Double, val altitudeM: Double? = null, val atUtc: Long? = null)

@Entity(
    tableName = "mesh_peers",
    indices = [Index(value = ["ed25519_pubkey_hex"], name = "idx_mesh_peers_ed25519", unique = true)]
)
data class MeshPeerEntity(
    @PrimaryKey @ColumnInfo(name = "peer_id") val peerId: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "ed25519_pubkey_hex") val ed25519PubkeyHex: String,
    @ColumnInfo(name = "x25519_pubkey_hex") val x25519PubkeyHex: String,
    @ColumnInfo(name = "last_seen_utc") val lastSeenUtc: Long? = null,
    @ColumnInfo(name = "trust_level") val trustLevel: String = "VERIFIED"
)

@Entity(
    tableName = "mesh_ledger",
    indices = [Index(value = ["received_at_utc"], name = "idx_mesh_received")]
)
data class MeshLedgerEntity(
    @PrimaryKey @ColumnInfo(name = "packet_id") val packetId: String,
    @ColumnInfo(name = "sender_peer_id") val senderPeerId: String,
    @ColumnInfo(name = "packet_type") val packetType: String,
    @ColumnInfo(name = "cbor_payload") val cborPayload: ByteArray,
    @ColumnInfo(name = "signature_hex") val signatureHex: String,
    @ColumnInfo(name = "received_at_utc") val receivedAtUtc: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeshLedgerEntity) return false
        return packetId == other.packetId && senderPeerId == other.senderPeerId &&
            packetType == other.packetType && cborPayload.contentEquals(other.cborPayload) &&
            signatureHex == other.signatureHex && receivedAtUtc == other.receivedAtUtc
    }
    override fun hashCode(): Int {
        var result = packetId.hashCode()
        result = 31 * result + senderPeerId.hashCode()
        result = 31 * result + packetType.hashCode()
        result = 31 * result + cborPayload.contentHashCode()
        result = 31 * result + signatureHex.hashCode()
        result = 31 * result + receivedAtUtc.hashCode()
        return result
    }
}

@Serializable
@Entity(tableName = "breadcrumb_tracks")
data class BreadcrumbTrack(
    @PrimaryKey @ColumnInfo(name = "track_id") val id: String,
    val name: String,
    @ColumnInfo(name = "points_json") val points: List<TrackPoint>,
    @ColumnInfo(name = "started_at_utc") val startedAtUtc: Long,
    @ColumnInfo(name = "ended_at_utc") val endedAtUtc: Long? = null,
    val visibility: PinVisibility = PinVisibility.PRIVATE_VAULT
) : SyncFlagCarrier {
    // UCC sync position (REA pass 2, pattern 8H — same mesh-peer meaning
    // as on VaultPin above). Same @Ignore body-var precedent: Room does
    // not persist these, kotlinx does not serialize them, copy() does not
    // carry them — re-apply with copySyncFlagsFrom() after every copy().
    // Do not remove @Ignore without landing the Room migration.
    @Ignore override var isOnServer: Boolean = false
    @Ignore override var isAheadOfServer: Boolean = false
    @Ignore override var isDeleted: Boolean = false
    @Ignore override var lastUpdatedOnServer: Long? = null
}

class VaultConverters {
    @TypeConverter fun trackPoints(value: String): List<TrackPoint> = Json.decodeFromString(value)
    @TypeConverter fun trackPointsJson(value: List<TrackPoint>): String = Json.encodeToString(value)
    @TypeConverter fun pinType(value: String): PinType = PinType.valueOf(value)
    @TypeConverter fun pinTypeName(value: PinType): String = value.name
    @TypeConverter fun visibility(value: String): PinVisibility = PinVisibility.valueOf(value)
    @TypeConverter fun visibilityName(value: PinVisibility): String = value.name
    // Geofence (REA wave 2, item 02): one nullable JSON column holds the
    // whole PinGeofence; NULL reads back as "no geofence".
    @TypeConverter fun geofence(value: String?): PinGeofence? = value?.let { Json.decodeFromString(it) }
    @TypeConverter fun geofenceJson(value: PinGeofence?): String? = value?.let { Json.encodeToString(it) }
    @TypeConverter fun recordingStatus(value: String): RecordingSessionStatus = RecordingSessionStatus.valueOf(value)
    @TypeConverter fun recordingStatusName(value: RecordingSessionStatus): String = value.name
}

object VaultPolicy {
    // M6: title/notes length caps, sized under the 64 KiB mesh packet cap
    // (CanonicalCbor.MAX_PACKET_BYTES = 65,536) with headroom. Worst case a
    // char is 4 bytes in UTF-8, so a maxed-out pin carries at most ~1 KiB of
    // title and ~16 KiB of notes, leaving room for the remaining pin fields
    // and CBOR framing instead of storing fine and failing at send time.
    const val MAX_TITLE_CHARS = 256
    const val MAX_NOTES_CHARS = 4096

    fun forStorage(pin: VaultPin): VaultPin {
        require(pin.id.isNotBlank() && pin.title.isNotBlank()) { "Pin ID and title are required" }
        require(pin.title.length <= MAX_TITLE_CHARS) { "Pin title exceeds $MAX_TITLE_CHARS characters" }
        require(pin.notes.length <= MAX_NOTES_CHARS) { "Pin notes exceed $MAX_NOTES_CHARS characters" }
        require(pin.lat.isFinite() && pin.lat in -90.0..90.0) { "Invalid latitude" }
        require(pin.lon.isFinite() && pin.lon in -180.0..180.0) { "Invalid longitude" }
        require(pin.altitudeM == null || pin.altitudeM.isFinite())
        require(pin.facingBearingDeg == null || (pin.facingBearingDeg.isFinite() && pin.facingBearingDeg in 0.0..<360.0))
        require(pin.trapCheckIntervalHours == null || pin.trapCheckIntervalHours in 1..720)
        require(pin.createdAtUtc >= 0 && pin.updatedAtUtc >= pin.createdAtUtc)
        require(pin.lastCheckedUtc == null || pin.lastCheckedUtc >= 0)
        // The per-pin wind rule (REA 8C): validated/normalized here, and
        // re-applied after copy() because copy() drops @Ignore fields.
        val windSettings = pin.windSettings?.let { PinWindRule.forStorage(it) }
        // Ideal wind set (REA W4-10): normalize on the way in; an empty
        // set is the "skipped at marker creation" state and stores as
        // null. Re-applied after copy() below, which drops @Ignore
        // fields - same pattern as groupId.
        val idealWind = pin.idealWindDirections?.let { IdealWindSet.forStorage(it) }
        // Geofence (REA wave 2, item 02): normalize the stored form through
        // the single decode source's rules - a radius <= 0 drops the
        // circle, a partial or all-zero box drops the box, box corners are
        // normalized, and a geofence with no surviving shape stores as
        // null. Out-of-range box bounds throw, like out-of-range pin
        // coordinates above. (The (0,0) pin guard does NOT live here - the
        // entity is storage; the guard lives in the decode paths.)
        var result = pin
        val normalizedGeofence = GeofenceModel.normalizeStored(pin.geofence)
        if (normalizedGeofence !== pin.geofence) {
            result = result.copy(geofence = normalizedGeofence).also {
                it.groupId = pin.groupId
                it.windSettings = windSettings
                it.glyph = pin.glyph
                it.copySyncFlagsFrom(pin)
            }
        }
        if (result.windSettings != windSettings) {
            result = result.copy().also {
                it.groupId = pin.groupId
                it.windSettings = windSettings
                it.glyph = pin.glyph
                it.copySyncFlagsFrom(pin)
            }
        }
        result.idealWindDirections = idealWind
        return if (result.type == PinType.SECRET_FISHING_SPOT) {
            result.copy(visibility = PinVisibility.PRIVATE_VAULT).also {
                it.groupId = pin.groupId
                it.windSettings = windSettings
                it.idealWindDirections = idealWind
                it.glyph = pin.glyph
                it.copySyncFlagsFrom(pin)
            }
        } else result
    }

    fun meshExport(pins: List<VaultPin>): List<VaultPin> = pins.filter {
        // Deleted (tombstoned) pins never leave the device (Plan D, A-P2-15).
        !it.deletedFlag && it.type != PinType.SECRET_FISHING_SPOT && it.visibility != PinVisibility.PRIVATE_VAULT
    }
}

// Rangefinder auto-drop waypoint (REA pass 2, pattern 8D — onX Hunt,
// proprietary, ideas-only). Fresh HuntingDog reimplementation from the
// behavioral spec only: the observation is data — (vendor, distance,
// heading, heading accuracy, magnetic-vs-true flag, sent point) — and a
// Compass-Mode flow drops the pin at bearing + distance without walking
// to the target. No onX code was copied; no BLE pairing, no vendor SDK,
// and no deep link in this slice — the vendor is recorded on the
// observation so a future hardware link knows what supplied it.
//
// Provenance: onX Hunt 26.44.0 (build 1125), package onxmaps.hunt,
// spec in rea-pass-2-2026-12-07.md section 8 pattern 8D and
// pass2-workers/onx-hunt-decomp.md section 8D. Correction carried over
// from the spec: the binary has zero "binocular" hits — this is
// rangefinder auto-drop, not binocular auto-drop.
//
// The observation is NOT a Room entity in this PR (same stance as the
// PinGroup @Ignore note above): persisting it needs a schema migration
// plus a regenerated app/schemas/.../*.json, which requires the Android
// toolchain. The ranged pin itself IS a VaultPin (facing bearing = true
// bearing, notes carry the observation); the full observation round-trips
// in memory and in exchange formats via its @Serializable shape.
// Partner vendors as a data enum only — no pairing, no SDK, no deep link.
enum class RangefinderPartner(val displayName: String) {
    LEUPOLD("Leupold"),
    ONX("onX"),
    SIG_SAUER("SIG Sauer"),
    HORUS("Horus"),
    REVIC("Revic"),
    LEICA("Leica")
}

@Serializable
data class RangefinderWaypointData(
    /** Partner vendor that supplied the reading; null = manual / unbranded entry. */
    val vendor: RangefinderPartner? = null,
    /** Ranged distance in metres. */
    val distMeters: Double,
    /**
     * Resolved true heading in degrees (0–360, clockwise from true north).
     * When [usesMagneticNorth] is true this is the magnetic azimuth
     * corrected by [declinationDegApplied].
     */
    val headingDeg: Double,
    /** Heading accuracy in degrees, when the source reports one. Null = unknown. */
    val headingAccuracyDeg: Double? = null,
    /**
     * The ranged (sent) point: where the pin lands. Stored as lat/lon
     * doubles, not GeoCoordinate, so this vault model stays free of a
     * core.map import (RemoteMarker already imports VaultModels).
     */
    val sentPointLat: Double,
    val sentPointLon: Double,
    /** True when the supplied azimuth was magnetic north; false when it was already true north. */
    val usesMagneticNorth: Boolean,
    val observerLat: Double,
    val observerLon: Double,
    /** Declination applied to a magnetic azimuth, in degrees east. Null when a true azimuth was supplied directly. */
    val declinationDegApplied: Double? = null
) {
    /**
     * Stores the ranged waypoint as a vault pin. Same provenance rule as
     * RemoteMarkerReading.toVaultPin: the vault has no rangefinder-origin
     * column, so the observation is recorded in the pin itself — the
     * facing bearing is the true bearing and the notes carry the vendor,
     * range, heading, accuracy, and observer fix.
     */
    fun toVaultPin(title: String, type: PinType = PinType.TRAIL_MARKER, nowUtc: Long): VaultPin {
        RangefinderWaypointPolicy.forStorage(this)
        val rangeText = if (distMeters >= 1000.0) {
            "%.2f km".format(distMeters / 1000.0)
        } else {
            "%.0f m".format(distMeters)
        }
        val vendorText = vendor?.displayName ?: "manual entry"
        val northText = if (usesMagneticNorth) "magnetic" else "true"
        val notes = "Rangefinder drop ($vendorText): range $rangeText, $northText heading " +
            "%.1f°".format(headingDeg) +
            (headingAccuracyDeg?.let { ", heading accuracy ±%.1f°".format(it) } ?: "") +
            ", observer %.6f, %.6f".format(observerLat, observerLon) +
            (declinationDegApplied?.let { ", declination %+.1f°".format(it) } ?: "")
        return VaultPin(
            id = UUID.randomUUID().toString(),
            type = type,
            title = title.trim().ifBlank { "Rangefinder waypoint" },
            lat = sentPointLat,
            lon = sentPointLon,
            facingBearingDeg = headingDeg,
            visibility = PinVisibility.PRIVATE_VAULT,
            notes = notes,
            createdAtUtc = nowUtc,
            updatedAtUtc = nowUtc
        )
    }
}

object RangefinderWaypointPolicy {
    /** Longest range accepted — matches RemoteMarker.MAX_RANGE_METERS (100 km). */
    const val MAX_DIST_METERS = 100_000.0

    /** Longest heading-accuracy window accepted (a full half-circle of doubt). */
    const val MAX_HEADING_ACCURACY_DEG = 180.0

    fun forStorage(data: RangefinderWaypointData): RangefinderWaypointData {
        require(data.distMeters.isFinite() && data.distMeters > 0.0 && data.distMeters <= MAX_DIST_METERS) {
            "Range must be > 0 and <= $MAX_DIST_METERS m"
        }
        require(data.headingDeg.isFinite() && data.headingDeg in 0.0..<360.0) {
            "Heading must be finite and in 0–360°"
        }
        require(data.headingAccuracyDeg == null ||
            (data.headingAccuracyDeg.isFinite() && data.headingAccuracyDeg in 0.0..MAX_HEADING_ACCURACY_DEG)) {
            "Heading accuracy must be in 0–$MAX_HEADING_ACCURACY_DEG°"
        }
        require(data.sentPointLat.isFinite() && data.sentPointLat in -90.0..90.0) { "Invalid sent-point latitude" }
        require(data.sentPointLon.isFinite() && data.sentPointLon in -180.0..180.0) { "Invalid sent-point longitude" }
        require(data.observerLat.isFinite() && data.observerLat in -90.0..90.0) { "Invalid observer latitude" }
        require(data.observerLon.isFinite() && data.observerLon in -180.0..180.0) { "Invalid observer longitude" }
        require(data.declinationDegApplied == null || data.declinationDegApplied.isFinite()) {
            "Declination must be finite"
        }
        return data
    }
}

@Entity(tableName = "drone_missions")
data class DroneMissionEntity(
    @PrimaryKey @ColumnInfo(name = "mission_id") val id: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "adapter_type") val adapterType: String,
    @ColumnInfo(name = "home_lat") val homeLat: Double,
    @ColumnInfo(name = "home_lon") val homeLon: Double,
    @ColumnInfo(name = "waypoints_json") val waypointsJson: String,
    @ColumnInfo(name = "rth_altitude_m") val rthAltitudeM: Double,
    @ColumnInfo(name = "vlos_confirmed") val vlosConfirmed: Boolean,
    @ColumnInfo(name = "dnr_compliance_ack") val lawfulNonHuntingConfirmed: Boolean,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "captured_media_json", defaultValue = "[]") val capturedMediaJson: String = "[]",
    @ColumnInfo(name = "created_at_utc") val createdAtUtc: Long
)

fun ReconMissionPlan.toDroneMissionEntity(): DroneMissionEntity = DroneMissionEntity(
    id = id,
    name = name,
    adapterType = "DJI_WPML",
    homeLat = homeLat,
    homeLon = homeLon,
    waypointsJson = Json.encodeToString(waypoints),
    rthAltitudeM = rthAltitudeM,
    vlosConfirmed = vlosConfirmed,
    lawfulNonHuntingConfirmed = lawfulNonHuntingConfirmed,
    status = "PLANNED",
    capturedMediaJson = "[]",
    createdAtUtc = createdAtUtc
)

fun DroneMissionEntity.toMissionPlan(): ReconMissionPlan = ReconMissionPlan(
    id = id,
    name = name,
    homeLat = homeLat,
    homeLon = homeLon,
    waypoints = Json.decodeFromString<List<ReconWaypoint>>(waypointsJson),
    rthAltitudeM = rthAltitudeM,
    vlosConfirmed = vlosConfirmed,
    lawfulNonHuntingConfirmed = lawfulNonHuntingConfirmed,
    createdAtUtc = createdAtUtc
)
