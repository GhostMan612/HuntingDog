// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UccSyncTest {
    private class TestCarrier : SyncFlagCarrier {
        override var isOnServer = false
        override var isAheadOfServer = false
        override var isDeleted = false
        override var lastUpdatedOnServer: Long? = null
    }

    private class FakeSynchronizer(override val type: UccSyncType) : UccSynchronizer {
        var pending: List<String> = emptyList()
        override fun pendingEntityIds(): List<String> = pending
        override fun nextOutbound(entityId: String): ByteArray? = null
        override fun applyInbound(entityId: String, payload: ByteArray): Result<Unit> = Result.success(Unit)
    }

    @Test fun perTypeStatusStartsIdleAndRegistrationIsOnePerType() {
        val registry = UccSyncRegistry()
        for (type in UccSyncType.entries) assertEquals(UccSyncStatus.IDLE, registry.statusFor(type))
        registry.register(FakeSynchronizer(UccSyncType.MARKUP))
        assertEquals(UccSyncType.MARKUP, registry.synchronizerFor(UccSyncType.MARKUP)?.type)
        assertNull(registry.synchronizerFor(UccSyncType.ROUTE))
        var thrown = false
        try {
            registry.register(FakeSynchronizer(UccSyncType.MARKUP))
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        assertTrue(thrown)
    }

    @Test fun localChangeIsAheadUntilAPeerConfirmsIt() {
        val registry = UccSyncRegistry()
        val changed = registry.markLocalChange(UccSyncType.MARKUP, "pin-1")
        assertTrue(changed.isAheadOfServer)
        assertFalse(changed.isOnServer)
        assertEquals(UccSyncStatus.PENDING, registry.statusFor(UccSyncType.MARKUP))
        assertEquals(setOf(UccSyncType.MARKUP), registry.pendingTypes())
        val confirmed = registry.markConfirmedByPeer(UccSyncType.MARKUP, "pin-1", peerUpdatedUtc = 500L, nowUtc = 600L)
        assertTrue(confirmed.isOnServer)
        assertFalse(confirmed.isAheadOfServer)
        assertEquals(500L, confirmed.lastUpdatedOnServer)
        assertEquals(600L, confirmed.lastSyncedAtUtc)
        assertEquals(UccSyncStatus.IDLE, registry.statusFor(UccSyncType.MARKUP))
        assertTrue(registry.pendingTypes().isEmpty())
    }

    @Test fun peerConfirmWithoutTimestampKeepsTheLastKnownUpdate() {
        val registry = UccSyncRegistry()
        registry.markLocalChange(UccSyncType.ROUTE, "track-1")
        registry.markConfirmedByPeer(UccSyncType.ROUTE, "track-1", peerUpdatedUtc = 100L, nowUtc = 200L)
        val reconfirmed = registry.markConfirmedByPeer(UccSyncType.ROUTE, "track-1", peerUpdatedUtc = null, nowUtc = 300L)
        assertEquals(100L, reconfirmed.lastUpdatedOnServer)
        assertEquals(300L, reconfirmed.lastSyncedAtUtc)
    }

    @Test fun importedContentIsAheadOfMeshAndNeverOnAServer() {
        val registry = UccSyncRegistry()
        val imported = registry.markImported(UccSyncType.MARKUP, "pin-2", lastUpdatedOnServer = 42L)
        assertTrue(imported.isAheadOfServer)
        assertFalse(imported.isOnServer)
        assertFalse(imported.isDeleted)
        assertEquals(42L, imported.lastUpdatedOnServer)
        assertEquals(UccSyncStatus.PENDING, registry.statusFor(UccSyncType.MARKUP))
    }

    @Test fun stagedDeletionIsRetainedUntilAPeerConfirmsIt() {
        val registry = UccSyncRegistry()
        registry.markLocalChange(UccSyncType.MARKUP, "pin-3")
        registry.markConfirmedByPeer(UccSyncType.MARKUP, "pin-3", peerUpdatedUtc = 10L, nowUtc = 20L)
        val staged = registry.stageDeletion(UccSyncType.MARKUP, "pin-3", byPeerId = "peer-a", nowUtc = 30L)
        assertTrue(staged.isDeleted)
        assertTrue(staged.isAheadOfServer)
        assertEquals(30L, staged.deletionStagedAtUtc)
        assertEquals("peer-a", staged.deletionStagedByPeerId)
        assertEquals(listOf(staged), registry.stagedDeletions())
        // The registry entry (and therefore the entity) is still there: staging never deletes.
        assertEquals(staged, registry.stateFor(UccSyncType.MARKUP, "pin-3"))
        val confirmed = registry.confirmStagedDeletion(UccSyncType.MARKUP, "pin-3")
        assertEquals(staged, confirmed)
        assertNull(registry.stateFor(UccSyncType.MARKUP, "pin-3"))
        assertTrue(registry.stagedDeletions().isEmpty())
    }

    @Test fun stagedDeletionCanBeCancelledAndTheEntityLivesOn() {
        val registry = UccSyncRegistry()
        registry.stageDeletion(UccSyncType.COLLECTION, "group-1", byPeerId = "peer-a", nowUtc = 30L)
        val cancelled = registry.cancelStagedDeletion(UccSyncType.COLLECTION, "group-1")
        assertFalse(cancelled!!.isDeleted)
        assertTrue(cancelled.isAheadOfServer)
        assertNull(cancelled.deletionStagedAtUtc)
        assertNull(cancelled.deletionStagedByPeerId)
        assertEquals(cancelled, registry.stateFor(UccSyncType.COLLECTION, "group-1"))
    }

    @Test fun confirmingADeletionThatWasNeverStagedThrows() {
        val registry = UccSyncRegistry()
        registry.markLocalChange(UccSyncType.MARKUP, "pin-4")
        var thrown = false
        try {
            registry.confirmStagedDeletion(UccSyncType.MARKUP, "pin-4")
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        assertTrue(thrown)
        assertNull(registry.confirmStagedDeletion(UccSyncType.MARKUP, "missing"))
    }

    @Test fun carrierFlagsRoundTripThroughTheRegistry() {
        val registry = UccSyncRegistry()
        val carrier = TestCarrier().also {
            it.isOnServer = true
            it.lastUpdatedOnServer = 77L
        }
        registry.captureFrom(UccSyncType.PHOTO, "photo-1", carrier)
        val mirror = TestCarrier()
        registry.applyTo(UccSyncType.PHOTO, "photo-1", mirror)
        assertTrue(mirror.isOnServer)
        assertFalse(mirror.isAheadOfServer)
        assertEquals(77L, mirror.lastUpdatedOnServer)
        // Unknown entities leave the carrier untouched.
        val untouched = TestCarrier().also { it.isAheadOfServer = true }
        registry.applyTo(UccSyncType.PHOTO, "missing", untouched)
        assertTrue(untouched.isAheadOfServer)
        // copy() drops @Ignore body vars; copySyncFlagsFrom re-applies them.
        val copy = TestCarrier().copySyncFlagsFrom(carrier)
        assertTrue(copy.isOnServer)
        assertEquals(77L, copy.lastUpdatedOnServer)
    }

    @Test fun permissionListOwnerViewerStrangerAndBulkGate() {
        val permissions = MarkupPermissions(
            ownerPeerId = "peer-owner",
            permissions = listOf(
                MarkupPermission("peer-view", MarkupPermissionLevel.VIEW),
                MarkupPermission("peer-edit", MarkupPermissionLevel.EDIT)
            ),
            sharedByPeerId = "peer-owner",
            originallySharedByPeerId = "peer-first"
        )
        assertTrue(MarkupPermissionPolicy.canView("peer-owner", permissions))
        assertTrue(MarkupPermissionPolicy.canEdit("peer-owner", permissions))
        assertTrue(MarkupPermissionPolicy.canBulkAction("peer-owner", permissions))
        assertTrue(MarkupPermissionPolicy.canView("peer-view", permissions))
        assertFalse(MarkupPermissionPolicy.canEdit("peer-view", permissions))
        assertFalse(MarkupPermissionPolicy.canBulkAction("peer-view", permissions))
        assertTrue(MarkupPermissionPolicy.canView("peer-edit", permissions))
        assertTrue(MarkupPermissionPolicy.canEdit("peer-edit", permissions))
        assertFalse(MarkupPermissionPolicy.canBulkAction("peer-edit", permissions))
        assertFalse(MarkupPermissionPolicy.canView("peer-stranger", permissions))
        assertFalse(MarkupPermissionPolicy.canEdit("peer-stranger", permissions))
        assertFalse(MarkupPermissionPolicy.canBulkAction("peer-stranger", permissions))
        assertEquals(
            listOf("Shared by peer-owner", "Originally shared by peer-first"),
            MarkupPermissionPolicy.attribution(permissions)
        )
        assertEquals(emptyList<String>(), MarkupPermissionPolicy.attribution(MarkupPermissions("peer-owner")))
    }

    @Test fun onlyTheOwnerMayGrantOrRevoke() {
        val base = MarkupPermissions(ownerPeerId = "peer-owner")
        val granted = MarkupPermissionPolicy.grant(base, "peer-owner", "peer-new", MarkupPermissionLevel.VIEW)
        assertTrue(MarkupPermissionPolicy.canView("peer-new", granted))
        val upgraded = MarkupPermissionPolicy.grant(granted, "peer-owner", "peer-new", MarkupPermissionLevel.EDIT)
        assertTrue(MarkupPermissionPolicy.canEdit("peer-new", upgraded))
        assertEquals(1, upgraded.permissions.size)
        val revoked = MarkupPermissionPolicy.revoke(upgraded, "peer-owner", "peer-new")
        assertFalse(MarkupPermissionPolicy.canView("peer-new", revoked))
        for (actor in listOf("peer-view", "peer-stranger")) {
            var grantThrew = false
            try {
                MarkupPermissionPolicy.grant(base, actor, "peer-x", MarkupPermissionLevel.VIEW)
            } catch (_: IllegalArgumentException) {
                grantThrew = true
            }
            assertTrue(grantThrew)
            var revokeThrew = false
            try {
                MarkupPermissionPolicy.revoke(granted, actor, "peer-new")
            } catch (_: IllegalArgumentException) {
                revokeThrew = true
            }
            assertTrue(revokeThrew)
        }
    }
}
