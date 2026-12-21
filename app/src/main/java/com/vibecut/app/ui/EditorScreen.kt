package com.vibecut.app.ui

import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Animation
import com.vibecut.app.export.LookEffect
import com.vibecut.app.export.TileTransformEffect
import com.vibecut.app.export.EnhanceEffect
import com.vibecut.app.model.FrameFormats
import com.vibecut.app.model.Looks
import com.vibecut.app.model.LookState
import com.vibecut.app.model.LookParams
import com.vibecut.app.model.AdjustLayers
import com.vibecut.app.model.Motion
import com.vibecut.app.model.AdjustLayer
import androidx.compose.material.icons.rounded.RecordVoiceOver
import com.vibecut.app.model.StemMode
import com.vibecut.app.audio.Stems
import com.vibecut.app.audio.VoiceoverPlayer
import com.vibecut.app.audio.Voiceovers
import com.vibecut.app.audio.Voiceover
import androidx.compose.material.icons.rounded.CenterFocusStrong
import com.vibecut.app.export.DepthFrame
import com.vibecut.app.export.DepthGlEffect
import com.vibecut.app.export.PersonFrame
import com.vibecut.app.export.PersonGlEffect
import com.vibecut.app.ai.Tracking
import com.vibecut.app.ai.DepthMaps
import com.vibecut.app.ai.PersonMasks
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.FxKind
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.foundation.layout.heightIn
import com.vibecut.app.model.Marker
import com.vibecut.app.model.Markers
import com.vibecut.app.audio.WhisperModel
import androidx.compose.material.icons.rounded.MonitorHeart
import com.vibecut.app.util.Diagnostics
import androidx.compose.material.icons.rounded.ClosedCaption
import com.vibecut.app.audio.Subtitles
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.HighQuality
import com.vibecut.app.model.TransitionType
import com.vibecut.app.model.AutoEdit
import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Movie
import com.vibecut.app.model.Layers
import com.vibecut.app.model.OverlayClip
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.zIndex
import com.vibecut.app.export.TransitionGlEffect
import com.vibecut.app.model.TrFrame
import com.vibecut.app.model.Transitions
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.ColumnScope
import androidx.media3.common.PlaybackException
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Close
import androidx.activity.compose.BackHandler
import com.vibecut.app.util.BgWork
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.key
import com.vibecut.app.model.Transform
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import android.view.TextureView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.vibecut.app.audio.BeatAnalyzer
import com.vibecut.app.ai.CleanCut
import com.vibecut.app.export.Exporter
import com.vibecut.app.export.ExportSettings
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Music
import com.vibecut.app.model.SpeedCurve
import com.vibecut.app.model.GradeLut
import com.vibecut.app.export.FxGlEffect
import com.vibecut.app.export.LiveGrade
import com.vibecut.app.export.LiveGradeEffect
import com.vibecut.app.export.liveGradeOf
import com.vibecut.app.export.fxFrameAt
import com.vibecut.app.export.FxFrame
import com.vibecut.app.model.FxType
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.runtime.SideEffect
import java.util.concurrent.atomic.AtomicInteger
import com.vibecut.app.model.ColorGrade
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.runtime.produceState
import androidx.compose.material.icons.rounded.Palette
import com.vibecut.app.model.Project
import com.vibecut.app.util.keepReadAccess
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.rounded.Vibration
import com.vibecut.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}

private fun fmtPrecise(ms: Long): String = "%.1f с".format(ms / 1000f)

/** Время с сотыми долями: 01:04.25 — для плейхеда и длины ролика. */
private fun fmtMs(ms: Long): String {
    val m = ms.coerceAtLeast(0)
    return "%02d:%02d.%02d".format(m / 60000, m / 1000 % 60, m / 10 % 100)
}

/** Категории инструментов внизу редактора. */
private val TOOL_CATEGORIES = listOf("Монтаж", "Аудио", "Текст", "Эффекты", "Цвет")

/** Шаги шкалы времени (мс): берётся самый мелкий, при котором подписи не налезают друг на друга. */
private val RULER_STEPS = longArrayOf(100, 250, 500, 1000, 2000, 5000, 10000, 15000, 30000, 60000, 120000, 300000)

/** Масштаб таймлайна: 24 dp на секунду. */
private val DP_PER_MS: Dp = 0.024.dp

/** Особое значение [selected]: выбрана музыка, а не клип. */
private const val SEL_MUSIC = -2

/** Если разрез попал ближе этого к биту — прилипает к биту. */
private const val SNAP_MS = 150L

@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(
    project: Project,
    /** Сохранить проект; вызывается после паузы в правках, работу с файлами делает вызывающий. */
    onSave: (Project) -> Unit,
    onBack: () -> Unit,
    isPro: Boolean = false,
    adReady: Boolean = false,
    onOpenPro: () -> Unit = {},
    /** Показать рекламу за награду; в колбэк приходит, досмотрел ли человек. */
    onShowAd: (onFinished: (Boolean) -> Unit) -> Unit = { it(false) },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- Состояние проекта ----
    var clips by remember { mutableStateOf<List<Clip>?>(null) }
    var music by remember { mutableStateOf(project.music) }
    var clipVolume by remember { mutableFloatStateOf(project.clipVolume) }
    val undoStack = remember { mutableStateListOf<List<Clip>>() }
    val redoStack = remember { mutableStateListOf<List<Clip>>() }
    var selected by remember { mutableIntStateOf(-1) }
    var trimming by remember { mutableStateOf(false) }
    // Дорожка до открытия панели скорости: правки видны сразу, а в историю идут одним шагом.
    var speedBefore by remember { mutableStateOf<List<Clip>?>(null) }
    // То же для панелей ключевых кадров и тряски: какая открыта и дорожка до открытия.
    var animPanel by remember { mutableStateOf<String?>(null) }
    var animBefore by remember { mutableStateOf<List<Clip>?>(null) }
    // Тряску открыли из «Эффектов» — по «Готово» возвращаемся туда же.
    var shakeFromFx by remember { mutableStateOf(false) }
    // Стык, у которого открыта панель перехода: индекс ЛЕВОГО клипа.
    var trCut by remember { mutableIntStateOf(-1) }
    // Текстовые слои проекта и выбранный слой.
    var texts by remember { mutableStateOf(project.texts) }
    // Цветокор всего ролика; «До / После» временно выключает его только в превью.
    var grade by remember { mutableStateOf(project.grade) }
    var gradeBypass by remember { mutableStateOf(false) }
    var scopeMode by remember { mutableStateOf(ScopeMode.WAVEFORM) }
    var selectedText by remember { mutableStateOf<Long?>(null) }
    // Редактор субтитров: какая фраза открыта для правки (по нажатию на таймлайне).
    var subsEditFocus by remember { mutableStateOf<Long?>(null) }
    // Видео на слоях над основной дорожкой и выбранный слой.
    var overlays by remember { mutableStateOf(project.overlays) }
    var selectedLayer by remember { mutableStateOf<Long?>(null) }
    // Маркеры на таймлайне и выбранный маркер.
    var markers by remember { mutableStateOf(project.markers) }
    // Формат кадра, лук на весь ролик и корректирующие слои цвета.
    var format by remember { mutableStateOf(project.format) }
    var look by remember { mutableStateOf(project.look) }
    var adjustLayers by remember { mutableStateOf(project.adjustLayers) }
    // ИИ-улучшение (сила 0 — выкл.) и «Сравнить»: пока держат кнопку, превью без сети.
    var enhance by remember { mutableStateOf(project.enhance) }
    var enhanceCompare by remember { mutableStateOf(false) }
    val enhanceRef = remember { AtomicReference(project.enhance) }
    var selectedAdjust by remember { mutableStateOf<Long?>(null) }
    // Анимации-графика (титры, плашки, счётчики, переходы) и выбранная.
    var motion by remember { mutableStateOf(project.motion) }
    var selectedMotion by remember { mutableStateOf<Long?>(null) }
    // Для шейдеров превью (GL-поток): время проекта и луки. Обновляются из UI без перезапуска плеера.
    val previewProjectMs = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    val lookRef = remember { AtomicReference<LookParams?>(null) }
    // Слои текста «за человеком» для шейдера превью (GL-поток).
    val behindRef = remember { AtomicReference<List<com.vibecut.app.model.TextLayer>>(emptyList()) }
    val adjustRef = remember { AtomicReference<List<AdjustLayer>>(emptyList()) }
    // Озвучка текста и голоса синтезатора речи.
    var voiceovers by remember { mutableStateOf(project.voiceovers) }
    var voices by remember { mutableStateOf<List<Voiceovers.VoiceInfo>>(emptyList()) }
    var voiceBusy by remember { mutableStateOf(false) }
    var selectedMarker by remember { mutableStateOf<Long?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    // Полный экран: только видео и кнопка Play — чтобы хорошо рассмотреть результат.
    var fullscreen by remember { mutableStateOf(false) }
    // Доля экрана под таймлайн и инструменты (тянется ручкой над ними).
    var bottomFrac by remember { mutableFloatStateOf(loadBottomFrac(context)) }
    // Прогресс анализа нейросетью: что делаем и доля (null — ничего не идёт).
    var aiProgress by remember { mutableStateOf<Pair<String, Float>?>(null) }
    // Текущая работа нейросети — чтобы «Отмена» могла её остановить.
    var aiJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val appContext = context.applicationContext
    // Открытая категория инструментов внизу редактора.
    var toolCat by remember { mutableIntStateOf(0) }
    var showDiagnostics by remember { mutableStateOf(false) }
    // Положение ползунка, пока его тянут пальцем (null — ползунок показывает позицию плеера).
    var scrubFraction by remember { mutableStateOf<Float?>(null) }
    var exportState by remember { mutableStateOf<Exporter.State?>(null) }
    // «Остановить?» перед отменой экспорта и анализа нейросетью: одно случайное касание их больше не обрывает.
    var confirmStopExport by remember { mutableStateOf(false) }
    var confirmStopAi by remember { mutableStateOf(false) }
    // Выбор крупности для «Автокадра»: индекс клипа, для которого открыто окно (−1 — закрыто).
    var reframeFor by remember { mutableStateOf(-1) }
    val askNotif = rememberAskNotifications()
    var analyzing by remember { mutableStateOf<Float?>(null) }
    var askWatermark by remember { mutableStateOf(false) }
    var exportWatermark by remember { mutableStateOf(true) }
    // Окно «Параметры экспорта» и выбранные в нём настройки (нужны и экрану прогресса).
    var showExportSheet by remember { mutableStateOf(false) }
    // Последние выбранные параметры: их разрешение видно в шапке редактора.
    var exportSettings by remember { mutableStateOf(ExportSettings.load(context)) }

    fun commit(next: List<Clip>) {
        clips?.let { undoStack.add(it) }
        if (undoStack.size > 50) undoStack.removeAt(0)
        redoStack.clear()
        clips = next
    }

    // Клипы, чьи файлы удалены с телефона, пропускаем, чтобы проект всё равно открылся.
    LaunchedEffect(project.id) {
        val ok = withContext(Dispatchers.IO) {
            project.clips.filter { c ->
                runCatching { context.contentResolver.openFileDescriptor(c.uri, "r")?.close() != null }.getOrDefault(false)
            }
        }
        if (ok.size < project.clips.size) toast = "Часть видео больше нет на телефоне — они пропущены"
        clips = ok
    }

    // Автосохранение: через секунду после последней правки, чтобы не писать файл на каждый пиксель ползунка.
    LaunchedEffect(clips, music, clipVolume, texts, grade, overlays, markers, voiceovers, motion) {
        val c = clips ?: return@LaunchedEffect
        delay(1000)
        onSave(project.copy(clips = c, music = music, clipVolume = clipVolume, texts = texts, grade = grade, overlays = overlays, markers = markers, voiceovers = voiceovers, format = format, look = look, adjustLayers = adjustLayers, enhance = enhance, motion = motion))
    }

    // ---- Плееры: видео главный, музыка подстраивается под него ----
    // Эффекты цвета передаём ДО запуска плеера и никогда не пустыми: иначе ExoPlayer не создаёт
    // конвейер обработки кадров, и цветокор в превью не включается (проверено на эмуляторе).
    // Эффекты превью ставятся в плеер ОДИН раз и читают текущие значения на каждом кадре:
    // перезапуск плеера ради нового цвета давал задержку Play и мигание чёрным.
    val fxState = remember { AtomicReference(PreviewFx(emptyList(), listOf(0L), emptyList())) }
    // Какой клип сейчас играет — подсказка, если один файл лежит на дорожке несколько раз.
    val itemHint = remember { AtomicInteger(0) }
    val liveGrade = remember { AtomicReference(LiveGrade(0, null, 0f)) }
    // Если GPU телефона не справился с эффектами превью — играем видео без них (экспорт их всё равно делает).
    var fxBroken by remember { mutableStateOf(false) }
    // Когда в последний раз перезапускали плеер после ошибки.
    var lastRetry by remember { mutableLongStateOf(0L) }
    // В плеере стоят только те эффекты, что есть в проекте: каждый лишний — ещё один проход кадра
    // по GPU, а на видео 4K/60 это заметно тормозит воспроизведение.
    fun previewEffects(types: Set<FxType>, tr: Boolean, behind: Boolean = false): List<androidx.media3.common.Effect> = if (fxBroken) emptyList() else buildList {
        FxType.entries.filter { it in types }.forEach { t ->
            when (t.kind) {
                FxKind.SHADER -> add(FxGlEffect(t) { us -> previewFx(fxState.get(), itemHint.get(), t, us) })
                FxKind.PERSON -> add(PersonGlEffect(t) { us ->
                    previewPick(fxState.get(), itemHint.get(), t, us)?.let { (c, e, src, ms, at) -> PersonFrame(PersonMasks.maskAt(appContext, c, src), e.valuesAt(ms, at + ms, fxState.get().beats)) }
                })
                FxKind.DEPTH -> add(DepthGlEffect(t) { us ->
                    previewPick(fxState.get(), itemHint.get(), t, us)?.let { (c, e, src, ms, at) -> DepthFrame(DepthMaps.depthAt(appContext, c, src), e.valuesAt(ms, at + ms, fxState.get().beats), ms) }
                })
                FxKind.FACE -> add(com.vibecut.app.export.FaceGlEffect { us ->
                    previewPick(fxState.get(), itemHint.get(), t, us)?.let { (c, e, src, ms, at) ->
                        com.vibecut.app.export.FaceFrame(com.vibecut.app.ai.Tracking.faceAt(appContext, c, src), e.valuesAt(ms, at + ms, fxState.get().beats))
                    }
                })
                FxKind.SLOWMO, FxKind.TILE -> Unit
            }
        }
        if (tr) add(TransitionGlEffect(format.aspect) { us -> previewTr(fxState.get(), itemHint.get(), us) })
        // Текст за человеком — тем же шейдером, что в экспорте, и на том же месте цепочки.
        if (behind) add(com.vibecut.app.export.TextBehindGlEffect(format.aspect) { us -> previewTextBehind(appContext, fxState.get(), itemHint.get(), us, behindRef.get()) })
        // «Плитка» в проекте: вписывание и движение всех клипов делает шейдер (как в экспорте), а не Compose —
        // иначе повторы кадра за краями не нарисовать. Выход — уже в пропорции кадра.
        if (FxType.MOTION_TILE in types) add(TileTransformEffect(format.aspect, null, null) { us -> previewTile(fxState.get(), itemHint.get(), us) })
        // Нейросеть улучшения — до цвета: она учена на «сыром» кадре. Та же сеть, что в экспорте.
        add(EnhanceEffect { enhanceRef.get() })
        add(LiveGradeEffect { liveGrade.get() })
        // Лук всего ролика и корректирующие слои — тот же шейдер LookEffect, что в экспорте.
        add(LookEffect { lookRef.get() })
        add(LookEffect { AdjustLayers.lookAt(adjustRef.get(), previewProjectMs.get()) })
    }
    var appliedFx by remember { mutableStateOf(project.clips.flatMap { c -> c.effects.map { it.type }.filter { it.kind != FxKind.SLOWMO } }.toSet()) }
    var appliedTr by remember { mutableStateOf(Transitions.any(project.clips)) }
    var appliedBehind by remember { mutableStateOf(project.texts.any { it.behindPerson }) }
    val player = remember { ExoPlayer.Builder(context).build().apply { setVideoEffects(previewEffects(appliedFx, appliedTr, appliedBehind)) } }
    val musicPlayer = remember { ExoPlayer.Builder(context).build() }
    // Озвучки в превью — синхронно с видео, как музыка; отдельный плеер — прослушать перед добавлением.
    val voicePlayer = remember { VoiceoverPlayer(context) }
    val voicePreview = remember { ExoPlayer.Builder(context).build() }
    val exporter = remember { Exporter(context) }
    DisposableEffect(Unit) {
        onDispose {
            exporter.cancel()
            BgWork.end(context, "export")
            player.release()
            musicPlayer.release()
            voicePlayer.release()
            voicePreview.release()
        }
    }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var videoSize by remember { mutableStateOf(VideoSize.UNKNOWN) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
            }

            override fun onPlayerError(error: PlaybackException) {
                Diagnostics.log("Превью", "${error.errorCodeName}: ${error.cause?.message ?: error.message}", error)
                val fxError = error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
                if (fxError && !fxBroken) {
                    // Шейдер эффекта не собрался на GPU этого телефона — играем без эффектов превью.
                    fxBroken = true
                    toast = "Эффекты в превью не работают на этом телефоне (${error.errorCodeName}). Подробности — в «Диагностике» (значок сверху)"
                    player.setVideoEffects(emptyList())
                } else {
                    // Остальное (сбой декодера и т. п.) обычно разовое: пробуем снова с того же места,
                    // чтобы видео не вставало насовсем. Не чаще раза в 3 с, чтобы не крутиться в цикле.
                    val now = System.currentTimeMillis()
                    if (now - lastRetry < 3000) { toast = "Видео не играет: ${error.errorCodeName}"; return }
                    lastRetry = now
                }
                player.prepare()
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }

    val list = clips.orEmpty()
    val starts = Track.starts(list)
    val totalRaw = Track.total(list)
    val total = totalRaw.coerceAtLeast(1L)
    val beats = music?.beatsInProject(totalRaw).orEmpty()
    val currentStarts by rememberUpdatedState(starts)
    val currentClips by rememberUpdatedState(list)
    val currentMusic by rememberUpdatedState(music)
    val currentTotal by rememberUpdatedState(totalRaw)
    val currentClipVolume by rememberUpdatedState(clipVolume)
    val currentVoiceovers by rememberUpdatedState(voiceovers)

    fun seekGlobal(ms: Long) {
        if (list.isEmpty()) return
        val i = Track.indexAt(list, ms)
        player.seekTo(i, list[i].srcOffsetAt(ms - starts[i]).coerceIn(0L, list[i].sourceLengthMs - 1))
    }

    LaunchedEffect(clips?.map { Triple(it.uri, it.startMs, it.endMs) }) {
        val c = clips ?: return@LaunchedEffect
        if (c.isEmpty()) {
            player.clearMediaItems()
            return@LaunchedEffect
        }
        val keep = position.coerceAtMost(Track.total(c) - 1)
        val i = Track.indexAt(c, keep)
        player.setMediaItems(c.map { it.toMediaItem() }, i, c[i].srcOffsetAt(keep - Track.starts(c)[i]))
        player.prepare()
        if (selected > c.lastIndex) selected = -1
    }

    LaunchedEffect(music?.uri, music?.stem) {
        val m = music
        if (m == null) musicPlayer.clearMediaItems()
        else {
            // «Без голоса» / «Только голос» — слушаем дорожку, разделённую нейросетью.
            val stems = if (m.stem != StemMode.FULL) withContext(Dispatchers.IO) { Stems.cached(context, m.uri) } else null
            val src = when {
                stems == null -> m.uri
                m.stem == StemMode.VOCALS -> android.net.Uri.fromFile(stems.first)
                else -> android.net.Uri.fromFile(stems.second)
            }
            musicPlayer.setMediaItem(MediaItem.fromUri(src))
            musicPlayer.prepare()
        }
    }

    // Общий цикл: позиция проекта + синхронизация музыки с видео.
    LaunchedEffect(player) {
        while (true) {
            if (player.mediaItemCount > 0) {
                val idx = player.currentMediaItemIndex
                val clip = currentClips.getOrNull(idx)
                val src = player.currentPosition
                itemHint.set(idx)
                position = currentStarts.getOrElse(idx) { 0L } + (clip?.outOffsetAt(src) ?: src)
                // Кривая скорости в превью: подстраиваем скорость плеера на ходу.
                val sp = clip?.speedAtSrc(src) ?: 1f
                if (abs(player.playbackParameters.speed - sp) > 0.03f) player.setPlaybackSpeed(sp)
            }
            player.volume = currentClipVolume
            voicePlayer.sync(currentVoiceovers, position, player.isPlaying)
            val m = currentMusic
            if (m != null && musicPlayer.mediaItemCount > 0) {
                musicPlayer.volume = m.volume
                val inRange = position < m.lengthIn(currentTotal)
                val target = m.startMs + position
                val drift = abs(musicPlayer.currentPosition - target)
                if (player.isPlaying && inRange) {
                    if (!musicPlayer.isPlaying) {
                        musicPlayer.seekTo(target)
                        musicPlayer.play()
                    } else if (drift > 150) musicPlayer.seekTo(target)
                } else {
                    if (musicPlayer.isPlaying) musicPlayer.pause()
                    if (drift > 150) musicPlayer.seekTo(target)
                }
            }
            delay(33)
        }
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2200)
            toast = null
        }
    }

    // ---- Музыка: выбор файла и анализ ----
    // OpenDocument, а не GetContent: только он даёт постоянный доступ к файлу для сохранённых проектов.
    // Видео на новый слой. OpenDocument — постоянный доступ к файлу для сохранённых проектов.
    val pickLayer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        context.keepReadAccess(uri)
        scope.launch {
            val c = withContext(Dispatchers.IO) { Clip.load(context, uri) }
            if (c == null) { toast = "Не удалось открыть видео"; return@launch }
            val l = OverlayClip(uri = uri, sourceMs = c.sourceMs, atMs = position)
            val next = Layers.add(overlays, l, position, Track.total(clips.orEmpty()))
            if (next == null) toast = "Здесь уже ${OverlayClip.MAX_ROWS} слоя — сдвиньте плейхед"
            else {
                overlays = next
                selected = -1; selectedText = null
                selectedLayer = l.id
                toast = "Слой добавлен — двигайте его пальцами на превью"
            }
        }
    }
    // Автонарезка: прогресс анализа динамичности клипов (null — не идёт).
    var autoProgress by remember { mutableStateOf<Float?>(null) }
    // Автосубтитры: состояние панели и фоновая работа (скачивание модели, распознавание).
    var subsState by remember { mutableStateOf<SubtitlesUiState>(SubtitlesUiState.Ready) }
    // Модель Whisper: «Быстрая» или «Точная» — обе встроены в приложение.
    var subsModel by remember { mutableStateOf(WhisperModel.FAST) }
    var subsLang by remember { mutableStateOf(Subtitles.Lang.RU) }
    // «Чистый монтаж»: итог последнего прогона и всё, что было до него (одна кнопка «Вернуть как было»).
    var cleanResult by remember { mutableStateOf<String?>(null) }
    var cleanBackup by remember { mutableStateOf<CleanBackup?>(null) }
    // «Вставки»: фраза под плейхедом в момент открытия — из неё подсказываются слова для поиска.
    var brollPhrase by remember { mutableStateOf<String?>(null) }
    var subsToEnglish by remember { mutableStateOf(false) }
    var subsJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        context.keepReadAccess(uri)
        player.pause()
        analyzing = 0f
        scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                } ?: "Музыка"
                val r = withContext(Dispatchers.Default) {
                    BeatAnalyzer.analyze(context, uri) { p -> scope.launch(Dispatchers.Main) { analyzing = p } }
                }
                // Сила битов и сильные доли — для режима «Сильные доли» автобита.
                music = Music(uri, name.substringBeforeLast('.'), r.durationMs, r.bpm, r.beats, r.envelope)
                selected = SEL_MUSIC
                toast = "Найдено битов: ${r.beatsMs.size} · ${r.bpm.toInt()} BPM"
            } catch (e: Exception) {
                toast = "Не удалось разобрать трек: ${e.message}"
            } finally {
                analyzing = null
            }
        }
    }

    // ---- Цветокор в превью: те же эффекты Media3, что и в экспорте ----
    // Таблица цвета считается ~10–30 мс, поэтому ждём паузу в движении ползунка.
    // ExoPlayer берёт эффекты, только когда включает видео: новый список на работающем плеере
    // не применялся (проверено на эмуляторе). Поэтому после паузы в правках меняем список
    // и перезапускаем плеер с той же позиции — кадр перерисовывается уже с новым цветом.
    // TextureView не пересоздаёт поверхность при смене размера, но конвейер эффектов на паузе
    // не перерисовывает кадр под новый размер. Поэтому, когда рамка превью меняет размер
    // (панели открываются и закрываются), на паузе перезапускаем плеер с той же позиции.
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(previewSize) {
        delay(300)
        if (!player.isPlaying && player.mediaItemCount > 0) {
            val idx = player.currentMediaItemIndex
            val pos = player.currentPosition
            player.stop()
            player.prepare()
            player.seekTo(idx, pos)
        }
    }
    // Пока открыт цветокор и видео на паузе, правки видны сразу на кадре GradedFrame (считается на CPU),
    // а плеер перезапускаем один раз — когда панель закрыли или нажали Play. Перезапуск на каждую правку
    // давал мигание чёрным и задержку, и было не видно, что меняется.
    val gradeLive = animPanel == "grade" && !playing
    /**
     * На паузе плеер не рисует новых кадров — перерисовываем текущий переходом на ±1 мс: переход
     * на ту же самую позицию плеер пропускал (проверено на эмуляторе), а кадр на 1 мс дальше — тот же.
     */
    var redrawFlip by remember { mutableStateOf(false) }
    fun redrawPaused() {
        if (player.isPlaying || player.mediaItemCount == 0) return
        redrawFlip = !redrawFlip
        val pos = player.currentPosition
        player.seekTo(player.currentMediaItemIndex, if (redrawFlip) pos + 1 else (pos - 1).coerceAtLeast(0L))
    }
    // Лук и корректирующие слои — в ссылки для шейдера; на паузе кадр перерисовывается сразу.
    LaunchedEffect(look) { lookRef.set(if (look.isOff) null else Looks.mix(look.params, look.amount)); redrawPaused() }
    LaunchedEffect(texts) {
        val b = texts.filter { it.behindPerson }
        if (b != behindRef.get()) { behindRef.set(b); redrawPaused() }
    }
    LaunchedEffect(adjustLayers) { adjustRef.set(adjustLayers); redrawPaused() }
    LaunchedEffect(enhance, enhanceCompare) { enhanceRef.set(if (enhanceCompare) 0f else enhance); redrawPaused() }
    LaunchedEffect(Unit) { snapshotFlow { position }.collect { previewProjectMs.set(it) } }
    var gradeVersion by remember { mutableLongStateOf(0L) }
    LaunchedEffect(grade, gradeBypass) {
        delay(60)
        val g = withContext(Dispatchers.Default) { liveGradeOf(if (gradeBypass) ColorGrade.NEUTRAL else grade, ++gradeVersion) }
        liveGrade.set(g)
        redrawPaused()
    }
    // Набор видов эффектов поменялся (добавили новый вид или убрали последний) — ставим новый список
    // в плеер. Это единственный случай, когда плеер перезапускается ради эффектов.
    LaunchedEffect(totalRaw) {
        if (clips != null && totalRaw > 0) {
            Layers.clampTo(overlays, totalRaw).let { if (it != overlays) overlays = it }
            Markers.clampTo(markers, totalRaw).let { if (it != markers) markers = it }
            Motion.clampAll(motion, totalRaw).let { if (it != motion) motion = it }
        }
    }
    val usedFx = list.flatMap { c -> c.effects.map { it.type }.filter { it.kind != FxKind.SLOWMO } }.toSet()

    // ---- Нейросети: анализ клипов для эффектов по маске человека и по глубине ----
    // Анализ идёт один раз на кусок клипа (кэш на диске); пока он идёт — полоса сверху, превью работает.
    val behindSpans = texts.filter { it.behindPerson }.map { it.startMs to it.endMs }
    LaunchedEffect(list.map { c -> Triple(c.uri, c.startMs to c.endMs, c.effects.map { it.type.kind }.toSet()) }, behindSpans) {
        aiJob?.cancel()
        aiJob = scope.launch {
        val need = list.flatMapIndexed { i, c ->
            val kinds = c.effects.filter { it.enabled }.map { it.type.kind }.toMutableSet()
            // Клип под текстом «за человеком» — тоже нужна маска.
            if (behindSpans.any { (a, b) -> a < starts[i] + c.lengthMs && b > starts[i] }) kinds += FxKind.PERSON
            listOfNotNull(
                if (FxKind.PERSON in kinds && !PersonMasks.isReady(context, c)) c to FxKind.PERSON else null,
                if (FxKind.DEPTH in kinds && !DepthMaps.isReady(context, c)) c to FxKind.DEPTH else null,
                if (FxKind.FACE in kinds && !com.vibecut.app.ai.Tracking.isReady(context, c)) c to FxKind.FACE else null,
            )
        }
        // Пока нейросеть считает, свёрнутое приложение не выгрузится.
        // Свой ключ на каждый запуск: старый, отменённый запуск не должен снять уведомление нового.
        val aiKey = "editor-ai-" + System.nanoTime()
        if (need.isNotEmpty()) BgWork.begin(context, aiKey, "Нейросеть готовит эффект", BgWork.Kind.RENDER)
        try {
        for ((c, kind) in need) {
            val what = when (kind) {
                FxKind.PERSON -> "Нейросеть ищет человека"
                FxKind.FACE -> "Нейросеть ищет лицо"
                else -> "Нейросеть строит глубину"
            }
            try {
                aiProgress = what to 0f
                withContext(Dispatchers.Default) {
                    val cb: (Float) -> Unit = { p -> BgWork.progress(aiKey, p); scope.launch(Dispatchers.Main) { aiProgress = what to p } }
                    when (kind) {
                        FxKind.PERSON -> PersonMasks.analyze(context, c, cb)
                        FxKind.FACE -> com.vibecut.app.ai.Tracking.analyze(context, c, cb)
                        else -> DepthMaps.analyze(context, c, cb)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Diagnostics.log("ИИ", "$what: ${e.message}", e)
                toast = "$what — не получилось: ${e.message}"
            }
        }
        } finally {
            BgWork.end(context, aiKey)
        }
        aiProgress = null
        redrawPaused()
        }
    }
    val usedTr = Transitions.any(list)
    val usedBehind = texts.any { it.behindPerson }
    LaunchedEffect(usedFx, usedTr, usedBehind) {
        if ((usedFx == appliedFx && usedTr == appliedTr && usedBehind == appliedBehind) || fxBroken) return@LaunchedEffect
        appliedFx = usedFx
        appliedTr = usedTr
        appliedBehind = usedBehind
        val wasPlaying = player.isPlaying
        val idx = player.currentMediaItemIndex
        val pos = player.currentPosition
        player.setVideoEffects(previewEffects(usedFx, usedTr, usedBehind))
        if (player.mediaItemCount > 0) {
            player.stop()
            player.prepare()
            player.seekTo(idx, pos)
            if (wasPlaying) player.play()
        }
    }
    // Клипы, их эффекты и биты — для эффектов превью; правка на паузе сразу перерисовывает кадр.
    SideEffect { fxState.set(PreviewFx(list, starts, beats)) }
    LaunchedEffect(list.map { Triple(it.effects, it.keyframes, it.transitionOut) }) {
        delay(80)
        redrawPaused()
    }
    // Scopes: маленький кадр под плейхедом, цвет к нему применяем той же таблицей.
    var scopeFrame by remember { mutableStateOf<Bitmap?>(null) }
    // Кадр для мгновенного цветокора (~360 px в ширину) и время проекта, на котором он снят.
    var gradeFrame by remember { mutableStateOf<Bitmap?>(null) }
    var gradeFrameAt by remember { mutableLongStateOf(-1L) }
    val scopeLut by produceState<GradeLut?>(null, grade, gradeBypass) {
        value = if (gradeBypass) null else withContext(Dispatchers.Default) { GradeLut(grade) }
    }
    // Во время воспроизведения хватает ближайшего опорного кадра раз в 250 мс (только для scopes),
    // на паузе нужен ТОЧНЫЙ кадр: он лежит поверх превью и должен совпасть с картинкой плеера.
    LaunchedEffect(animPanel == "grade", clips, playing) {
        if (animPanel != "grade" || list.isEmpty()) return@LaunchedEffect
        // Позицию слушаем здесь, а не ключом эффекта: ключ читал бы её при каждой перерисовке редактора.
        snapshotFlow { if (playing) position / 250 else position }.collectLatest {
        delay(if (playing) 150 else 120)
        val at = position
        val i = Track.indexAt(list, at)
        val c = list[i]
        val srcMs = c.startMs + c.srcOffsetAt(at - starts[i])
        val exact = !playing
        val big = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, c.uri)
                val opt = if (exact) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                r.getFrameAtTime(srcMs * 1000, opt)?.let { f ->
                    val w = if (exact) 360 else 90
                    Bitmap.createScaledBitmap(f, w, (w.toFloat() * f.height / f.width).toInt().coerceAtLeast(1), true)
                }
            } catch (e: Exception) {
                null
            } finally {
                r.release()
            }
        } ?: return@collectLatest
        scopeFrame = if (big.width == 90) big
        else Bitmap.createScaledBitmap(big, 90, (90f * big.height / big.width).toInt().coerceAtLeast(1), true)
        if (exact) {
            gradeFrame = big
            gradeFrameAt = at
        }
        }
    }

    // ---- Действия ----
    fun replaceClip(i: Int, c: Clip) {
        clips = list.toMutableList().also { it[i] = c }
    }

    /** Ставит или убирает ключевой кадр под плейхедом на клипе под плейхедом. */
    fun toggleKeyframe(withHistory: Boolean) {
        if (list.isEmpty()) return
        val i = Track.indexAt(list, position)
        val c = list[i]
        val off = (position - starts[i]).coerceIn(0L, c.lengthMs)
        val near = Keyframes.indexNear(c.keyframes, off)
        val next = if (near >= 0) Keyframes.removeNear(c.keyframes, off)
        else Keyframes.upsert(c.keyframes, off, Keyframes.at(c.keyframes, off))
        val updated = list.toMutableList().also { it[i] = c.copy(keyframes = next) }
        if (withHistory) commit(updated) else clips = updated
        toast = if (near >= 0) "Ключевой кадр убран" else "◆ Ключевой кадр · ${fmtPrecise(position)}"
    }

    fun split() {
        // Прилипание к ближайшему биту.
        val near = (beats + markers.map { it.ms }).minByOrNull { abs(it - position) }
        val at = if (near != null && abs(near - position) <= SNAP_MS) near else position
        val next = Track.split(list, at)
        if (next == null) toast = "Поставьте плейхед внутрь клипа, не у самого края"
        else {
            commit(next)
            selected = Track.indexAt(next, at)
            toast = if (at != position) "Разрез прилип к метке · ${fmtPrecise(at)}" else "Клип разрезан на ${fmt(at)}"
        }
    }

    /** Пересчитать биты песни заново (режим, громкость и сдвиг музыки сохраняются). */
    fun reanalyzeMusic() {
        val m = music ?: return
        player.pause()
        analyzing = 0f
        scope.launch {
            try {
                val r = withContext(Dispatchers.Default) {
                    BeatAnalyzer.analyze(context, m.uri) { p -> scope.launch(Dispatchers.Main) { analyzing = p } }
                }
                music = m.copy(bpm = r.bpm, beats = r.beats)
                toast = "Битов: ${r.beats.size} · ${r.bpm.toInt()} BPM"
            } catch (e: Exception) {
                toast = "Не удалось разобрать трек: ${e.message}"
            } finally {
                analyzing = null
            }
        }
    }

    /** Автонарезка под бит: оценка динамичности клипов на фоне, затем новая дорожка одним шагом истории. */
    fun runAutoEdit(pace: AutoEdit.Pace, withTransitions: Boolean) {
        val m = music ?: return
        if (list.isEmpty() || autoProgress != null) return
        player.pause()
        val sources = list
        autoProgress = 0f
        scope.launch {
            try {
                val profiles = sources.mapIndexed { i, c ->
                    autoProgress = i.toFloat() / sources.size
                    withContext(Dispatchers.IO) { AutoEdit.motionProfile(context, c) }
                }
                val next = AutoEdit.build(
                    sources, profiles, m, pace, withTransitions,
                    listOf(TransitionType.PUNCH_IN, TransitionType.WHIP_LEFT, TransitionType.FLASH, TransitionType.WHIP_RIGHT, TransitionType.TWIST, TransitionType.GLITCH)
                )
                if (next.isEmpty()) toast = "Не получилось нарезать — мало битов или видео"
                else {
                    commit(next)
                    selected = -1
                    toast = "Нарезано под бит: ${next.size} кусков"
                }
            } catch (e: Exception) {
                toast = "Автонарезка не удалась: ${e.message}"
            } finally {
                autoProgress = null
            }
        }
    }

    fun openSubtitles() {
        player.pause(); selected = -1; selectedText = null
        if (subsJob == null && subsState !is SubtitlesUiState.Result) subsState = SubtitlesUiState.Ready
        animPanel = "subs"
    }

    /** Список субтитров для правки; focus — фраза, которую сразу открыть. */
    fun openSubtitleEditor(focus: Long?) {
        player.pause(); selected = -1; selectedText = null; selectedLayer = null
        subsEditFocus = focus
        animPanel = "subsEdit"
    }

    fun recognizeSubs() {
        if (list.isEmpty()) return
        val clipsNow = list
        subsJob?.cancel()
        subsJob = scope.launch {
            try {
                subsState = SubtitlesUiState.Working(0f)
                val lines = withContext(Dispatchers.Default) {
                    Subtitles.recognize(context, clipsNow, { p -> scope.launch(Dispatchers.Main) { subsState = SubtitlesUiState.Working(p) } }, subsModel, subsLang, subsToEnglish)
                }
                subsState = SubtitlesUiState.Result(lines)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                subsState = SubtitlesUiState.Failed(e.message ?: "Не удалось распознать речь")
            } finally {
                subsJob = null
            }
        }
    }

    /**
     * Прилипание: к маркерам, битам, плейхеду, началу/концу проекта, стыкам клипов и краям слоёв.
     * Допуск — 100 мс: заметно при перетаскивании, но не мешает ставить точно.
     */
    fun snapMs(ms: Long): Long {
        val targets = markers.map { it.ms } + beats + starts + listOf(0L, totalRaw, position) +
            overlays.flatMap { listOf(it.atMs, it.endAtMs) }
        return Markers.snap(ms, targets, 100L)
    }

    /** Автокадрирование клипа в 9:16 по лицу/телу: нейросеть находит человека, ключи держат его в центре. */
    fun autoReframe(index: Int, zoom: Float = 1f) {
        val c = list.getOrNull(index) ?: return
        if (aiProgress != null) { toast = "Подождите — нейросеть ещё работает"; return }
        player.pause()
        aiJob = scope.launch {
            try {
                aiProgress = "Нейросеть ищет человека" to 0f
                val (track, aspect) = withContext(Dispatchers.Default) {
                    val t = Tracking.cached(context, c) ?: Tracking.analyze(context, c) { p -> scope.launch(Dispatchers.Main) { aiProgress = "Нейросеть ищет человека" to p } }
                    t to videoAspectOf(context, c.uri)
                }
                val keys = Tracking.autoReframe(c, track, aspect, format.aspect, zoom)
                commit(list.toMutableList().also { it[index] = c.copy(keyframes = keys) })
                toast = "Автокадр: человек в центре, ${keys.size} ключей — можно поправить в «Кадрах»"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Diagnostics.log("ИИ", "Автокадр: ${e.message}", e)
                toast = "Автокадр не получился: ${e.message}"
            } finally {
                aiProgress = null
            }
        }
    }

    /** Наезды на акцентах: камера чуть приближается на громких местах звука клипа, поверх его ключей (и автокадра). */
    fun accentZoom(index: Int) {
        val c = list.getOrNull(index) ?: return
        if (aiProgress != null) { toast = "Подождите — нейросеть ещё работает"; return }
        player.pause()
        aiJob = scope.launch {
            try {
                aiProgress = "Слушаю звук клипа" to 0f
                val keys = withContext(Dispatchers.Default) { com.vibecut.app.ai.Highlights.clipAccentKeys(context, c) }
                if (keys == null) {
                    toast = "Не нашёл громких мест — наезжать не на что"
                } else {
                    commit(list.toMutableList().also { it[index] = c.copy(keyframes = keys) })
                    toast = "Наезды добавлены — убрать можно кнопкой «Отменить»"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Diagnostics.log("ИИ", "Наезды: ${e.message}", e)
                toast = "Наезды не получились: ${e.message}"
            } finally {
                aiProgress = null
            }
        }
    }

    /** Видеослой (стикер, картинка) едет за лицом: центр слоя — на центре лица в клипе под слоем. */
    fun layerFollowFace(layer: OverlayClip) {
        if (list.isEmpty()) return
        if (aiProgress != null) { toast = "Подождите — нейросеть ещё работает"; return }
        val i = Track.indexAt(list, layer.atMs)
        val c = list[i]
        player.pause()
        aiJob = scope.launch {
            try {
                aiProgress = "Нейросеть ищет лицо" to 0f
                val (track, aspect) = withContext(Dispatchers.Default) {
                    val t = Tracking.cached(context, c) ?: Tracking.analyze(context, c) { p -> scope.launch(Dispatchers.Main) { aiProgress = "Нейросеть ищет лицо" to p } }
                    t to videoAspectOf(context, c.uri)
                }
                // Масштаб, поворот и прозрачность слоя сохраняем — меняется только место.
                val base = layer.transformAt(0)
                val keys = Tracking.followKeyframes(
                    c, starts[i], track, layer.atMs, layer.endAtMs, 0f, aspect,
                    clipTransformAt = { ms -> c.transformAt(ms, starts[i], beats) }, anchorV = 0f, base = base,
                )
                if (keys.isEmpty()) { toast = "Лицо не найдено"; return@launch }
                overlays = overlays.map { if (it.id == layer.id) it.copy(keyframes = keys) else it }
                toast = "Слой едет за лицом — поправить можно в «Кадрах»"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Diagnostics.log("ИИ", "Слой за лицом: ${e.message}", e)
                toast = "Не получилось: ${e.message}"
            } finally {
                aiProgress = null
            }
        }
    }

    /** Текст следует за лицом: ключи слоя по треку человека в клипе под текстом. */
    fun textFollowFace(layer: TextLayer) {
        if (list.isEmpty()) return
        val i = Track.indexAt(list, layer.startMs)
        val c = list[i]
        player.pause()
        aiJob = scope.launch {
            try {
                aiProgress = "Нейросеть ищет лицо" to 0f
                val (track, aspect) = withContext(Dispatchers.Default) {
                    val t = Tracking.cached(context, c) ?: Tracking.analyze(context, c) { p -> scope.launch(Dispatchers.Main) { aiProgress = "Нейросеть ищет лицо" to p } }
                    t to videoAspectOf(context, c.uri)
                }
                val keys = Tracking.followKeyframes(c, starts[i], track, layer.startMs, layer.endMs, -0.08f, aspect) { ms -> c.transformAt(ms, starts[i], beats) }
                // Ключи — абсолютное место в кадре, поэтому собственный сдвиг слоя обнуляем.
                texts = texts.map { if (it.id == layer.id) it.copy(x = 0f, y = 0f, keyframes = keys) else it }
                toast = "Текст следует за лицом"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Diagnostics.log("ИИ", "Текст за лицом: ${e.message}", e)
                toast = "Не получилось: ${e.message}"
            } finally {
                aiProgress = null
            }
        }
    }

    /**
     * «Чистый монтаж»: вырезает паузы и заминки, сдвигает тексты, слои, маркеры и озвучку вслед за видео.
     * Музыка не двигается — она своя дорожка. До прогона всё запоминается для «Вернуть как было».
     */
    fun runCleanCut(pauses: Boolean, fillers: Boolean) {
        if (list.isEmpty() || aiJob?.isActive == true) return
        player.pause()
        val before = CleanBackup(list, texts, overlays, markers, voiceovers)
        aiJob = scope.launch {
            try {
                aiProgress = "Ищу паузы и заминки" to 0f
                val r = withContext(Dispatchers.Default) {
                    CleanCut.run(context, before.clips, pauses, fillers, subsLang) { p ->
                        scope.launch(Dispatchers.Main) { aiProgress = "Ищу паузы и заминки" to p }
                    }
                }
                if (r.removed.isEmpty()) {
                    cleanResult = "Вырезать нечего: пауз и заминок не нашлось" + if (r.skipped > 0) " (клипов пропущено: ${r.skipped})" else ""
                    return@launch
                }
                val rm = r.removed
                fun shift(t: Long) = CleanCut.mapTime(t, rm) ?: CleanCut.mapRange(t, t + 1, rm)?.first ?: CleanCut.mapTime(rm.first { t in it }.last + 1, rm) ?: t
                commit(r.clips)
                texts = before.texts.mapNotNull { l ->
                    CleanCut.mapRange(l.startMs, l.endMs, rm)?.let { nr ->
                        l.copy(startMs = nr.first, endMs = nr.last + 1, wordTimes = l.wordTimes.map { shift(it) })
                    }
                }
                overlays = before.overlays.map { it.copy(atMs = shift(it.atMs)) }
                markers = before.markers.mapNotNull { m -> CleanCut.mapTime(m.ms, rm)?.let { m.copy(ms = it) } }
                voiceovers = before.voiceovers.map { it.copy(atMs = shift(it.atMs)) }
                cleanBackup = before
                val parts = listOfNotNull(
                    if (r.pauses > 0) "пауз: ${r.pauses}" else null,
                    if (r.fillers > 0) "заминок: ${r.fillers}" else null,
                )
                cleanResult = "Вырезано ${parts.joinToString(", ")} · ролик короче на ${"%.1f".format(r.removedMs / 1000f)} с" +
                    if (r.skipped > 0) " · клипов пропущено: ${r.skipped}" else ""
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Diagnostics.log("ИИ", "Чистый монтаж: ${e.message}", e)
                cleanResult = "Не получилось: ${e.message}"
            } finally {
                aiProgress = null
            }
        }
    }

    /**
     * Вставка из стока: слоем под плейхедом, до 3 с (обычная длина вставки в шортсах), без звука.
     * Горизонтальный ролик растягивается на весь вертикальный кадр (с обрезкой по краям), а не с полями.
     */
    fun insertBroll(file: java.io.File, aspect: Float) {
        scope.launch {
            val uri = android.net.Uri.fromFile(file)
            val c = withContext(Dispatchers.IO) { Clip.load(context, uri) }
            if (c == null) { toast = "Не удалось открыть ролик"; return@launch }
            // Во сколько раз увеличить вписанный кадр, чтобы он закрыл весь 9:16 без полей.
            val fill = if (aspect > format.aspect) aspect / format.aspect else format.aspect / aspect
            val l = OverlayClip(
                uri = uri, sourceMs = c.sourceMs, endMs = minOf(c.sourceMs, 3_000L), atMs = position,
                transform = com.vibecut.app.model.Transform(scale = fill),
            )
            val next = Layers.add(overlays, l, position, Track.total(clips.orEmpty()))
            if (next == null) toast = "Здесь уже ${OverlayClip.MAX_ROWS} слоя — сдвиньте плейхед"
            else {
                overlays = next
                toast = "Вставка добавлена на 3 с — края слоя тянутся на таймлайне"
            }
        }
    }

    fun revertCleanCut() {
        val b = cleanBackup ?: return
        commit(b.clips)
        texts = b.texts; overlays = b.overlays; markers = b.markers; voiceovers = b.voiceovers
        cleanBackup = null
        cleanResult = "Вернул как было"
    }

    /** Режим музыки: как есть / без голоса / только голос. Разделение нейросетью — один раз на трек. */
    fun setStem(mode: StemMode) {
        val m = music ?: return
        if (mode == StemMode.FULL || Stems.cached(context, m.uri) != null) { music = m.copy(stem = mode); return }
        if (aiProgress != null) { toast = "Подождите — нейросеть ещё работает"; return }
        player.pause()
        aiJob = scope.launch {
            try {
                aiProgress = "Нейросеть разделяет трек" to 0f
                withContext(Dispatchers.Default) { Stems.separate(context, m.uri) { p -> scope.launch(Dispatchers.Main) { aiProgress = "Нейросеть разделяет трек" to p } } }
                music = music?.copy(stem = mode)
                toast = "Музыка: ${mode.title}"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Diagnostics.log("ИИ", "Разделение трека: ${e.message}", e)
                toast = "Не удалось разделить трек: ${e.message}"
            } finally {
                aiProgress = null
            }
        }
    }

    fun runExport(watermark: Boolean) {
        exportWatermark = watermark
        askNotif()
        // Служба переднего плана: экспорт продолжается в свёрнутом приложении, прогресс — в уведомлении.
        BgWork.begin(context, "export", "Экспорт видео", BgWork.Kind.RENDER)
        // Шрифты текста — заранее: экспорт рисует текст на GL-потоке и ждать скачивания там не может.
        scope.launch {
            // Анализ нейросетью ещё идёт — экспорт подождёт его (иначе эффект не применится).
            while (aiProgress != null) delay(200)
            Fonts.preload(context, texts.map { it.fontId })
            exporter.start(list, music, clipVolume, watermark = watermark, texts = texts, beatsMs = beats, grade = grade, layers = overlays, voiceovers = voiceovers, settings = exportSettings, format = format, look = look, adjustLayers = adjustLayers, enhance = enhance, motion = motion) {
                exportState = it
                when (it) {
                    is Exporter.State.Running -> BgWork.progress("export", it.percent / 100f)
                    is Exporter.State.Done -> BgWork.end(context, "export", "Видео сохранено в галерею")
                    is Exporter.State.Failed -> BgWork.end(context, "export", "Экспорт не получился — откройте VibeCut")
                }
            }
        }
    }

    /** Сначала параметры экспорта; дальше у PRO сразу без знака, у бесплатных — выбор: PRO, реклама или со знаком. */
    fun startExport() {
        if (list.isEmpty()) return
        player.pause()
        showExportSheet = true
    }

    fun exportWith(settings: ExportSettings) {
        showExportSheet = false
        exportSettings = settings
        if (isPro) runExport(watermark = false) else askWatermark = true
    }

    // Жесты по превью пишут ключ под плейхедом выбранного клипа, пока открыта панель «Кадры».
    // Через rememberUpdatedState: обработчик жестов создаётся один раз и должен видеть свежий клип.
    val kfClip = list.getOrNull(selected)?.takeIf { animPanel == "keys" }
    // Смещения считаются в момент жеста: чтение позиции здесь перерисовывало бы весь редактор 30 раз в секунду.
    fun kfOff(): Long = if (kfClip != null) (position - starts[selected]).coerceIn(0L, kfClip.lengthMs) else 0L
    // Выбранный слой тоже двигается пальцами: без ключей — меняется его положение, с ключами — ключ под плейхедом.
    // Трекер лица выбранного клипа (если нейросеть его уже считала): рамка на лице в превью.
    val faceClip = list.getOrNull(selected)
    val faceTrack by produceState<List<com.vibecut.app.ai.TrackPoint>?>(null, faceClip?.id, faceClip?.startMs, faceClip?.endMs, aiProgress == null) {
        value = faceClip?.let { c -> withContext(Dispatchers.IO) { Tracking.cached(context, c) } }
    }
    fun faceSrcMs(): Long? {
        val c = faceClip ?: return null
        val off = position - starts.getOrElse(selected) { return null }
        if (off < 0 || off > c.lengthMs) return null
        return c.startMs + c.srcOffsetAt(off)
    }
    val layerSel = overlays.firstOrNull { it.id == selectedLayer }?.takeIf { animPanel == null || animPanel == "layerKeys" }
    fun layerMs(): Long = layerSel?.let { (position - it.atMs).coerceIn(0L, it.lengthMs) } ?: 0L
    val gestureCurrent by rememberUpdatedState {
        kfClip?.let { Keyframes.at(it.keyframes, kfOff()) } ?: layerSel?.transformAt(layerMs()) ?: Transform.IDENTITY
    }
    val gestureApply by rememberUpdatedState { t: Transform ->
        if (kfClip != null) replaceClip(selected, kfClip.copy(keyframes = Keyframes.upsert(kfClip.keyframes, kfOff(), t)))
        else layerSel?.let { l ->
            overlays = overlays.map {
                if (it.id != l.id) it
                else if (l.keyframes.isEmpty()) l.copy(transform = t) else l.copy(keyframes = Keyframes.upsert(l.keyframes, layerMs(), t))
            }
        }
        Unit
    }

    /** Закрывает открытую панель так же, как её кнопка «Готово»: правки сохраняются одним шагом истории. */
    fun closePanel() {
        when {
            selectedText != null -> selectedText = null
            selectedAdjust != null -> selectedAdjust = null
            selectedMotion != null -> selectedMotion = null
            animPanel == "grade" -> { animPanel = null; gradeBypass = false }
            animPanel == "shake" && shakeFromFx -> { animPanel = "fx"; shakeFromFx = false }
            animPanel != null -> {
                animBefore?.let { if (it != list) { undoStack.add(it); redoStack.clear() } }
                animBefore = null; animPanel = null
            }
            speedBefore != null -> {
                speedBefore?.let { if (it != list) { undoStack.add(it); redoStack.clear() } }
                speedBefore = null
            }
            trimming -> trimming = false
            selected == SEL_MUSIC -> selected = -1
            selectedLayer != null -> selectedLayer = null
            selectedMarker != null -> selectedMarker = null
        }
    }
    val panelOpen = selectedText != null || selectedAdjust != null || animPanel != null || speedBefore != null || trimming || selected == SEL_MUSIC || selectedLayer != null || selectedMarker != null
    // Кнопка «Назад» телефона сначала выходит из полного экрана и закрывает панели, а не весь редактор.
    BackHandler(enabled = fullscreen || panelOpen) { if (fullscreen) fullscreen = false else closePanel() }

    Box(Modifier.fillMaxSize().background(VC.Bg)) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            // Верхняя панель
            if (!fullscreen) Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад", tint = VC.Fg) }
                // Диагностика: телефон, формат видео (HDR?), проверка каждого эффекта, последние ошибки.
                IconButton(onClick = { player.pause(); showDiagnostics = true }) { Icon(Icons.Rounded.MonitorHeart, "Диагностика", tint = VC.Mute) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(project.name, color = VC.Fg, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
                    Text(
                        "${exportSettings.res.label} · ${FrameFormats.label(format)} · ${list.size} клип." + (music?.let { " · ${it.bpm.toInt()} BPM" } ?: ""),
                        color = VC.Mute, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace
                    )
                }
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(if (list.isEmpty()) VC.Line else VC.Lime)
                        .clickable(enabled = list.isNotEmpty() && exportState !is Exporter.State.Running) { startExport() }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) { Text("Экспорт", color = VC.Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            }

            ColPart {
            // Превью
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .padding(horizontal = if (fullscreen) 0.dp else 8.dp, vertical = if (fullscreen) 0.dp else 4.dp),
                contentAlignment = Alignment.Center
            ) {
                if (clips == null) {
                    CircularProgressIndicator(color = VC.LimeFg)
                } else if (list.isEmpty()) {
                    Text("На дорожке нет клипов", color = VC.Mute)
                } else {
                    // Движение клипа + движение перехода на стыке (та же математика, что в экспорте).
                    // Считается в фазе отрисовки (graphicsLayer), поэтому каждый кадр не перестраивает экран.
                    val tileMode = FxType.MOTION_TILE in appliedFx && !fxBroken
                    val motionNow = {
                        val pos = position
                        val ci = Track.indexAt(list, pos)
                        val ciMs = (pos - starts[ci]).coerceAtLeast(0L)
                        val m = list[ci].transformAt(ciMs, starts[ci], beats) + Transitions.frame(list, ci, ciMs).move
                        // С «Плиткой» движение уже в кадре из шейдера — здесь остаётся только прозрачность.
                        if (tileMode) Transform(opacity = m.opacity) else m
                    }
                    // Рамка 9:16 как у готового видео: всё, что вылезает за неё, обрезается так же, как в экспорте.
                    Box(
                        Modifier.aspectRatio(format.aspect, matchHeightConstraintsFirst = true)
                            .clip(RoundedCornerShape(8.dp)).background(Color.Black)
                            .then(if (kfClip != null) Modifier.border(1.5.dp, VC.Lime, RoundedCornerShape(8.dp)) else Modifier)
                            .transformGestures(
                                enabled = kfClip != null || layerSel != null,
                                current = { gestureCurrent() },
                                onGesture = { gestureApply(it) },
                                onEnd = {}
                            )
                    ) {
                        // TextureView, а не SurfaceView: при смене размера превью (панели открываются
                        // и закрываются) поверхность не пересоздаётся, кадр просто масштабируется.
                        // С SurfaceView кадр на паузе оставался старого размера, а ExoPlayer ждал
                        // отключения поверхности на главном потоке — на слабом телефоне это давало ANR.
                        // Media3 сам поворачивает кадр по метаданным файла — берём размер как есть.
                        val w = videoSize.width
                        val h = videoSize.height
                        val ar = if (w > 0 && h > 0) w * videoSize.pixelWidthHeightRatio / h else format.aspect
                        // Вписываем видео в рамку формата: шире рамки — по ширине, уже — по высоте.
                        val fit = if (ar >= format.aspect) Modifier.fillMaxWidth().aspectRatio(ar)
                        else Modifier.fillMaxHeight().aspectRatio(ar, matchHeightConstraintsFirst = true)
                        Box(Modifier.fillMaxSize().onSizeChanged { previewSize = it }.previewTransformLive(motionNow), contentAlignment = Alignment.Center) {
                            AndroidView(
                                factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                                modifier = fit
                            )
                            // Рамка трекера: внутри того же блока, что и кадр, — двигается и масштабируется вместе с ним.
                            Part { FaceBox(faceClip, faceTrack, faceSrcMs(), fit) }
                            // Мгновенный цветокор поверх кадра плеера — только если кадр снят ровно здесь.
                            Part {
                                if (gradeLive && gradeFrameAt == position) {
                                    key(gradeFrame) { GradedFrame(gradeFrame, if (gradeBypass) ColorGrade.NEUTRAL else grade, fit) }
                                }
                            }
                        }
                        // Растворение: продолжение уходящего клипа вторым плеером поверх основного.
                        val dWindows = Transitions.dissolveWindows(list, starts, beats)
                        if (dWindows.isNotEmpty()) {
                            val dEffects = remember(fxBroken) { if (fxBroken) emptyList() else listOf<androidx.media3.common.Effect>(LiveGradeEffect { liveGrade.get() }) }
                            DissolvePreview(dWindows, { position }, playing, dEffects, fit, Modifier.fillMaxSize(), frameAspect = format.aspect, noShader = fxBroken)
                        }
                        // Слои видео поверх основного, снизу вверх; у плееров слоёв тот же живой цветокор.
                        if (overlays.isNotEmpty()) {
                            val lEffects = remember(fxBroken) { if (fxBroken) emptyList() else listOf<androidx.media3.common.Effect>(LiveGradeEffect { liveGrade.get() }) }
                            LayerPreview(overlays, { position }, playing, lEffects, selectedLayer, Modifier.fillMaxSize())
                        }
                        // Анимации под текстом: подписи пользователя остаются сверху.
                        if (motion.isNotEmpty()) Part { MotionPreviewLayer(motion, position, Modifier.fillMaxSize()) }
                        Part { TextPreviewLayer(texts, position, selectedText, Modifier.fillMaxSize(), hideBehind = !fxBroken) }
                    }
                }
            }

            }
            if (!fullscreen) {
            ColPart {
            // Управление: Play строго по центру
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            undoStack.removeLastOrNull()?.let { prev -> clips?.let { redoStack.add(it) }; clips = prev; toast = "Отменено" }
                        },
                        enabled = undoStack.isNotEmpty(),
                        modifier = Modifier.size(40.dp)
                    ) { Icon(Icons.AutoMirrored.Rounded.Undo, "Отменить", tint = if (undoStack.isNotEmpty()) VC.Fg else VC.Line) }
                    IconButton(
                        onClick = {
                            redoStack.removeLastOrNull()?.let { nxt -> clips?.let { undoStack.add(it) }; clips = nxt; toast = "Повторено" }
                        },
                        enabled = redoStack.isNotEmpty(),
                        modifier = Modifier.size(40.dp)
                    ) { Icon(Icons.AutoMirrored.Rounded.Redo, "Повторить", tint = if (redoStack.isNotEmpty()) VC.Fg else VC.Line) }
                    Spacer(Modifier.weight(1f))
                    Text(fmtMs(position), color = VC.Fg, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
                Box(
                    Modifier.padding(horizontal = 12.dp).size(48.dp).clip(CircleShape).background(VC.Lime)
                        .clickable(enabled = list.isNotEmpty()) {
                            if (player.isPlaying) player.pause()
                            else {
                                if (position >= total - 50) seekGlobal(0)
                                player.play()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (playing) "Пауза" else "Воспроизвести", tint = VC.Ink, modifier = Modifier.size(28.dp)
                    )
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(fmtMs(totalRaw), color = VC.Mute, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    val kfHere = list.isNotEmpty() && Track.indexAt(list, position).let { i ->
                        Keyframes.indexNear(list[i].keyframes, position - starts[i]) >= 0
                    }
                    IconButton(onClick = { toggleKeyframe(withHistory = animBefore == null) }, Modifier.size(40.dp)) {
                        Icon(
                            if (kfHere) VcIcons.Rhombus else VcIcons.RhombusOutline,
                            if (kfHere) "Убрать ключевой кадр" else "Поставить ключевой кадр",
                            tint = if (kfHere) VC.LimeFg else VC.Fg
                        )
                    }
                    IconButton(onClick = { fullscreen = true }, Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.Fullscreen, "Полный экран", tint = VC.Fg)
                    }
                }
            }

            // Ползунок времени — всегда виден, даже под открытой панелью: по нему ставят плейхед для ключей.
            // Перемотка с живым превью: пока палец на ползунке, плеер в «режиме перемотки» Media3 — не сбрасывает
            // декодер на каждый шаг и успевает рисовать кадры (с эффектами). Раньше частые переходы давали чёрный экран.
            Slider(
                value = scrubFraction ?: (position.toFloat() / total).coerceIn(0f, 1f),
                onValueChange = {
                    if (scrubFraction == null) { player.pause(); player.setScrubbingModeEnabled(true) }
                    scrubFraction = it
                    seekGlobal((it * total).toLong())
                },
                onValueChangeFinished = {
                    // Палец отпущен — выходим из режима и встаём точно на кадр.
                    player.setScrubbingModeEnabled(false)
                    scrubFraction?.let { seekGlobal((it * total).toLong()) }
                    scrubFraction = null
                },
                enabled = list.isNotEmpty(),
                colors = SliderDefaults.colors(thumbColor = VC.LimeFg, activeTrackColor = VC.LimeFg, inactiveTrackColor = VC.Line),
                modifier = Modifier.background(VC.Panel).padding(horizontal = 12.dp).height(32.dp)
            )

            }

            // Низ экрана постоянной высоты: таймлайн и инструменты, панели открываются ПОВЕРХ них.
            // Так превью никогда не меняет размер — раньше панели сжимали его и картинка «отъезжала».
            val sel = list.getOrNull(selected)
            val m = music
            val selText = texts.firstOrNull { it.id == selectedText }
            val layerOpen = overlays.firstOrNull { it.id == selectedLayer }
            // Высоту низа можно тянуть за ручку: потянул вниз — превью больше. Запоминается между запусками.
            val screenH = LocalConfiguration.current.screenHeightDp
            val bottomH = (screenH * bottomFrac).dp.coerceIn(170.dp, (screenH * 0.6f).dp)
            Box(
                Modifier.fillMaxWidth().height(22.dp).background(VC.Bg)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(onDragEnd = { saveBottomFrac(context, bottomFrac) }) { _, dy ->
                            bottomFrac = (bottomFrac - dy / (screenH * density)).coerceIn(0.2f, 0.6f)
                        }
                    }
                    .pointerInput(Unit) {
                        // Двойное нажатие: быстро переключить «большое превью» ↔ обычный вид.
                        detectTapGestures(onDoubleTap = { bottomFrac = if (bottomFrac > 0.27f) 0.22f else 0.34f; saveBottomFrac(context, bottomFrac) })
                    },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.width(44.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(VC.Line)) }
            Box(Modifier.fillMaxWidth().height(bottomH).background(VC.Panel)) {
                BoxPart {
                Column(Modifier.fillMaxSize()) {
                    // Дорожек может быть много (слои, музыка, текст) — таймлайн прокручивается по вертикали.
                    Box(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                        Timeline(
                            clips = list,
                            starts = starts,
                            music = music,
                            beats = beats,
                            positionMs = { position },
                            playing = playing,
                            selected = selected,
                            onClipTap = { i ->
                                if (speedBefore != null || animBefore != null) return@Timeline
                                selectedText = null
                                selectedLayer = null
                                trimming = false
                                selected = if (selected == i) -1 else i
                                if (selected == i) seekGlobal(starts[i])
                            },
                            onKeyTap = { ms -> player.pause(); seekGlobal(ms) },
                            selectedCut = if (animPanel == "tr") trCut else -1,
                            onCutTap = { i ->
                                if (speedBefore != null || (animBefore != null && animPanel != "tr")) return@Timeline
                                player.pause()
                                selected = -1; selectedText = null; trimming = false
                                if (animPanel != "tr") animBefore = list
                                trCut = i; animPanel = "tr"
                                // Плейхед чуть до стыка: нажал Play — сразу видно переход.
                                seekGlobal((starts[i + 1] - 700).coerceAtLeast(starts[i]))
                            },
                            trimEnabled = speedBefore == null && animBefore == null && !trimming,
                            onTrim = { i, s, e ->
                                player.pause()
                                val next = Track.trim(list, i, s, e)
                                if (next != list) {
                                    commit(next)
                                    toast = "Длина клипа: ${fmtPrecise(next[i].lengthMs)}"
                                }
                            },
                            onMusicTap = {
                                if (music == null) pickAudio.launch(arrayOf("audio/*"))
                                else selected = if (selected == SEL_MUSIC) -1 else SEL_MUSIC
                            },
                            texts = texts,
                            selectedText = selectedText,
                            onTextTap = { id ->
                                // Субтитры правятся списком: по одному крошечному блоку на таймлайне это мучение.
                                if (texts.firstOrNull { it.id == id }?.subtitle == true) {
                                    openSubtitleEditor(id)
                                    seekGlobal(seekPoint(texts.first { it.id == id }))
                                    return@Timeline
                                }
                                selected = -1
                                selectedLayer = null
                                selectedText = if (selectedText == id) null else id
                            },
                            motion = motion,
                            selectedMotion = selectedMotion,
                            onMotionTap = { id ->
                                player.pause(); selected = -1; selectedText = null; selectedLayer = null; selectedAdjust = null
                                selectedMotion = if (selectedMotion == id) null else id
                            },
                            adjustLayers = adjustLayers,
                            selectedAdjust = selectedAdjust,
                            adjustTitle = { l -> Looks.PRESETS.firstOrNull { it.id == l.look.presetId }?.title ?: if (l.look.params.lut != null) "LUT" else "Свой лук" },
                            onAdjustTap = { id ->
                                player.pause(); selected = -1; selectedText = null; selectedLayer = null
                                selectedAdjust = if (selectedAdjust == id) null else id
                            },
                            layers = overlays,
                            selectedLayer = selectedLayer,
                            onLayerTap = { id ->
                                if (speedBefore != null || animBefore != null) return@Timeline
                                selected = -1; selectedText = null; trimming = false
                                selectedLayer = if (selectedLayer == id) null else id
                            },
                            onLayerMove = { id, at, dRow ->
                                // В таймлайне верхние дорожки выше: палец вниз — дорожка ниже.
                                overlays.firstOrNull { it.id == id }?.let { l ->
                                    overlays = Layers.move(overlays, id, at, (l.row - dRow).coerceIn(0, OverlayClip.MAX_ROWS - 1), totalRaw)
                                }
                            },
                            onLayerTrim = { id, st, en -> overlays = Layers.trim(overlays, id, st, en) },
                            markers = markers,
                            selectedMarker = selectedMarker,
                            onMarkerSelect = { id ->
                                selected = -1; selectedText = null; selectedLayer = null
                                selectedMarker = id
                            },
                            onMarkerMove = { id, ms -> markers = Markers.move(markers, id, snapMs(ms), totalRaw) },
                            snap = { ms -> snapMs(ms) },
                            scrubStart = { player.pause(); player.setScrubbingModeEnabled(true) },
                            scrub = { ms -> seekGlobal(ms) },
                            // Встаём точно на кадр под плейхедом; позицию ставим сразу, чтобы таймлайн не дёрнулся назад.
                            scrubEnd = { ms -> player.setScrubbingModeEnabled(false); position = ms; seekGlobal(ms) },
                        )
                    }
                    // Категории инструментов, как в CapCut: вместо одной длинной ленты — вкладки.
                    if (sel == null) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TOOL_CATEGORIES.forEachIndexed { i, t ->
                                val on = toolCat == i
                                Box(
                                    Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(50))
                                        .background(if (on) VC.Lime else Color.Transparent)
                                        .clickable { toolCat = i }.padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center
                                ) { Text(t, color = if (on) VC.Ink else VC.Mute, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal) }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (sel == null) when (toolCat) {
                            // Монтаж
                            0 -> {
                                Tool(Icons.Rounded.ContentCut, "Разрезать") { split() }
                                Tool(Icons.Rounded.AspectRatio, "Формат") { player.pause(); selected = -1; animPanel = "format" }
                                Tool(Icons.Rounded.Movie, "Вставки") {
                                    if (list.isNotEmpty()) {
                                        player.pause(); selected = -1; selectedText = null
                                        brollPhrase = texts.firstOrNull { position >= it.startMs && position < it.endMs }?.text
                                        animPanel = "broll"
                                    }
                                }
                                Tool(Icons.Rounded.AutoFixHigh, "Чистка") {
                                    if (list.isNotEmpty()) { player.pause(); selected = -1; selectedText = null; animPanel = "clean" }
                                }
                                Tool(Icons.Rounded.Crop, "Правка") {
                                    if (list.isNotEmpty()) selected = Track.indexAt(list, position)
                                }
                                Tool(Icons.Rounded.Layers, "Слой") {
                                    if (list.isNotEmpty()) { player.pause(); pickLayer.launch(arrayOf("video/*")) }
                                }
                                Tool(Icons.Rounded.Bookmark, "Маркер") {
                                    if (list.isNotEmpty()) {
                                        val before = markers.size
                                        markers = Markers.add(markers, position)
                                        toast = if (markers.size > before) "Маркер · ${fmtMs(position)} — нажмите на флажок, чтобы удалить" else "Здесь уже есть маркер"
                                    }
                                }
                                Tool(Icons.Rounded.AutoFixHigh, "Автонарезка") {
                                    if (list.isNotEmpty()) { player.pause(); selected = -1; animPanel = "auto" }
                                }
                                Tool(Icons.Rounded.Speed, "Скорость") {
                                    if (list.isNotEmpty()) {
                                        player.pause()
                                        selected = Track.indexAt(list, position)
                                        speedBefore = list
                                    }
                                }
                            }
                            // Аудио
                            1 -> {
                                Tool(Icons.Rounded.RecordVoiceOver, "Озвучка") { if (list.isNotEmpty()) { player.pause(); selected = -1; animPanel = "voice" } }
                                Tool(Icons.Rounded.MusicNote, if (music == null) "Музыка" else "Музыка и биты") {
                                    if (music == null) pickAudio.launch(arrayOf("audio/*")) else selected = SEL_MUSIC
                                }
                                Tool(Icons.Rounded.ClosedCaption, "Субтитры") { if (list.isNotEmpty()) openSubtitles() }
                            }
                            // Текст
                            2 -> {
                                Tool(Icons.Rounded.TextFields, "Текст") {
                                    if (list.isNotEmpty()) {
                                        player.pause()
                                        val l = TextLayers.newAt(position, totalRaw)
                                        texts = texts + l
                                        selected = -1
                                        selectedText = l.id
                                    }
                                }
                                Tool(Icons.Rounded.ClosedCaption, "Субтитры") { if (list.isNotEmpty()) openSubtitles() }
                                Tool(Icons.Rounded.Animation, "Анимация") {
                                    if (list.isNotEmpty()) {
                                        player.pause(); selected = -1; selectedText = null; selectedLayer = null; selectedAdjust = null; selectedMotion = null
                                        animPanel = "motion"
                                    }
                                }
                            }
                            // Эффекты
                            3 -> {
                                Tool(Icons.Rounded.AutoAwesome, "Эффекты") {
                                    if (list.isNotEmpty()) {
                                        player.pause()
                                        selected = Track.indexAt(list, position)
                                        animBefore = list; animPanel = "fx"
                                    }
                                }
                                Tool(VcIcons.RhombusOutline, "Кадры") {
                                    if (list.isNotEmpty()) {
                                        player.pause()
                                        selected = Track.indexAt(list, position)
                                        animBefore = list; animPanel = "keys"
                                    }
                                }
                            }
                            // Цвет
                            else -> {
                                Tool(Icons.Rounded.Palette, "Цветокор") { player.pause(); selected = -1; animPanel = "grade" }
                                Tool(Icons.Rounded.AutoAwesome, "Луки") { player.pause(); selected = -1; animPanel = "looks" }
                                Tool(Icons.Rounded.HighQuality, "Улучшение") { player.pause(); selected = -1; animPanel = "enhance" }
                                Tool(Icons.Rounded.Layers, "Корр. слой") {
                                    if (list.isNotEmpty()) {
                                        player.pause(); selected = -1; selectedText = null; selectedLayer = null
                                        // Новый слой сразу с выразительным луком — эффект виден сразу, а не «ничего не изменилось».
                                        val start = Looks.PRESETS.firstOrNull { it.id != "none" }
                                        val next = AdjustLayers.add(adjustLayers, position, totalRaw)
                                        val added = next.lastOrNull()
                                        adjustLayers = if (added != null && start != null)
                                            AdjustLayers.update(next, added.copy(look = LookState(start.id, start.params, 1f))) else next
                                        selectedAdjust = added?.id
                                        toast = "Корректирующий слой на 3 с — тяните края на таймлайне"
                                    }
                                }
                            }
                        } else {
                            Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Назад", tint = VC.Mute) { selected = -1 }
                            Tool(Icons.Rounded.ContentCut, "Разрезать") { split() }
                            Tool(VcIcons.RhombusOutline, "Кадры") { player.pause(); trimming = false; animBefore = list; animPanel = "keys" }
                            Tool(Icons.Rounded.Speed, "Скорость") { player.pause(); trimming = false; speedBefore = list }
                            Tool(Icons.Rounded.AutoAwesome, "Эффекты") { player.pause(); trimming = false; animBefore = list; animPanel = "fx" }
                            Tool(Icons.Rounded.Palette, "Цветокор") { player.pause(); trimming = false; animPanel = "grade" }
                            Tool(Icons.Rounded.Crop, "Обрезать") { player.pause(); trimming = true }
                            Tool(Icons.Rounded.CenterFocusStrong, "Автокадр") { reframeFor = selected }
                            Tool(Icons.Rounded.ZoomIn, "Наезды") { accentZoom(selected) }
                            Tool(Icons.Rounded.GraphicEq, if (sel.denoise) "Шум: убран" else "Шумоподавление", tint = if (sel.denoise) VC.LimeFg else VC.Fg) {
                                commit(list.toMutableList().also { it[selected] = sel.copy(denoise = !sel.denoise) })
                                toast = if (!sel.denoise) "Шумоподавление голоса включено (в экспорте)" else "Шумоподавление выключено"
                            }
                            Tool(Icons.Rounded.ContentCopy, "Дублировать") {
                                commit(Track.duplicate(list, selected))
                                selected += 1
                                toast = "Клип продублирован"
                            }
                            Tool(Icons.Rounded.Delete, "Удалить", tint = Color(0xFFFF5C5C)) {
                                commit(Track.delete(list, selected))
                                selected = -1
                                toast = "Клип удалён"
                            }
                        }
                    }
                }

                }

                BoxPart {
                // Открытая панель закрывает таймлайн и инструменты, превью остаётся как было.
                when {
                    selectedMarker != null && markers.any { it.id == selectedMarker } -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        val mk = markers.first { it.id == selectedMarker }
                        MarkerPanel(
                            marker = mk,
                            onChange = { n -> markers = markers.map { if (it.id == n.id) n else it } },
                            onDelete = { markers = Markers.remove(markers, mk.id); selectedMarker = null; toast = "Маркер удалён" },
                            onSeek = { player.pause(); seekGlobal(mk.ms) },
                            onDone = { selectedMarker = null }
                        )
                    }
                    animPanel == "voice" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        LaunchedEffect(Unit) { if (voices.isEmpty()) voices = Voiceovers.voices(context) }
                        Column {
                            // Уже добавленные озвучки: время, текст, удалить.
                            voiceovers.sortedBy { it.atMs }.forEach { v ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${fmtMs(v.atMs)}  ${v.text.take(40)}", color = VC.Fg, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f).clickable { player.pause(); seekGlobal(v.atMs) })
                                    IconButton(onClick = {
                                        voiceovers = voiceovers.filterNot { it.id == v.id }
                                        runCatching { java.io.File(v.file).delete() }
                                        toast = "Озвучка удалена"
                                    }) { Icon(Icons.Rounded.Delete, "Удалить озвучку", tint = Color(0xFFFF5C5C)) }
                                }
                            }
                            VoiceoverPanel(
                                initialText = texts.firstOrNull { position >= it.startMs && position < it.endMs }?.text ?: "",
                                onAdd = { text, voice, rate, pitch ->
                                    voiceBusy = true
                                    scope.launch {
                                        try {
                                            val (f, dur) = Voiceovers.synthesize(context, text, voice, rate, pitch)
                                            voiceovers = voiceovers + Voiceover(Clip.nextId(), text, position, f.absolutePath, dur, 1f, voice ?: "", rate, pitch)
                                            toast = "Озвучка добавлена · ${fmtPrecise(dur)}"
                                        } catch (e: Exception) {
                                            toast = "Озвучка не получилась: ${e.message}"
                                        } finally { voiceBusy = false }
                                    }
                                },
                                onPreview = { text, voice, rate, pitch ->
                                    voiceBusy = true
                                    scope.launch {
                                        try {
                                            val (f, _) = Voiceovers.synthesize(context, text, voice, rate, pitch)
                                            voicePreview.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(f)))
                                            voicePreview.prepare(); voicePreview.play()
                                        } catch (e: Exception) {
                                            toast = "Не удалось прослушать: ${e.message}"
                                        } finally { voiceBusy = false }
                                    }
                                },
                                voices = voices,
                                busy = voiceBusy,
                                onDone = { closePanel() }
                            )
                        }
                    }
                    animPanel == "subs" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        SubtitlesPanel(
                            state = subsState,
                            model = subsModel,
                            onModelChange = { subsModel = it },
                            onRecognize = { recognizeSubs() },
                            onApply = { lines ->
                                texts = texts + Subtitles.toTextLayers(lines) { TextLayers.nextId() }
                                toast = "Субтитры добавлены: ${lines.size}"
                                subsState = SubtitlesUiState.Ready
                                // Сразу список: можно проверить и поправить текст.
                                openSubtitleEditor(null)
                            },
                            onDone = { closePanel() },
                            existing = texts.count { it.subtitle },
                            onEdit = { openSubtitleEditor(null) },
                            lang = subsLang,
                            onLang = { subsLang = it },
                            toEnglish = subsToEnglish,
                            onToEnglish = { subsToEnglish = it },
                        )
                    }
                    animPanel == "subsEdit" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        SubtitleEditor(
                            texts = texts,
                            positionMs = position,
                            focusId = subsEditFocus,
                            onChange = { texts = it },
                            onSeek = { ms -> player.pause(); seekGlobal(ms) },
                            onDone = { closePanel() },
                        )
                    }
                    animPanel == "format" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        FormatPanel(current = format, onChange = { format = it }, onDone = { closePanel() })
                    }
                    animPanel == "enhance" -> PanelHost(scroll = true, onClose = { enhanceCompare = false; closePanel() }) {
                        EnhancePanel(
                            strength = enhance, onStrength = { enhance = it }, onCompare = { enhanceCompare = it },
                            onClose = { enhanceCompare = false; closePanel() },
                        )
                    }
                    animPanel == "looks" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        val c0 = remember { list.getOrNull(Track.indexAt(list, position)) }
                        val frame = rememberClipFrame(c0?.uri, c0?.let { (it.startMs + it.endMs) / 2 } ?: 0L)
                        LooksPanel(state = look, frame = frame, onChange = { look = it }, onDone = { closePanel() })
                    }
                    animPanel == "motion" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        MotionCreatePanel(
                            atMs = position, projectMs = totalRaw, aspect = format.aspect,
                            onCreate = { l, summary ->
                                motion = motion + l
                                animPanel = null
                                selectedMotion = l.id
                                seekGlobal(l.startMs)
                                toast = summary
                            },
                            onDone = { closePanel() },
                        )
                    }
                    selectedMotion != null && motion.any { it.id == selectedMotion } -> PanelHost(scroll = true, onClose = { selectedMotion = null }) {
                        val l = motion.first { it.id == selectedMotion }
                        MotionEditPanel(
                            layer = l, projectMs = totalRaw,
                            onChange = { n -> motion = motion.map { if (it.id == n.id) Motion.clamp(n, totalRaw) else it } },
                            onDuplicate = { motion = Motion.duplicate(motion, l.id, totalRaw) },
                            onDelete = { motion = motion.filterNot { it.id == l.id }; selectedMotion = null; toast = "Анимация удалена" },
                            onDone = { selectedMotion = null },
                        )
                    }
                    selectedAdjust != null && adjustLayers.any { it.id == selectedAdjust } -> PanelHost(scroll = true, onClose = { selectedAdjust = null }) {
                        val l = adjustLayers.first { it.id == selectedAdjust }
                        val c0 = remember(l.id) { list.getOrNull(Track.indexAt(list, l.atMs)) }
                        val frame = rememberClipFrame(c0?.uri, c0?.let { (it.startMs + it.endMs) / 2 } ?: 0L)
                        AdjustLayerPanel(
                            layer = l, projectMs = totalRaw,
                            onChange = { n -> adjustLayers = AdjustLayers.update(adjustLayers, n) },
                            onDuplicate = { adjustLayers = AdjustLayers.duplicate(adjustLayers, l.id, totalRaw) },
                            onDelete = { adjustLayers = AdjustLayers.delete(adjustLayers, l.id); selectedAdjust = null; toast = "Слой удалён" },
                            onDone = { selectedAdjust = null },
                        ) {
                            LooksPanel(
                                state = l.look, frame = frame,
                                onChange = { st -> adjustLayers = AdjustLayers.update(adjustLayers, l.copy(look = st)) },
                                onDone = { selectedAdjust = null },
                            )
                        }
                    }
                    animPanel == "broll" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        BrollPanel(phrase = brollPhrase, onInsert = { f, v -> insertBroll(f, v.aspect) }, onDone = { closePanel() })
                    }
                    animPanel == "clean" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        CleanCutPanel(
                            busy = aiProgress != null,
                            result = cleanResult,
                            canRevert = cleanBackup != null,
                            lang = subsLang,
                            onLang = { subsLang = it },
                            onRun = { p, f -> runCleanCut(p, f) },
                            onRevert = { revertCleanCut() },
                            onDone = { closePanel() },
                        )
                    }
                    animPanel == "auto" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        AutoEditPanel(
                            hasMusic = music != null,
                            analyzing = autoProgress,
                            onPickMusic = { pickAudio.launch(arrayOf("audio/*")) },
                            onRun = { pace, tr -> runAutoEdit(pace, tr) },
                            onDone = { closePanel() }
                        )
                    }
                    animPanel == "layerKeys" && layerOpen != null -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        val l = layerOpen
                        KeyframePanel(
                            keys = l.keyframes,
                            clipLengthMs = l.lengthMs,
                            playheadMs = (position - l.atMs).coerceIn(0L, l.lengthMs),
                            onKeysChange = { k ->
                                // Первый ключ ставим с текущим положением слоя, а не «по центру».
                                val fixed = if (l.keyframes.isEmpty() && k.size == 1 && k[0].t.isIdentity) listOf(k[0].copy(t = l.transform)) else k
                                overlays = overlays.map { if (it.id == l.id) it.copy(keyframes = fixed) else it }
                            },
                            onSeek = { ms -> player.pause(); seekGlobal(l.atMs + ms) },
                            onDone = { closePanel() },
                            beatsMs = beats.filter { it >= l.atMs && it <= l.atMs + l.lengthMs }.map { it - l.atMs },
                            snapMs = markers.map { it.ms - l.atMs }.filter { it in 0..l.lengthMs },
                        )
                    }
                    layerOpen != null && animPanel == null -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        val l = layerOpen
                        LayerPanel(
                            layer = l,
                            onChange = { n -> overlays = overlays.map { if (it.id == n.id) n else it } },
                            onKeyframes = { player.pause(); animPanel = "layerKeys" },
                            onSplit = { Layers.split(overlays, l.id, position)?.let { overlays = it } ?: run { toast = "Поставьте плейхед внутрь слоя, не у края" } },
                            onDuplicate = { Layers.duplicate(overlays, l.id, totalRaw)?.let { overlays = it } ?: run { toast = "Нет места для копии" } },
                            onDelete = { overlays = Layers.delete(overlays, l.id); selectedLayer = null; toast = "Слой удалён" },
                            onDone = { closePanel() },
                            onFollowFace = { layerFollowFace(l) },
                        )
                    }
                    animPanel == "tr" && trCut in 0 until list.lastIndex -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        val i = trCut
                        // Живые превью: последний кадр уходящего клипа и первый — входящего.
                        val fa = rememberClipFrame(list[i].uri, (list[i].endMs - 300).coerceAtLeast(list[i].startMs))
                        val fb = rememberClipFrame(list[i + 1].uri, list[i + 1].startMs + 300)
                        TransitionPanel(
                            frameA = fa, frameB = fb,
                            current = list[i].transitionOut,
                            maxMs = minOf(list[i].lengthMs, list[i + 1].lengthMs),
                            onChange = { t -> replaceClip(i, list[i].copy(transitionOut = t)) },
                            onApplyToAll = { t ->
                                clips = list.mapIndexed { j, c -> if (j < list.lastIndex) c.copy(transitionOut = t) else c }
                                toast = if (t == null) "Переходы убраны" else "${t.type.title} — на всех стыках"
                            },
                            onDone = { closePanel() }
                        )
                    }
                    selText != null -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        Column {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            VcButton("◉ Текст следует за лицом", primary = false) { textFollowFace(selText) }
                        }
                        TextPanel(
                            layer = selText,
                            projectMs = totalRaw,
                            onChange = { l -> texts = texts.map { if (it.id == l.id) TextLayers.clamp(l, totalRaw) else it } },
                            onDelete = { texts = texts.filterNot { it.id == selText.id }; selectedText = null; toast = "Текст удалён" },
                            onDone = { selectedText = null },
                            positionMs = position
                        )
                        }
                    }
                    sel != null && animPanel == "keys" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        KeyframePanel(
                            keys = sel.keyframes,
                            clipLengthMs = sel.lengthMs,
                            playheadMs = (position - starts[selected]).coerceIn(0L, sel.lengthMs),
                            onKeysChange = { k -> replaceClip(selected, sel.copy(keyframes = k)) },
                            onSeek = { ms -> player.pause(); seekGlobal(starts[selected] + ms) },
                            // Биты и метки во времени клипа: линии на графике и прилипание ключей.
                            beatsMs = beats.filter { it >= starts[selected] && it <= starts[selected] + sel.lengthMs }.map { it - starts[selected] },
                            snapMs = markers.map { it.ms - starts[selected] }.filter { it in 0..sel.lengthMs },
                            speedEditor = {
                                SpeedCurveEditor(
                                    clip = sel,
                                    beatsInClip = beats.filter { it >= starts[selected] && it < starts[selected + 1] }.map { sel.srcOffsetAt(it - starts[selected]) },
                                    onChange = { curve -> clips = list.toMutableList().also { it[selected] = sel.copy(speed = curve) } },
                                )
                            },
                            onDone = {
                                animBefore?.let { if (it != list) { undoStack.add(it); redoStack.clear() } }
                                animBefore = null; animPanel = null
                            }
                        )
                    }
                    animPanel == "grade" -> PanelHost(scroll = false, onClose = { closePanel() }) {
                        GradePanel(
                            grade = grade,
                            onChange = { grade = it },
                            bypass = gradeBypass,
                            onBypassChange = { gradeBypass = it },
                            onDone = { animPanel = null; gradeBypass = false },
                            scopes = { ScopesView(scopeFrame, scopeLut, scopeMode, { scopeMode = it }) },
                        )
                    }
                    sel != null && animPanel == "shake" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        ShakePanel(
                            shake = sel.shake,
                            hasBeats = beats.isNotEmpty(),
                            onChange = { sh -> replaceClip(selected, sel.copy(shake = sh)) },
                            onDone = {
                                toast = sel.shake?.let { "Тряска: ${it.name}" } ?: "Без тряски"
                                closePanel()
                            }
                        )
                    }
                    sel != null && animPanel == "fx" -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        // Кадр из середины клипа — на нём плитки показывают, что делает каждый эффект.
                        val fxFrame = rememberClipFrame(sel.uri, (sel.startMs + sel.endMs) / 2)
                        EffectsPanel(
                            frame = fxFrame,
                            effects = sel.effects,
                            clipLengthMs = sel.lengthMs,
                            playheadMs = (position - starts[selected]).coerceIn(0L, sel.lengthMs),
                            shakeName = sel.shake?.takeUnless { it.isOff }?.name,
                            onOpenShake = { shakeFromFx = true; animPanel = "shake" },
                            speedLabel = sel.speed?.name,
                            onSlowTo = { v -> replaceClip(selected, sel.copy(speed = v?.let { SpeedCurve.constant(it) })) },
                            onChange = { fx ->
                                // «Плавное замедление» на клипе обычной скорости ничего бы не делало — сразу замедляем до 0.5×.
                                val addedSlowmo = fx.any { it.type == FxType.SMOOTH_SLOWMO && it.enabled } &&
                                    sel.effects.none { it.type == FxType.SMOOTH_SLOWMO && it.enabled }
                                if (addedSlowmo && sel.speed == null) {
                                    replaceClip(selected, sel.copy(effects = fx, speed = SpeedCurve.constant(0.5f)))
                                    toast = "Клип замедлен до 0.5× — плавность дорисуется в готовом видео"
                                } else replaceClip(selected, sel.copy(effects = fx))
                            },
                            onSeek = { ms -> player.pause(); seekGlobal(starts[selected] + ms) },
                            onDone = { closePanel() },
                            // Биты во времени клипа: «На бит» и «Ключи на биты».
                            beatsMs = beats.filter { it >= starts[selected] && it <= starts[selected] + sel.lengthMs }.map { it - starts[selected] },
                            onApplyPreset = { p ->
                                val inClip = beats.filter { it >= starts[selected] && it <= starts[selected] + sel.lengthMs }.map { it - starts[selected] }
                                replaceClip(selected, com.vibecut.app.model.EffectPresets.apply(p, sel, inClip))
                                toast = "Пресет «${p.name}»" + if (p.onBeats && inClip.isEmpty()) " — добавьте музыку, чтобы он срабатывал на биты" else ""
                            },
                            makePreset = { name -> com.vibecut.app.model.EffectPresets.fromClip(name, sel).also { toast = "Сохранено: ${it.name}" } },
                        )
                    }
                    sel != null && speedBefore != null -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        SpeedPanel(
                            clip = sel,
                            beatsInClip = beats.filter { it >= starts[selected] && it < starts[selected + 1] }
                                .map { sel.srcOffsetAt(it - starts[selected]) },
                            onChange = { curve ->
                                clips = list.toMutableList().also { it[selected] = sel.copy(speed = curve) }
                            },
                            onDone = {
                                speedBefore?.let { if (it != list) { undoStack.add(it); redoStack.clear() } }
                                speedBefore = null
                                toast = sel.speed?.let { "Скорость: ${it.name}" } ?: "Обычная скорость"
                            },
                            onCancel = {
                                speedBefore?.let { clips = it }
                                speedBefore = null
                            }
                        )
                    }
                    sel != null && trimming -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        TrimPanel(
                            clip = sel,
                            onDone = { s, e ->
                                commit(Track.trim(list, selected, s, e))
                                trimming = false
                                toast = "Обрезано: ${fmtPrecise(e - s)}"
                            },
                            onCancel = { trimming = false }
                        )
                    }
                    selected == SEL_MUSIC && m != null -> PanelHost(scroll = true, onClose = { closePanel() }) {
                        MusicPanel(
                            music = m,
                            beatsInProject = beats.size,
                            clipVolume = clipVolume,
                            onMusic = { music = it },
                            onClipVolume = { clipVolume = it },
                            onCut = { every ->
                                val (next, cuts) = Track.splitAtBeats(list, beats, every)
                                if (cuts == 0) toast = "Биты слишком близко к краям клипов — резать нечего"
                                else {
                                    commit(next)
                                    toast = "Нарезано по битам: +$cuts разрезов"
                                }
                            },
                            onReplace = { pickAudio.launch(arrayOf("audio/*")) },
                            playheadMusicMs = position + m.startMs,
                            onReanalyze = { reanalyzeMusic() },
                            onStem = { mode -> setStem(mode) },
                            onBeatsToMarkers = {
                                markers = Markers.fromBeats(markers, beats)
                                toast = "Маркеров: ${markers.size} — каждый можно сдвинуть или удалить"
                            },
                            onDelete = { music = null; selected = -1; toast = "Музыка убрана" },
                            onBack = { selected = -1 }
                        )
                    }
                }
                }
            }
            }
        }

        BoxPart {
        if (fullscreen) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().systemBarsPadding()
                    .background(Color.Black.copy(alpha = .45f)).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${fmtMs(position)} / ${fmtMs(totalRaw)}", color = VC.OnDark, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(VC.Lime).clickable {
                        if (player.isPlaying) player.pause() else { if (position >= total - 50) seekGlobal(0); player.play() }
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Пауза" else "Воспроизвести", tint = VC.Ink, modifier = Modifier.size(28.dp))
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    IconButton(onClick = { fullscreen = false }, Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.FullscreenExit, "Выйти из полного экрана", tint = VC.OnDark)
                    }
                }
            }
        }

        aiProgress?.let { (what, p) ->
            Box(Modifier.fillMaxWidth().systemBarsPadding().padding(top = 56.dp, start = 16.dp, end = 16.dp), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.clip(RoundedCornerShape(14.dp)).background(VC.Card).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text("$what… ${(p * 100).toInt()}%", color = VC.Fg, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { p }, color = VC.LimeFg, trackColor = VC.Line, modifier = Modifier.width(220.dp))
                    Spacer(Modifier.height(6.dp))
                    Text("Отмена", color = VC.Mute, fontSize = 13.sp, modifier = Modifier.clickable { confirmStopAi = true }.padding(vertical = 6.dp))
                }
            }
        }

        toast?.let {
            Box(Modifier.fillMaxWidth().systemBarsPadding().padding(top = 60.dp), contentAlignment = Alignment.TopCenter) {
                Text(
                    it, color = VC.Fg, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(VC.Card).padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }

        analyzing?.let { p ->
            BlockingCard {
                Text("Ищем биты", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("${(p * 100).toInt()}%", color = VC.LimeFg, fontFamily = FontFamily.Monospace, fontSize = 36.sp, fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(progress = { p }, color = VC.Aud, trackColor = VC.Line, modifier = Modifier.width(220.dp))
                Text("Анализ на телефоне, без интернета", color = VC.Mute, fontSize = 12.sp)
            }
        }

        if (showExportSheet) {
            BackHandler { showExportSheet = false }
            // Слоумо нейросетью — самая долгая часть экспорта: предупреждаем заранее.
            val rife = list.any { c -> c.effects.any { it.enabled && it.type == FxType.SMOOTH_SLOWMO && it.valueAt("ai", 0L) >= 0.5f } }
            ExportSheet(
                format = format,
                durationMs = list.sumOf { it.lengthMs },
                aiNote = if (rife) "В проекте слоумо нейросетью — экспорт займёт дольше обычного." else null,
                onExport = { exportWith(it) },
                onDismiss = { showExportSheet = false }
            )
        }

        if (askWatermark) {
            WatermarkDialog(
                adReady = adReady,
                onPro = { askWatermark = false; onOpenPro() },
                onWatchAd = {
                    askWatermark = false
                    onShowAd { rewarded ->
                        if (rewarded) { toast = "Спасибо! Экспорт без водяного знака"; runExport(watermark = false) }
                        else toast = "Реклама не досмотрена — водяной знак останется"
                    }
                },
                onKeepWatermark = { askWatermark = false; runExport(watermark = true) },
                onDismiss = { askWatermark = false }
            )
        }

        if (showDiagnostics) {
            Box(Modifier.fillMaxSize().background(VC.Bg)) {
                DiagnosticsScreen(firstClipUri = list.firstOrNull()?.uri, onBack = { showDiagnostics = false })
            }
        }

        exportState?.let { st ->
            ExportOverlay(
                state = st,
                hasMusic = music != null,
                hasWatermark = exportWatermark,
                summary = exportSettings.summary,
                onCancel = { confirmStopExport = true },
                onClose = { exportState = null }
            )
            // Жест «назад» во время экспорта раньше закрывал редактор вместе с рендером — теперь спрашиваем.
            BackHandler(enabled = st is Exporter.State.Running) { confirmStopExport = true }
        }
        if (confirmStopExport && exportState is Exporter.State.Running) {
            StopConfirm(
                title = "Остановить экспорт?",
                text = "Видео не сохранится, экспорт придётся начать заново. Чтобы заняться другим, просто сверните приложение — экспорт продолжится.",
                onKeep = { confirmStopExport = false },
                onStop = {
                    confirmStopExport = false
                    exporter.cancel()
                    exportState = null
                    BgWork.end(context, "export")
                },
            )
        }
        if (reframeFor >= 0) {
            ReframePick(
                onPick = { z -> val i = reframeFor; reframeFor = -1; autoReframe(i, z) },
                onDismiss = { reframeFor = -1 },
            )
        }
        if (confirmStopAi && aiProgress != null) {
            StopConfirm(
                title = "Остановить нейросеть?",
                text = "Эффект по человеку или глубине не заработает, пока нейросеть не досчитает до конца.",
                onKeep = { confirmStopAi = false },
                onStop = {
                    confirmStopAi = false
                    aiJob?.cancel(); aiProgress = null; toast = "Остановлено"
                },
            )
        }
        }
    }
}

/** Таймлайн в едином масштабе: клипы, музыка с волной и битами, плейхед. */
@Composable
private fun Timeline(
    clips: List<Clip>,
    starts: List<Long>,
    music: Music?,
    beats: List<Long>,
    /** Позиция проекта; читается только там, где нужна, — таймлайн не перестраивается каждый кадр. */
    positionMs: () -> Long,
    playing: Boolean,
    selected: Int,
    onClipTap: (Int) -> Unit,
    /** Тап по ромбику ключа: время проекта, мс. */
    onKeyTap: (Long) -> Unit,
    /** Стык с открытой панелью перехода (индекс левого клипа) или -1. */
    selectedCut: Int,
    /** Нажали на кнопку стыка между клипами i и i+1. */
    onCutTap: (Int) -> Unit,
    /** Можно ли тянуть края выбранного клипа. */
    trimEnabled: Boolean,
    /** Новые границы клипа в исходнике (мс), когда палец отпустил край. */
    onTrim: (index: Int, startMs: Long, endMs: Long) -> Unit,
    onMusicTap: () -> Unit,
    texts: List<TextLayer>,
    selectedText: Long?,
    onTextTap: (Long) -> Unit,
    motion: List<com.vibecut.app.model.MotionLayer>,
    selectedMotion: Long?,
    onMotionTap: (Long) -> Unit,
    adjustLayers: List<AdjustLayer>,
    selectedAdjust: Long?,
    adjustTitle: (AdjustLayer) -> String,
    onAdjustTap: (Long) -> Unit,
    layers: List<OverlayClip>,
    selectedLayer: Long?,
    onLayerTap: (Long) -> Unit,
    /** Конец перетаскивания слоя: новое время и на сколько дорожек вниз сдвинул палец. */
    onLayerMove: (id: Long, atMs: Long, rowDelta: Int) -> Unit,
    onLayerTrim: (id: Long, startMs: Long, endMs: Long) -> Unit,
    markers: List<Marker>,
    selectedMarker: Long?,
    onMarkerSelect: (Long?) -> Unit,
    onMarkerMove: (Long, Long) -> Unit,
    /** Прилипание к маркерам, битам и краям — для слоёв. */
    snap: (Long) -> Long,
    /** Перемотка пальцем по таймлайну: начало, новая позиция проекта, конец. */
    scrubStart: () -> Unit,
    scrub: (Long) -> Unit,
    scrubEnd: (Long) -> Unit,
) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val total = Track.total(clips)
    // Обработчики жестов живут дольше одной перерисовки — берём свежие колбэки.
    val clipTap by rememberUpdatedState(onClipTap)
    val keyTap by rememberUpdatedState(onKeyTap)
    val trim by rememberUpdatedState(onTrim)
    // Масштаб двумя пальцами, как в CapCut: развести — клипы шире, свести — уже.
    var zoom by remember { mutableFloatStateOf(1f) }
    val dpPerMs = DP_PER_MS * zoom
    BoxWithConstraints(
        Modifier.fillMaxWidth().pointerInput(Unit) {
            // Ловим в проходе Initial и только когда пальцев два: один палец остаётся прокрутке,
            // тапам по клипам и ручкам обрезки.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                do {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    if (ev.changes.count { it.pressed } >= 2) {
                        val z = ev.calculateZoom()
                        if (z != 1f) zoom = (zoom * z).coerceIn(0.15f, 8f)
                        ev.changes.forEach { it.consume() }
                    }
                } while (ev.changes.any { it.pressed })
            }
        }
    ) {
        val pxPerMs = with(density) { dpPerMs.toPx() }
        // Как в CapCut: плейхед стоит по центру экрана, под ним едет таймлайн. Слева и справа поля
        // в полэкрана, поэтому прокрутка = позиция × масштаб: начало и конец тоже встают под плейхед.
        val dragged by scroll.interactionSource.collectIsDraggedAsState()
        var userScroll by remember { mutableStateOf(false) }
        LaunchedEffect(dragged, scroll.isScrollInProgress) {
            if (dragged && !userScroll) { userScroll = true; scrubStart() }
            // Палец отпущен и докрутка закончилась — конец перемотки.
            if (!dragged && !scroll.isScrollInProgress && userScroll) {
                userScroll = false
                scrubEnd((scroll.value / pxPerMs).toLong().coerceIn(0L, total))
            }
        }
        // Пока таймлайн тянут пальцем — перематываем превью под плейхед.
        LaunchedEffect(userScroll, pxPerMs) {
            if (!userScroll) return@LaunchedEffect
            snapshotFlow { scroll.value }.collect { v -> scrub((v / pxPerMs).toLong().coerceIn(0L, total)) }
        }
        // В остальное время таймлайн следует за плеером (воспроизведение, ползунок, смена масштаба).
        LaunchedEffect(pxPerMs, userScroll) {
            if (!userScroll) snapshotFlow { positionMs() }.collect { scroll.scrollTo((it * pxPerMs).toInt()) }
        }
        Box(Modifier.horizontalScroll(scroll).padding(horizontal = maxWidth / 2)) {
            val width = dpPerMs * total.toFloat() + 60.dp
            Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Флажки маркеров над шкалой: нажать — выбрать (там же удалить), удержать и тянуть — сдвинуть.
                if (markers.isNotEmpty()) MarkerFlags(markers, dpPerMs, width, selectedMarker, onMarkerSelect, onMarkerMove)
                // Шкала времени: крупные деления с подписью, между ними мелкие. Шаг зависит от масштаба.
                val rulerText = rememberTextMeasurer()
                Canvas(Modifier.width(width).height(18.dp)) {
                    val minGap = 56.dp.toPx()
                    val step = RULER_STEPS.firstOrNull { it * pxPerMs >= minGap } ?: RULER_STEPS.last()
                    val minor = step / (if (step == 250L || step == 15000L) 5 else if (step % 5000L == 0L || step == 500L) 5 else 4)
                    val style = TextStyle(color = VC.Mute, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    var t = 0L
                    while (t <= total + step) {
                        val x = t * pxPerMs
                        if (t % step == 0L) {
                            drawLine(VC.Mute, Offset(x, size.height - 7.dp.toPx()), Offset(x, size.height), 1.dp.toPx())
                            val label = if (step < 1000L) "%.1fс".format(t / 1000f) else "%d:%02d".format(t / 60000, t / 1000 % 60)
                            // Подпись только если помещается: у края холста ширина для текста была бы
                            // отрицательной, и Compose падал (IllegalArgumentException: maxWidth < minWidth).
                            if (x + 40.dp.toPx() < size.width) drawText(rulerText, tr(label), Offset(x + 2.dp.toPx(), 0f), style)
                        } else {
                            drawLine(VC.Line, Offset(x, size.height - 3.dp.toPx()), Offset(x, size.height), 1.dp.toPx())
                        }
                        t += minor.coerceAtLeast(1L)
                    }
                }
                // Метки битов над клипами
                Canvas(Modifier.width(width).height(8.dp)) {
                    beats.forEach { b ->
                        drawCircle(VC.Aud, radius = 2.5.dp.toPx(), center = Offset(b * pxPerMs, size.height / 2))
                    }
                }
                // Слои над основной дорожкой: верхняя дорожка — сверху, как в настольных редакторах.
                for (r in (Layers.rowCount(layers) - 1) downTo 0) {
                    LayerTrackRow(
                        layers = Layers.row(layers, r), dpPerMs = dpPerMs, totalMs = total, selectedId = selectedLayer,
                        onSelect = onLayerTap, onMove = onLayerMove, onTrim = onLayerTrim, snap = snap
                    )
                }
                // Видео. У выбранного клипа края тянутся пальцем: внутрь — короче, наружу — длиннее,
                // пока не кончится исходное видео (как в CapCut).
                // Подсветка клипа под плейхедом меняется, только когда плейхед переходит на другой клип.
                val activeIdx by remember(starts) {
                    derivedStateOf { val p = positionMs(); starts.indices.firstOrNull { it + 1 < starts.size && p >= starts[it] && p < starts[it + 1] } ?: -1 }
                }
                Row(Modifier.height(52.dp)) {
                    clips.forEachIndexed { i, c ->
                        val active = activeIdx == i
                        val isSel = selected == i
                        // Черновик краёв на время перетаскивания: дорожку меняем один раз, когда палец отпущен.
                        var draft by remember(c.id, c.startMs, c.endMs) { mutableStateOf(c.startMs to c.endMs) }
                        val shown = if (draft == (c.startMs to c.endMs)) c else c.copy(startMs = draft.first, endMs = draft.second)
                        // Сколько мс исходника приходится на мс таймлайна (с учётом кривой скорости).
                        val srcPerOut = c.sourceLengthMs.toFloat() / c.lengthMs.coerceAtLeast(1L)
                        Box(Modifier.width(dpPerMs * shown.lengthMs.toFloat()).fillMaxHeight().padding(end = 2.dp)) {
                            // Кадры-миниатюры клипа, как в настольных редакторах.
                            Filmstrip(
                                c.uri, shown.startMs, shown.endMs, dpPerMs * shown.lengthMs.toFloat() - 2.dp, 52.dp,
                                Modifier.clip(RoundedCornerShape(9.dp))
                            )
                            Box(
                                Modifier.fillMaxSize()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(VC.Lime.copy(alpha = if (active) .22f else .08f))
                                    .then(
                                        if (isSel) Modifier.border(2.dp, VC.Fg, RoundedCornerShape(9.dp))
                                        else Modifier.border(1.5.dp, VC.Lime.copy(alpha = if (active) .9f else .5f), RoundedCornerShape(9.dp))
                                    )
                                    .pointerInput(c, starts[i]) {
                                        detectTapGestures { p ->
                                            // Тап рядом с ромбиком — к ключу, иначе выбор клипа.
                                            val k = c.keyframes.minByOrNull { abs(it.timeMs * pxPerMs - p.x) }
                                            if (k != null && abs(k.timeMs * pxPerMs - p.x) < 18.dp.toPx()) keyTap(starts[i] + k.timeMs)
                                            else clipTap(i)
                                        }
                                    }
                                    .padding(6.dp)
                            ) {
                                Text(
                                    "${i + 1} · ${fmtPrecise(shown.lengthMs)}" + (c.speed?.let { " · ${it.name}" } ?: "") +
                                        (c.shake?.takeUnless { it.isOff }?.let { " · тряска" } ?: ""), color = VC.OnDark, fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Clip,
                                    // Подложка, чтобы подпись читалась поверх кадров.
                                    modifier = Modifier.background(Color.Black.copy(alpha = .55f), RoundedCornerShape(5.dp)).padding(horizontal = 4.dp)
                                )
                            }
                            // Ромбики ключевых кадров внизу клипа — видно, где движение.
                            if (c.keyframes.isNotEmpty()) {
                                Canvas(Modifier.fillMaxSize()) {
                                    val r = 5.dp.toPx()
                                    val y = size.height - r - 4.dp.toPx()
                                    c.keyframes.forEach { k ->
                                        val x = (k.timeMs * pxPerMs).coerceIn(r, size.width - r)
                                        val d = Path().apply {
                                            moveTo(x, y - r); lineTo(x + r, y); lineTo(x, y + r); lineTo(x - r, y); close()
                                        }
                                        drawPath(d, VC.Ink)
                                        drawPath(d, Color.White, style = Stroke(1.dp.toPx()))
                                    }
                                }
                            }
                            if (isSel && trimEnabled) {
                                for (left in listOf(true, false)) {
                                    Box(
                                        Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                                            .width(28.dp).fillMaxHeight()
                                            .pointerInput(c, left) {
                                                var base = draft
                                                var dx = 0f
                                                detectHorizontalDragGestures(
                                                    onDragStart = { base = draft; dx = 0f },
                                                    onDragEnd = { if (draft != (c.startMs to c.endMs)) trim(i, draft.first, draft.second) },
                                                    onDragCancel = { draft = c.startMs to c.endMs },
                                                ) { ch, d ->
                                                    ch.consume()
                                                    dx += d
                                                    val dSrc = (dx / pxPerMs * srcPerOut).toLong()
                                                    draft = if (left) (base.first + dSrc).coerceIn(0L, base.second - Clip.MIN_MS) to base.second
                                                    else base.first to (base.second + dSrc).coerceIn(base.first + Clip.MIN_MS, c.sourceMs)
                                                }
                                            },
                                        contentAlignment = if (left) Alignment.CenterStart else Alignment.CenterEnd
                                    ) {
                                        Box(
                                            Modifier.width(12.dp).fillMaxHeight()
                                                .clip(RoundedCornerShape(if (left) 9.dp else 0.dp, if (left) 0.dp else 9.dp, if (left) 0.dp else 9.dp, if (left) 9.dp else 0.dp))
                                                .background(VC.Fg),
                                            contentAlignment = Alignment.Center
                                        ) { Box(Modifier.width(2.dp).height(16.dp).background(VC.Ink)) }
                                    }
                                }
                            }
                        }
                        // Кнопка стыка: переход между этим клипом и следующим. Ширина 0 — клипы не сдвигаются,
                        // кружок висит ровно на стыке поверх обоих клипов.
                        if (i < clips.lastIndex) {
                            val tr = c.transitionOut
                            val on = selectedCut == i
                            Box(Modifier.width(0.dp).fillMaxHeight().zIndex(2f), contentAlignment = Alignment.Center) {
                                Box(
                                    Modifier.offset(x = (-1).dp).requiredSize(40.dp).clip(CircleShape).clickable { onCutTap(i) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        Modifier.size(26.dp).clip(CircleShape)
                                            .background(if (tr != null || on) VC.Lime else VC.Panel)
                                            .border(1.5.dp, if (on) VC.Fg else if (tr != null) VC.Lime else VC.Mute, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.SwapHoriz, if (tr != null) "Переход: ${tr.type.title}" else "Добавить переход",
                                            tint = if (tr != null || on) VC.Ink else VC.Fg, modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // Музыка
                if (music == null) {
                    Row(
                        Modifier.height(36.dp).clip(RoundedCornerShape(9.dp)).background(VC.Card)
                            .border(1.dp, VC.Aud.copy(alpha = .6f), RoundedCornerShape(9.dp))
                            .clickable { onMusicTap() }.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Add, null, tint = VC.Aud, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Добавить музыку", color = VC.Fg, fontSize = 12.sp)
                    }
                } else {
                    val len = music.lengthIn(total)
                    val isSel = selected == SEL_MUSIC
                    Box(
                        Modifier.width(dpPerMs * len.toFloat()).height(36.dp).clip(RoundedCornerShape(9.dp))
                            .background(VC.Aud)
                            .then(if (isSel) Modifier.border(2.dp, VC.Fg, RoundedCornerShape(9.dp)) else Modifier)
                            .clickable { onMusicTap() }
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val env = music.envelope
                            val step = BeatAnalyzer.ENVELOPE_STEP_MS
                            val bar = 2.dp.toPx()
                            var x = 0f
                            while (x < size.width) {
                                val ms = music.startMs + (x / pxPerMs).toLong()
                                val v = env.getOrElse((ms / step).toInt()) { 0f }
                                val h = (size.height * .8f * v).coerceAtLeast(1f)
                                drawRect(
                                    Color.White.copy(alpha = .45f),
                                    topLeft = Offset(x, (size.height - h) / 2),
                                    size = Size(bar, h)
                                )
                                x += bar * 1.6f
                            }
                            beats.forEach { b ->
                                drawRect(Color.White, topLeft = Offset(b * pxPerMs, size.height - 4.dp.toPx()), size = Size(2.dp.toPx(), 4.dp.toPx()))
                            }
                        }
                        Row(Modifier.padding(horizontal = 8.dp).align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.MusicNote, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(music.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (texts.isNotEmpty()) {
                    TextTrackRow(texts, selectedText, dpPerMs, total, onTextTap)
                }
                if (motion.isNotEmpty()) {
                    MotionTrackRow(motion, selectedMotion, dpPerMs, total, onMotionTap)
                }
                // Корректирующие слои цвета — над видео, как Adjustment Layer в AE.
                if (adjustLayers.isNotEmpty()) {
                    AdjustTrackRow(adjustLayers, selectedAdjust, dpPerMs, total, adjustTitle, onAdjustTap)
                }
            }
            // Линии маркеров через все дорожки — видно, что под меткой на каждом слое.
            if (markers.isNotEmpty()) MarkerLines(markers, dpPerMs, Modifier.matchParentSize())
        }
        // Плейхед неподвижен по центру — двигается таймлайн.
        Box(
            Modifier.align(Alignment.TopCenter).width(2.dp)
                .height((if (texts.isEmpty()) 134.dp else 168.dp) + (if (motion.isEmpty()) 0.dp else 34.dp) + 46.dp * Layers.rowCount(layers) + (if (markers.isEmpty()) 0.dp else 34.dp)).background(VC.Lime)
        )
    }
}

/** Панель поверх таймлайна и инструментов; scroll — если у панели нет своей прокрутки. */
@Composable
private fun BoxScope.PanelHost(scroll: Boolean, onClose: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.matchParentSize().background(VC.Panel)) {
        // Крестик у каждой панели: выйти можно всегда, даже если «Готово» уехало за край.
        Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(Modifier.padding(start = 44.dp).width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(VC.Line))
            }
            Box(Modifier.width(52.dp).height(30.dp).clickable { onClose() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Закрыть", tint = VC.Fg, modifier = Modifier.size(20.dp))
            }
        }
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
        ) { content() }
    }
}

@Composable
private fun MusicPanel(
    music: Music,
    beatsInProject: Int,
    clipVolume: Float,
    onMusic: (Music) -> Unit,
    onClipVolume: (Float) -> Unit,
    onCut: (Int) -> Unit,
    onReplace: () -> Unit,
    playheadMusicMs: Long,
    onReanalyze: () -> Unit,
    onBeatsToMarkers: () -> Unit,
    onStem: (StemMode) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = SliderDefaults.colors(thumbColor = VC.LimeFg, activeTrackColor = VC.LimeFg, inactiveTrackColor = VC.Line)
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.GraphicEq, null, tint = VC.Aud)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(music.name, color = VC.Fg, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${music.bpm.toInt()} BPM · битов в проекте: $beatsInProject",
                    color = VC.Mute, fontSize = 12.sp, fontFamily = FontFamily.Monospace
                )
            }
            IconButton(onClick = onBack) { Icon(Icons.Rounded.Check, "Готово", tint = VC.LimeFg) }
        }
        // Автобит песни: режим меток, ручные метки, пересчёт.
        BeatPanel(music, playheadMusicMs, onMusic, onReanalyze, onBeatsToMarkers)
        // Нейросеть разделяет трек: убрать голос или оставить только его.
        if (Stems.isModelReady(LocalContext.current)) {
            Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StemMode.entries.forEach { mode -> VcChip(mode.title, music.stem == mode) { onStem(mode) } }
            }
        }
        LabeledSlider("Громкость музыки", "${(music.volume * 100).toInt()}%", music.volume, 0f..1f, colors) {
            onMusic(music.copy(volume = it))
        }
        LabeledSlider("Звук клипов", "${(clipVolume * 100).toInt()}%", clipVolume, 0f..1f, colors, onClipVolume)
        val maxStart = (music.durationMs - 1000).coerceAtLeast(0L).toFloat()
        if (maxStart > 0f) {
            LabeledSlider("Начало трека", fmtPrecise(music.startMs), music.startMs.toFloat(), 0f..maxStart, colors) {
                onMusic(music.copy(startMs = it.toLong()))
            }
        }
        Text("Нарезать видео по битам", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            listOf(1 to "Каждый бит", 2 to "Каждые 2", 4 to "Каждые 4").forEach { (n, label) ->
                Box(
                    Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                        .border(1.dp, VC.Aud.copy(alpha = .5f), RoundedCornerShape(12.dp)).clickable { onCut(n) },
                    contentAlignment = Alignment.Center
                ) { Text(label, color = VC.Fg, fontSize = 12.sp) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallAction(Icons.Rounded.SwapHoriz, "Заменить", VC.Fg, Modifier.weight(1f), onReplace)
            SmallAction(Icons.Rounded.Delete, "Убрать", Color(0xFFFF5C5C), Modifier.weight(1f), onDelete)
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: String,
    v: Float,
    range: ClosedFloatingPointRange<Float>,
    colors: androidx.compose.material3.SliderColors,
    onChange: (Float) -> Unit,
) {
    Column {
        Row {
            Text(label, color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(value, color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        Slider(value = v, onValueChange = onChange, valueRange = range, colors = colors, modifier = Modifier.height(30.dp))
    }
}

@Composable
private fun SmallAction(icon: ImageVector, label: String, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card).clickable { onClick() },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = tint, fontSize = 13.sp)
    }
}

@Composable
private fun SpeedPanel(
    clip: Clip,
    beatsInClip: List<Long>,
    onChange: (SpeedCurve?) -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Скорость", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(
                "${fmtPrecise(clip.sourceLengthMs)} → ${fmtPrecise(clip.lengthMs)}",
                color = VC.Mute, fontFamily = FontFamily.Monospace, fontSize = 12.sp
            )
        }
        // Тот же редактор, что в графике ключей («Скорость клипа»).
        SpeedCurveEditor(clip, beatsInClip, onChange)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card).clickable { onCancel() },
                contentAlignment = Alignment.Center
            ) { Text("Отмена", color = VC.Fg) }
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Lime).clickable { onDone() },
                contentAlignment = Alignment.Center
            ) { Text("Готово", color = VC.Ink, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, accent: Color = VC.Lime, onClick: () -> Unit) {
    Box(
        Modifier.height(34.dp).clip(RoundedCornerShape(50))
            .background(if (on) accent else VC.Card)
            .border(1.dp, if (on) accent else VC.Line, RoundedCornerShape(50))
            .clickable { onClick() }.padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (on) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun TrimPanel(clip: Clip, onDone: (Long, Long) -> Unit, onCancel: () -> Unit) {
    val src = clip.sourceMs.toFloat()
    var range by remember(clip.id) { mutableStateOf(clip.startMs.toFloat()..clip.endMs.toFloat()) }
    Column(Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Обрезка клипа", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(
                "${fmtPrecise(range.start.toLong())} – ${fmtPrecise(range.endInclusive.toLong())}",
                color = VC.Mute, fontFamily = FontFamily.Monospace, fontSize = 12.sp
            )
        }
        RangeSlider(
            value = range,
            onValueChange = { r -> if (r.endInclusive - r.start >= Clip.MIN_MS) range = r },
            valueRange = 0f..src,
            colors = SliderDefaults.colors(thumbColor = VC.LimeFg, activeTrackColor = VC.LimeFg, inactiveTrackColor = VC.Line)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card).clickable { onCancel() },
                contentAlignment = Alignment.Center
            ) { Text("Отмена", color = VC.Fg) }
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Lime)
                    .clickable { onDone(range.start.toLong(), range.endInclusive.toLong()) },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Check, null, tint = VC.Ink, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Готово · ${fmtPrecise((range.endInclusive - range.start).toLong())}", color = VC.Ink, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun BlockingCard(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0xE60E0F0C))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(32.dp).clip(RoundedCornerShape(24.dp)).background(VC.Panel).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) { content() }
    }
}

@Composable
private fun ExportOverlay(state: Exporter.State, hasMusic: Boolean, hasWatermark: Boolean, summary: String, onCancel: () -> Unit, onClose: () -> Unit) {
    BlockingCard {
        when (state) {
            is Exporter.State.Running -> {
                Text("Экспорт видео", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("${state.percent}%", color = VC.LimeFg, fontFamily = FontFamily.Monospace, fontSize = 36.sp, fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(progress = { state.percent / 100f }, color = VC.LimeFg, trackColor = VC.Line, modifier = Modifier.width(220.dp))
                Text(
                    summary + (if (hasMusic) " · с музыкой" else "") + (if (hasWatermark) " · с водяным знаком" else " · без водяного знака"),
                    color = VC.Mute, fontSize = 12.sp, textAlign = TextAlign.Center
                )
                OverlayButton("Отменить", VC.Card, VC.Fg, onCancel)
            }
            is Exporter.State.Done -> {
                Box(Modifier.size(72.dp).clip(CircleShape).background(VC.Lime), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Check, null, tint = VC.Ink, modifier = Modifier.size(40.dp))
                }
                Text("Видео сохранено", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text(state.savedTo, color = VC.Mute, fontSize = 13.sp, textAlign = TextAlign.Center)
                OverlayButton("Готово", VC.Lime, VC.Ink, onClose)
            }
            is Exporter.State.Failed -> {
                Text("Не получилось", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text(state.message, color = VC.Mute, fontSize = 13.sp, textAlign = TextAlign.Center)
                OverlayButton("Закрыть", VC.Card, VC.Fg, onClose)
            }
        }
    }
}

@Composable
private fun OverlayButton(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        Modifier.width(200.dp).height(48.dp).clip(RoundedCornerShape(16.dp)).background(bg).clickable { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(label, color = fg, fontWeight = FontWeight.Bold) }
}

@Composable
private fun Tool(
    icon: ImageVector,
    label: String,
    tint: Color = VC.Fg,
    dim: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier.width(72.dp).clip(RoundedCornerShape(12.dp)).clickable { onClick() }.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        val c = if (dim) tint.copy(alpha = .4f) else tint
        Icon(icon, label, tint = c)
        Text(label, color = c, fontSize = 11.sp, maxLines = 1)
    }
}

/** Что нужно эффектам превью: дорожка на момент последней перерисовки экрана. */
private class PreviewFx(val clips: List<Clip>, val starts: List<Long>, val beats: List<Long>)

/** Значения эффекта типа t для кадра превью с временем us (вызывается на GL-потоке). */
private fun previewFx(st: PreviewFx, hint: Int, t: FxType, us: Long): FxFrame? {
    // В превью время кадра — от начала ИСХОДНОГО файла (проверено на эмуляторе: начало куска 4652 мс +
    // позиция 869 мс = кадр 5.52 с). Ищем клип, в чей кусок попадает кадр; при повторах — ближайший к играющему.
    val srcMs = us / 1000
    var best = -1
    for (i in st.clips.indices) {
        val c = st.clips[i]
        if (c.effects.none { it.type == t && it.enabled }) continue
        if (srcMs < c.startMs - 40 || srcMs > c.endMs + 40) continue
        if (best < 0 || kotlin.math.abs(i - hint) < kotlin.math.abs(best - hint)) best = i
    }
    if (best < 0) return null
    val c = st.clips[best]
    val e = c.effects.first { it.type == t && it.enabled }
    val clipMs = c.outOffsetAt((srcMs - c.startMs).coerceIn(0L, c.sourceLengthMs))
    return fxFrameAt(e, c, clipMs, st.starts.getOrElse(best) { 0L }, st.beats)
}

/** Клип, эффект, время исходника и выходное время клипа для кадра превью us (GL-поток) — как в previewFx. */
private fun previewPick(st: PreviewFx, hint: Int, t: FxType, us: Long): PickedFx? {
    val srcMs = us / 1000
    var best = -1
    for (i in st.clips.indices) {
        val c = st.clips[i]
        if (c.effects.none { it.type == t && it.enabled }) continue
        if (srcMs < c.startMs - 40 || srcMs > c.endMs + 40) continue
        if (best < 0 || kotlin.math.abs(i - hint) < kotlin.math.abs(best - hint)) best = i
    }
    if (best < 0) return null
    val c = st.clips[best]
    val e = c.effects.first { it.type == t && it.enabled }
    return PickedFx(c, e, srcMs, c.outOffsetAt((srcMs - c.startMs).coerceIn(0L, c.sourceLengthMs)), st.starts.getOrElse(best) { 0L })
}

private data class PickedFx(val clip: Clip, val effect: ClipEffect, val srcMs: Long, val clipMs: Long, val startMs: Long)

/** Пропорции кадра исходника (ширина/высота) с учётом поворота из метаданных. */
private fun videoAspectOf(context: android.content.Context, uri: android.net.Uri): Float {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(context, uri)
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: 16f
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: 9f
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rot % 180 != 0) h / w else w / h
    } catch (e: Exception) {
        16f / 9f
    } finally {
        r.release()
    }
}

/** Текст «за человеком» для кадра превью us (GL-поток): клип по времени исходника, маска, время проекта и движение. */
private fun previewTextBehind(
    ctx: android.content.Context, st: PreviewFx, hint: Int, us: Long, texts: List<com.vibecut.app.model.TextLayer>,
): com.vibecut.app.export.TextBehindFrame? {
    if (texts.isEmpty()) return null
    val srcMs = us / 1000
    var best = -1
    for (i in st.clips.indices) {
        val c = st.clips[i]
        if (srcMs < c.startMs - 40 || srcMs > c.endMs + 40) continue
        if (best < 0 || kotlin.math.abs(i - hint) < kotlin.math.abs(best - hint)) best = i
    }
    if (best < 0) return null
    val c = st.clips[best]
    val clipMs = c.outOffsetAt((srcMs - c.startMs).coerceIn(0L, c.sourceLengthMs))
    val start = st.starts.getOrElse(best) { 0L }
    return com.vibecut.app.export.TextBehindFrame(
        PersonMasks.maskAt(ctx, c, srcMs), texts, start + clipMs,
        c.transformAt(clipMs, start, st.beats) + Transitions.frame(st.clips, best, clipMs).move,
    )
}

/** Переход для кадра превью с временем us (GL-поток). */
/** Движение и плитка для кадра превью us (GL-поток): клип по времени исходника, как в previewFx. */
private fun previewTile(st: PreviewFx, hint: Int, us: Long): com.vibecut.app.export.TileFrame? {
    val srcMs = us / 1000
    var best = -1
    for (i in st.clips.indices) {
        val c = st.clips[i]
        if (srcMs < c.startMs - 40 || srcMs > c.endMs + 40) continue
        if (best < 0 || kotlin.math.abs(i - hint) < kotlin.math.abs(best - hint)) best = i
    }
    if (best < 0) return null
    val c = st.clips[best]
    val clipMs = c.outOffsetAt((srcMs - c.startMs).coerceIn(0L, c.sourceLengthMs))
    val start = st.starts.getOrElse(best) { 0L }
    val t = c.transformAt(clipMs, start, st.beats) + Transitions.frame(st.clips, best, clipMs).move
    return com.vibecut.app.export.tileOf(c.effects, clipMs, t)
}

private fun previewTr(st: PreviewFx, hint: Int, us: Long): TrFrame? {
    val srcMs = us / 1000
    var best = -1
    for (i in st.clips.indices) {
        val c = st.clips[i]
        if (c.transitionOut == null && st.clips.getOrNull(i - 1)?.transitionOut == null) continue
        if (srcMs < c.startMs - 40 || srcMs > c.endMs + 40) continue
        if (best < 0 || kotlin.math.abs(i - hint) < kotlin.math.abs(best - hint)) best = i
    }
    if (best < 0) return null
    val c = st.clips[best]
    val clipMs = c.outOffsetAt((srcMs - c.startMs).coerceIn(0L, c.sourceLengthMs))
    return Transitions.frame(st.clips, best, clipMs).takeUnless { it.shaderIdle }
}

/** Кусок экрана отдельным методом (не inline), чтобы EditorScreen не выходил за лимит компилятора ART. */
@Composable
private fun ColumnScope.ColPart(content: @Composable ColumnScope.() -> Unit) = content()

@Composable
private fun BoxScope.BoxPart(content: @Composable BoxScope.() -> Unit) = content()

/** Маленький отдельный кусок экрана: чтение позиции внутри перестраивает только его. */
@Composable
private fun Part(content: @Composable () -> Unit) = content()

/** Всё, что меняет «Чистый монтаж», — для кнопки «Вернуть как было». */
private class CleanBackup(
    val clips: List<Clip>,
    val texts: List<com.vibecut.app.model.TextLayer>,
    val overlays: List<com.vibecut.app.model.OverlayClip>,
    val markers: List<com.vibecut.app.model.Marker>,
    val voiceovers: List<com.vibecut.app.audio.Voiceover>,
)

private const val EDITOR_PREFS = "editor_layout"

/** Высота низа редактора (доля экрана): 0,34 по умолчанию. */
private fun loadBottomFrac(context: android.content.Context): Float =
    context.getSharedPreferences(EDITOR_PREFS, android.content.Context.MODE_PRIVATE).getFloat("bottom", 0.34f).coerceIn(0.2f, 0.6f)

private fun saveBottomFrac(context: android.content.Context, v: Float) {
    context.getSharedPreferences(EDITOR_PREFS, android.content.Context.MODE_PRIVATE).edit().putFloat("bottom", v).apply()
}
