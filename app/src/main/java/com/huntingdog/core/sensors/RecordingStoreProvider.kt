// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.data.vault.RecordingSessionStore

/**
 * Process-wide handoff of the durable recording store (field audit HD-04).
 *
 * The app installs the store while the vault is open
 * ([com.huntingdog.ui.FieldViewModel.openVault]) and clears it when the vault
 * locks. The recorder service never opens the vault itself: the app-lock
 * invariant ("the vault database is never opened while the lock is engaged")
 * stays intact, and a locked vault simply means no durable write - the
 * service then says so instead of claiming a save.
 */
object RecordingStoreProvider {
    @Volatile
    private var installed: RecordingSessionStore? = null

    fun install(store: RecordingSessionStore) {
        installed = store
    }

    fun clear() {
        installed = null
    }

    fun current(): RecordingSessionStore? = installed
}
