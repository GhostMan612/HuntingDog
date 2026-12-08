// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * Versioned JSON delta journal for offline mesh sync.
 *
 * Design observed in QField's DeltaFileWrapper (opengisch/QField,
 * `src/core/qfieldcloud/qfdeltafilewrapper.cpp` / `.h`, GPL-2.0-or-later),
 * reimplemented here from scratch in Kotlin for HuntingDog (MIT). No QField
 * code was pasted: only the observed design was carried over — every offline
 * edit is journaled as a versioned `create` / `patch` / `delete` delta
 * carrying old+new feature snapshots, keyed by both the local primary key
 * and the source primary key, applicable forward, applicable in reverse
 * (discard local changes), and revertible per delta by UUID, with
 * attachments as filename-to-checksum pairs.
 *
 * HuntingDog adaptations (deliberate divergences from the observed design):
 * - The journal lives in the vault database as the `delta_journal` Room
 *   table, not in a file. Ordering is the list order, persisted as a
 *   `sequence` column; the JSON is the sync unit, the row is the store.
 * - Features are HuntingDog pins and breadcrumb tracks. A snapshot's
 *   `attributes` carry the whole serialized [VaultPin] / [BreadcrumbTrack]
 *   (the same encoding [com.huntingdog.data.map.SpatialExchangeCodec] uses
 *   for GeoJSON properties); `geometry` is a GeoJSON geometry mirrored from
 *   the feature, not the authority — attributes are. QField stores geometry
 *   as WKT; there is no WKT here because HuntingDog has no WKT parser and
 *   GeoJSON is already the in-app interchange.
 * - Local layer ids are the vault table names (`tactical_pins`,
 *   `breadcrumb_tracks`); the source layer id is whatever the origin
 *   dataset calls the same layer, so a received journal can be applied
 *   against local tables. [toJsonForPush] substitutes source ids for local
 *   ids, which is the serialized form the package spec consumes.
 * - QField's `exportId` / `clientId` (QFieldCloud export tracking) have no
 *   HuntingDog equivalent and are omitted. QField's packaging job,
 *   resumable transfers, and auto-push state machine are NOT built here —
 *   a sibling spec PR covers that design; this journal is the sync unit it
 *   consumes.
 * - Apply is upsert-tolerant where QField is strict: a forward `patch`
 *   inserts when the base never arrived, and a reversed `delete` re-adds
 *   the old snapshot by upsert, because mesh delivery is unordered and a
 *   missing base must not fail the whole journal. A forward `create` for
 *   an already-present feature still fails — that is a real conflict.
 * - When two patches fold, the latest attachment checksum wins. QField's
 *   merge keeps the *first* new checksum for a filename that was already
 *   present, which reads as a latent bug (a replaced attachment would keep
 *   the stale checksum); this implementation keeps the latest.
 * - A `delete` after a `patch` keeps the patch and appends the delete,
 *   exactly as observed — the patch is the undo history for the delete.
 *
 * Out of scope, by design: conflict resolution against a remote journal,
 * the packaging job, and any auto-push timer. Those belong to the package
 * spec PR that consumes this journal.
 */

/** Wire version of the delta format. Deltas written by another version are rejected. */
const val DELTA_FORMAT_VERSION = "1.0"

/** Local layer id for vault pins: the `tactical_pins` table. */
const val LAYER_PINS = "tactical_pins"

/** Local layer id for breadcrumb tracks: the `breadcrumb_tracks` table. */
const val LAYER_TRACKS = "breadcrumb_tracks"

private val journalJson = Json { ignoreUnknownKeys = true }

enum class DeltaMethod {
    @SerialName("create") CREATE,
    @SerialName("patch") PATCH,
    @SerialName("delete") DELETE
}

/**
 * One side of a delta: the feature as it was (`old`) or as it became
 * (`new`). `geometry` is a GeoJSON geometry mirrored from the feature;
 * `attributes` is the whole serialized feature and is authoritative.
 * `filesSha256` maps attachment filename to SHA-256 checksum.
 * `isSnapshot` marks a complete pre-change snapshot (the `old` side of a
 * patch when the caller asked to store one); the `new` side is never a
 * snapshot.
 */
@Serializable
data class FeatureSnapshot(
    val geometry: JsonObject? = null,
    val attributes: JsonObject = JsonObject(emptyMap()),
    @SerialName("files_sha256") val filesSha256: Map<String, String> = emptyMap(),
    @SerialName("is_snapshot") val isSnapshot: Boolean = false
) {
    companion object {
        fun fromPin(pin: VaultPin, attachments: Map<String, String> = emptyMap(), isSnapshot: Boolean = false): FeatureSnapshot =
            FeatureSnapshot(
                geometry = buildJsonObject {
                    put("type", JsonPrimitive("Point"))
                    put("coordinates", buildJsonArray {
                        add(JsonPrimitive(pin.lon)); add(JsonPrimitive(pin.lat)); pin.altitudeM?.let { add(JsonPrimitive(it)) }
                    })
                },
                attributes = journalJson.encodeToJsonElement(pin).jsonObject,
                filesSha256 = attachments,
                isSnapshot = isSnapshot
            )

        fun fromTrack(track: BreadcrumbTrack, attachments: Map<String, String> = emptyMap(), isSnapshot: Boolean = false): FeatureSnapshot =
            FeatureSnapshot(
                geometry = buildJsonObject {
                    put("type", JsonPrimitive("LineString"))
                    put("coordinates", buildJsonArray {
                        track.points.forEach { point ->
                            add(buildJsonArray {
                                add(JsonPrimitive(point.lon)); add(JsonPrimitive(point.lat)); point.altitudeM?.let { add(JsonPrimitive(it)) }
                            })
                        }
                    })
                },
                attributes = journalJson.encodeToJsonElement(track).jsonObject,
                filesSha256 = attachments,
                isSnapshot = isSnapshot
            )
    }

    /** Decode the authoritative attributes back into a feature for [layerId]. */
    fun materialize(layerId: String): DeltaFeature = when (layerId) {
        LAYER_PINS -> DeltaFeature.Pin(journalJson.decodeFromJsonElement<VaultPin>(attributes))
        LAYER_TRACKS -> DeltaFeature.Track(journalJson.decodeFromJsonElement<BreadcrumbTrack>(attributes))
        else -> throw IllegalArgumentException("Unknown delta layer: $layerId")
    }
}

/** A feature as carried by a delta, decoded from its snapshot's attributes. */
sealed interface DeltaFeature {
    val layerId: String
    val localPk: String

    data class Pin(val pin: VaultPin) : DeltaFeature {
        override val layerId: String = LAYER_PINS
        override val localPk: String = pin.id
    }

    data class Track(val track: BreadcrumbTrack) : DeltaFeature {
        override val layerId: String = LAYER_TRACKS
        override val localPk: String = track.id
    }
}

/** One journaled change. `old` is absent for creates, `new` is absent for deletes. */
@Serializable
data class DeltaEntry(
    val uuid: String,
    val method: DeltaMethod,
    val localLayerId: String,
    val sourceLayerId: String,
    val localPk: String,
    val sourcePk: String,
    val old: FeatureSnapshot? = null,
    val new: FeatureSnapshot? = null,
    val createdAtUtc: Long
) {
    fun validate() {
        require(uuid.isNotBlank()) { "Delta is missing a valid uuid" }
        require(localLayerId.isNotBlank() && sourceLayerId.isNotBlank()) { "Delta $uuid is missing a layer id" }
        require(localPk.isNotBlank()) { "Delta $uuid is missing a local primary key" }
        when (method) {
            DeltaMethod.CREATE -> {
                require(new != null) { "Create delta $uuid has no new snapshot" }
                require(old == null) { "Create delta $uuid must not carry an old snapshot" }
            }
            DeltaMethod.DELETE -> {
                require(old != null) { "Delete delta $uuid has no old snapshot" }
                require(new == null) { "Delete delta $uuid must not carry a new snapshot" }
            }
            DeltaMethod.PATCH -> {
                require(old != null && new != null) { "Patch delta $uuid needs old and new snapshots" }
            }
        }
    }
}

/** The store a journal applies against: the vault, or an in-memory fake in tests. */
interface DeltaFeatureStore {
    /** Strict insert: fails when a feature with the same key already exists. */
    suspend fun insert(feature: DeltaFeature)

    /** Upsert: replaces when present, inserts when the base never arrived. */
    suspend fun update(feature: DeltaFeature)

    /** Idempotent delete: succeeds when the feature is already gone. */
    suspend fun delete(layerId: String, localPk: String)

    suspend fun find(layerId: String, localPk: String): DeltaFeature?
}

/** [DeltaFeatureStore] over the vault DAO. */
class VaultDeltaFeatureStore(private val dao: VaultDao) : DeltaFeatureStore {
    override suspend fun insert(feature: DeltaFeature) = when (feature) {
        is DeltaFeature.Pin -> dao.insertPin(VaultPolicy.forStorage(feature.pin))
        is DeltaFeature.Track -> dao.insertTrack(feature.track)
    }

    override suspend fun update(feature: DeltaFeature) {
        // Block body (not `= when`): the branches end in if-without-else,
        // which is illegal as an expression value.
        when (feature) {
            is DeltaFeature.Pin -> {
                val stored = VaultPolicy.forStorage(feature.pin)
                if (dao.updatePin(stored) != 1) dao.insertPin(stored)
            }
            is DeltaFeature.Track -> {
                if (dao.updateTrack(feature.track) != 1) dao.insertTrack(feature.track)
            }
        }
    }

    override suspend fun delete(layerId: String, localPk: String) = when (layerId) {
        LAYER_PINS -> dao.deletePin(localPk, System.currentTimeMillis())
        LAYER_TRACKS -> dao.deleteTrack(localPk)
        else -> throw IllegalArgumentException("Unknown delta layer: $layerId")
    }

    override suspend fun find(layerId: String, localPk: String): DeltaFeature? = when (layerId) {
        LAYER_PINS -> dao.pins().firstOrNull { it.id == localPk }?.let { DeltaFeature.Pin(it) }
        LAYER_TRACKS -> dao.trackById(localPk)?.let { DeltaFeature.Track(it) }
        else -> throw IllegalArgumentException("Unknown delta layer: $layerId")
    }
}

sealed interface DeltaApplyResult {
    data class Success(val appliedCount: Int) : DeltaApplyResult
    data class Failure(val appliedCount: Int, val failedUuid: String, val reason: String) : DeltaApplyResult
}

@Serializable
internal data class DeltaJournalDocument(
    val version: String,
    val id: String,
    @SerialName("project") val projectId: String,
    val deltas: List<DeltaEntry>
)

/**
 * An ordered, versioned journal of offline edits. The list order is the
 * application order; the journal is the sync unit the package spec
 * consumes. New edits fold into pending deltas for the same feature
 * (create+patch folds into the create, create+delete cancels out,
 * patch+patch merges), so the journal always holds the net change per
 * feature, not every keystroke.
 */
class DeltaJournal(
    val id: String = UUID.randomUUID().toString(),
    val projectId: String,
    deltas: List<DeltaEntry> = emptyList()
) {
    private val _deltas: MutableList<DeltaEntry> = deltas.toMutableList()

    /** Deltas in application order. */
    val deltas: List<DeltaEntry> get() = _deltas.toList()

    val count: Int get() = _deltas.size
    val addedCount: Int get() = _deltas.count { it.method == DeltaMethod.CREATE }
    val editedCount: Int get() = _deltas.count { it.method == DeltaMethod.PATCH }
    val deletedCount: Int get() = _deltas.count { it.method == DeltaMethod.DELETE }

    /** Local layer ids that have pending deltas, in first-appearance order. */
    fun deltaLayerIds(): List<String> = _deltas.map { it.localLayerId }.distinct()

    fun isCreatedFeature(layerId: String, localPk: String): Boolean =
        _deltas.any { it.method == DeltaMethod.CREATE && it.localLayerId == layerId && it.localPk == localPk }

    /**
     * Journal a feature creation. A pending delete for the same feature is
     * undone instead (returns null, no delta added): the delete never left
     * the device, so the feature is simply back. A pending create or patch
     * for the same feature is a caller bug and throws.
     */
    fun addCreate(
        localLayerId: String,
        sourceLayerId: String,
        localPk: String,
        sourcePk: String,
        newSnapshot: FeatureSnapshot,
        nowUtc: Long = System.currentTimeMillis()
    ): DeltaEntry? {
        require(localLayerId.isNotBlank() && sourceLayerId.isNotBlank()) { "Delta needs layer ids" }
        require(localPk.isNotBlank()) { "Delta needs a local primary key" }
        val existingIndex = latestIndexFor(localLayerId, localPk)
        if (existingIndex >= 0) {
            val existing = _deltas[existingIndex]
            if (existing.method == DeltaMethod.DELETE) {
                _deltas.removeAt(existingIndex)
                return null
            }
            throw IllegalStateException(
                "Feature $localLayerId/$localPk already has a pending ${existing.method} delta"
            )
        }
        val entry = DeltaEntry(
            uuid = UUID.randomUUID().toString(), method = DeltaMethod.CREATE,
            localLayerId = localLayerId, sourceLayerId = sourceLayerId,
            localPk = localPk, sourcePk = sourcePk, new = newSnapshot, createdAtUtc = nowUtc
        )
        _deltas += entry
        return entry
    }

    /**
     * Journal a feature deletion. A pending create for the same feature is
     * removed instead (returns null): the feature never existed remotely,
     * so create+delete is nothing at all. A pending patch is kept and the
     * delete is appended after it — the patch is the undo history for the
     * delete. Deleting an already-deleted feature throws.
     */
    fun addDelete(
        localLayerId: String,
        sourceLayerId: String,
        localPk: String,
        sourcePk: String,
        oldSnapshot: FeatureSnapshot,
        nowUtc: Long = System.currentTimeMillis()
    ): DeltaEntry? {
        require(localLayerId.isNotBlank() && sourceLayerId.isNotBlank()) { "Delta needs layer ids" }
        require(localPk.isNotBlank()) { "Delta needs a local primary key" }
        val existingIndex = latestIndexFor(localLayerId, localPk)
        if (existingIndex >= 0) {
            val existing = _deltas[existingIndex]
            if (existing.method == DeltaMethod.DELETE) {
                throw IllegalStateException("Feature $localLayerId/$localPk is already deleted in this journal")
            }
            if (existing.method == DeltaMethod.CREATE) {
                _deltas.removeAt(existingIndex)
                return null
            }
        }
        val entry = DeltaEntry(
            uuid = UUID.randomUUID().toString(), method = DeltaMethod.DELETE,
            localLayerId = localLayerId, sourceLayerId = sourceLayerId,
            localPk = localPk, sourcePk = sourcePk, old = oldSnapshot, createdAtUtc = nowUtc
        )
        _deltas += entry
        return entry
    }

    /**
     * Journal a feature edit. Folds into a pending delta for the same
     * feature: into a create (the feature is still just "created with
     * these values") or into a patch (new attributes win, old attributes
     * are filled only where the earlier patch had none, geometry is
     * replaced, the latest attachment checksum wins). A patch that leaves
     * the feature unchanged — old and new snapshots identical — is dropped
     * entirely, as is a folded patch that ends up with no actual change.
     * Patching a deleted feature throws.
     */
    fun addPatch(
        localLayerId: String,
        sourceLayerId: String,
        localPk: String,
        sourcePk: String,
        oldSnapshot: FeatureSnapshot,
        newSnapshot: FeatureSnapshot,
        storeSnapshot: Boolean = true,
        nowUtc: Long = System.currentTimeMillis()
    ): DeltaEntry? {
        require(localLayerId.isNotBlank() && sourceLayerId.isNotBlank()) { "Delta needs layer ids" }
        require(localPk.isNotBlank()) { "Delta needs a local primary key" }
        val existingIndex = latestIndexFor(localLayerId, localPk)
        if (existingIndex >= 0) {
            val existing = _deltas[existingIndex]
            when (existing.method) {
                DeltaMethod.DELETE -> throw IllegalStateException(
                    "Cannot patch $localLayerId/$localPk: it is deleted in this journal"
                )
                DeltaMethod.CREATE -> {
                    val merged = existing.copy(new = mergeNewSnapshots(requireNotNull(existing.new), newSnapshot))
                    _deltas[existingIndex] = merged
                    return merged
                }
                DeltaMethod.PATCH -> {
                    val mergedOld = mergeOldSnapshots(requireNotNull(existing.old), oldSnapshot)
                    val mergedNew = mergeNewSnapshots(requireNotNull(existing.new), newSnapshot)
                    if (!snapshotsDiffer(mergedOld, mergedNew)) {
                        _deltas.removeAt(existingIndex)
                        return null
                    }
                    val merged = existing.copy(old = mergedOld, new = mergedNew)
                    _deltas[existingIndex] = merged
                    return merged
                }
            }
        }
        val old = oldSnapshot.copy(isSnapshot = storeSnapshot)
        val new = newSnapshot.copy(isSnapshot = false)
        if (!snapshotsDiffer(old, new)) return null
        val entry = DeltaEntry(
            uuid = UUID.randomUUID().toString(), method = DeltaMethod.PATCH,
            localLayerId = localLayerId, sourceLayerId = sourceLayerId,
            localPk = localPk, sourcePk = sourcePk, old = old, new = new, createdAtUtc = nowUtc
        )
        _deltas += entry
        return entry
    }

    /** Pin convenience: journal a pin creation. */
    fun addCreatePin(
        pin: VaultPin,
        sourceLayerId: String = LAYER_PINS,
        sourcePk: String = pin.id,
        attachments: Map<String, String> = emptyMap(),
        nowUtc: Long = System.currentTimeMillis()
    ): DeltaEntry? = addCreate(
        LAYER_PINS, sourceLayerId, pin.id, sourcePk,
        FeatureSnapshot.fromPin(pin, attachments), nowUtc
    )

    /** Pin convenience: journal a pin edit. */
    fun addPatchPin(
        oldPin: VaultPin,
        newPin: VaultPin,
        sourceLayerId: String = LAYER_PINS,
        sourcePk: String = newPin.id,
        attachments: Map<String, String> = emptyMap(),
        oldAttachments: Map<String, String> = emptyMap(),
        storeSnapshot: Boolean = true,
        nowUtc: Long = System.currentTimeMillis()
    ): DeltaEntry? = addPatch(
        LAYER_PINS, sourceLayerId, newPin.id, sourcePk,
        FeatureSnapshot.fromPin(oldPin, oldAttachments, isSnapshot = storeSnapshot),
        FeatureSnapshot.fromPin(newPin, attachments),
        storeSnapshot, nowUtc
    )

    /** Pin convenience: journal a pin deletion. */
    fun addDeletePin(
        pin: VaultPin,
        sourceLayerId: String = LAYER_PINS,
        sourcePk: String = pin.id,
        attachments: Map<String, String> = emptyMap(),
        nowUtc: Long = System.currentTimeMillis()
    ): DeltaEntry? = addDelete(
        LAYER_PINS, sourceLayerId, pin.id, sourcePk,
        FeatureSnapshot.fromPin(pin, attachments), nowUtc
    )

    /** Track convenience: journal a track creation. */
    fun addCreateTrack(
        track: BreadcrumbTrack,
        sourceLayerId: String = LAYER_TRACKS,
        sourcePk: String = track.id,
        attachments: Map<String, String> = emptyMap(),
        nowUtc: Long = System.currentTimeMillis()
    ): DeltaEntry? = addCreate(
        LAYER_TRACKS, sourceLayerId, track.id, sourcePk,
        FeatureSnapshot.fromTrack(track, attachments), nowUtc
    )

    /** Track convenience: journal a track edit. */
    fun addPatchTrack(
        oldTrack: BreadcrumbTrack,
        newTrack: BreadcrumbTrack,
        sourceLayerId: String = LAYER_TRACKS,
        sourcePk: String = newTrack.id,
        attachments: Map<String, String> = emptyMap(),
        oldAttachments: Map<String, String> = emptyMap(),
        storeSnapshot: Boolean = true,
        nowUtc: Long = System.currentTimeMillis()
    ): DeltaEntry? = addPatch(
        LAYER_TRACKS, sourceLayerId, newTrack.id, sourcePk,
        FeatureSnapshot.fromTrack(oldTrack, oldAttachments, isSnapshot = storeSnapshot),
        FeatureSnapshot.fromTrack(newTrack, attachments),
        storeSnapshot, nowUtc
    )

    /** Track convenience: journal a track deletion. */
    fun addDeleteTrack(
        track: BreadcrumbTrack,
        sourceLayerId: String = LAYER_TRACKS,
        sourcePk: String = track.id,
        attachments: Map<String, String> = emptyMap(),
        nowUtc: Long = System.currentTimeMillis()
    ): DeltaEntry? = addDelete(
        LAYER_TRACKS, sourceLayerId, track.id, sourcePk,
        FeatureSnapshot.fromTrack(track, attachments), nowUtc
    )

    /**
     * Apply every delta to [store], in journal order. Stops at the first
     * failure and reports it; earlier deltas stay applied (callers that
     * need atomicity wrap the call in a Room transaction — the journal
     * itself is store-agnostic and cannot provide one).
     */
    suspend fun apply(store: DeltaFeatureStore): DeltaApplyResult {
        var applied = 0
        for (entry in _deltas) {
            val failure = try {
                applyOne(store, entry, reversed = false)
                null
            } catch (e: Exception) {
                e
            }
            if (failure != null) {
                return DeltaApplyResult.Failure(applied, entry.uuid, failure.message ?: failure.toString())
            }
            applied++
        }
        return DeltaApplyResult.Success(applied)
    }

    /**
     * Apply every delta in reverse, with old and new swapped — discarding
     * local changes. A reversed create deletes the feature, a reversed
     * patch restores the old snapshot, a reversed delete re-adds the old
     * snapshot. Reversed writes upsert, so discarding is idempotent.
     */
    suspend fun applyReversed(store: DeltaFeatureStore): DeltaApplyResult {
        var applied = 0
        for (entry in _deltas.asReversed()) {
            val failure = try {
                applyOne(store, entry, reversed = true)
                null
            } catch (e: Exception) {
                e
            }
            if (failure != null) {
                return DeltaApplyResult.Failure(applied, entry.uuid, failure.message ?: failure.toString())
            }
            applied++
        }
        return DeltaApplyResult.Success(applied)
    }

    /**
     * Revert the delta with [uuid] — and every later delta for the same
     * feature — by applying them reversed, then remove them from the
     * journal. Returns false when the uuid is unknown or the reverse
     * application fails; in the failure case the journal is untouched.
     */
    suspend fun revertDelta(uuid: String, store: DeltaFeatureStore): Boolean {
        val index = _deltas.indexOfFirst { it.uuid == uuid }
        if (index < 0) return false
        val target = _deltas[index]
        val toRevert = _deltas.subList(index, _deltas.size)
            .filter { it.localLayerId == target.localLayerId && it.localPk == target.localPk }
        val result = DeltaJournal(id, projectId, toRevert).applyReversed(store)
        if (result is DeltaApplyResult.Failure) return false
        val revertedUuids = toRevert.map { it.uuid }.toSet()
        _deltas.removeAll { it.uuid in revertedUuids }
        return true
    }

    /**
     * Attachment filenames to upload, mapped to their checksums: the new
     * checksums of creates and patches, the old checksums of deletes and
     * patches. A later delta's checksum wins for a repeated filename.
     */
    fun attachmentFileNames(): Map<String, String> {
        val files = linkedMapOf<String, String>()
        for (entry in _deltas) {
            when (entry.method) {
                DeltaMethod.CREATE -> entry.new?.filesSha256?.let { files.putAll(it) }
                DeltaMethod.PATCH -> {
                    entry.old?.filesSha256?.let { files.putAll(it) }
                    entry.new?.filesSha256?.let { files.putAll(it) }
                }
                DeltaMethod.DELETE -> entry.old?.filesSha256?.let { files.putAll(it) }
            }
        }
        return files
    }

    /** Serialize the journal as the versioned JSON delta document. */
    fun toJson(): String =
        journalJson.encodeToString(DeltaJournalDocument(DELTA_FORMAT_VERSION, id, projectId, _deltas))

    /**
     * Serialize for push: the same document with every local layer id
     * replaced by its source layer id, ready for the receiving side to
     * apply against the original layers. The journal itself is unchanged.
     * This is the serialized form the package spec consumes; the
     * packaging job and auto-push state machine are not part of this PR.
     */
    fun toJsonForPush(): String {
        val pushed = _deltas.map { it.copy(localLayerId = it.sourceLayerId) }
        return journalJson.encodeToString(DeltaJournalDocument(DELTA_FORMAT_VERSION, id, projectId, pushed))
    }

    private suspend fun applyOne(store: DeltaFeatureStore, entry: DeltaEntry, reversed: Boolean) {
        when {
            !reversed && entry.method == DeltaMethod.CREATE -> {
                val feature = requireNotNull(entry.new).materialize(entry.localLayerId)
                require(feature.localPk == entry.localPk) {
                    "Create delta ${entry.uuid} snapshot pk does not match localPk"
                }
                store.insert(feature)
            }
            !reversed && entry.method == DeltaMethod.PATCH -> {
                val feature = requireNotNull(entry.new).materialize(entry.localLayerId)
                store.update(feature)
            }
            !reversed && entry.method == DeltaMethod.DELETE ->
                store.delete(entry.localLayerId, entry.localPk)
            reversed && entry.method == DeltaMethod.CREATE ->
                store.delete(entry.localLayerId, entry.localPk)
            reversed && entry.method == DeltaMethod.PATCH -> {
                val feature = requireNotNull(entry.old).materialize(entry.localLayerId)
                store.update(feature)
            }
            reversed && entry.method == DeltaMethod.DELETE -> {
                val feature = requireNotNull(entry.old).materialize(entry.localLayerId)
                store.update(feature)
            }
        }
    }

    private fun latestIndexFor(layerId: String, localPk: String): Int =
        _deltas.indexOfLast { it.localLayerId == layerId && it.localPk == localPk }

    companion object {
        /** Parse a journal document. Rejects unknown versions and malformed deltas. */
        fun fromJson(json: String): DeltaJournal {
            val document = runCatching {
                journalJson.decodeFromString<DeltaJournalDocument>(json)
            }.getOrElse {
                throw IllegalArgumentException("Delta journal is not valid JSON: ${it.message}", it)
            }
            require(document.version == DELTA_FORMAT_VERSION) {
                "Incompatible delta format version: ${document.version} (expected $DELTA_FORMAT_VERSION)"
            }
            require(document.id.isNotBlank()) { "Delta journal is missing a valid id" }
            require(document.projectId.isNotBlank()) { "Delta journal is missing a valid project id" }
            document.deltas.forEach { it.validate() }
            return DeltaJournal(document.id, document.projectId, document.deltas)
        }
    }
}

/** New side wins: attributes and checksums overwrite, geometry is replaced when present. */
private fun mergeNewSnapshots(base: FeatureSnapshot, incoming: FeatureSnapshot): FeatureSnapshot =
    FeatureSnapshot(
        geometry = incoming.geometry ?: base.geometry,
        attributes = JsonObject(base.attributes + incoming.attributes),
        filesSha256 = base.filesSha256 + incoming.filesSha256,
        isSnapshot = false
    )

/** Old side keeps the earliest state: fills only what the earlier patch had not recorded. */
private fun mergeOldSnapshots(base: FeatureSnapshot, incoming: FeatureSnapshot): FeatureSnapshot {
    val attributes = base.attributes.toMutableMap()
    incoming.attributes.forEach { (key, value) -> attributes.putIfAbsent(key, value) }
    val files = base.filesSha256.toMutableMap()
    incoming.filesSha256.forEach { (key, value) -> files.putIfAbsent(key, value) }
    return FeatureSnapshot(
        geometry = base.geometry ?: incoming.geometry,
        attributes = JsonObject(attributes),
        filesSha256 = files,
        isSnapshot = base.isSnapshot
    )
}

/** Content comparison: snapshot flags are metadata, not content. */
private fun snapshotsDiffer(old: FeatureSnapshot, new: FeatureSnapshot): Boolean =
    old.attributes != new.attributes || old.geometry != new.geometry || old.filesSha256 != new.filesSha256

/**
 * One journaled delta, stored as a row. The full entry JSON is the source
 * of truth; the columns exist so the DAO can look a delta up by uuid, by
 * journal, or by feature without parsing JSON. `sequence` is the
 * application order within its journal (1-based, assigned on save).
 */
@Entity(
    tableName = "delta_journal",
    indices = [
        Index(value = ["journal_id", "sequence"], name = "idx_delta_journal_id"),
        Index(value = ["local_layer_id", "local_pk"], name = "idx_delta_journal_feature")
    ]
)
data class DeltaJournalEntity(
    @PrimaryKey @ColumnInfo(name = "delta_uuid") val uuid: String,
    @ColumnInfo(name = "journal_id") val journalId: String,
    @ColumnInfo(name = "project_id") val projectId: String,
    /** Wire method: "create" | "patch" | "delete". */
    val method: String,
    @ColumnInfo(name = "local_layer_id") val localLayerId: String,
    @ColumnInfo(name = "source_layer_id") val sourceLayerId: String,
    @ColumnInfo(name = "local_pk") val localPk: String,
    @ColumnInfo(name = "source_pk") val sourcePk: String,
    @ColumnInfo(name = "delta_json") val deltaJson: String,
    val sequence: Long,
    @ColumnInfo(name = "created_at_utc") val createdAtUtc: Long
)

@Dao
interface DeltaJournalDao {
    @Query("SELECT * FROM delta_journal ORDER BY journal_id, sequence")
    suspend fun all(): List<DeltaJournalEntity>

    @Query("SELECT * FROM delta_journal WHERE journal_id = :journalId ORDER BY sequence")
    suspend fun forJournal(journalId: String): List<DeltaJournalEntity>

    @Query("SELECT * FROM delta_journal WHERE delta_uuid = :uuid")
    suspend fun byUuid(uuid: String): DeltaJournalEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: DeltaJournalEntity)

    @Query("DELETE FROM delta_journal WHERE delta_uuid = :uuid")
    suspend fun deleteByUuid(uuid: String)

    @Query("DELETE FROM delta_journal WHERE journal_id = :journalId")
    suspend fun deleteJournal(journalId: String)

    @Query("SELECT COUNT(*) FROM delta_journal WHERE journal_id = :journalId")
    suspend fun countForJournal(journalId: String): Int
}

fun DeltaEntry.toEntity(journalId: String, projectId: String, sequence: Long): DeltaJournalEntity =
    DeltaJournalEntity(
        uuid = uuid, journalId = journalId, projectId = projectId,
        method = method.name.lowercase(), localLayerId = localLayerId,
        sourceLayerId = sourceLayerId, localPk = localPk, sourcePk = sourcePk,
        deltaJson = journalJson.encodeToString(this), sequence = sequence,
        createdAtUtc = createdAtUtc
    )

fun DeltaJournalEntity.toEntry(): DeltaEntry = journalJson.decodeFromString(deltaJson)

/** Persist a journal's entries in application order; sequence is the list position (1-based). */
fun DeltaJournal.toEntities(): List<DeltaJournalEntity> =
    deltas.mapIndexed { index, entry -> entry.toEntity(id, projectId, index + 1L) }

/** Rebuild a journal from its stored rows. */
fun List<DeltaJournalEntity>.toJournal(id: String, projectId: String): DeltaJournal =
    DeltaJournal(id, projectId, sortedBy { it.sequence }.map { it.toEntry() })
