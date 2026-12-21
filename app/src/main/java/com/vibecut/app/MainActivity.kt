package com.vibecut.app

import com.vibecut.app.ui.VcButton
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.LinearProgressIndicator
import com.vibecut.app.ui.Text
import com.vibecut.app.ui.HighlightsScreen
import com.vibecut.app.util.keepReadAccess
import com.vibecut.app.audio.BeatAnalyzer
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.Music
import com.vibecut.app.model.AutoEdit
import com.vibecut.app.model.applyTemplate
import com.vibecut.app.model.EditTemplate
import com.vibecut.app.ui.DiagnosticsScreen
import com.vibecut.app.ui.ProfileScreen
import com.vibecut.app.ui.TemplatesScreen
import com.vibecut.app.ui.HomeTabBar
import com.vibecut.app.ui.HomeTab
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.toArgb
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
import com.vibecut.app.ui.IntroSplash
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
        // Причина вылета сохраняется до перезапуска — её видно в «Диагностике» без USB.
        com.vibecut.app.util.CrashLog.install(this)
        // Язык и тема из профиля — до первого кадра; значки статус-бара под цвет темы.
        com.vibecut.app.ui.I18n.init(this)
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(
            statusBarStyle = if (VC.dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear),
            navigationBarStyle = if (VC.dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear),
        )
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(VC.Bg.toArgb()))
        // Пока PRO выключен, покупки и реклама не запускаются вовсе (реклама грузила телефон в фоне).
        billing = BillingManager(applicationContext).also { if (Features.PRO_ENABLED) it.start() }
        ads = RewardedAds(applicationContext)
        store = ProjectStore(applicationContext)

        setContent {
            VibeCutTheme {
                val scope = rememberCoroutineScope()
                val isProBilling by billing.isPro.collectAsState()
                val isPro = isProBilling || !Features.PRO_ENABLED
                val offers by billing.offers.collectAsState()
                val adReady by ads.ready.collectAsState()
                // Открытый проект переживает поворот экрана и выгрузку из памяти по id.
                var openId by rememberSaveable { mutableStateOf<String?>(null) }
                var project by remember { mutableStateOf<Project?>(null) }
                var projects by remember { mutableStateOf<List<ProjectSummary>>(emptyList()) }
                var refresh by remember { mutableIntStateOf(0) }
                var busy by remember { mutableStateOf(false) }
                var showPro by rememberSaveable { mutableStateOf(false) }
                var showIntro by rememberSaveable { mutableStateOf(savedInstanceState == null) }
                // Вкладки главного экрана и шаблон, для которого выбираются видео и музыка.
                var tab by rememberSaveable { mutableStateOf(HomeTab.HOME) }
                // Долгая работа (шаблон): что делаем и доля; задача — чтобы её можно было отменить.
                var work by remember { mutableStateOf<Pair<String, Float>?>(null) }
                var workJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                var showDiag by remember { mutableStateOf(false) }
                var showRepeat by remember { mutableStateOf(false) }
                var pendingTemplate by remember { mutableStateOf<EditTemplate?>(null) }
                var pendingVideos by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
                // «Лучшие моменты»: выбранное длинное видео.
                var highlightUri by remember { mutableStateOf<android.net.Uri?>(null) }
                val pickHighlightVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null) { applicationContext.keepReadAccess(uri); highlightUri = uri }
                }

                /** Шаблон: биты песни → автонарезка с переходами и эффектами шаблона → цветовой лук → новый проект. */
                fun buildFromTemplate(t: EditTemplate, videos: List<android.net.Uri>, song: android.net.Uri) {
                    // Видно, что делается и сколько осталось; «Отмена» останавливает сборку.
                    work = "Открываю видео" to 0f
                    workJob = scope.launch {
                        val created = try {
                            withContext(Dispatchers.Default) {
                                fun stage(text: String, p: Float) { scope.launch(Dispatchers.Main) { work = text to p } }
                                val clips = videos.mapNotNull { Clip.load(applicationContext, it) }
                                if (clips.isEmpty()) return@withContext null
                                val r = BeatAnalyzer.analyze(applicationContext, song) { p -> stage("Ищу биты в песне", p * 0.3f) }
                                val music = Music(song, song.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Музыка", r.durationMs, r.bpm, r.beats, r.envelope)
                                val profiles = clips.mapIndexed { i, c ->
                                    stage("Ищу динамичные моменты · клип ${i + 1} из ${clips.size}", 0.3f + 0.65f * i / clips.size)
                                    AutoEdit.motionProfile(applicationContext, c)
                                }
                                stage("Собираю эдит", 0.97f)
                                val edited = applyTemplate(t, clips, profiles, music)
                                val grade = t.lookName?.let { ColorGrade(look = it) } ?: ColorGrade.NEUTRAL
                                store.create("${t.title} · ${store.nextName()}", edited).copy(music = music, grade = grade)
                                    .also { store.save(it, thumbnail(it)) }
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            null
                        } catch (e: Exception) {
                            toast("Шаблон не собрался: ${e.message}")
                            null
                        }
                        work = null
                        workJob = null
                        pendingTemplate = null
                        if (created != null) { project = created; openId = created.id }
                        else if (pendingVideos.isNotEmpty()) toast("Не удалось открыть выбранные видео")
                    }
                }
                val pickTemplateMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    val t = pendingTemplate
                    if (uri == null || t == null) { toast("Шаблону нужна музыка — по ней режется видео"); pendingTemplate = null }
                    else { applicationContext.keepReadAccess(uri); buildFromTemplate(t, pendingVideos, uri) }
                }
                val pickTemplateVideos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(maxItems = 30)) { uris ->
                    if (uris.isEmpty()) { pendingTemplate = null; return@rememberLauncherForActivityResult }
                    uris.forEach { applicationContext.keepReadAccess(it) }
                    pendingVideos = uris
                    toast("Теперь выберите музыку")
                    pickTemplateMusic.launch(arrayOf("audio/*"))
                }

                LaunchedEffect(Unit) {
                    billing.messages.collect { Toast.makeText(this@MainActivity, com.vibecut.app.ui.tr(it), Toast.LENGTH_SHORT).show() }
                }
                LaunchedEffect(isPro) { if (Features.PRO_ENABLED && !isPro) ads.preload() }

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
                        openId == null -> Column(Modifier.fillMaxSize().background(VC.Bg)) {
                            Box(Modifier.weight(1f)) {
                                when (tab) {
                                    HomeTab.HOME -> HomeScreen(
                                        isPro = isPro,
                                        projects = projects,
                                        onOpenPro = { showPro = true },
                                        onClipsPicked = { uris, fmt ->
                                            busy = true
                                            scope.launch {
                                                // Новый проект создаётся и сохраняется сразу — даже если редактор закроют, он не потеряется.
                                                val created = withContext(Dispatchers.IO) {
                                                    val clips = uris.mapNotNull { Clip.load(applicationContext, it) }
                                                    if (clips.isEmpty()) null
                                                    else store.create(store.nextName(), clips).copy(format = fmt).also { store.save(it, thumbnail(it)) }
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
                                    HomeTab.AI -> Box(Modifier.fillMaxSize().statusBarsPadding()) {
                                        HighlightsScreen(
                                            onPickVideo = { pickHighlightVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                                            videoUri = highlightUri,
                                            onCreated = { created -> refresh++; project = created; openId = created.id },
                                            store = store,
                                            onBack = { tab = HomeTab.HOME },
                                        )
                                    }
                                    HomeTab.TEMPLATES -> TemplatesScreen(
                                        onUse = { t ->
                                            pendingTemplate = t
                                            toast("Выберите видео для шаблона «${t.title}»")
                                            pickTemplateVideos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                                        },
                                        modifier = Modifier.fillMaxSize().statusBarsPadding(),
                                        onRepeatEdit = { showRepeat = true },
                                    )
                                    HomeTab.PROFILE -> ProfileScreen(
                                        projectsCount = projects.size,
                                        onOpenDiagnostics = { showDiag = true },
                                        onClearCache = {
                                            io { applicationContext.cacheDir.listFiles()?.forEach { it.deleteRecursively() } }
                                            toast("Кэш очищен")
                                        },
                                        modifier = Modifier.fillMaxSize().statusBarsPadding()
                                    )
                                }
                            }
                            HomeTabBar(selected = tab, onSelect = { tab = it })
                        }
                        p == null -> Box(Modifier.fillMaxSize().background(VC.Bg), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = VC.LimeFg)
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
                    if (showRepeat && openId == null) {
                        BackHandler { showRepeat = false }
                        com.vibecut.app.ui.RepeatEditScreen(onBack = { showRepeat = false }, modifier = Modifier.fillMaxSize().statusBarsPadding())
                    }
                    if (showDiag && openId == null) {
                        BackHandler { showDiag = false }
                        Box(Modifier.fillMaxSize().background(VC.Bg).statusBarsPadding()) {
                            DiagnosticsScreen(firstClipUri = null, onBack = { showDiag = false })
                        }
                    }
                    work?.let { (what, p) ->
                        BackHandler { workJob?.cancel(); work = null }
                        Box(Modifier.fillMaxSize().background(VC.Bg.copy(alpha = .92f)), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(what, color = VC.Fg, fontSize = 16.sp)
                                Spacer(Modifier.height(10.dp))
                                Text("${(p * 100).toInt()}%", color = VC.LimeFg, fontSize = 32.sp)
                                Spacer(Modifier.height(10.dp))
                                LinearProgressIndicator(progress = { p }, color = VC.LimeFg, trackColor = VC.Line, modifier = Modifier.width(240.dp))
                                Spacer(Modifier.height(18.dp))
                                VcButton("Отмена", primary = false) { workJob?.cancel(); work = null; toast("Сборка шаблона отменена") }
                            }
                        }
                    }
                    if (busy) {
                        Box(Modifier.fillMaxSize().background(VC.Bg.copy(alpha = .8f)), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = VC.LimeFg)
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
                    // Заставка с логотипом — только при холодном запуске, не после поворота экрана.
                    if (showIntro) IntroSplash { showIntro = false }
                }

            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, com.vibecut.app.ui.tr(text), Toast.LENGTH_SHORT).show()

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
        if (Features.PRO_ENABLED) billing.end()
        super.onDestroy()
    }
}
