// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntitlementSnapshotTest {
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
                assertTrue("$tier: $feature", EntitlementSnapshot(tier).hasAccess(feature))
            }
        }
    }

    @Test
    fun trialExpiryDefaultsToNull() {
        assertNull(EntitlementSnapshot(EntitlementTier.FREE).trialExpiresAtEpochMs)
    }
}
