package com.gursoft.vidcat

import androidx.activity.ComponentActivity
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Google Play Billing. The monthly and yearly plans are subscriptions; lifetime is a one-time
 * product. Play calls back on the main thread.
 */
class PlayStore(private val activity: ComponentActivity) : Store, PurchasesUpdatedListener {
    private var listener: StoreListener? = null
    private var ids: Set<String> = emptySet()
    private val details = HashMap<String, ProductDetails>()
    private val subscriptionIds = setOf(ProPlan.Monthly.productId, ProPlan.Yearly.productId)

    private val client: BillingClient = BillingClient.newBuilder(activity)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    private fun connected(onFail: () -> Unit = {}, then: () -> Unit) {
        if (client.isReady) return then()
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                activity.runOnUiThread { if (result.responseCode == BillingResponseCode.OK) then() else onFail() }
            }
            override fun onBillingServiceDisconnected() {}
        })
    }

    override fun start(productIds: List<String>, listener: StoreListener) {
        this.listener = listener
        ids = productIds.toSet()
        connected {
            query(ProductType.SUBS, ids.filter { it in subscriptionIds })
            query(ProductType.INAPP, ids.filter { it !in subscriptionIds })
            refresh {}
        }
    }

    private fun query(type: String, products: List<String>) {
        if (products.isEmpty()) return
        val params = QueryProductDetailsParams.newBuilder().setProductList(
            products.map { QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(type).build() },
        ).build()
        client.queryProductDetailsAsync(params) { _, list ->
            activity.runOnUiThread {
                list.forEach { details[it.productId] = it }
                listener?.onProducts(details.mapValues { (_, d) -> priceOf(d) }.filterValues { it.isNotEmpty() })
            }
        }
    }

    private fun priceOf(d: ProductDetails): String =
        d.oneTimePurchaseOfferDetails?.formattedPrice
            ?: d.subscriptionOfferDetails?.firstOrNull()?.pricingPhases?.pricingPhaseList?.lastOrNull()?.formattedPrice
            ?: ""

    /** Reads what the account owns, acknowledges new purchases and reports whether Pro is active. */
    private fun refresh(done: (Boolean) -> Unit) {
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(ProductType.SUBS).build()) { _, subs ->
            client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build()) { _, inapp ->
                activity.runOnUiThread {
                    val owned = (subs + inapp).filter { p -> p.purchaseState == Purchase.PurchaseState.PURCHASED && p.products.any { it in ids } }
                    owned.forEach(::acknowledge)
                    val pro = owned.isNotEmpty()
                    listener?.onEntitlement(pro)
                    done(pro)
                }
            }
        }
    }

    private fun acknowledge(p: Purchase) {
        if (p.isAcknowledged) return
        client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) {}
    }

    override fun purchase(productId: String) {
        connected(onFail = { listener?.onFinished(StoreOutcome.UNAVAILABLE) }) {
            val d = details[productId] ?: return@connected listener?.onFinished(StoreOutcome.UNAVAILABLE) ?: Unit
            val product = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d)
            if (productId in subscriptionIds) {
                val offer = d.subscriptionOfferDetails?.firstOrNull()?.offerToken
                    ?: return@connected listener?.onFinished(StoreOutcome.UNAVAILABLE) ?: Unit
                product.setOfferToken(offer)
            }
            val result = client.launchBillingFlow(
                activity,
                BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(product.build())).build(),
            )
            if (result.responseCode != BillingResponseCode.OK) listener?.onFinished(StoreOutcome.UNAVAILABLE)
        }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        activity.runOnUiThread {
            when (result.responseCode) {
                BillingResponseCode.OK -> {
                    val list = purchases.orEmpty()
                    if (list.any { it.purchaseState == Purchase.PurchaseState.PENDING }) {
                        listener?.onFinished(StoreOutcome.PENDING)
                    } else {
                        refresh { pro -> listener?.onFinished(if (pro) StoreOutcome.PURCHASED else StoreOutcome.CANCELLED) }
                    }
                }
                BillingResponseCode.USER_CANCELED -> listener?.onFinished(StoreOutcome.CANCELLED)
                BillingResponseCode.ITEM_ALREADY_OWNED -> refresh { listener?.onFinished(StoreOutcome.RESTORED) }
                else -> listener?.onFinished(StoreOutcome.UNAVAILABLE)
            }
        }
    }

    override fun restore() {
        connected(onFail = { listener?.onFinished(StoreOutcome.UNAVAILABLE) }) {
            refresh { pro -> listener?.onFinished(if (pro) StoreOutcome.RESTORED else StoreOutcome.NOTHING_TO_RESTORE) }
        }
    }
}
