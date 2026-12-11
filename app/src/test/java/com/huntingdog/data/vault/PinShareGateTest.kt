// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import org.junit.Assert.*
import org.junit.Test

/**
 * JVM tests for the HuntWise 12H share-permission gate (PinShareGate).
 * Pure Kotlin — no Android dependency, no Room, no Compose.
 */
class PinShareGateTest {
    private fun pin(
        id: String = "test-pin",
        type: PinType = PinType.STAND_BLIND,
        visibility: PinVisibility = PinVisibility.TRUSTED_MESH,
        deletedFlag: Boolean = false,
        groupId: String? = null
    ) = VaultPin(
        id = id, type = type, title = "North stand", lat = 46.0, lon = -94.5,
        visibility = visibility, deletedFlag = deletedFlag, createdAtUtc = 1, updatedAtUtc = 1
    ).also { it.groupId = groupId }

    private fun group(
        id: String = "group-1",
        visibility: PinVisibility = PinVisibility.TRUSTED_MESH
    ) = PinGroup(id = id, name = "North forty", visibility = visibility, createdAtUtc = 1, updatedAtUtc = 1)

    @Test fun exportableUngroupedPinIsAllowed() {
        assertEquals(PinSharePermission.Allowed, PinShareGate.evaluate(pin(), null, true))
        assertTrue(PinShareGate.canShare(pin(), null, true))
        assertEquals("", PinShareGate.userMessage(PinSharePermission.Allowed))
    }

    @Test fun trustedMeshPinIsAllowed() {
        assertEquals(
            PinSharePermission.Allowed,
            PinShareGate.evaluate(pin(visibility = PinVisibility.TRUSTED_MESH), null, true)
        )
    }

    @Test fun privatePinIsDeniedWithHuntWiseMessage() {
        val permission = PinShareGate.evaluate(pin(visibility = PinVisibility.PRIVATE_VAULT), null, true)
        assertEquals(PinSharePermission.Denied(PinShareDenial.PRIVATE_VAULT), permission)
        assertEquals(PinShareGate.DENIED_MESSAGE, PinShareGate.userMessage(permission))
        assertEquals("You don't have access to share this hunt area's pin", PinShareGate.DENIED_MESSAGE)
    }

    @Test fun secretFishingSpotIsDeniedEvenWhenMarkedExportable() {
        val permission = PinShareGate.evaluate(
            pin(type = PinType.SECRET_FISHING_SPOT, visibility = PinVisibility.EXPORTABLE), null, true
        )
        assertEquals(PinSharePermission.Denied(PinShareDenial.SECRET_FISHING_SPOT), permission)
    }

    @Test fun deletedPinIsDeniedWhateverItsVisibilityWas() {
        val permission = PinShareGate.evaluate(
            pin(visibility = PinVisibility.EXPORTABLE, deletedFlag = true), null, true
        )
        assertEquals(PinSharePermission.Denied(PinShareDenial.DELETED), permission)
    }

    @Test fun groupedPinWithUnresolvedGroupIsLoadingWithHuntWiseMessage() {
        val permission = PinShareGate.evaluate(pin(groupId = "group-1"), null, false)
        assertEquals(PinSharePermission.Loading, permission)
        assertEquals(PinShareGate.LOADING_MESSAGE, PinShareGate.userMessage(permission))
        assertEquals(
            "Share access for this hunt area pin is not available yet",
            PinShareGate.LOADING_MESSAGE
        )
        assertFalse(PinShareGate.canShare(pin(groupId = "group-1"), null, false))
    }

    @Test fun groupedPinInPrivateGroupIsDeniedAsPrivateGroup() {
        val permission = PinShareGate.evaluate(
            pin(visibility = PinVisibility.EXPORTABLE, groupId = "group-1"),
            group(visibility = PinVisibility.PRIVATE_VAULT), true
        )
        assertEquals(PinSharePermission.Denied(PinShareDenial.PRIVATE_GROUP), permission)
    }

    @Test fun groupedPinInExportableGroupIsAllowed() {
        assertEquals(
            PinSharePermission.Allowed,
            PinShareGate.evaluate(
                pin(visibility = PinVisibility.EXPORTABLE, groupId = "group-1"),
                group(visibility = PinVisibility.EXPORTABLE), true
            )
        )
    }

    @Test fun danglingGroupIdLeavesPinVisibilityInForce() {
        assertEquals(
            PinSharePermission.Allowed,
            PinShareGate.evaluate(pin(visibility = PinVisibility.EXPORTABLE, groupId = "missing"), null, true)
        )
    }

    @Test fun coordinatesTextFormatsSixDecimals() {
        assertEquals("46.000000, -94.500000", PinShareGate.coordinatesText(pin()))
        assertEquals("Coordinates", PinShareGate.CLIPBOARD_LABEL)
    }

    @Test fun shareTextCarriesTitleTypeAndCoordinates() {
        val text = PinShareGate.shareText(pin())
        assertTrue(text.contains("North stand"))
        assertTrue(text.contains("STAND_BLIND"))
        assertTrue(text.contains("46.000000, -94.500000"))
    }

    @Test fun shareablePinsKeepsOnlyAllowedPins() {
        val pins = listOf(
            pin(id = "ok"),
            pin(id = "private", visibility = PinVisibility.PRIVATE_VAULT),
            pin(id = "secret", type = PinType.SECRET_FISHING_SPOT),
            pin(id = "deleted", visibility = PinVisibility.EXPORTABLE, deletedFlag = true)
        )
        assertEquals(listOf("ok"), PinShareGate.shareablePins(pins).map { it.id })
    }

    @Test fun shareablePinsExcludesGroupedPinsWhileGroupsUnresolved() {
        val pins = listOf(
            pin(id = "ok"),
            pin(id = "grouped", groupId = "group-1")
        )
        assertEquals(listOf("ok"), PinShareGate.shareablePins(pins).map { it.id })
        assertEquals(
            listOf("grouped", "ok"),
            PinShareGate.shareablePins(pins, mapOf("group-1" to group()), groupsResolved = true)
                .map { it.id }.sorted()
        )
    }

    @Test fun shareablePinsMatchesVaultPolicyMeshExportForUngroupedPins() {
        val pins = PinType.entries.map { type ->
            PinVisibility.entries.map { visibility ->
                pin(type = type, visibility = visibility)
            }
        }.flatten()
        assertEquals(
            VaultPolicy.meshExport(pins).map { it.id }.toSet(),
            PinShareGate.shareablePins(pins).map { it.id }.toSet()
        )
    }
}
