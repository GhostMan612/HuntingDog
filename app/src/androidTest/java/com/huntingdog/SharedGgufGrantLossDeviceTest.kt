// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.ai.SharedGgufGrantStore
import com.huntingdog.core.ai.SharedGgufStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device tests for the grant-loss path (Part C.3.4, spec §10): a stored
 * grant the OS no longer holds must re-prompt, never silently fall back
 * to a private download — and the app's own programmatic release
 * ([SharedGgufStore.clearGrant]) must forget the grant cleanly.
 *
 * This test runs on CI (not `@Ignore`d): it stores a grant URI directly
 * through [SharedGgufGrantStore] — a stored tree URI the OS holds no
 * persistable permission for, which is exactly the revoked / app-data-
 * cleared state — instead of driving the system picker, which no test
 * can do unattended.
 *
 * A note on the WO's literal sequence ("release via clearGrant, then
 * assert grantLost() is true"): that cannot hold, because clearGrant()
 * forgets the stored URI by design — after it runs there is no stored
 * grant left to be "lost", so grantLost() is false and the UI shows the
 * never-set-up onboarding, not the re-prompt. This test asserts the true
 * behavior at each step: grantLost() is true while the unpersisted grant
 * is stored (the re-prompt condition), and clearGrant() afterwards leaves
 * no stored grant and no lost-grant state. The manual §C leg in the
 * device spec stays the true revoke-by-hand check.
 */
@RunWith(AndroidJUnit4::class)
class SharedGgufGrantLossDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun storedButUnpersistedGrantIsLostAndClearsCleanly() {
        val store = SharedGgufStore(context)
        // Fresh test install: no grant is stored, so nothing is lost.
        assertFalse(store.hasGrant())
        assertFalse(store.grantLost())
        assertNull(store.storedTreeUri)

        // Simulate the revoked / cleared state: a stored tree URI the OS
        // holds no persistable permission for. (D11: the grant store now
        // persists a StoredGrant — tree URI + folder document ID — not a
        // bare string; the document ID is null here, the URI is what the
        // lost-grant check reads.)
        val storedUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        SharedGgufGrantStore.save(context.noBackupFilesDir, SharedGgufGrantStore.StoredGrant(storedUri))
        try {
            assertEquals(storedUri, store.storedTreeUri)
            assertFalse("a grant the OS does not hold is not held", store.hasGrant())
            assertTrue("a stored grant the OS does not hold is lost", store.grantLost())
            // The re-prompt condition: no model list, no loadable model,
            // nothing downloaded anywhere.
            assertTrue(store.enumerate().isEmpty())
            assertTrue(store.scan().isEmpty())
        } finally {
            // The app's own release path: forget the stored grant and
            // release the OS permission (best effort).
            store.clearGrant()
        }
        assertNull(store.storedTreeUri)
        assertFalse(store.hasGrant())
        assertFalse("after clearGrant there is no stored grant left to be lost", store.grantLost())
        assertTrue(store.enumerate().isEmpty())
    }
}
