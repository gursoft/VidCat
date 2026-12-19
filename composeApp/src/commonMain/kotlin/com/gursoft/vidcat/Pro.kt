package com.gursoft.vidcat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gursoft.vidcat.platform.Platform

/** What the store reports back. Calls arrive on the main thread. */
interface StoreListener {
    /** Localized prices, e.g. "₺69,99" or "$1.99", by product id. */
    fun onProducts(prices: Map<String, String>)
    fun onEntitlement(pro: Boolean)
    /** A purchase or restore ended. [outcome] is one of the [StoreOutcome] codes or an error message. */
    fun onFinished(outcome: String)
}

/** App Store / Google Play purchases. */
interface Store {
    fun start(productIds: List<String>, listener: StoreListener)
    fun purchase(productId: String)
    fun restore()
}

object StoreOutcome {
    const val PURCHASED = "purchased"
    const val CANCELLED = "cancelled"
    const val PENDING = "pending"
    const val RESTORED = "restored"
    const val NOTHING_TO_RESTORE = "nothing"
    const val UNAVAILABLE = "unavailable"
}

enum class ProPlan(val productId: String, val fallbackPrice: String) {
    Yearly("com.gursoft.vidcat.pro.yearly", "$19.99"),
    Monthly("com.gursoft.vidcat.pro.monthly", "$1.99"),
    Lifetime("com.gursoft.vidcat.pro.lifetime", "$99.99"),
}

/**
 * VidCat Pro membership. The app is free; Pro removes the export watermark and unlocks the
 * features marked with a crown. The store is the source of truth; the last known state is kept
 * on disk so Pro keeps working offline.
 */
object Pro {
    /** How many projects a free user can keep. Deleting one frees a place. */
    const val FREE_PROJECT_LIMIT = 3

    fun canAddProject(count: Int) = isPro || count < FREE_PROJECT_LIMIT

    /** Video layers a free user can have, the main video included. */
    const val FREE_VIDEO_LAYERS = 2

    var isPro by mutableStateOf(false)
        private set
    var paywallOpen by mutableStateOf(false)
    var prices by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var busy by mutableStateOf(false)
        private set
    /** Shown on the paywall after a purchase or restore. */
    var notice by mutableStateOf<String?>(null)

    private var store: Store? = null
    private var platform: Platform? = null
    private val cacheFile get() = platform?.let { "${it.appDir}/pro.txt" }

    fun start(platform: Platform) {
        if (this.platform != null) return
        this.platform = platform
        if (platform.forcePro) {
            // Pro test build: everything unlocked, the store is never asked.
            isPro = true
            return
        }
        isPro = cacheFile?.let { platform.readText(it) }?.trim() == "1"
        val s = platform.store
        store = s
        s.start(ProPlan.entries.map { it.productId }, object : StoreListener {
            override fun onProducts(prices: Map<String, String>) { Pro.prices = prices }
            override fun onEntitlement(pro: Boolean) = updateMembership(pro)
            override fun onFinished(outcome: String) {
                busy = false
                notice = when (outcome) {
                    StoreOutcome.PURCHASED -> { paywallOpen = false; null }
                    StoreOutcome.CANCELLED -> null
                    StoreOutcome.PENDING -> t("Ödeme onay bekliyor. Onaylanınca Pro açılır.", "Payment is pending. Pro unlocks once it's approved.")
                    StoreOutcome.RESTORED -> t("Pro üyeliğin geri yüklendi.", "Your Pro membership is restored.")
                    StoreOutcome.NOTHING_TO_RESTORE -> t("Bu hesapta geri yüklenecek bir satın alma bulunamadı.", "No purchases to restore on this account.")
                    StoreOutcome.UNAVAILABLE -> t("Mağazaya şu an ulaşılamıyor. Bağlantını kontrol edip tekrar dene.", "The store can't be reached right now. Check your connection and try again.")
                    else -> outcome
                }
            }
        })
    }

    private fun updateMembership(pro: Boolean) {
        isPro = pro
        val p = platform ?: return
        cacheFile?.let { p.writeText(it, if (pro) "1" else "0") }
    }

    fun price(plan: ProPlan) = prices[plan.productId] ?: plan.fallbackPrice

    fun buy(plan: ProPlan) {
        val s = store ?: return
        busy = true
        notice = null
        s.purchase(plan.productId)
    }

    fun restore() {
        val s = store ?: return
        busy = true
        notice = null
        s.restore()
    }

    /** Runs [action] for Pro members; everyone else sees the paywall. */
    fun gate(action: () -> Unit) {
        if (isPro) action() else openPaywall()
    }

    fun openPaywall() {
        notice = null
        paywallOpen = true
    }
}
