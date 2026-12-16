// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.RecordingSessionStore

/**
 * Process-wide handoff of the durable recording store and its track sink
 * (field audit HD-04).
 *
 * The app installs them while the vault is open
 * ([com.huntingdog.ui.FieldViewModel.openVault]) and clears them when the
 * vault locks. The recorder service never opens the vault itself: the
 * app-lock invariant ("the vault database is never opened while the lock is
 * engaged") stays intact, and a locked vault simply means no durable write -
 * the service then says so instead of claiming a save.
 */
object RecordingStoreProvider {
    /** Commits one finished recording track into the vault (upsert by id). */
    fun interface TrackSink {
        suspend fun commit(track: BreadcrumbTrack)
    }

    @Volatile
    private var installed: RecordingSessionStore? = null

    @Volatile
    private var trackSink: TrackSink? = null

    fun install(store: RecordingSessionStore, sink: TrackSink) {
        trackSink = sink
        installed = store
    }

    fun clear() {
        installed = null
        trackSink = null
    }

    fun current(): RecordingSessionStore? = installed

    fun currentTrackSink(): TrackSink? = trackSink
}
