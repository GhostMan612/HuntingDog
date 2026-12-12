// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.vault.FavoriteGroupDeletion
import com.huntingdog.data.vault.FavoriteGroupDeletionJournal
import com.huntingdog.data.vault.FavoriteGroupManager
import com.huntingdog.data.vault.FavoriteGroupTree
import com.huntingdog.data.vault.GroupDeleteMode
import com.huntingdog.data.vault.PinGroup
import com.huntingdog.data.vault.PinGroupPolicy
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import org.junit.Assert.*
import org.junit.Test

// Favorites group tree (REA 2B): design adapted from OsmAnd's
// FavouritesHelper FavoriteGroup tree (head e7d8b60, GPLv3, ideas-only —
// fresh Kotlin, no OsmAnd code). Built on the wave-1 flat PinGroup model
// (REA C4); parentId is what nests it.
class FavoriteGroupTreeTest {
    private fun group(
        id: String,
        name: String = id,
        parentId: String? = null,
        visibility: PinVisibility = PinVisibility.EXPORTABLE,
        isVisible: Boolean = true
    ) = PinGroupPolicy.forStorage(
        PinGroup(id, name, parentId = parentId, visibility = visibility,
            isVisible = isVisible, createdAtUtc = 1, updatedAtUtc = 1)
    )

    private fun pin(
        id: String,
        type: PinType = PinType.CAMP,
        groupId: String? = null,
        visibility: PinVisibility = PinVisibility.EXPORTABLE
    ) = VaultPin(id, type, "Pin $id", 45.0, -93.0, visibility = visibility,
        createdAtUtc = 1, updatedAtUtc = 2).also { it.groupId = groupId }

    private fun manager() = FavoriteGroupManager(listOf(
        group("hunt", "Hunting"),
        group("stands", "Stands", parentId = "hunt"),
        group("traps", "Traps", parentId = "hunt"),
        group("archery", "Archery", parentId = "stands"),
        group("rifle", "Rifle", parentId = "stands")
    ))

    @Test fun treeQueries() {
        val m = manager()
        assertEquals(listOf("hunt"), m.roots().map { it.id })
        assertEquals(listOf("stands", "traps"), m.childrenOf("hunt").map { it.id })
        assertEquals(setOf("stands", "traps", "archery", "rifle"),
            m.descendants("hunt").map { it.id }.toSet())
        assertEquals(setOf("hunt", "stands", "traps", "archery", "rifle"),
            m.subtreeIds("hunt"))
        assertEquals(listOf("stands", "hunt"), m.ancestors("archery").map { it.id })
        assertEquals(listOf("hunt", "stands", "archery"), m.path("archery").map { it.id })
        assertEquals(0, m.depthOf("hunt"))
        assertEquals(1, m.depthOf("stands"))
        assertEquals(2, m.depthOf("archery"))
        assertEquals("Hunting/Stands/Archery", m.folderPath("archery"))
        assertTrue(FavoriteGroupTree.isDescendantOf(m.groups(), "archery", "hunt"))
        assertFalse(FavoriteGroupTree.isDescendantOf(m.groups(), "hunt", "archery"))
        assertFalse(FavoriteGroupTree.isDescendantOf(m.groups(), "hunt", "hunt"))
    }

    @Test fun validateTreeRejectsBadTrees() {
        assertThrows(IllegalArgumentException::class.java) {
            FavoriteGroupTree.validateTree(listOf(group("a", parentId = "ghost")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            FavoriteGroupTree.validateTree(listOf(group("a"), group("a")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            FavoriteGroupTree.validateTree(listOf(
                group("a", parentId = "b"), group("b", parentId = "a")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            FavoriteGroupTree.validateTree(listOf(
                PinGroup("a", "A", parentId = "a", createdAtUtc = 1, updatedAtUtc = 1)))
        }
    }

    @Test fun validateTreeDepthCap() {
        val chain = mutableListOf<PinGroup>()
        var parent: String? = null
        repeat(17) { i ->
            val g = group("c$i", parentId = parent)
            chain += g
            parent = "c$i"
        }
        FavoriteGroupTree.validateTree(chain) // deepest depth 16: allowed
        assertThrows(IllegalArgumentException::class.java) {
            FavoriteGroupTree.validateTree(chain + group("c17", parentId = "c16"))
        }
    }

    @Test fun managerCrud() {
        val m = FavoriteGroupManager()
        val root = m.createGroup("Hunting")
        assertNull(root.parentId)
        assertTrue(root.id.isNotBlank())
        val child = m.createGroup("Stands", parentId = root.id)
        assertEquals(root.id, child.parentId)
        assertThrows(IllegalArgumentException::class.java) {
            m.createGroup("Orphan", parentId = "ghost")
        }
        val renamed = m.renameGroup(child.id, "Stands 2026")
        assertEquals("Stands 2026", renamed.name)
        assertEquals(root.id, renamed.parentId)
        val updated = m.updateGroup(renamed.copy(description = "North forty"))
        assertEquals("North forty", updated.description)
        assertThrows(IllegalArgumentException::class.java) {
            m.updateGroup(renamed.copy(parentId = null))
        }
        assertThrows(IllegalArgumentException::class.java) {
            m.addGroup(PinGroup(root.id, "Dup", createdAtUtc = 1, updatedAtUtc = 1))
        }
    }

    @Test fun moveGroupRules() {
        val m = manager()
        assertThrows(IllegalArgumentException::class.java) { m.moveGroup("hunt", "archery") }
        assertThrows(IllegalArgumentException::class.java) { m.moveGroup("stands", "rifle") }
        assertThrows(IllegalArgumentException::class.java) { m.moveGroup("stands", "ghost") }
        val moved = m.moveGroup("archery", "traps")
        assertEquals("traps", moved.parentId)
        assertEquals("Hunting/Traps/Archery", m.folderPath("archery"))
        val toRoot = m.moveGroup("traps", null)
        assertNull(toRoot.parentId)
        assertEquals("Traps", m.folderPath("traps"))
        assertEquals("Traps/Archery", m.folderPath("archery"))
    }

    @Test fun moveGroupDepthCap() {
        val m = FavoriteGroupManager()
        var parent: String? = null
        repeat(17) { i ->
            val g = m.createGroup("d$i", parentId = parent)
            parent = g.id
        }
        val leaf = m.createGroup("leaf")
        assertThrows(IllegalArgumentException::class.java) {
            m.moveGroup("leaf", requireNotNull(parent))
        }
    }

    @Test fun deleteSubtreeUngroupsPins() {
        val m = manager()
        val pins = listOf(
            pin("p1", groupId = "stands"),
            pin("p2", groupId = "archery"),
            pin("p3", groupId = "rifle"),
            pin("p4", groupId = "traps")
        )
        val result = m.deleteGroup("stands", pins, GroupDeleteMode.DELETE_SUBTREE)
        assertEquals(setOf("stands", "archery", "rifle"), result.deletedGroupIds)
        assertEquals(setOf("p1", "p2", "p3"), result.updatedPins.map { it.id }.toSet())
        assertTrue(result.updatedPins.all { it.groupId == null })
        assertTrue(result.reparentedGroupIds.isEmpty())
        assertEquals(setOf("hunt", "traps"), m.groups().map { it.id }.toSet())
        assertTrue(m.deletionJournal.pending().isEmpty())
        assertFalse(m.deletionJournal.isPending("stands"))
    }

    @Test fun deleteReparentsChildrenAndPins() {
        val m = manager()
        val pins = listOf(
            pin("p1", groupId = "stands"),
            pin("p2", groupId = "archery"),
            pin("secret", type = PinType.SECRET_FISHING_SPOT, groupId = "stands")
        )
        val result = m.deleteGroup("stands", pins, GroupDeleteMode.REPARENT_CHILDREN)
        assertEquals(setOf("stands"), result.deletedGroupIds)
        assertEquals(setOf("archery", "rifle"), result.reparentedGroupIds)
        assertEquals("hunt", m.group("archery")?.parentId)
        assertEquals("hunt", m.group("rifle")?.parentId)
        val byId = result.updatedPins.associateBy { it.id }
        assertEquals("hunt", byId.getValue("p1").groupId)
        // A secret fishing spot is ungrouped rather than attached to the
        // shared (exportable) parent group.
        assertNull(byId.getValue("secret").groupId)
        assertFalse("p2" in byId)
    }

    @Test fun visibilityChain() {
        val m = FavoriteGroupManager(listOf(
            group("hunt", "Hunting", visibility = PinVisibility.PRIVATE_VAULT),
            group("stands", "Stands", parentId = "hunt"),
            group("archery", "Archery", parentId = "stands")
        ))
        // A private ancestor caps the whole chain, whatever the pin says.
        assertEquals(PinVisibility.PRIVATE_VAULT,
            m.effectiveVisibility(pin("p1", groupId = "archery")))
        // A dangling groupId leaves the pin's own visibility.
        assertEquals(PinVisibility.EXPORTABLE,
            m.effectiveVisibility(pin("p2", groupId = "ghost")))
        assertTrue(m.isEffectivelyVisible("archery"))
        m.setGroupVisible("stands", false)
        assertFalse(m.isEffectivelyVisible("stands"))
        assertFalse(m.isEffectivelyVisible("archery"))
        assertTrue(m.isEffectivelyVisible("hunt"))
        val hidden = m.setGroupVisible("hunt", false, recursive = true)
        assertEquals(3, hidden.size)
        assertTrue(hidden.all { !it.isVisible })
        val shown = m.setGroupVisible("hunt", true, recursive = true)
        assertTrue(shown.all { it.isVisible })
        assertTrue(m.isEffectivelyVisible("archery"))
    }

    @Test fun pinMovesAndSubtreePins() {
        val m = manager()
        val ungrouped = pin("p1")
        assertEquals("archery", m.movePin(ungrouped, "archery").groupId)
        assertThrows(IllegalArgumentException::class.java) { m.movePin(ungrouped, "ghost") }
        assertNull(m.movePin(ungrouped, null).groupId)
        val pins = listOf(
            pin("p1", groupId = "hunt"),
            pin("p2", groupId = "stands"),
            pin("p3", groupId = "archery"),
            pin("p4", groupId = "traps"),
            pin("p5")
        )
        assertEquals(setOf("p2", "p3"), m.pinsInSubtree(pins, "stands").map { it.id }.toSet())
        assertEquals(setOf("p1", "p2", "p3", "p4"), m.pinsInSubtree(pins, "hunt").map { it.id }.toSet())
        val moved = m.movePins(pins, "stands", m.group("traps")!!)
        assertEquals(listOf("p2"), moved.map { it.id })
        assertEquals("traps", moved.single().groupId)
    }

    @Test fun bulkUpdateNotifiesOnce() {
        var calls = 0
        val m = manager()
        m.addListener { calls++ }
        m.renameGroup("traps", "Traps 2")
        assertEquals(1, calls)
        m.runBulkUpdate {
            renameGroup("traps", "Traps 3")
            renameGroup("stands", "Stands 2")
            setGroupVisible("hunt", false)
        }
        assertEquals(2, calls)
        m.runBulkUpdate {
            runBulkUpdate { renameGroup("hunt", "Hunting 2") }
        }
        assertEquals(3, calls)
    }

    @Test fun deletionJournalRoundTrip() {
        val journal = FavoriteGroupDeletionJournal()
        val entry = FavoriteGroupDeletion("g1", group("g1"), listOf("g2"), 123L,
            GroupDeleteMode.DELETE_SUBTREE)
        journal.record(entry)
        assertTrue(journal.isPending("g1"))
        assertThrows(IllegalArgumentException::class.java) { journal.record(entry) }
        val restored = FavoriteGroupDeletionJournal.fromJson(journal.toJson())
        assertEquals(listOf(entry), restored.pending())
        restored.markApplied("g1")
        assertTrue(restored.pending().isEmpty())
    }
}
