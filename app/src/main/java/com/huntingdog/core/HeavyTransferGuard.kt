// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core

import java.util.concurrent.Semaphore

/**
 * Single-flight guard across the two heavy on-device transfers: GGUF model
 * download/import ([com.huntingdog.core.ai.GgufModelStore]) and offline map
 * pack import ([com.huntingdog.core.map.OfflineMapPackManager]).
 *
 * Both used to serialise only against themselves (`@Synchronized` / their own
 * lock), so a multi-GB model download and a 4 GB pack import could run
 * concurrently on a mid-range phone. This guard is owned outside both stores
 * and is acquired by every heavy-transfer entry point.
 *
 * Reject semantics: a transfer that arrives while another is running fails
 * immediately with a named error instead of queueing behind a transfer that
 * can take many minutes — the caller (ViewModel) surfaces the rejection and
 * the user retries. The guard is released on every exit path, including
 * failure, so a failed transfer never wedges later ones.
 */
object HeavyTransferGuard {
    // @PublishedApi internal (not private): runExclusive is a public inline
    // function, so its inlined body may only touch public-API or
    // @PublishedApi declarations. The semaphore stays out of the public API
    // surface while remaining visible to the inlined body.
    @PublishedApi
    internal val semaphore = Semaphore(1, true)

    inline fun <T> runExclusive(owner: String, block: () -> T): T {
        if (!semaphore.tryAcquire()) {
            throw IllegalStateException("Another large transfer is already running; $owner was rejected. Finish or cancel it first.")
        }
        try {
            return block()
        } finally {
            semaphore.release()
        }
    }
}
