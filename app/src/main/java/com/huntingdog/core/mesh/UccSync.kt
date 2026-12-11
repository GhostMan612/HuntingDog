// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * UCC sync (REA pass 2, pattern 8H) — per-type synchronizers, ahead-of-mesh
 * flags, and permission lists, reimplemented fresh in Kotlin for HuntingDog.
 *
 * Behavioral spec only, from onX Hunt 26.44.0 (version code 1125, package
 * `onxmaps.hunt`): user-created content (markups, collections, photos,
 * routes) syncs through a WorkManager-driven orchestrator with per-type
 * synchronizers and per-type sync status; each object carries its sync
 * position on the entity itself (`isOnServer`, `isAheadOfServer`,
 * `isDeleted`, `lastUpdatedOnServer`); sharing is permission-list based
 * (`MarkupPermissions`: a list, not a single owner flag; "Shared by %s" /
 * "Originally shared by %s"; bulk actions on others' items refused);
 * deletions are staged by sync, not applied immediately. onX Hunt is
 * proprietary — ideas-only, no source copied, no decompiled code read
 * while writing this file; only the behavioral spec in
 * `~/workspace/huntingdog/rea/pass2-workers/onx-hunt-decomp.md` (8H) was
 * used. See also `rea-pass-2-2026-12-07.md`, section 8, pattern 8H.
 *
 * THE SYNC PEER HERE IS THE MESH, NOT A SERVER. HuntingDog has no server
 * sync code and this file adds none. The onX flag names are kept so the
 * pattern maps 1:1 to the spec, but their meaning is redefined for the
 * mesh:
 * - `isOnServer` = at least one mesh peer has confirmed it holds this
 *   object. It never means a server holds it, because there is no server.
 * - `isAheadOfServer` = this device holds a newer version than any mesh
 *   peer has confirmed (local edits, imports, or staged deletions not yet
 *   acknowledged by a peer).
 * - `isDeleted` = deletion STAGED by sync. The entity is retained in the
 *   vault and hidden from sharing until a peer confirms the deletion;
 *   only then may the caller hard-delete it. Staging never deletes.
 * - `lastUpdatedOnServer` = the last peer-confirmed update timestamp for
 *   the object (epoch millis UTC), or null when no peer has confirmed it.
 *
 * What this file IS: the per-type synchronizer registry with per-type
 * status, the sync-position state machine (local change / peer confirm /
 * staged deletion / import), the permission-list model with owner-gated
 * bulk actions and "shared by" attribution, and the entity flag carrier
 * ([SyncFlagCarrier]) that [com.huntingdog.data.vault.VaultPin],
 * [com.huntingdog.data.vault.BreadcrumbTrack], and
 * [com.huntingdog.data.vault.PinGroup] implement. The registry is the
 * source of truth for sync position; the flags on the entity are the
 * convenient on-entity mirror (same `@Ignore` body-var precedent as
 * `VaultPin.groupId` — Room does not persist them, `copy()` does not
 * carry them, callers must re-apply them; see
 * [copySyncFlagsFrom]). Persisting sync position needs a Room migration
 * plus a regenerated `app/schemas/...` JSON, which requires the Android
 * toolchain — that is the follow-up, not this PR.
 *
 * What this file is NOT (follow-up, labelled here so it is not mistaken
 * for done):
 * - Transport wiring: nothing here calls [AndroidMeshTransport] or
 *   [MantlePacketCodec]. [UccSynchronizer] is the seam — its
 *   `nextOutbound` / `applyInbound` are the points where a mesh packet
 *   crosses, and the orchestrator that drives synchronizers when a peer
 *   is in range (onX's WorkManager-driven `UccSyncOrchestrator`) does
 *   not exist yet. The QField 5B delta journal
 *   ([com.huntingdog.data.vault.DeltaJournal]) is the sync unit the
 *   synchronizers will carry; this registry tracks position, the journal
 *   carries content.
 * - No conflict-resolution policy beyond [UccSyncStatus.CONFLICT]: when
 *   a peer offers a version newer than the local one while this device
 *   is ahead, the type is marked CONFLICT and the merge is the
 *   follow-up's decision, not a silent overwrite here.
 * - [MarkupPermissions] is not yet attached to a pin/group share flow;
 *   the list, the owner gate, and the attribution live here, the UI
 *   share action that grants them is follow-up.
 */
enum class UccSyncType {
    /** Markups: pins / waypoints ([com.huntingdog.data.vault.VaultPin]). */
    @SerialName("markup") MARKUP,
    /** Collections: pin groups ([com.huntingdog.data.vault.PinGroup]). */
    @SerialName("collection") COLLECTION,
    /** Photos: attachments pinned at a capture location. No photo entity exists yet. */
    @SerialName("photo") PHOTO,
    /** Routes: breadcrumb tracks ([com.huntingdog.data.vault.BreadcrumbTrack]). */
    @SerialName("route") ROUTE
}

/** Per-type sync status (onX 8H: `updateSyncStatusForType` / `setSyncStatusIdle`). */
enum class UccSyncStatus {
    /** Nothing outstanding for this type. */
    @SerialName("idle") IDLE,
    /** A sync pass for this type is in progress. */
    @SerialName("syncing") SYNCING,
    /** Local changes (or staged deletions) await a peer. */
    @SerialName("pending") PENDING,
    /** A peer offered a newer version while this device was ahead — merge owed, never a silent overwrite. */
    @SerialName("conflict") CONFLICT,
    /** The last sync attempt for this type failed. */
    @SerialName("error") ERROR
}

/**
 * The four sync-position flags, as carried on an entity. Implemented by
 * [com.huntingdog.data.vault.VaultPin],
 * [com.huntingdog.data.vault.BreadcrumbTrack], and
 * [com.huntingdog.data.vault.PinGroup] as `@Ignore` body vars (Room does
 * not persist them; `copy()` does not carry them — see [copySyncFlagsFrom]).
 * `isDeleted` means deletion STAGED, never applied: the entity stays in
 * the vault until a peer confirms the deletion.
 */
interface SyncFlagCarrier {
    var isOnServer: Boolean
    var isAheadOfServer: Boolean
    var isDeleted: Boolean
    var lastUpdatedOnServer: Long?
}

/**
 * Copies the four sync-position flags from [source] onto this carrier.
 * Use after every `copy()` of a flagged entity — `copy()` drops the
 * `@Ignore` body vars, exactly as it drops `VaultPin.groupId`.
 */
fun <T : SyncFlagCarrier> T.copySyncFlagsFrom(source: SyncFlagCarrier): T = also {
    it.isOnServer = source.isOnServer
    it.isAheadOfServer = source.isAheadOfServer
    it.isDeleted = source.isDeleted
    it.lastUpdatedOnServer = source.lastUpdatedOnServer
}

/**
 * Sync position for one entity, as held by the registry. Serializable so
 * it can ride in exchange formats and diagnostics; the entity-side mirror
 * is [SyncFlagCarrier]. `deletionStagedAtUtc` / `deletionStagedByPeerId`
 * record a staged deletion (onX `OfflineMap.deletionStagedBySync`); both
 * are null when no deletion is staged. `lastSyncedAtUtc` is the last time
 * a mesh peer confirmed this entity, or null when no peer ever has.
 */
@Serializable
data class UccSyncState(
    val type: UccSyncType,
    val entityId: String,
    val isOnServer: Boolean = false,
    val isAheadOfServer: Boolean = false,
    val isDeleted: Boolean = false,
    val lastUpdatedOnServer: Long? = null,
    val deletionStagedAtUtc: Long? = null,
    val deletionStagedByPeerId: String? = null,
    val lastSyncedAtUtc: Long? = null
)

/**
 * One synchronizer per [UccSyncType] (onX 8H: `sync/markups`,
 * `sync/collections`, `sync/photo`, `sync/routes`). The registry owns
 * status and position; the synchronizer owns the per-type payload shape.
 * `nextOutbound` / `applyInbound` are the transport seam and are NOT
 * wired to [AndroidMeshTransport] in this PR — see the file header.
 */
interface UccSynchronizer {
    val type: UccSyncType

    /** Entity ids this synchronizer still has to offer to the mesh. */
    fun pendingEntityIds(): List<String>

    /**
     * The next outbound payload for [entityId], or null when there is
     * nothing to send. The bytes are the synchronizer's own encoding
     * (the QField 5B delta journal is the sync unit); the transport
     * framing is the follow-up's job.
     */
    fun nextOutbound(entityId: String): ByteArray?

    /** Apply one inbound payload received from a mesh peer. */
    fun applyInbound(entityId: String, payload: ByteArray): Result<Unit>
}

/**
 * Per-type synchronizer registry with per-type sync status (onX 8H: the
 * UCC sync orchestrator's per-type shape, without the orchestrator).
 * Thread-safe: all state sits behind one lock, mirroring the transport's
 * `synchronized` discipline. Pure in-memory state machine — no I/O, no
 * transport calls, no server of any kind.
 */
class UccSyncRegistry {
    private val lock = Any()
    private val states = mutableMapOf<Pair<UccSyncType, String>, UccSyncState>()
    private val statuses = mutableMapOf<UccSyncType, UccSyncStatus>()
    private val synchronizers = mutableMapOf<UccSyncType, UccSynchronizer>()

    /** Registers the synchronizer for its type. One per type; a second registration throws. */
    fun register(synchronizer: UccSynchronizer) {
        synchronized(lock) {
            require(!synchronizers.containsKey(synchronizer.type)) {
                "A synchronizer is already registered for ${synchronizer.type}"
            }
            synchronizers[synchronizer.type] = synchronizer
        }
    }

    fun synchronizerFor(type: UccSyncType): UccSynchronizer? = synchronized(lock) { synchronizers[type] }

    /** Per-type sync status; IDLE when the type has never been touched. */
    fun statusFor(type: UccSyncType): UccSyncStatus = synchronized(lock) { statuses[type] ?: UccSyncStatus.IDLE }

    fun setStatus(type: UccSyncType, status: UccSyncStatus) {
        synchronized(lock) { statuses[type] = status }
    }

    fun stateFor(type: UccSyncType, entityId: String): UccSyncState? =
        synchronized(lock) { states[type to entityId] }

    fun statesFor(type: UccSyncType): List<UccSyncState> =
        synchronized(lock) { states.filterKeys { it.first == type }.values.sortedBy { it.entityId } }

    /** Types with at least one entity ahead of the mesh. */
    fun pendingTypes(): Set<UccSyncType> =
        synchronized(lock) { states.values.filter { it.isAheadOfServer }.map { it.type }.toSet() }

    /** Entities with a deletion staged (retained in the vault, awaiting peer confirmation). */
    fun stagedDeletions(): List<UccSyncState> =
        synchronized(lock) { states.values.filter { it.isDeleted }.sortedBy { it.entityId } }

    /**
     * Records a local change: the entity is ahead of the mesh until a
     * peer confirms it. The type goes PENDING unless a sync pass is
     * already running. A staged deletion is left untouched — editing an
     * entity whose deletion is staged does not silently un-stage it;
     * [cancelStagedDeletion] is the only path that withdraws a staging.
     */
    fun markLocalChange(type: UccSyncType, entityId: String): UccSyncState = synchronized(lock) {
        val next = (states[type to entityId] ?: UccSyncState(type, entityId))
            .copy(isAheadOfServer = true)
        states[type to entityId] = next
        if (statuses[type] != UccSyncStatus.SYNCING) statuses[type] = UccSyncStatus.PENDING
        next
    }

    /**
     * Records a mesh peer confirming it holds this entity at
     * [peerUpdatedUtc] (the peer's update timestamp for the object, or
     * null when the peer confirms presence without a timestamp). The
     * entity is no longer ahead; the type returns to IDLE when nothing
     * of that type is still ahead.
     */
    fun markConfirmedByPeer(
        type: UccSyncType,
        entityId: String,
        peerUpdatedUtc: Long?,
        nowUtc: Long
    ): UccSyncState = synchronized(lock) {
        val current = states[type to entityId] ?: UccSyncState(type, entityId)
        val next = current.copy(
            isOnServer = true,
            isAheadOfServer = false,
            lastUpdatedOnServer = peerUpdatedUtc ?: current.lastUpdatedOnServer,
            lastSyncedAtUtc = nowUtc
        )
        states[type to entityId] = next
        refreshStatusLocked(type)
        next
    }

    /**
     * Records content imported from a file (GeoJSON/GPX/KML) or a QR
     * pack: it exists only on this device until a mesh peer confirms
     * it, so it is ahead-of-mesh and not on any peer. A foreign
     * `isOnServer` / `isDeleted` is NEVER trusted from an import —
     * staged deletions travel via the delta journal, not file import
     * (see [com.huntingdog.data.map.SpatialExchangeCodec]).
     */
    fun markImported(type: UccSyncType, entityId: String, lastUpdatedOnServer: Long? = null): UccSyncState =
        synchronized(lock) {
            val next = (states[type to entityId] ?: UccSyncState(type, entityId)).copy(
                isOnServer = false,
                isAheadOfServer = true,
                isDeleted = false,
                deletionStagedAtUtc = null,
                deletionStagedByPeerId = null,
                lastUpdatedOnServer = lastUpdatedOnServer
            )
            states[type to entityId] = next
            if (statuses[type] != UccSyncStatus.SYNCING) statuses[type] = UccSyncStatus.PENDING
            next
        }

    /**
     * Stages a deletion: marks the entity deleted WITHOUT removing it.
     * The entity stays in the vault (and stops being exported — see
     * [com.huntingdog.data.map.SpatialExchangeCodec]) until a peer
     * confirms the deletion via [confirmStagedDeletion], which is the
     * only path that releases the entity for hard deletion. [byPeerId]
     * is the local peer id staging the deletion, or the remote peer id
     * when the deletion arrived over the mesh.
     */
    fun stageDeletion(type: UccSyncType, entityId: String, byPeerId: String, nowUtc: Long): UccSyncState =
        synchronized(lock) {
            val next = (states[type to entityId] ?: UccSyncState(type, entityId)).copy(
                isDeleted = true,
                isAheadOfServer = true,
                deletionStagedAtUtc = nowUtc,
                deletionStagedByPeerId = byPeerId
            )
            states[type to entityId] = next
            if (statuses[type] != UccSyncStatus.SYNCING) statuses[type] = UccSyncStatus.PENDING
            next
        }

    /**
     * A mesh peer confirmed the staged deletion. Removes the registry
     * entry and returns the staged state so the caller can now
     * hard-delete the entity. Returns null when no deletion was staged.
     */
    fun confirmStagedDeletion(type: UccSyncType, entityId: String): UccSyncState? = synchronized(lock) {
        val current = states[type to entityId] ?: return@synchronized null
        require(current.isDeleted) { "No deletion is staged for $type/$entityId" }
        states.remove(type to entityId)
        refreshStatusLocked(type)
        current
    }

    /**
     * Withdraws a staged deletion: the entity lives on, still
     * ahead-of-mesh (the un-delete is itself a local change). Returns
     * null when the entity has no registry state.
     */
    fun cancelStagedDeletion(type: UccSyncType, entityId: String): UccSyncState? = synchronized(lock) {
        val current = states[type to entityId] ?: return@synchronized null
        if (!current.isDeleted) return@synchronized current
        val next = current.copy(
            isDeleted = false,
            isAheadOfServer = true,
            deletionStagedAtUtc = null,
            deletionStagedByPeerId = null
        )
        states[type to entityId] = next
        if (statuses[type] != UccSyncStatus.SYNCING) statuses[type] = UccSyncStatus.PENDING
        next
    }

    /** Writes the registry state for [entityId] onto the entity's flag mirror. No-op when unknown. */
    fun applyTo(type: UccSyncType, entityId: String, carrier: SyncFlagCarrier) {
        val state = stateFor(type, entityId) ?: return
        carrier.isOnServer = state.isOnServer
        carrier.isAheadOfServer = state.isAheadOfServer
        carrier.isDeleted = state.isDeleted
        carrier.lastUpdatedOnServer = state.lastUpdatedOnServer
    }

    /** Reads the entity's flag mirror into the registry (create if absent). */
    fun captureFrom(type: UccSyncType, entityId: String, carrier: SyncFlagCarrier): UccSyncState =
        synchronized(lock) {
            val current = states[type to entityId]
            val next = UccSyncState(
                type = type,
                entityId = entityId,
                isOnServer = carrier.isOnServer,
                isAheadOfServer = carrier.isAheadOfServer,
                isDeleted = carrier.isDeleted,
                lastUpdatedOnServer = carrier.lastUpdatedOnServer,
                deletionStagedAtUtc = current?.deletionStagedAtUtc,
                deletionStagedByPeerId = current?.deletionStagedByPeerId,
                lastSyncedAtUtc = current?.lastSyncedAtUtc
            )
            states[type to entityId] = next
            next
        }

    private fun refreshStatusLocked(type: UccSyncType) {
        if (statuses[type] == UccSyncStatus.SYNCING || statuses[type] == UccSyncStatus.CONFLICT) return
        statuses[type] = if (states.values.any { it.type == type && it.isAheadOfServer }) {
            UccSyncStatus.PENDING
        } else {
            UccSyncStatus.IDLE
        }
    }
}

/** What a grantee may do with a shared object. */
enum class MarkupPermissionLevel {
    @SerialName("view") VIEW,
    @SerialName("edit") EDIT
}

/** One entry in a [MarkupPermissions] list: a mesh peer id and its level. */
@Serializable
data class MarkupPermission(val peerId: String, val level: MarkupPermissionLevel)

/**
 * Permission list on a shared object (onX 8H: `MarkupPermissions` — a
 * list, not a single owner flag). `ownerPeerId` is the peer that owns the
 * object; `sharedByPeerId` / `originallySharedByPeerId` are the
 * attribution ("Shared by %s" / "Originally shared by %s"). The owner
 * is always allowed; grantees are allowed only at their listed level.
 * Peer ids are mesh peer ids, never server accounts — there is no server.
 */
@Serializable
data class MarkupPermissions(
    val ownerPeerId: String,
    val permissions: List<MarkupPermission> = emptyList(),
    val sharedByPeerId: String? = null,
    val originallySharedByPeerId: String? = null
)

object MarkupPermissionPolicy {
    /** The owner, or any grantee at VIEW or EDIT, may view. */
    fun canView(actorPeerId: String, permissions: MarkupPermissions): Boolean =
        actorPeerId == permissions.ownerPeerId ||
            permissions.permissions.any { it.peerId == actorPeerId }

    /** The owner, or a grantee at EDIT, may edit. */
    fun canEdit(actorPeerId: String, permissions: MarkupPermissions): Boolean =
        actorPeerId == permissions.ownerPeerId ||
            permissions.permissions.any { it.peerId == actorPeerId && it.level == MarkupPermissionLevel.EDIT }

    /**
     * Bulk actions on others' items are refused (onX 8H: "You can't
     * update the items in a folder if they're owned by others"). Only
     * the owner may run a bulk action over the object.
     */
    fun canBulkAction(actorPeerId: String, permissions: MarkupPermissions): Boolean =
        actorPeerId == permissions.ownerPeerId

    /**
     * The owner grants (or replaces) [granteePeerId]'s level. Only the
     * owner may grant; anyone else throws.
     */
    fun grant(
        permissions: MarkupPermissions,
        actorPeerId: String,
        granteePeerId: String,
        level: MarkupPermissionLevel
    ): MarkupPermissions {
        require(actorPeerId == permissions.ownerPeerId) { "Only the owner may grant permissions" }
        require(granteePeerId.isNotBlank()) { "Grantee peer id is required" }
        require(granteePeerId != permissions.ownerPeerId) { "The owner already has full access" }
        val kept = permissions.permissions.filter { it.peerId != granteePeerId }
        return permissions.copy(permissions = (kept + MarkupPermission(granteePeerId, level)).sortedBy { it.peerId })
    }

    /** The owner revokes [granteePeerId]. Only the owner may revoke; anyone else throws. */
    fun revoke(permissions: MarkupPermissions, actorPeerId: String, granteePeerId: String): MarkupPermissions {
        require(actorPeerId == permissions.ownerPeerId) { "Only the owner may revoke permissions" }
        return permissions.copy(permissions = permissions.permissions.filter { it.peerId != granteePeerId })
    }

    /**
     * "Shared by %s" / "Originally shared by %s" attribution lines, in
     * that order, skipping whichever side is unknown.
     */
    fun attribution(permissions: MarkupPermissions): List<String> = listOfNotNull(
        permissions.sharedByPeerId?.let { "Shared by $it" },
        permissions.originallySharedByPeerId?.let { "Originally shared by $it" }
    )
}
