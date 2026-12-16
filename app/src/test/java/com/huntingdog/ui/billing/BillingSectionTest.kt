// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.billing

import com.huntingdog.core.entitlement.BillingStateKind
import com.huntingdog.core.entitlement.BillingUiSnapshot
import com.huntingdog.core.entitlement.TrialKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HD-42: purchase state wins over trial messaging; only valid next steps show. */
class BillingSectionTest {

    private fun snapshot(
        trial: TrialKind = TrialKind.NEVER_STARTED,
        kind: BillingStateKind = BillingStateKind.READY,
        entitled: Boolean = false
    ) = BillingUiSnapshot(
        trialKind = trial,
        billingKind = kind,
        entitled = entitled
    )

    @Test fun purchasedSuppressesTrialInvitationAndUpgrade() {
        for (trial in listOf(TrialKind.NEVER_STARTED, TrialKind.ACTIVE, TrialKind.EXPIRED)) {
            val ui = snapshot(trial, BillingStateKind.ENTITLED, entitled = true)
            assertEquals(BillingFocus.PURCHASED, billingFocus(ui))
            assertFalse(showsTrialInvitation(ui))
            assertFalse(showsUpgradeAction(ui))
        }
    }

    @Test fun pendingPurchaseOffersNoSecondPurchaseOrTrial() {
        val ui = snapshot(TrialKind.NEVER_STARTED, BillingStateKind.PENDING)
        assertEquals(BillingFocus.PENDING, billingFocus(ui))
        assertFalse(showsTrialInvitation(ui))
        assertFalse(showsUpgradeAction(ui))
    }

    @Test fun purchasingIsItsOwnState() {
        val ui = snapshot(kind = BillingStateKind.PURCHASING)
        assertEquals(BillingFocus.PURCHASING, billingFocus(ui))
        assertFalse(showsUpgradeAction(ui))
    }

    @Test fun offlineStillOffersTheTrialAndTheUpgradeStep() {
        val ui = snapshot(TrialKind.NEVER_STARTED, BillingStateKind.UNAVAILABLE)
        assertEquals(BillingFocus.TRIAL_AND_UPGRADE, billingFocus(ui))
        assertTrue(showsTrialInvitation(ui))
        assertTrue(showsUpgradeAction(ui))
    }

    @Test fun activeOrExpiredTrialShowsStatusWithoutTheInvitation() {
        val active = snapshot(TrialKind.ACTIVE, BillingStateKind.READY)
        assertEquals(BillingFocus.TRIAL_AND_UPGRADE, billingFocus(active))
        assertFalse(showsTrialInvitation(active))
        assertTrue(showsUpgradeAction(active))
        val expired = snapshot(TrialKind.EXPIRED, BillingStateKind.READY)
        assertFalse(showsTrialInvitation(expired))
    }

    @Test fun entitledFlagWithoutEntitledKindDoesNotClaimAPurchase() {
        // Defensive: a stale entitled flag next to a non-ENTITLED store state
        // must not print "Pro unlocked via Play purchase".
        val ui = snapshot(kind = BillingStateKind.UNAVAILABLE, entitled = true)
        assertEquals(BillingFocus.TRIAL_AND_UPGRADE, billingFocus(ui))
    }
}
