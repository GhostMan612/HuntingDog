// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import com.huntingdog.BuildConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditionEntitlementProviderTest {
    @Test
    fun paidEditionStartsWithLifetimeAccess() {
        val provider = EditionEntitlementProvider()
        val snapshot = provider.snapshot.value

        assertTrue(BuildConfig.IS_PRO_EDITION)
        assertEquals("com.huntingdog.pro", BuildConfig.APPLICATION_ID)
        assertEquals(0, BuildConfig.PRO_TRIAL_DAYS)
        assertEquals(EntitlementTier.LIFETIME_PRO, snapshot.tier)
        assertNull(snapshot.trialExpiresAtEpochMs)
        ProFeature.entries.forEach { assertTrue(snapshot.hasAccess(it)) }
    }

    @Test
    fun paidEditionDoesNotStartATrial() = runTest {
        val provider = EditionEntitlementProvider()
        val original = provider.snapshot.value

        assertFalse(provider.startProTrialIfEligible())
        assertEquals(original, provider.snapshot.value)
    }

    @Test
    fun refreshPreservesLifetimeAccess() = runTest {
        val provider = EditionEntitlementProvider()
        val original = provider.snapshot.value

        provider.refreshEntitlements()

        assertEquals(original, provider.snapshot.value)
    }
}
