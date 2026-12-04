// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import com.huntingdog.data.vault.VaultDatabase

/**
 * RoomDatabase 2.7.2 exposes close() but does not implement Closeable.
 * Explicitly close test fixtures without changing the production superclass.
 */
internal inline fun <T> VaultDatabase.useVault(block: (VaultDatabase) -> T): T =
    try {
        block(this)
    } finally {
        close()
    }
