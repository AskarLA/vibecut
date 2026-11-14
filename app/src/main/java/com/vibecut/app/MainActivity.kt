package com.vibecut.app

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.vibecut.app.ads.RewardedAds
import com.vibecut.app.billing.BillingManager
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Project
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.ProjectSummary
import com.vibecut.app.ui.EditorScreen
import com.vibecut.app.ui.HomeScreen
import com.vibecut.app.ui.PaywallScreen
import com.vibecut.app.ui.VC
import com.vibecut.app.ui.VibeCutTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var billing: BillingManager
    private lateinit var ads: RewardedAds
    private lateinit var store: ProjectStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Тёмная тема всегда: светлые значки в статус-баре.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        billing = BillingManager(applicationContext).also { it.start() }
        ads = RewardedAds(applicationContext)
        store = ProjectStore(applicationContext)

        setContent {
            VibeCutTheme {
                val scope = rememberCoroutineScope()
                val isPro by billing.isPro.collectAsState()
                val offers by billing.offers.collectAsState()
                val adReady by ads.ready.collectAsState()
                // Открытый проект переживает поворот экрана и выгрузку из памяти по id.
                var openId by rememberSaveable { mutableStateOf<String?>(null) }
                var project by remember { mutableStateOf<Project?>(null) }
                var projects by remember { mutableStateOf<List<ProjectSummary>>(emptyList()) }
                var refresh by remember { mutableIntStateOf(0) }
                var busy by remember { mutableStateOf(false) }
                var showPro by rememberSaveable { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    billing.messages.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_SHORT).show() }
                }
                LaunchedEffect(isPro) { if (!isPro) ads.preload() }

                // Список проектов перечитываем при каждом возврате на главную.
                LaunchedEffect(openId, refresh) {
                    if (openId == null) projects = withContext(Dispatchers.IO) { store.list() }
                }
                // Проект с диска — после перезапуска приложения или выгрузки из памяти.
                LaunchedEffect(openId) {
                    val id = openId
                    if (id != null && project?.id != id) {
                        project = withContext(Dispatchers.IO) { store.load(id) }
                        if (project == null) {
                            toast("Проект не открылся")
                            openId = null
                        }
                    }
                }

                // Действие с файлами в фоне, потом обновить список на главной.
                fun io(block: () -> Unit) {
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) { block() }
                        refresh++
                    }
                }

                fun closeProject() {
                    openId = null
                    project = null
                }

                Box(Modifier.fillMaxSize()) {
                    val p = project
                    when {
                        openId == null -> HomeScreen(
                            isPro = isPro,
                            projects = projects,
                            onOpenPro = { showPro = true },
                            onClipsPicked = { uris ->
                                busy = true
                                scope.launch {
                                    // Новый проект создаётся и сохраняется сразу — даже если редактор закроют, он не потеряется.
                                    val created = withContext(Dispatchers.IO) {
                                        val clips = uris.mapNotNull { Clip.load(applicationContext, it) }
                                        if (clips.isEmpty()) null
                                        else store.create(store.nextName(), clips).also { store.save(it, thumbnail(it)) }
                                    }
                                    busy = false
                                    if (created == null) toast("Не удалось открыть выбранные видео")
                                    else { project = created; openId = created.id }
                                }
                            },
                            onOpenProject = { id -> openId = id },
                            onRenameProject = { id, name -> io { store.rename(id, name) } },
                            onDuplicateProject = { id -> io { store.duplicate(id) } ; toast("Проект продублирован") },
                            onDeleteProject = { id -> io { store.delete(id) }; toast("Проект удалён") },
                        )
                        p == null -> Box(Modifier.fillMaxSize().background(VC.Bg), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = VC.Lime)
                        }
                        else -> {
                            BackHandler(enabled = !showPro) { closeProject() }
                            EditorScreen(
                                project = p,
                                onSave = { updated -> lifecycleScope.launch(Dispatchers.IO) { store.save(updated, thumbnail(updated)) } },
                                onBack = { closeProject() },
                                isPro = isPro,
                                adReady = adReady,
                                onOpenPro = { showPro = true },
                                onShowAd = { done -> ads.show(this@MainActivity, onReward = {}, onFinished = done) },
                            )
                        }
                    }
                    if (busy) {
                        Box(Modifier.fillMaxSize().background(VC.Bg.copy(alpha = .8f)), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = VC.Lime)
                        }
                    }
                    if (showPro) {
                        BackHandler { showPro = false }
                        PaywallScreen(
                            offers = offers,
                            isPro = isPro,
                            onBuy = { plan -> billing.buy(this@MainActivity, plan) },
                            onRestore = { billing.restore() },
                            onWatchAd = null,
                            onClose = { showPro = false },
                            onDebugTogglePro = if (BuildConfig.DEBUG) ({ billing.debugSetPro(!isPro) }) else null,
                        )
                    }
                }

            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /** Кадр из начала первого клипа для карточки проекта. Только в фоновом потоке. */
    private fun thumbnail(p: Project): Bitmap? {
        val c = p.clips.firstOrNull() ?: return null
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(applicationContext, c.uri)
            r.getFrameAtTime(c.startMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }

    override fun onDestroy() {
        billing.end()
        super.onDestroy()
    }
}
