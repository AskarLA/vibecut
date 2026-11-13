package com.vibecut.app.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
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
import com.vibecut.app.BuildConfig
import com.vibecut.app.model.PlanOffer
import com.vibecut.app.model.ProPlan
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Подписка VibeCut PRO через Google Play Billing 7.1.1.
 * Колбэки Billing приходят из любых потоков, поэтому наружу отдаём только потокобезопасные потоки.
 */
class BillingManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("vibecut_pro", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())

    // Последнее известное значение — чтобы PRO работал сразу при старте и офлайн.
    private val _isPro = MutableStateFlow(prefs.getBoolean("is_pro", false))
    val isPro: StateFlow<Boolean> = _isPro.asStateFlow()

    private val _offers = MutableStateFlow<List<PlanOffer>>(emptyList())
    val offers: StateFlow<List<PlanOffer>> = _offers.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    @Volatile private var productDetails: ProductDetails? = null
    @Volatile private var debugPro = false
    @Volatile private var started = false
    private var retryDelayMs = 1_000L

    private val client: BillingClient = BillingClient.newBuilder(appContext)
        .setListener(PurchasesUpdatedListener { result, purchases -> onPurchasesUpdated(result, purchases) })
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    fun start() {
        started = true
        connect()
    }

    fun end() {
        started = false
        main.removeCallbacksAndMessages(null)
        if (client.isReady) client.endConnection()
    }

    private fun connect() {
        if (!started || client.isReady || client.connectionState == BillingClient.ConnectionState.CONNECTING) return
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    retryDelayMs = 1_000L
                    queryProducts()
                    queryPurchases(fromRestore = false)
                } else {
                    scheduleRetry()
                }
            }

            override fun onBillingServiceDisconnected() = scheduleRetry()
        })
    }

    // Экспоненциальная пауза до 60 с, чтобы не долбить Play при сбоях.
    private fun scheduleRetry() {
        if (!started) return
        main.postDelayed({ connect() }, retryDelayMs)
        retryDelayMs = (retryDelayMs * 2).coerceAtMost(60_000L)
    }

    private fun queryProducts() {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(ProPlan.PRODUCT_ID)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            ).build()
        client.queryProductDetailsAsync(params) { result, list ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            val details = list.firstOrNull { it.productId == ProPlan.PRODUCT_ID }
            productDetails = details
            _offers.value = if (details == null) emptyList() else buildOffers(details)
        }
    }

    private fun buildOffers(details: ProductDetails): List<PlanOffer> {
        val all = details.subscriptionOfferDetails.orEmpty()
        return ProPlan.entries.mapNotNull { plan ->
            val ofPlan = all.filter { it.basePlanId == plan.basePlanId }
            // Предпочитаем предложение с бесплатной фазой, иначе базовое.
            val offer = ofPlan.firstOrNull { o -> o.pricingPhases.pricingPhaseList.any { it.priceAmountMicros == 0L } }
                ?: ofPlan.firstOrNull { it.offerId == null }
                ?: ofPlan.firstOrNull()
                ?: return@mapNotNull null
            val phases = offer.pricingPhases.pricingPhaseList
            val free = phases.firstOrNull { it.priceAmountMicros == 0L }
            val paid = phases.lastOrNull { it.priceAmountMicros > 0L } ?: phases.lastOrNull() ?: return@mapNotNull null
            PlanOffer(
                plan = plan,
                priceText = paid.formattedPrice,
                periodText = periodText(paid.billingPeriod),
                trialDays = free?.let { periodDays(it.billingPeriod) } ?: 0,
                offerToken = offer.offerToken,
            )
        }
    }

    private fun periodText(iso: String): String = when {
        iso.endsWith("W") -> "в неделю"
        iso.endsWith("Y") -> "в год"
        iso.endsWith("M") -> "в месяц"
        iso.endsWith("D") -> if (periodDays(iso) == 7) "в неделю" else "за ${periodDays(iso)} дн."
        else -> ""
    }

    /** ISO-8601 период (P7D, P1W, P1M...) в днях; месяц считаем за 30, год за 365. */
    private fun periodDays(iso: String): Int {
        val m = Regex("P(?:(\\d+)Y)?(?:(\\d+)M)?(?:(\\d+)W)?(?:(\\d+)D)?").matchEntire(iso) ?: return 0
        fun g(i: Int) = m.groupValues[i].toIntOrNull() ?: 0
        return g(1) * 365 + g(2) * 30 + g(3) * 7 + g(4)
    }

    private fun queryPurchases(fromRestore: Boolean) {
        if (!client.isReady) {
            if (fromRestore) say("Нет связи с Google Play")
            connect()
            return
        }
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
        client.queryPurchasesAsync(params) { result, list ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                // Ошибка запроса — оставляем кэш, не сбрасываем PRO.
                if (fromRestore) say("Не удалось связаться с Google Play")
                return@queryPurchasesAsync
            }
            val pro = applyPurchases(list, announcePending = fromRestore)
            if (fromRestore) say(if (pro) "Покупка восстановлена" else "Активных покупок не найдено")
        }
    }

    /** Возвращает true, если среди покупок есть оплаченная PRO-подписка. */
    private fun applyPurchases(list: List<Purchase>, announcePending: Boolean): Boolean {
        val mine = list.filter { ProPlan.PRODUCT_ID in it.products }
        val purchased = mine.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        if (announcePending && mine.any { it.purchaseState == Purchase.PurchaseState.PENDING }) say("Оплата обрабатывается")
        purchased.filter { !it.isAcknowledged }.forEach(::acknowledge)
        val pro = purchased.isNotEmpty()
        setPro(pro)
        return pro
    }

    // Без подтверждения за 3 дня Google возвращает деньги.
    private fun acknowledge(p: Purchase) {
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()
        client.acknowledgePurchase(params) { r ->
            if (r.responseCode != BillingClient.BillingResponseCode.OK) {
                // Повторим: следующий запрос покупок снова увидит неподтверждённую.
                main.postDelayed({ queryPurchases(fromRestore = false) }, 10_000L)
            }
        }
    }

    private fun setPro(value: Boolean) {
        prefs.edit().putBoolean("is_pro", value).apply()
        _isPro.value = value || debugPro
    }

    private fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val pro = applyPurchases(purchases.orEmpty(), announcePending = true)
                if (pro) say("PRO активирован — спасибо!")
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                say("Подписка уже оформлена")
                queryPurchases(fromRestore = false)
            }
            BillingClient.BillingResponseCode.NETWORK_ERROR,
            BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
            BillingClient.BillingResponseCode.SERVICE_DISCONNECTED,
            BillingClient.BillingResponseCode.SERVICE_TIMEOUT -> say("Нет связи с Google Play, попробуйте позже")
            BillingClient.BillingResponseCode.ITEM_UNAVAILABLE -> say("Этот тариф сейчас недоступен")
            else -> say("Не удалось оформить подписку")
        }
    }

    fun buy(activity: Activity, plan: ProPlan) {
        val details = productDetails
        val offer = _offers.value.firstOrNull { it.plan == plan }
        if (details == null || offer == null || !client.isReady) {
            say("Подписки станут доступны после публикации в Google Play")
            connect()
            return
        }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .setOfferToken(offer.offerToken)
                        .build()
                )
            ).build()
        val r = client.launchBillingFlow(activity, params)
        // Результат покупки придёт через PurchasesUpdatedListener; здесь только ошибки запуска.
        when (r.responseCode) {
            BillingClient.BillingResponseCode.OK, BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                say("Подписка уже оформлена")
                queryPurchases(fromRestore = false)
            }
            else -> say("Не удалось открыть окно оплаты")
        }
    }

    fun restore() = queryPurchases(fromRestore = true)

    /** Только для debug-сборок: включает PRO без Google Play. В release ничего не делает. */
    fun debugSetPro(on: Boolean) {
        if (!BuildConfig.DEBUG) return
        debugPro = on
        _isPro.value = on || prefs.getBoolean("is_pro", false)
    }

    private fun say(text: String) {
        _messages.tryEmit(text)
    }
}
