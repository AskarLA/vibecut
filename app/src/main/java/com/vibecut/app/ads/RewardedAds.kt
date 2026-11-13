package com.vibecut.app.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Рекламный ролик за снятие водяного знака на один экспорт.
 *
 * Потоки: все колбэки AdMob приходят в главном потоке, поэтому состояние здесь
 * не синхронизируется. preload() и show() нужно вызывать только из главного потока.
 */
class RewardedAds(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private var ad: RewardedAd? = null
    private var loading = false
    private var retryIndex = 0
    private val retry = Runnable { load() }

    private val _ready = MutableStateFlow(false)
    /** Реклама загружена и её можно показать. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** Загружает ролик, если он ещё не загружен и не грузится. Можно вызывать сколько угодно раз. */
    fun preload() {
        if (ad != null || loading) return
        main.removeCallbacks(retry)
        retryIndex = 0
        // Сначала SDK, потом загрузка: инициализация долгая и идёт в фоне.
        initOnce(appContext) { main.post { load() } }
    }

    private fun load() {
        if (ad != null || loading) return
        loading = true
        RewardedAd.load(appContext, TEST_UNIT_ID, AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(loaded: RewardedAd) {
                loading = false
                retryIndex = 0
                ad = loaded
                _ready.value = true
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                loading = false
                ad = null
                _ready.value = false
                // Повторы с нарастающей паузой, потом ждём следующего preload()
                if (retryIndex < BACKOFF_MS.size) {
                    main.postDelayed(retry, BACKOFF_MS[retryIndex++])
                }
            }
        })
    }

    /**
     * Показывает ролик. [onReward] — пользователь заслужил награду; [onFinished] вызывается
     * ровно один раз: после закрытия или при ошибке показа, с признаком «награда получена».
     * Если рекламы нет — сразу onFinished(false). Только главный поток.
     */
    fun show(activity: Activity, onReward: () -> Unit, onFinished: (rewarded: Boolean) -> Unit) {
        val current = ad
        if (current == null) {
            onFinished(false)
            return
        }
        // Ролик одноразовый: забываем его сразу, чтобы не показать дважды
        ad = null
        _ready.value = false

        var rewarded = false
        var finished = false
        fun finish() {
            if (finished) return
            finished = true
            preload()
            onFinished(rewarded)
        }
        current.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() = finish()
            override fun onAdFailedToShowFullScreenContent(error: AdError) = finish()
        }
        current.show(activity) {
            rewarded = true
            onReward()
        }
    }

    companion object {
        // Тестовый rewarded-блок Google. ПЕРЕД РЕЛИЗОМ заменить на настоящий id из AdMob
        // (и тестовый APPLICATION_ID в манифесте — тоже).
        const val TEST_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"

        private val BACKOFF_MS = longArrayOf(5_000, 15_000, 60_000)

        @Volatile private var initialized = false
        private val waiting = mutableListOf<() -> Unit>()

        /**
         * SDK инициализируем один раз на процесс и в ФОНОВОМ потоке: на главном потоке
         * MobileAds.initialize занимает секунды и вызывает «Приложение не отвечает».
         */
        private fun initOnce(context: Context, then: () -> Unit) {
            synchronized(waiting) {
                if (initialized) return then()
                waiting += then
                if (waiting.size > 1) return
            }
            Thread {
                MobileAds.initialize(context) {
                    val callbacks = synchronized(waiting) { initialized = true; waiting.toList().also { waiting.clear() } }
                    callbacks.forEach { it() }
                }
            }.start()
        }
    }
}
