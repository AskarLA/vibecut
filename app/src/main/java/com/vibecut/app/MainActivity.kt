package com.vibecut.app

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.vibecut.app.ads.RewardedAds
import com.vibecut.app.billing.BillingManager
import com.vibecut.app.ui.EditorScreen
import com.vibecut.app.ui.HomeScreen
import com.vibecut.app.ui.PaywallScreen
import com.vibecut.app.ui.VibeCutTheme

class MainActivity : ComponentActivity() {

    private lateinit var billing: BillingManager
    private lateinit var ads: RewardedAds

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Тёмная тема всегда: светлые значки в статус-баре.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        billing = BillingManager(applicationContext).also { it.start() }
        ads = RewardedAds(applicationContext)

        setContent {
            VibeCutTheme {
                val isPro by billing.isPro.collectAsState()
                val offers by billing.offers.collectAsState()
                val adReady by ads.ready.collectAsState()
                var clips by rememberSaveable { mutableStateOf<List<Uri>>(emptyList()) }
                var showPro by rememberSaveable { mutableStateOf(false) }

                // Сообщения подписки (успех, ошибки) — короткой подсказкой.
                LaunchedEffect(Unit) {
                    billing.messages.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_SHORT).show() }
                }
                // Рекламу грузим заранее только бесплатным пользователям.
                LaunchedEffect(isPro) { if (!isPro) ads.preload() }

                // Экран PRO рисуется поверх, чтобы не терять открытый проект.
                Box(Modifier.fillMaxSize()) {
                    if (clips.isEmpty()) {
                        HomeScreen(isPro = isPro, onOpenPro = { showPro = true }, onClipsPicked = { clips = it })
                    } else {
                        BackHandler(enabled = !showPro) { clips = emptyList() }
                        EditorScreen(
                            uris = clips,
                            onBack = { clips = emptyList() },
                            isPro = isPro,
                            adReady = adReady,
                            onOpenPro = { showPro = true },
                            onShowAd = { done -> ads.show(this@MainActivity, onReward = {}, onFinished = done) },
                        )
                    }
                    if (showPro) {
                        BackHandler { showPro = false }
                        PaywallScreen(
                            offers = offers,
                            isPro = isPro,
                            onBuy = { plan -> billing.buy(this@MainActivity, plan) },
                            onRestore = { billing.restore() },
                            // Реклама предлагается в окне экспорта, здесь — только подписка.
                            onWatchAd = null,
                            onClose = { showPro = false },
                            onDebugTogglePro = if (BuildConfig.DEBUG) ({ billing.debugSetPro(!isPro) }) else null,
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        billing.end()
        super.onDestroy()
    }
}
