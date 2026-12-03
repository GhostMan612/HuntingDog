// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class EditionEntitlementProvider : EntitlementRepository {
    private val _snapshot = MutableStateFlow(
        EntitlementSnapshot(tier = EntitlementTier.LIFETIME_PRO)
    )
    override val snapshot: StateFlow<EntitlementSnapshot> = _snapshot.asStateFlow()

    override suspend fun startProTrialIfEligible(): Boolean = false

    override suspend fun refreshEntitlements() = Unit
}
