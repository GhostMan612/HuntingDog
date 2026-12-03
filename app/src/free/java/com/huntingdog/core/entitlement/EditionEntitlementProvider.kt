// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import com.huntingdog.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

class EditionEntitlementProvider : EntitlementRepository {
    private val _snapshot = MutableStateFlow(EntitlementSnapshot(EntitlementTier.FREE))
    override val snapshot: StateFlow<EntitlementSnapshot> = _snapshot.asStateFlow()

    override suspend fun startProTrialIfEligible(): Boolean {
        if (_snapshot.value.tier != EntitlementTier.FREE) return false
        val expiresAt = System.currentTimeMillis() +
            TimeUnit.DAYS.toMillis(BuildConfig.PRO_TRIAL_DAYS.toLong())
        _snapshot.value = EntitlementSnapshot(
            tier = EntitlementTier.PRO_TRIAL,
            trialExpiresAtEpochMs = expiresAt
        )
        return true
    }

    override suspend fun refreshEntitlements() {
        val current = _snapshot.value
        val expires = current.trialExpiresAtEpochMs
        if (current.tier == EntitlementTier.PRO_TRIAL && expires != null &&
            System.currentTimeMillis() > expires
        ) {
            _snapshot.value = EntitlementSnapshot(EntitlementTier.FREE)
        }
    }
}
