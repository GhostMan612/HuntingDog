// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PlayBillingGateway(context: Context) : BillingGateway {
    private val appContext = context.applicationContext
    private val mutable = MutableStateFlow(
        GatewaySnapshot(BillingStateKind.UNAVAILABLE, errorReason = "Play Billing not connected yet.")
    )
    override val snapshot: StateFlow<GatewaySnapshot> = mutable.asStateFlow()

    private var client: BillingClient? = null
    private var productDetails: ProductDetails? = null

    private val purchasesListener = PurchasesUpdatedListener { result, purchases ->
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val bought = purchases.orEmpty().filter { PRODUCT_ID in it.products }
                if (bought.any { it.purchaseState == Purchase.PurchaseState.PENDING }) {
                    mutable.value = GatewaySnapshot(BillingStateKind.PENDING, priceText = mutable.value.priceText)
                } else if (bought.any { it.purchaseState == Purchase.PurchaseState.PURCHASED }) {
                    acknowledgePurchases(bought)
                } else {
                    refreshOwnedPurchases()
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                mutable.value = GatewaySnapshot(
                    BillingStateKind.READY,
                    priceText = mutable.value.priceText,
                    errorReason = "Purchase cancelled."
                )
            }
            else -> mutable.value = failureSnapshot(result)
        }
    }

    override fun refresh() {
        ensureConnected {
            queryProducts()
            refreshOwnedPurchases()
        }
    }

    override fun purchase(host: Any) {
        val activity = host as? Activity
        if (activity == null) {
            mutable.value = GatewaySnapshot(
                BillingStateKind.ERROR,
                errorReason = "Purchase needs an Android Activity."
            )
            return
        }
        ensureConnected {
            val details = productDetails
            if (details == null) {
                mutable.value = GatewaySnapshot(
                    BillingStateKind.UNAVAILABLE,
                    errorReason = "Pro product is not available from Play yet."
                )
                return@ensureConnected
            }
            if (mutable.value.kind == BillingStateKind.PURCHASING) return@ensureConnected
            mutable.value = GatewaySnapshot(BillingStateKind.PURCHASING, priceText = mutable.value.priceText)
            val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(details)
                .build()
            val flowParams = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(listOf(productParams))
                .build()
            val activeClient = client ?: return@ensureConnected
            val launchResult = activeClient.launchBillingFlow(activity, flowParams)
            if (launchResult.responseCode != BillingClient.BillingResponseCode.OK) {
                mutable.value = failureSnapshot(launchResult)
            }
        }
    }

    override fun restorePurchases() {
        ensureConnected { refreshOwnedPurchases() }
    }

    private fun ensureConnected(onReady: () -> Unit) {
        val existing = client
        if (existing != null && existing.isReady) {
            onReady()
            return
        }
        val created = BillingClient.newBuilder(appContext)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
            )
            .setListener(purchasesListener)
            .build()
        client = created
        created.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    if (mutable.value.kind != BillingStateKind.ENTITLED) {
                        mutable.value = GatewaySnapshot(
                            BillingStateKind.READY,
                            priceText = mutable.value.priceText
                        )
                    }
                    onReady()
                } else {
                    mutable.value = failureSnapshot(result)
                }
            }

            override fun onBillingServiceDisconnected() {
                if (mutable.value.kind != BillingStateKind.ENTITLED) {
                    mutable.value = GatewaySnapshot(
                        BillingStateKind.UNAVAILABLE,
                        errorReason = "Play Billing disconnected. Try again when reconnected."
                    )
                }
            }
        })
    }

    private fun queryProducts() {
        val activeClient = client ?: return
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PRODUCT_ID)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(product))
            .build()
        activeClient.queryProductDetailsAsync(params) { result, productList ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                productDetails = productList.firstOrNull()
                val price = productDetails?.oneTimePurchaseOfferDetails?.formattedPrice
                if (mutable.value.kind == BillingStateKind.READY) {
                    mutable.value = GatewaySnapshot(BillingStateKind.READY, priceText = price)
                }
            } else if (mutable.value.kind != BillingStateKind.ENTITLED) {
                mutable.value = failureSnapshot(result)
            }
        }
    }

    private fun refreshOwnedPurchases() {
        val activeClient = client ?: return
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        activeClient.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                if (mutable.value.kind != BillingStateKind.ENTITLED) {
                    mutable.value = failureSnapshot(result)
                }
                return@queryPurchasesAsync
            }
            val owned = purchases.filter { PRODUCT_ID in it.products }
            when {
                owned.any { it.purchaseState == Purchase.PurchaseState.PURCHASED } ->
                    acknowledgePurchases(owned)
                owned.any { it.purchaseState == Purchase.PurchaseState.PENDING } ->
                    mutable.value = GatewaySnapshot(
                        BillingStateKind.PENDING,
                        priceText = mutable.value.priceText
                    )
                else -> {
                    if (mutable.value.kind != BillingStateKind.ENTITLED) {
                        mutable.value = GatewaySnapshot(
                            BillingStateKind.READY,
                            priceText = mutable.value.priceText
                        )
                    }
                }
            }
        }
    }

    private fun acknowledgePurchases(purchases: List<Purchase>) {
        val activeClient = client ?: return
        val unacknowledged = purchases.filter {
            it.purchaseState == Purchase.PurchaseState.PURCHASED && !it.isAcknowledged
        }
        if (unacknowledged.isEmpty()) {
            mutable.value = GatewaySnapshot(BillingStateKind.ENTITLED, priceText = mutable.value.priceText)
            return
        }
        val remaining = java.util.concurrent.atomic.AtomicInteger(unacknowledged.size)
        val ackFailed = java.util.concurrent.atomic.AtomicBoolean(false)
        unacknowledged.forEach { purchase ->
            val params = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            activeClient.acknowledgePurchase(params) { result ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    if (remaining.decrementAndGet() == 0 && !ackFailed.get()) {
                        mutable.value = GatewaySnapshot(
                            BillingStateKind.ENTITLED,
                            priceText = mutable.value.priceText
                        )
                    }
                } else {
                    ackFailed.set(true)
                    mutable.value = failureSnapshot(result)
                }
            }
        }
    }

    private fun failureSnapshot(result: BillingResult): GatewaySnapshot = when (result.responseCode) {
        BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
        BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
        BillingClient.BillingResponseCode.FEATURE_NOT_SUPPORTED -> GatewaySnapshot(
            BillingStateKind.UNAVAILABLE,
            errorReason = "Play Billing unavailable on this device/offline."
        )
        else -> GatewaySnapshot(
            BillingStateKind.ERROR,
            errorReason = "Billing error ${result.responseCode}: ${result.debugMessage.take(120)}"
        )
    }

    companion object {
        const val PRODUCT_ID = "huntingdog_pro_lifetime"
    }
}
