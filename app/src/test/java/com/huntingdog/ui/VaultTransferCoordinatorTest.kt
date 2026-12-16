// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-25: the pending-transfer coordinator must survive a system picker that
 * backgrounds the activity, must force passphrase re-entry after a lock or
 * backgrounding, and must never report a stale operation as finished.
 */
class VaultTransferCoordinatorTest {

    private fun picked(kind: VaultTransferKind = VaultTransferKind.IMPORT): VaultTransferCoordinator =
        VaultTransferCoordinator().apply {
            pickerOpened(kind)
            pickerReturned(kind, "content://provider/archive.hdvault")
        }

    @Test
    fun pickerBackgroundingDoesNotLoseTheOperation() {
        val coordinator = VaultTransferCoordinator()
        coordinator.pickerOpened(VaultTransferKind.IMPORT)
        // Launching the picker stops the activity; nothing is pending yet.
        coordinator.onBackgrounded()
        assertEquals(VaultTransferPhase.PICKING, coordinator.state()?.phase)
        assertFalse(coordinator.state()!!.interrupted)

        coordinator.pickerReturned(VaultTransferKind.IMPORT, "content://provider/archive.hdvault")
        assertEquals("content://provider/archive.hdvault", coordinator.state()?.uri)
        assertEquals(VaultTransferPhase.AWAITING_PASSPHRASE, coordinator.state()?.phase)
    }

    @Test
    fun lockWhilePickerIsOpenKeepsTheResultAndRequiresPassphrase() {
        val coordinator = VaultTransferCoordinator()
        coordinator.pickerOpened(VaultTransferKind.IMPORT)
        coordinator.onLocked()
        assertEquals(VaultTransferPhase.PICKING, coordinator.state()?.phase)
        assertTrue(coordinator.state()!!.interrupted)

        coordinator.pickerReturned(VaultTransferKind.IMPORT, "content://provider/archive.hdvault")
        val pending = coordinator.state()!!
        assertEquals("content://provider/archive.hdvault", pending.uri)
        assertEquals(VaultTransferPhase.AWAITING_PASSPHRASE, pending.phase)
        assertTrue("passphrase must be re-entered after the lock", pending.interrupted)
    }

    @Test
    fun backgroundingDuringPassphraseEntryForcesReentry() {
        val coordinator = picked()
        coordinator.onBackgrounded()
        val pending = coordinator.state()!!
        assertTrue(pending.interrupted)
        assertEquals(VaultTransferPhase.AWAITING_PASSPHRASE, pending.phase)
        assertEquals("content://provider/archive.hdvault", pending.uri)
    }

    @Test
    fun lockDuringPreviewDropsBackToPassphrase() {
        val coordinator = picked()
        coordinator.started()
        coordinator.previewReady()
        assertEquals(VaultTransferPhase.PREVIEW_READY, coordinator.state()?.phase)

        coordinator.onLocked()
        val pending = coordinator.state()!!
        assertTrue(pending.interrupted)
        assertEquals(VaultTransferPhase.AWAITING_PASSPHRASE, pending.phase)
    }

    @Test
    fun runningOperationIsNotRewrittenByBackgrounding() {
        val coordinator = picked()
        coordinator.started()
        coordinator.onBackgrounded()
        assertEquals(VaultTransferPhase.RUNNING, coordinator.state()?.phase)
        assertFalse(coordinator.state()!!.interrupted)
    }

    @Test
    fun cancelledPickerLeavesNoPendingOperation() {
        val coordinator = VaultTransferCoordinator()
        coordinator.pickerOpened(VaultTransferKind.EXPORT)
        coordinator.pickerCancelled()
        assertNull(coordinator.state())
    }

    @Test
    fun resultThatOutlivedTheProcessBecomesAFreshPassphraseRequest() {
        // After process death the ViewModel (and coordinator) is new, but the
        // activity result registry can still deliver the pick.
        val coordinator = VaultTransferCoordinator()
        coordinator.pickerReturned(VaultTransferKind.EXPORT, "content://provider/out.hdvault")
        val pending = coordinator.state()!!
        assertEquals(VaultTransferKind.EXPORT, pending.kind)
        assertEquals("content://provider/out.hdvault", pending.uri)
        assertEquals(VaultTransferPhase.AWAITING_PASSPHRASE, pending.phase)
    }

    @Test
    fun mismatchedPickerResultIsIgnored() {
        val coordinator = VaultTransferCoordinator()
        coordinator.pickerOpened(VaultTransferKind.IMPORT)
        coordinator.pickerReturned(VaultTransferKind.EXPORT, "content://provider/out.hdvault")
        assertEquals(VaultTransferPhase.PICKING, coordinator.state()?.phase)
        assertNull(coordinator.state()?.uri)
    }

    @Test
    fun failureKeepsTheUriForRetryWithANewPassphrase() {
        val coordinator = picked(VaultTransferKind.EXPORT)
        coordinator.started()
        coordinator.awaitingPassphrase("Wrong passphrase")
        val pending = coordinator.state()!!
        assertEquals(VaultTransferPhase.AWAITING_PASSPHRASE, pending.phase)
        assertEquals("Wrong passphrase", pending.message)
        assertEquals("content://provider/archive.hdvault", pending.uri)
    }

    @Test
    fun clearForgetsEverything() {
        val coordinator = picked()
        coordinator.clear()
        assertNull(coordinator.state())
    }
}
