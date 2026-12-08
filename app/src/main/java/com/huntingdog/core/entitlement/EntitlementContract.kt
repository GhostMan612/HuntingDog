// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class EntitlementTier {
    FREE,
    PRO_TRIAL,
    PRO_UNLOCKED,
    LIFETIME_PRO
}

enum class ProFeature {
    HOUND_AI_AND_VOICE_ORB,
    SOVEREIGN_MANTLE_MESH_SYNC,
    AIRCRAFT_RECON
}

data class EntitlementSnapshot(
    val tier: EntitlementTier,
    val trialExpiresAtEpochMs: Long? = null
) {
    fun hasAccess(feature: ProFeature, nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        val allowed = when (tier) {
            EntitlementTier.PRO_TRIAL -> trialExpiresAtEpochMs?.let { it > nowEpochMs } == true
            EntitlementTier.PRO_UNLOCKED,
            EntitlementTier.LIFETIME_PRO -> true
            EntitlementTier.FREE -> false
        }
        return when (feature) {
            ProFeature.HOUND_AI_AND_VOICE_ORB -> allowed
            ProFeature.SOVEREIGN_MANTLE_MESH_SYNC -> allowed
            ProFeature.AIRCRAFT_RECON -> allowed
        }
    }
}

interface EntitlementRepository {
    val snapshot: StateFlow<EntitlementSnapshot>
    val billingUi: StateFlow<BillingUiSnapshot>
        get() = BillingUiDefaults.FLOW
    suspend fun startProTrialIfEligible(): Boolean
    suspend fun refreshEntitlements()
    fun startTrial() {}
    fun purchase(host: Any) {}
    fun restorePurchases() {}
}

object BillingUiDefaults {
    val FLOW: StateFlow<BillingUiSnapshot> =
        MutableStateFlow(BillingUiSnapshot.freeDefault())
}
