package com.jumlo.app.data.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.android.billingclient.api.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

enum class BillingUiStatus {
    IDLE,
    CONNECTING,
    READY,
    PENDING,
    CANCELED,
    UNAVAILABLE,
    RESTORE_NONE,
    RESTORE_OK
}

data class ProEntitlement(
    val isPro: Boolean = false,
    val isLifetime: Boolean = false,
    val lifetimePrice: String? = null,
    val annualPrice: String? = null,
    val annualFreeTrialDays: Int? = null,
    val status: BillingUiStatus = BillingUiStatus.IDLE,
    val statusCode: Int? = null
)

/** Google Play Billing manager supporting Lifetime one-time purchase (INAPP) and Annual subscription (SUBS). */
@Singleton
class JumloBillingManager @Inject constructor(@ApplicationContext private val context: Context) : PurchasesUpdatedListener {
    companion object {
        const val SKU_LIFETIME = "jumlo_pro_lifetime"
        const val SKU_ANNUAL = "jumlo_pro_annual"
        private const val PREFS_NAME = "jumlo_billing_cache"
        private const val KEY_LIFETIME = "cached_lifetime"
        private const val KEY_ANNUAL = "cached_annual"
        private const val MAX_RECONNECT_ATTEMPTS = 3

        fun manageSubscriptionUrl(packageName: String, sku: String = SKU_ANNUAL): String =
            "https://play.google.com/store/account/subscriptions?sku=$sku&package=$packageName"

        internal fun parseIsoPeriodDays(iso: String): Int? {
            val clean = iso.trim().uppercase()
            val match = Regex("^P(\\d+)([DWM])$").matchEntire(clean) ?: return null
            val amount = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
            return when (match.groupValues[2]) {
                "D" -> amount
                "W" -> amount * 7
                "M" -> amount * 30
                else -> null
            }
        }
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val reconnectAttempts = AtomicInteger(0)

    private val cachePrefs by lazy {
        runCatching { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }.getOrNull()
    }

    private val entitlementLock = Any()
    private val connecting = AtomicBoolean(false)
    @Volatile private var hasLifetime: Boolean = false
    @Volatile private var hasAnnual: Boolean = false

    private val _entitlement = MutableStateFlow(ProEntitlement())
    val entitlement: StateFlow<ProEntitlement> = _entitlement.asStateFlow()
    private val productDetailsMap = ConcurrentHashMap<String, ProductDetails>()

    init {
        val cachedLife = cachePrefs?.getBoolean(KEY_LIFETIME, false) == true
        val cachedAnn = cachePrefs?.getBoolean(KEY_ANNUAL, false) == true
        if (cachedLife || cachedAnn) {
            hasLifetime = cachedLife
            hasAnnual = cachedAnn
            _entitlement.value = ProEntitlement(isPro = true, isLifetime = cachedLife)
        }
    }

    private val client: BillingClient = BillingClient.newBuilder(context)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .build()

    fun clearStatusMessage() {
        _entitlement.update {
            if (it.status == BillingUiStatus.PENDING) it
            else it.copy(status = if (client.isReady) BillingUiStatus.READY else BillingUiStatus.IDLE, statusCode = null)
        }
    }

    /** Quietly sync purchases on Activity resume (pending payments, promo codes, renewals). */
    fun refreshOnResume() {
        if (client.isReady) {
            restorePurchases(userInitiated = false)
        } else if (!connecting.get()) {
            connect()
        }
    }

    fun connect() {
        if (client.isReady) {
            reconnectAttempts.set(0)
            _entitlement.update { it.copy(status = BillingUiStatus.READY, statusCode = null) }
            queryProducts()
            restorePurchases(userInitiated = false)
            return
        }
        if (!connecting.compareAndSet(false, true)) return
        _entitlement.update { it.copy(status = BillingUiStatus.CONNECTING, statusCode = null) }
        runCatching {
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    connecting.set(false)
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        reconnectAttempts.set(0)
                        _entitlement.update { it.copy(status = BillingUiStatus.READY, statusCode = null) }
                        queryProducts()
                        restorePurchases(userInitiated = false)
                    } else {
                        _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = result.responseCode) }
                    }
                }

                override fun onBillingServiceDisconnected() {
                    connecting.set(false)
                    val attempt = reconnectAttempts.incrementAndGet()
                    if (attempt <= MAX_RECONNECT_ATTEMPTS) {
                        val delayMs = (1000L shl (attempt - 1)).coerceAtMost(8000L)
                        runCatching { mainHandler.postDelayed({ connect() }, delayMs) }
                    }
                }
            })
        }.onFailure {
            connecting.set(false)
            _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = null) }
        }
    }

    private fun queryProducts() {
        val inAppParams = QueryProductDetailsParams.newBuilder().setProductList(
            listOf(QueryProductDetailsParams.Product.newBuilder().setProductId(SKU_LIFETIME).setProductType(BillingClient.ProductType.INAPP).build())
        ).build()
        client.queryProductDetailsAsync(inAppParams) { res, list ->
            if (res.responseCode == BillingClient.BillingResponseCode.OK) {
                val item = list.firstOrNull() ?: return@queryProductDetailsAsync
                productDetailsMap[SKU_LIFETIME] = item
                _entitlement.update { it.copy(lifetimePrice = item.oneTimePurchaseOfferDetails?.formattedPrice) }
            }
        }
        val subsParams = QueryProductDetailsParams.newBuilder().setProductList(
            listOf(QueryProductDetailsParams.Product.newBuilder().setProductId(SKU_ANNUAL).setProductType(BillingClient.ProductType.SUBS).build())
        ).build()
        client.queryProductDetailsAsync(subsParams) { res, list ->
            if (res.responseCode == BillingClient.BillingResponseCode.OK) {
                val item = list.firstOrNull() ?: return@queryProductDetailsAsync
                productDetailsMap[SKU_ANNUAL] = item
                val preferredOffer = selectBestAnnualOffer(item)
                val phases = preferredOffer?.pricingPhases?.pricingPhaseList.orEmpty()
                val price = phases.lastOrNull()?.formattedPrice
                val freeTrialDays = phases.firstOrNull { it.priceAmountMicros == 0L }?.billingPeriod?.let(::parseIsoPeriodDays)
                _entitlement.update { it.copy(annualPrice = price, annualFreeTrialDays = freeTrialDays) }
            }
        }
    }

    private fun selectBestAnnualOffer(details: ProductDetails): ProductDetails.SubscriptionOfferDetails? {
        val offers = details.subscriptionOfferDetails ?: return null
        return offers.firstOrNull { it.pricingPhases.pricingPhaseList.size > 1 } ?: offers.firstOrNull()
    }

    fun launchPurchase(activity: Activity, sku: String): Boolean {
        if (!client.isReady) {
            connect()
            _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = BillingClient.BillingResponseCode.SERVICE_DISCONNECTED) }
            return false
        }
        val details = productDetailsMap[sku] ?: run {
            queryProducts()
            _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = BillingClient.BillingResponseCode.ITEM_UNAVAILABLE) }
            return false
        }
        val offerToken = if (sku == SKU_ANNUAL) selectBestAnnualOffer(details)?.offerToken else null
        if (sku == SKU_ANNUAL && offerToken == null) {
            _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = BillingClient.BillingResponseCode.ITEM_UNAVAILABLE) }
            return false
        }
        val productParam = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .apply { if (offerToken != null) setOfferToken(offerToken) }
            .build()
        val flowParams = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(productParam)).build()
        val launchRes = client.launchBillingFlow(activity, flowParams)
        if (launchRes.responseCode != BillingClient.BillingResponseCode.OK) {
            _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = launchRes.responseCode) }
            return false
        }
        return true
    }

    fun restorePurchases(userInitiated: Boolean = true): Boolean {
        if (!client.isReady) {
            connect()
            if (userInitiated) {
                _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = BillingClient.BillingResponseCode.SERVICE_DISCONNECTED) }
            }
            return false
        }
        val pendingCount = java.util.concurrent.atomic.AtomicInteger(2)
        val foundAny = AtomicBoolean(false)
        fun onQueryDone(res: BillingResult, list: List<Purchase>, type: String) {
            if (res.responseCode == BillingClient.BillingResponseCode.OK) {
                if (processPurchases(list, type)) foundAny.set(true)
            }
            if (pendingCount.decrementAndGet() == 0 && userInitiated) {
                val activeNow = synchronized(entitlementLock) { hasLifetime || hasAnnual }
                _entitlement.update {
                    it.copy(status = if (activeNow || foundAny.get()) BillingUiStatus.RESTORE_OK else BillingUiStatus.RESTORE_NONE, statusCode = null)
                }
            }
        }
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { res, list ->
            onQueryDone(res, list, BillingClient.ProductType.INAPP)
        }
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { res, list ->
            onQueryDone(res, list, BillingClient.ProductType.SUBS)
        }
        return true
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                if (purchases != null) processPurchases(purchases, null)
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _entitlement.update { it.copy(status = BillingUiStatus.CANCELED, statusCode = null) }
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                restorePurchases(userInitiated = true)
            }
            else -> {
                _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = result.responseCode) }
            }
        }
    }

    private fun processPurchases(purchases: List<Purchase>, productTypeScope: String?): Boolean {
        var foundLifetime = false
        var foundAnnual = false
        var hasPending = false
        val pendingAcks = mutableListOf<Triple<String, Boolean, Boolean>>()
        for (p in purchases) {
            when (p.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> {
                    val grantsLifetime = SKU_LIFETIME in p.products
                    val grantsAnnual = SKU_ANNUAL in p.products
                    if (!p.isAcknowledged) {
                        if (grantsLifetime || grantsAnnual) {
                            pendingAcks += Triple(p.purchaseToken, grantsLifetime, grantsAnnual)
                        }
                    } else {
                        if (grantsLifetime) foundLifetime = true
                        if (grantsAnnual) foundAnnual = true
                    }
                }
                Purchase.PurchaseState.PENDING -> {
                    if (SKU_LIFETIME in p.products || SKU_ANNUAL in p.products) {
                        hasPending = true
                    }
                }
            }
        }
        val hasPendingAckLifetime = pendingAcks.any { it.second }
        val hasPendingAckAnnual = pendingAcks.any { it.third }
        synchronized(entitlementLock) {
            when (productTypeScope) {
                BillingClient.ProductType.INAPP -> hasLifetime = foundLifetime || (hasLifetime && hasPendingAckLifetime)
                BillingClient.ProductType.SUBS -> hasAnnual = foundAnnual || (hasAnnual && hasPendingAckAnnual)
                else -> {
                    if (foundLifetime) hasLifetime = true
                    if (foundAnnual) hasAnnual = true
                }
            }
        }
        publishEntitlement(pending = hasPending || pendingAcks.isNotEmpty())
        for ((token, grantsLifetime, grantsAnnual) in pendingAcks) {
            acknowledgeWithRetry(token, grantsLifetime, grantsAnnual, retriesLeft = 1)
        }
        return foundLifetime || foundAnnual || pendingAcks.isNotEmpty()
    }

    private fun acknowledgeWithRetry(token: String, grantsLifetime: Boolean, grantsAnnual: Boolean, retriesLeft: Int) {
        if (!client.isReady) {
            if (retriesLeft > 0) {
                runCatching {
                    mainHandler.postDelayed({
                        acknowledgeWithRetry(token, grantsLifetime, grantsAnnual, retriesLeft - 1)
                    }, 1500L)
                }
            } else {
                _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = BillingClient.BillingResponseCode.SERVICE_DISCONNECTED) }
            }
            return
        }
        val ack = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
        client.acknowledgePurchase(ack) { ackRes ->
            if (ackRes.responseCode == BillingClient.BillingResponseCode.OK) {
                synchronized(entitlementLock) {
                    if (grantsLifetime) hasLifetime = true
                    if (grantsAnnual) hasAnnual = true
                }
                publishEntitlement(pending = false)
            } else if (retriesLeft > 0) {
                runCatching {
                    mainHandler.postDelayed({
                        acknowledgeWithRetry(token, grantsLifetime, grantsAnnual, retriesLeft - 1)
                    }, 1500L)
                }
            } else {
                _entitlement.update { it.copy(status = BillingUiStatus.UNAVAILABLE, statusCode = ackRes.responseCode) }
            }
        }
    }

    private fun publishEntitlement(pending: Boolean = false) {
        val (lifetime, annual, pro) = synchronized(entitlementLock) {
            Triple(hasLifetime, hasAnnual, hasLifetime || hasAnnual)
        }
        cachePrefs?.edit()?.putBoolean(KEY_LIFETIME, lifetime)?.putBoolean(KEY_ANNUAL, annual)?.apply()
        _entitlement.update {
            it.copy(
                isPro = pro,
                isLifetime = lifetime,
                status = when {
                    pro -> BillingUiStatus.READY
                    pending -> BillingUiStatus.PENDING
                    else -> it.status
                },
                statusCode = null
            )
        }
    }
}
