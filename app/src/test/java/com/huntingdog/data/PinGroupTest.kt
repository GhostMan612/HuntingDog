// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.vault.PinGroup
import com.huntingdog.data.vault.PinGroupPolicy
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import org.junit.Assert.*
import org.junit.Test

// Pin groups (REA C4): design adapted from Organic Maps' BookmarkManager
// (libs/map/bookmark_manager.hpp, head 389c466, Apache License 2.0).
class PinGroupTest {
    private fun pin(type: PinType = PinType.CAMP, visibility: PinVisibility = PinVisibility.EXPORTABLE) =
        VaultPin("pin", type, "Stand", 45.0, -93.0, visibility = visibility, createdAtUtc = 1, updatedAtUtc = 2)
    private fun group(id: String = "g1", name: String = "Stands",
                      visibility: PinVisibility = PinVisibility.PRIVATE_VAULT) =
        PinGroupPolicy.forStorage(PinGroup(id, name, visibility = visibility, createdAtUtc = 1, updatedAtUtc = 1))

    @Test fun attachDetachMove() {
        val other = group("g2", "Traps")
        val attached = PinGroupPolicy.attach(pin(), group())
        assertEquals("g1", attached.groupId)
        val moved = PinGroupPolicy.move(attached, "g1", other)
        assertEquals("g2", moved.groupId)
        assertThrows(IllegalArgumentException::class.java) { PinGroupPolicy.move(attached, "g2", other) }
        assertNull(PinGroupPolicy.detach(moved).groupId)
    }

    @Test fun groupVisibilityCapsPinVisibility() {
        assertEquals(PinVisibility.PRIVATE_VAULT, PinGroupPolicy.effectiveVisibility(pin(), group()))
        assertEquals(PinVisibility.EXPORTABLE,
            PinGroupPolicy.effectiveVisibility(pin(), group(visibility = PinVisibility.EXPORTABLE)))
        assertEquals(PinVisibility.PRIVATE_VAULT,
            PinGroupPolicy.effectiveVisibility(pin(visibility = PinVisibility.PRIVATE_VAULT),
                group(visibility = PinVisibility.EXPORTABLE)))
        assertEquals(PinVisibility.EXPORTABLE, PinGroupPolicy.effectiveVisibility(pin(), null))
    }

    @Test fun secretSpotCannotJoinSharedGroup() {
        val shared = group(visibility = PinVisibility.EXPORTABLE)
        assertThrows(IllegalArgumentException::class.java) {
            PinGroupPolicy.attach(pin(PinType.SECRET_FISHING_SPOT), shared)
        }
        assertEquals("g1", PinGroupPolicy.attach(pin(PinType.SECRET_FISHING_SPOT), group()).groupId)
    }

    @Test fun groupValidationRejectsBadNamesAndTags() {
        assertThrows(IllegalArgumentException::class.java) { PinGroupPolicy.forStorage(group(name = "")) }
        assertThrows(IllegalArgumentException::class.java) {
            PinGroupPolicy.forStorage(PinGroup("g", "Ok", tags = listOf(""), createdAtUtc = 1, updatedAtUtc = 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PinGroupPolicy.forStorage(PinGroup("g", "Ok", tags = List(33) { "t$it" }, createdAtUtc = 1, updatedAtUtc = 1))
        }
        assertEquals(listOf("2026", "stand"),
            PinGroupPolicy.forStorage(PinGroup("g", "Ok", tags = listOf("stand", "2026", "stand"),
                createdAtUtc = 1, updatedAtUtc = 1)).tags)
    }
}
