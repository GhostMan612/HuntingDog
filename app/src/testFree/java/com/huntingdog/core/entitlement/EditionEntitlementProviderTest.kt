// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import com.huntingdog.BuildConfig
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditionEntitlementProviderTest {
    @Test
    fun freeEditionStartsWithoutProAccess() {
        val provider = EditionEntitlementProvider()

        assertFalse(BuildConfig.IS_PRO_EDITION)
        assertEquals("com.huntingdog", BuildConfig.APPLICATION_ID)
        assertEquals(14, BuildConfig.PRO_TRIAL_DAYS)
        assertEquals(EntitlementTier.FREE, provider.snapshot.value.tier)
        assertNull(provider.snapshot.value.trialExpiresAtEpochMs)
    }

    @Test
    fun trialGrantsAccessForConfiguredDuration() = runTest {
        val provider = EditionEntitlementProvider()
        val before = System.currentTimeMillis()

        assertTrue(provider.startProTrialIfEligible())

        val after = System.currentTimeMillis()
        val snapshot = provider.snapshot.value
        val duration = TimeUnit.DAYS.toMillis(BuildConfig.PRO_TRIAL_DAYS.toLong())
        assertEquals(EntitlementTier.PRO_TRIAL, snapshot.tier)
        assertTrue(snapshot.trialExpiresAtEpochMs!! in (before + duration)..(after + duration))
        ProFeature.entries.forEach { assertTrue(snapshot.hasAccess(it)) }
    }

    @Test
    fun activeTrialCannotBeRestarted() = runTest {
        val provider = EditionEntitlementProvider()
        assertTrue(provider.startProTrialIfEligible())
        val original = provider.snapshot.value

        assertFalse(provider.startProTrialIfEligible())
        assertEquals(original, provider.snapshot.value)
    }

    @Test
    fun refreshPreservesAnActiveTrial() = runTest {
        val provider = EditionEntitlementProvider()
        assertTrue(provider.startProTrialIfEligible())
        val original = provider.snapshot.value

        provider.refreshEntitlements()

        assertEquals(original, provider.snapshot.value)
    }
}
