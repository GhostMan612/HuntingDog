// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithText
import com.huntingdog.data.vault.VaultDatabase

/**
 * RoomDatabase 2.7.2 exposes close() but does not implement Closeable.
 * Explicitly close test fixtures without changing the production superclass.
 */
/**
 * The cyberdeck launch screen cross-fades out after a real-time delay that
 * Compose idle-sync does not wait for, so UI tests must wait for real app
 * content (the Map tab label) before interacting.
 */
internal fun ComposeContentTestRule.waitForAppContent() {
    waitUntil(timeoutMillis = 15_000) {
        onAllNodesWithText("Map").fetchSemanticsNodes().isNotEmpty()
    }
}

internal inline fun <T> VaultDatabase.useVault(block: (VaultDatabase) -> T): T =
    try {
        block(this)
    } finally {
        close()
    }
