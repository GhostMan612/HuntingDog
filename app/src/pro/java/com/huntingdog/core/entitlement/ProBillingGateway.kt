// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ProBillingGateway : BillingGateway {
    private val mutable = MutableStateFlow(GatewaySnapshot(BillingStateKind.ENTITLED))
    override val snapshot: StateFlow<GatewaySnapshot> = mutable.asStateFlow()

    override fun refresh() = Unit

    override fun purchase(host: Any) = Unit

    override fun restorePurchases() = Unit
}
