// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import kotlinx.coroutines.flow.StateFlow

enum class EntitlementTier {
    FREE,
    PRO_TRIAL,
    PRO_UNLOCKED,
    LIFETIME_PRO
}

enum class ProFeature {
    UNLIMITED_OFFLINE_REGIONS,
    LIDAR_AND_BATHYMETRY,
    COMMERCIAL_PARCEL_LINES,
    HOUND_AI_AND_VOICE_ORB,
    SOVEREIGN_MANTLE_MESH_SYNC,
    DJI_DRONE_RECON,
    UNLIMITED_ENCRYPTED_MEDIA
}

data class EntitlementSnapshot(
    val tier: EntitlementTier,
    val trialExpiresAtEpochMs: Long? = null
) {
    fun hasAccess(feature: ProFeature, nowEpochMs: Long = System.currentTimeMillis()): Boolean = when (tier) {
        EntitlementTier.PRO_TRIAL -> trialExpiresAtEpochMs?.let { it > nowEpochMs } == true
        EntitlementTier.PRO_UNLOCKED,
        EntitlementTier.LIFETIME_PRO -> true
        EntitlementTier.FREE -> false
    }
}

interface EntitlementRepository {
    val snapshot: StateFlow<EntitlementSnapshot>
    suspend fun startProTrialIfEligible(): Boolean
    suspend fun refreshEntitlements()
}
