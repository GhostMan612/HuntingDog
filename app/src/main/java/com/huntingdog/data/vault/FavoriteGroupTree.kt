// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Attribution: the favorites group tree below adapts the design of
// OsmAnd's FavouritesHelper (OsmAnd/src/net/osmand/plus/myplaces/
// favorites/FavouritesHelper.java, head e7d8b60, GPLv3) — a FavoriteGroup
// tree held in a flatGroups map with subtree queries, a bulkUpdateLock
// with runBulkUpdate for atomic multi-point edits, a listener list, and
// a FavoriteDeletionsJournal + FavoritePendingDeletions for crash-safe
// delete tracking. This is new Kotlin written for HuntingDog, not a copy
// of the OsmAnd source, and OsmAnd is GPLv3 vs HuntingDog's MIT, so the
// pattern is ideas-only. Deliberate divergences:
// - OsmAnd persists favorites to GPX files (FavouritesFileHelper).
//   HuntingDog groups are not a Room table yet (PinGroup has no entity;
//   VaultPin.groupId is @Ignore, in-memory only), so this manager is
//   in-memory and the journal's JSON is the persistence hook a caller
//   stores — the Room migration + schema JSON is the follow-up, not
//   this PR. Nothing here writes a file.
// - OsmAnd's special points (parking point, home/work) and per-point
//   reverse-geocode lookup (lookupAddress) are NOT built here; HuntingDog
//   has no home/work concept and no geocoder surface.
// - The tree is built on wave-1 PinGroup (REA C4, Organic Maps
//   BookmarkManager design): parentId nests those groups, and the
//   visibility cap extends from one group to the whole ancestor chain.
// - KML import already recurses nested <Folder>s but drops the parent
//   link (every subgroup imports as a flat root group), and KML export
//   emits flat folders. Teaching the codec nested folders (export) and
//   parent linkage (import) is the follow-up now unblocked by parentId;
//   this PR does not change the codec.

/** How deleteGroup treats a deleted group's descendants. */
@Serializable
enum class GroupDeleteMode {
    /** Delete the group and every group below it; their pins are ungrouped. */
    DELETE_SUBTREE,

    /** Delete only the group; its children move up to the group's parent
     * (or to root), and its own pins move to the parent group (or are
     * ungrouped when the deleted group was a root). */
    REPARENT_CHILDREN
}

/**
 * One pending (not yet confirmed-applied) group deletion, for the
 * crash-safe deletions journal. A delete is recorded here BEFORE the
 * in-memory removal and removed from the journal only AFTER the removal
 * completes, so a pending entry found at startup means a delete may not
 * have finished and the caller should re-apply it (delete the named
 * group again — the operation is idempotent over the snapshot) instead
 * of assuming the group is gone.
 */
@Serializable
data class FavoriteGroupDeletion(
    val groupId: String,
    val groupSnapshot: PinGroup,
    val descendantIds: List<String> = emptyList(),
    val deletedAtUtc: Long,
    val mode: GroupDeleteMode
)

/**
 * In-memory journal of pending group deletions. Only pending entries are
 * held — applied deletions are removed, not archived. Persist with
 * [toJson] (e.g. in DataStore or the vault) and restore with [fromJson];
 * the manager owns one journal and records into it on every delete.
 */
class FavoriteGroupDeletionJournal(initial: List<FavoriteGroupDeletion> = emptyList()) {
    private val entries = initial.toMutableList()

    fun record(entry: FavoriteGroupDeletion) {
        require(entry.groupId.isNotBlank()) { "Deletion journal entry requires a group ID" }
        require(entries.none { it.groupId == entry.groupId }) { "Group ${entry.groupId} already has a pending deletion" }
        entries += entry
    }

    fun pending(): List<FavoriteGroupDeletion> = entries.toList()

    fun isPending(groupId: String): Boolean = entries.any { it.groupId == groupId }

    fun markApplied(groupId: String) {
        entries.removeAll { it.groupId == groupId }
    }

    fun toJson(): String = Json.encodeToString(entries)

    companion object {
        fun fromJson(json: String): FavoriteGroupDeletionJournal =
            FavoriteGroupDeletionJournal(Json.decodeFromString<List<FavoriteGroupDeletion>>(json))
    }
}

/**
 * Pure tree queries over a flat [PinGroup] list. Query functions assume
 * a tree that passes [validateTree]; they fail loudly on a parent cycle
 * (a corrupt tree must never silently misbehave) but treat a missing
 * parent as a root boundary, mirroring PinGroupPolicy's leniency toward
 * a dangling pin groupId. [validateTree] is the strict gate — call it
 * on any group list from outside the manager (import, restore, sync)
 * before trusting it.
 */
object FavoriteGroupTree {
    /** Deepest allowed nesting: at most 16 edges below a root group. */
    const val MAX_DEPTH = 16

    /** Upper bound on groups in one tree, matching the exchange codec's MAX_ITEMS. */
    const val MAX_GROUPS = 10_000

    fun groupsById(groups: List<PinGroup>): Map<String, PinGroup> =
        groups.associateBy { it.id }

    /** Strict gate: duplicate ids, missing parents, cycles, depth overruns. */
    fun validateTree(groups: List<PinGroup>) {
        require(groups.size <= MAX_GROUPS) { "Favorite group tree exceeds $MAX_GROUPS groups" }
        val byId = groupsById(groups)
        require(byId.size == groups.size) { "Duplicate pin group IDs" }
        groups.forEach { PinGroupPolicy.forStorage(it) }
        groups.forEach { group ->
            val parentId = group.parentId ?: return@forEach
            require(parentId in byId) { "Pin group ${group.id} has unknown parent $parentId" }
        }
        // Cycle check: walk every chain with a visited set.
        groups.forEach { group ->
            val seen = mutableSetOf<String>()
            var current: PinGroup? = group
            while (current != null) {
                require(seen.add(current.id)) { "Pin group tree has a parent cycle at ${current.id}" }
                current = current.parentId?.let { byId[it] }
            }
        }
        groups.forEach { group ->
            require(depthOf(groups, group.id) <= MAX_DEPTH) {
                "Pin group ${group.id} exceeds max depth $MAX_DEPTH"
            }
        }
    }

    /** Direct children of [parentId] (null = root groups), sorted by id. */
    fun childrenOf(groups: List<PinGroup>, parentId: String?): List<PinGroup> =
        groups.filter { it.parentId == parentId }.sortedBy { it.id }

    fun roots(groups: List<PinGroup>): List<PinGroup> = childrenOf(groups, null)

    /** All groups below [id], excluding [id] itself, in depth-first order. */
    fun descendants(groups: List<PinGroup>, id: String): List<PinGroup> {
        val byId = groupsById(groups)
        require(id in byId) { "Unknown pin group $id" }
        val out = mutableListOf<PinGroup>()
        val stack = ArrayDeque(childrenOf(groups, id).reversed())
        val seen = mutableSetOf(id)
        while (stack.isNotEmpty()) {
            val group = stack.removeLast()
            require(seen.add(group.id)) { "Pin group tree has a parent cycle at ${group.id}" }
            out += group
            childrenOf(groups, group.id).reversed().forEach { stack.addLast(it) }
        }
        return out
    }

    /** [id] plus every group below it. */
    fun subtreeIds(groups: List<PinGroup>, id: String): Set<String> =
        setOf(id) + descendants(groups, id).map { it.id }

    /** Ancestors of [id], nearest parent first. Empty for a root group. */
    fun ancestors(groups: List<PinGroup>, id: String): List<PinGroup> {
        val byId = groupsById(groups)
        var current = requireNotNull(byId[id]) { "Unknown pin group $id" }
        val out = mutableListOf<PinGroup>()
        val seen = mutableSetOf(id)
        while (current.parentId != null) {
            val parent = byId[current.parentId] ?: break
            require(seen.add(parent.id)) { "Pin group tree has a parent cycle at ${parent.id}" }
            out += parent
            current = parent
        }
        return out
    }

    /** Root-to-leaf path through [id], including [id] itself. */
    fun path(groups: List<PinGroup>, id: String): List<PinGroup> =
        ancestors(groups, id).reversed() + requireNotNull(groupsById(groups)[id]) { "Unknown pin group $id" }

    /**
     * Display/export path of [id], e.g. "Hunting/2026 Season/Stands".
     * A hint for the future nested-KML export, not a parseable encoding:
     * group names may contain the separator, so never split this back
     * into groups — walk parentId instead.
     */
    fun folderPath(groups: List<PinGroup>, id: String, separator: String = "/"): String =
        path(groups, id).joinToString(separator) { it.name }

    /** Edges below the root: 0 for a root group. */
    fun depthOf(groups: List<PinGroup>, id: String): Int = ancestors(groups, id).size

    fun isDescendantOf(groups: List<PinGroup>, id: String, ancestorId: String): Boolean =
        id != ancestorId && id in subtreeIds(groups, ancestorId)

    /** Pins whose group is [id] or any group below it. */
    fun pinsInSubtree(pins: List<VaultPin>, groups: List<PinGroup>, id: String): List<VaultPin> {
        val ids = subtreeIds(groups, id)
        return pins.filter { it.groupId in ids }
    }

    /**
     * Effective visibility of a pin: the most restrictive visibility on
     * the pin itself and its whole ancestor chain. Extends
     * PinGroupPolicy.effectiveVisibility (one group) to the tree. A pin
     * in no group, or in a dangling groupId, keeps its own visibility.
     */
    fun effectiveVisibility(pin: VaultPin, groupsById: Map<String, PinGroup>): PinVisibility {
        var result = pin.visibility
        var current = pin.groupId?.let { groupsById[it] }
        val seen = mutableSetOf<String>()
        while (current != null) {
            if (!seen.add(current.id)) break
            if (current.visibility.ordinal < result.ordinal) result = current.visibility
            current = current.parentId?.let { groupsById[it] }
        }
        return result
    }

    /**
     * True only when [groupId] and every ancestor is visible. A hidden
     * parent hides the whole subtree, whatever the child toggles say.
     */
    fun isEffectivelyVisible(groupId: String, groupsById: Map<String, PinGroup>): Boolean {
        var current = requireNotNull(groupsById[groupId]) { "Unknown pin group $groupId" }
        val seen = mutableSetOf<String>()
        while (true) {
            if (!current.isVisible) return false
            if (!seen.add(current.id)) return false
            current = current.parentId?.let { groupsById[it] } ?: return true
        }
    }
}

/** Result of [FavoriteGroupManager.deleteGroup]. */
data class GroupDeleteResult(
    /** The deleted group plus, for DELETE_SUBTREE, every descendant. */
    val deletedGroupIds: Set<String>,
    /** Pins whose groupId changed (detached, or moved to the parent group). */
    val updatedPins: List<VaultPin>,
    /** For REPARENT_CHILDREN: the children moved up to the parent group. */
    val reparentedGroupIds: Set<String>
)

fun interface FavoriteGroupTreeListener {
    fun onTreeChanged()
}

/**
 * Stateful favorites group tree: the flatGroups map, group CRUD, pin
 * moves, visibility toggles, bulk updates, listeners, and the deletions
 * journal. Owns no pins — pin operations take a [VaultPin] and return
 * the updated pin (groupId lives on the pin as @Ignore, in-memory only),
 * and deleteGroup takes the pins it may need to re-home and returns the
 * updated ones for the caller to persist. All mutations run under
 * [runBulkUpdate]'s lock; listeners fire once per mutation, or once per
 * bulk update. Listeners run on the calling thread while the manager
 * lock is held — keep them short and do not re-enter the manager.
 */
class FavoriteGroupManager(initialGroups: List<PinGroup> = emptyList()) {
    private val bulkUpdateLock = ReentrantLock()
    private val listeners = CopyOnWriteArrayList<FavoriteGroupTreeListener>()
    private val flatGroups = LinkedHashMap<String, PinGroup>()
    private var bulkDepth = 0
    private var pendingNotification = false

    /** Pending deletions journal; recorded before removal, cleared after. */
    val deletionJournal = FavoriteGroupDeletionJournal()

    init {
        FavoriteGroupTree.validateTree(initialGroups)
        initialGroups.forEach { flatGroups[it.id] = PinGroupPolicy.forStorage(it) }
    }

    fun addListener(listener: FavoriteGroupTreeListener) {
        listeners += listener
    }

    fun removeListener(listener: FavoriteGroupTreeListener) {
        listeners -= listener
    }

    fun groups(): List<PinGroup> = bulkUpdateLock.withLock { flatGroups.values.sortedBy { it.id } }

    fun group(id: String): PinGroup? = bulkUpdateLock.withLock { flatGroups[id] }

    fun childrenOf(parentId: String?): List<PinGroup> =
        bulkUpdateLock.withLock { FavoriteGroupTree.childrenOf(flatGroups.values.toList(), parentId) }

    fun roots(): List<PinGroup> = childrenOf(null)

    fun subtreeIds(id: String): Set<String> = bulkUpdateLock.withLock {
        FavoriteGroupTree.subtreeIds(flatGroups.values.toList(), id)
    }

    fun descendants(id: String): List<PinGroup> = bulkUpdateLock.withLock {
        FavoriteGroupTree.descendants(flatGroups.values.toList(), id)
    }

    fun ancestors(id: String): List<PinGroup> = bulkUpdateLock.withLock {
        FavoriteGroupTree.ancestors(flatGroups.values.toList(), id)
    }

    fun path(id: String): List<PinGroup> = bulkUpdateLock.withLock {
        FavoriteGroupTree.path(flatGroups.values.toList(), id)
    }

    fun folderPath(id: String, separator: String = "/"): String = bulkUpdateLock.withLock {
        FavoriteGroupTree.folderPath(flatGroups.values.toList(), id, separator)
    }

    fun depthOf(id: String): Int = bulkUpdateLock.withLock {
        FavoriteGroupTree.depthOf(flatGroups.values.toList(), id)
    }

    fun pinsInSubtree(pins: List<VaultPin>, id: String): List<VaultPin> = bulkUpdateLock.withLock {
        FavoriteGroupTree.pinsInSubtree(pins, flatGroups.values.toList(), id)
    }

    fun effectiveVisibility(pin: VaultPin): PinVisibility = bulkUpdateLock.withLock {
        FavoriteGroupTree.effectiveVisibility(pin, flatGroups.toMap())
    }

    fun isEffectivelyVisible(groupId: String): Boolean = bulkUpdateLock.withLock {
        FavoriteGroupTree.isEffectivelyVisible(groupId, flatGroups.toMap())
    }

    // ---- Group CRUD ----

    /** Insert a fully-formed group. Its parent (if any) must already exist. */
    fun addGroup(group: PinGroup): PinGroup = bulkUpdateLock.withLock {
        val stored = PinGroupPolicy.forStorage(group)
        require(stored.id !in flatGroups) { "Pin group ${stored.id} already exists" }
        require(stored.parentId == null || stored.parentId in flatGroups) {
            "Pin group ${stored.id} has unknown parent ${stored.parentId}"
        }
        val candidate = flatGroups.values.toList() + stored
        FavoriteGroupTree.validateTree(candidate)
        flatGroups[stored.id] = stored
        notifyChangedLocked()
        stored
    }

    /** Create a group with a fresh id. Name/parent validation as [addGroup]. */
    fun createGroup(
        name: String,
        parentId: String? = null,
        description: String = "",
        tags: List<String> = emptyList(),
        visibility: PinVisibility = PinVisibility.PRIVATE_VAULT,
        isVisible: Boolean = true,
        colorArgb: Int? = null,
        nowUtc: Long = System.currentTimeMillis()
    ): PinGroup = addGroup(
        PinGroup(
            id = UUID.randomUUID().toString(),
            name = name,
            description = description,
            tags = tags,
            visibility = visibility,
            isVisible = isVisible,
            colorArgb = colorArgb,
            createdAtUtc = nowUtc,
            updatedAtUtc = nowUtc,
            parentId = parentId
        )
    )

    fun renameGroup(id: String, newName: String, nowUtc: Long = System.currentTimeMillis()): PinGroup =
        bulkUpdateLock.withLock {
            val existing = requireNotNull(flatGroups[id]) { "Unknown pin group $id" }
            val stored = PinGroupPolicy.forStorage(
                existing.copy(name = newName, updatedAtUtc = nowUtc)
            )
            flatGroups[id] = stored
            notifyChangedLocked()
            stored
        }

    /**
     * Replace a group's fields. Reparenting is NOT allowed here — use
     * [moveGroup], which enforces the cycle and depth guards. Everything
     * else (name, description, tags, visibility, isVisible, color) may
     * change; the id and parentId must match the stored group.
     */
    fun updateGroup(group: PinGroup, nowUtc: Long = System.currentTimeMillis()): PinGroup =
        bulkUpdateLock.withLock {
            val existing = requireNotNull(flatGroups[group.id]) { "Unknown pin group ${group.id}" }
            require(group.parentId == existing.parentId) { "Use moveGroup to reparent a group" }
            val stored = PinGroupPolicy.forStorage(group.copy(updatedAtUtc = nowUtc))
            flatGroups[group.id] = stored
            notifyChangedLocked()
            stored
        }

    /**
     * Delete a group. The deletion is journaled BEFORE the removal and
     * marked applied only after it completes. Pins are never deleted —
     * DELETE_SUBTREE ungroups them, REPARENT_CHILDREN moves the deleted
     * group's own pins to its parent group (or ungroups them when it was
     * a root); a secret fishing spot is ungrouped rather than attached
     * to a non-private parent. Returns the groups deleted, the pins whose
     * groupId changed, and (reparent mode) the children moved up.
     */
    fun deleteGroup(
        id: String,
        pins: List<VaultPin> = emptyList(),
        mode: GroupDeleteMode = GroupDeleteMode.DELETE_SUBTREE,
        nowUtc: Long = System.currentTimeMillis()
    ): GroupDeleteResult = bulkUpdateLock.withLock {
        val existing = requireNotNull(flatGroups[id]) { "Unknown pin group $id" }
        val snapshot = flatGroups.values.toList()
        val subtree = FavoriteGroupTree.subtreeIds(snapshot, id)
        val descendantIds = (subtree - id).toList().sorted()
        val parentGroup = existing.parentId?.let { flatGroups[it] }
        val directChildren = FavoriteGroupTree.childrenOf(snapshot, id)

        // Re-home pins before touching the map, so nothing below can throw.
        val updatedPins = mutableListOf<VaultPin>()
        when (mode) {
            GroupDeleteMode.DELETE_SUBTREE -> {
                pins.filter { it.groupId in subtree }.forEach { updatedPins += PinGroupPolicy.detach(it) }
            }
            GroupDeleteMode.REPARENT_CHILDREN -> {
                pins.filter { it.groupId == id }.forEach { pin ->
                    updatedPins += if (parentGroup != null &&
                        !(pin.type == PinType.SECRET_FISHING_SPOT &&
                            parentGroup.visibility != PinVisibility.PRIVATE_VAULT)
                    ) {
                        PinGroupPolicy.attach(pin, parentGroup)
                    } else {
                        PinGroupPolicy.detach(pin)
                    }
                }
            }
        }
        val reparented = if (mode == GroupDeleteMode.REPARENT_CHILDREN) {
            directChildren.map { it.copy(parentId = existing.parentId, updatedAtUtc = nowUtc) }
        } else {
            emptyList()
        }

        deletionJournal.record(
            FavoriteGroupDeletion(id, existing, descendantIds, nowUtc, mode)
        )
        when (mode) {
            GroupDeleteMode.DELETE_SUBTREE -> subtree.forEach { flatGroups.remove(it) }
            GroupDeleteMode.REPARENT_CHILDREN -> {
                flatGroups.remove(id)
                reparented.forEach { flatGroups[it.id] = PinGroupPolicy.forStorage(it) }
            }
        }
        deletionJournal.markApplied(id)
        notifyChangedLocked()
        GroupDeleteResult(
            deletedGroupIds = if (mode == GroupDeleteMode.DELETE_SUBTREE) subtree else setOf(id),
            updatedPins = updatedPins,
            reparentedGroupIds = reparented.map { it.id }.toSet()
        )
    }

    // ---- Moves ----

    /**
     * Reparent a group (null = move to root). Rejects moves into the
     * group itself or any descendant (that would cycle the tree) and
     * moves that would push any member of the moved subtree past
     * MAX_DEPTH. Moving to the current parent is a no-op.
     */
    fun moveGroup(
        id: String,
        newParentId: String?,
        nowUtc: Long = System.currentTimeMillis()
    ): PinGroup = bulkUpdateLock.withLock {
        val existing = requireNotNull(flatGroups[id]) { "Unknown pin group $id" }
        if (existing.parentId == newParentId) return@withLock existing
        require(newParentId == null || newParentId in flatGroups) { "Unknown pin group $newParentId" }
        val snapshot = flatGroups.values.toList()
        val subtree = FavoriteGroupTree.subtreeIds(snapshot, id)
        require(newParentId !in subtree) { "Cannot move pin group $id into itself or a descendant" }
        val newParentDepth = if (newParentId == null) -1 else FavoriteGroupTree.depthOf(snapshot, newParentId)
        val ownDepth = FavoriteGroupTree.depthOf(snapshot, id)
        val height = subtree.maxOf { FavoriteGroupTree.depthOf(snapshot, it) } - ownDepth
        require(newParentDepth + 1 + height <= FavoriteGroupTree.MAX_DEPTH) {
            "Moving pin group $id under ${newParentId ?: "root"} exceeds max depth ${FavoriteGroupTree.MAX_DEPTH}"
        }
        val stored = PinGroupPolicy.forStorage(existing.copy(parentId = newParentId, updatedAtUtc = nowUtc))
        flatGroups[id] = stored
        notifyChangedLocked()
        stored
    }

    /** Move one pin into a group (null = ungroup it). The target group must exist. */
    fun movePin(pin: VaultPin, newGroupId: String?): VaultPin = bulkUpdateLock.withLock {
        if (newGroupId == null) return@withLock PinGroupPolicy.detach(pin)
        val target = requireNotNull(flatGroups[newGroupId]) { "Unknown pin group $newGroupId" }
        PinGroupPolicy.attach(pin, target)
    }

    /** Move every pin currently in [fromGroupId] into [newGroup]. */
    fun movePins(pins: List<VaultPin>, fromGroupId: String, newGroup: PinGroup): List<VaultPin> =
        bulkUpdateLock.withLock {
            require(newGroup.id in flatGroups) { "Unknown pin group ${newGroup.id}" }
            pins.filter { it.groupId == fromGroupId }.map { PinGroupPolicy.attach(it, newGroup) }
        }

    // ---- Visibility ----

    /**
     * Toggle a group's own visibility flag. With [recursive] the whole
     * subtree follows. Returns the groups changed. Effective visibility
     * ([isEffectivelyVisible]) still requires every ancestor visible,
     * so hiding a parent hides the subtree even without recursion.
     */
    fun setGroupVisible(
        id: String,
        visible: Boolean,
        recursive: Boolean = false,
        nowUtc: Long = System.currentTimeMillis()
    ): List<PinGroup> = bulkUpdateLock.withLock {
        val snapshot = flatGroups.values.toList()
        require(id in flatGroups) { "Unknown pin group $id" }
        val targets = if (recursive) FavoriteGroupTree.subtreeIds(snapshot, id) else setOf(id)
        val updated = targets.map { targetId ->
            PinGroupPolicy.forStorage(
                requireNotNull(flatGroups[targetId]).copy(isVisible = visible, updatedAtUtc = nowUtc)
            )
        }
        updated.forEach { flatGroups[it.id] = it }
        notifyChangedLocked()
        updated
    }

    // ---- Bulk updates + listeners ----

    /**
     * Run several mutations atomically (OsmAnd's runBulkUpdate): the lock
     * is held for the whole block and listeners fire once at the end
     * instead of once per mutation. Nested calls collapse into the
     * outermost notification. Re-entrant on the same thread.
     */
    fun runBulkUpdate(block: FavoriteGroupManager.() -> Unit) {
        bulkUpdateLock.withLock {
            bulkDepth++
            try {
                block()
            } finally {
                bulkDepth--
                if (bulkDepth == 0 && pendingNotification) {
                    pendingNotification = false
                    notifyListenersLocked()
                }
            }
        }
    }

    private fun notifyChangedLocked() {
        if (bulkDepth > 0) {
            pendingNotification = true
        } else {
            notifyListenersLocked()
        }
    }

    private fun notifyListenersLocked() {
        listeners.forEach { it.onTreeChanged() }
    }
}
