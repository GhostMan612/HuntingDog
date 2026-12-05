// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntitlementSnapshotTest {
    @Test
    fun trialExpiryIsFailClosedIncludingTheExactBoundary() {
        val trial = EntitlementSnapshot(EntitlementTier.PRO_TRIAL, 100)
        assertTrue(trial.hasAccess(ProFeature.HOUND_AI_AND_VOICE_ORB, 99))
        assertFalse(trial.hasAccess(ProFeature.HOUND_AI_AND_VOICE_ORB, 100))
        assertFalse(trial.hasAccess(ProFeature.HOUND_AI_AND_VOICE_ORB, 101))
    }

    @Test
    fun trialWithoutAnExpiryNeverGrantsAccess() {
        assertFalse(EntitlementSnapshot(EntitlementTier.PRO_TRIAL).hasAccess(ProFeature.HOUND_AI_AND_VOICE_ORB))
    }

    @Test
    fun freeTierDeniesAllProFeatures() {
        val snapshot = EntitlementSnapshot(EntitlementTier.FREE)

        ProFeature.entries.forEach { feature ->
            assertFalse(feature.name, snapshot.hasAccess(feature))
        }
    }

    @Test
    fun proTiersGrantAllProFeatures() {
        val tiers = listOf(
            EntitlementTier.PRO_TRIAL,
            EntitlementTier.PRO_UNLOCKED,
            EntitlementTier.LIFETIME_PRO
        )

        tiers.forEach { tier ->
            ProFeature.entries.forEach { feature ->
                assertTrue("$tier: $feature", EntitlementSnapshot(tier, Long.MAX_VALUE).hasAccess(feature))
            }
        }
    }

    @Test
    fun trialExpiryDefaultsToNull() {
        assertNull(EntitlementSnapshot(EntitlementTier.FREE).trialExpiresAtEpochMs)
    }
}
