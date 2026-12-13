package com.vibecut.app.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.ai.Highlight
import com.vibecut.app.ai.HighlightMode
import com.vibecut.app.ai.Highlights
import com.vibecut.app.model.Project
import com.vibecut.app.model.ProjectStore
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import com.vibecut.app.util.BgWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class HlStage { SETUP, ANALYZING, RESULTS, CREATING }

/**
 * «Лучшие моменты»: выбор видео и режима, поиск моментов на телефоне, создание вертикальных роликов.
 * Первый созданный проект открывается через [onCreated], остальные лежат в «Моих проектах».
 */
@Composable
fun HighlightsScreen(
    onPickVideo: () -> Unit,
    videoUri: Uri?,
    onCreated: (Project) -> Unit,
    store: ProjectStore,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf(HlStage.SETUP) }
    var mode by remember { mutableStateOf(HighlightMode.PODCAST) }
    var lengthSec by remember { mutableStateOf(30) }
    var count by remember { mutableStateOf(5) }
    var query by remember { mutableStateOf("") }
    var lang by remember { mutableStateOf(com.vibecut.app.audio.Subtitles.Lang.RU) }
    // «Умный выбор»: нейросеть на телефоне. Скачивается один раз.
    var llmReady by remember { mutableStateOf(com.vibecut.app.ai.LocalLlm.isReady(context)) }
    var smart by remember { mutableStateOf(true) }
    // Облачный ИИ: есть ключ — включён сразу, скачивать ничего не нужно.
    var cloud by remember { mutableStateOf(com.vibecut.app.ai.CloudAi.hasKey) }
    // Наезды на акцентах: выключены по умолчанию — камера просто держит лицо.
    var zoom by remember { mutableStateOf(false) }
    // Скачивание идёт в фоне (BgWork) и не обрывается, если уйти с экрана: экран только показывает прогресс.
    val dl by com.vibecut.app.ai.LlmDownload.state.collectAsState()
    LaunchedEffect(dl.progress) { if (dl.progress == null) llmReady = com.vibecut.app.ai.LocalLlm.isReady(context) }
    val askNotif = rememberAskNotifications()
    // «Остановить?» вместо мгновенной отмены: случайное касание не должно обрывать долгую работу.
    var confirmStop by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var label by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<Highlight>>(emptyList()) }
    val selected = remember { mutableStateListOf<Boolean>() }
    var job by remember { mutableStateOf<Job?>(null) }

    BackHandler {
        when (stage) {
            HlStage.SETUP -> onBack()
            HlStage.RESULTS -> stage = HlStage.SETUP
            else -> confirmStop = true
        }
    }

    fun stopWork() {
        confirmStop = false
        job?.cancel()
        stage = if (stage == HlStage.CREATING && found.isNotEmpty()) HlStage.RESULTS else HlStage.SETUP
    }

    fun find() {
        val uri = videoUri ?: return
        error = null
        progress = 0f
        label = "Слушаю звук…"
        stage = HlStage.ANALYZING
        askNotif()
        // Служба переднего плана: свёрнутое приложение Android не выгрузит посреди анализа.
        BgWork.begin(context, "highlights", "Ищу лучшие моменты", BgWork.Kind.RENDER)
        job = scope.launch {
            var done: String? = null
            try {
                val res = Highlights.analyze(context, uri, mode, lengthSec * 1000L, count, query, lang, smart = smart && llmReady, cloud = cloud && com.vibecut.app.ai.CloudAi.hasKey) { p, text ->
                    progress = p; label = text
                    BgWork.progress("highlights", p)
                }
                if (res.isNotEmpty()) done = "Моменты найдены — откройте VibeCut"
                found = res
                selected.clear()
                res.forEach { selected.add(true) }
                if (res.isEmpty()) error = "Подходящих моментов не нашлось. Попробуйте другой режим или длину."
                stage = if (res.isEmpty()) HlStage.SETUP else HlStage.RESULTS
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Не удалось проанализировать видео"
                stage = HlStage.SETUP
            } finally {
                BgWork.end(context, "highlights", done)
            }
        }
    }

    fun create() {
        val uri = videoUri ?: return
        val picks = found.filterIndexed { i, _ -> selected.getOrNull(i) == true }
        if (picks.isEmpty()) return
        error = null
        progress = 0f
        stage = HlStage.CREATING
        BgWork.begin(context, "highlights", "Создаю ролики", BgWork.Kind.RENDER)
        job = scope.launch {
            var done: String? = null
            try {
                var first: Project? = null
                picks.forEachIndexed { i, h ->
                    label = "Создаю ролик ${i + 1} из ${picks.size}…"
                    progress = i.toFloat() / picks.size
                    BgWork.progress("highlights", progress)
                    val p = Highlights.buildProject(context, uri, h, mode, store, zoom = zoom)
                    if (first == null) first = p
                }
                progress = 1f
                done = "Ролики готовы — они в «Моих проектах»"
                first?.let(onCreated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Не удалось создать ролик"
                stage = HlStage.RESULTS
            } finally {
                BgWork.end(context, "highlights", done)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(VC.Bg).statusBarsPadding()) {
        // Шапка
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable {
                    when (stage) {
                        HlStage.SETUP -> onBack()
                        HlStage.RESULTS -> stage = HlStage.SETUP
                        else -> confirmStop = true
                    }
                },
                contentAlignment = Alignment.Center,
            ) { Text("←", color = VC.Fg, fontSize = 22.sp) }
            Text("Лучшие моменты", color = VC.Fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        when (stage) {
            HlStage.SETUP -> HlSetup(
                videoUri = videoUri, mode = mode, onMode = { mode = it },
                lengthSec = lengthSec, onLength = { lengthSec = it },
                count = count, onCount = { count = it },
                error = error, onPick = onPickVideo, onFind = ::find,
                query = query, onQuery = { query = it }, lang = lang, onLang = { lang = it },
                llm = {
                    if (com.vibecut.app.ai.CloudAi.hasKey) HlCloud(on = cloud, onToggle = { cloud = it })
                    HlSmart(
                        ready = llmReady, on = smart, progress = dl.progress, error = dl.error,
                        onToggle = { smart = it },
                        onDownload = { askNotif(); com.vibecut.app.ai.LlmDownload.start(context) },
                        onCancel = { com.vibecut.app.ai.LlmDownload.cancel() },
                        onDelete = { com.vibecut.app.ai.LocalLlm.delete(context); llmReady = false },
                    )
                    HlZoom(on = zoom, podcast = mode == HighlightMode.PODCAST, onToggle = { zoom = it })
                },
            )
            HlStage.ANALYZING, HlStage.CREATING -> Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(label, color = VC.Fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = VC.LimeFg, trackColor = VC.Line,
                )
                Spacer(Modifier.height(8.dp))
                Text("${(progress * 100).toInt()}%", color = VC.Mute, fontSize = 14.sp)
                Spacer(Modifier.height(24.dp))
                Text("Можно свернуть приложение — работа продолжится", color = VC.Mute, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                HlButton("Отмена", primary = false) { confirmStop = true }
            }
            HlStage.RESULTS -> Column(Modifier.fillMaxSize()) {
                error?.let { Text(it, color = VC.Fx, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(found) { i, h ->
                        HlMomentCard(
                            h = h, uri = videoUri, checked = selected.getOrNull(i) == true,
                            onToggle = { if (i < selected.size) selected[i] = !selected[i] },
                        )
                    }
                }
                val n = selected.count { it }
                Box(Modifier.fillMaxWidth().background(VC.Panel).padding(16.dp)) {
                    HlButton("Создать ролики ($n)", primary = true, enabled = n > 0, onClick = ::create)
                }
            }
        }
    }
    if (confirmStop && (stage == HlStage.ANALYZING || stage == HlStage.CREATING)) {
        StopConfirm(
            title = if (stage == HlStage.CREATING) "Остановить создание роликов?" else "Остановить поиск моментов?",
            text = if (stage == HlStage.CREATING) "Готовые ролики останутся в «Моих проектах»."
            else "Поиск придётся начать заново. Чтобы заняться другим, просто сверните приложение — поиск продолжится.",
            onKeep = { confirmStop = false },
            onStop = ::stopWork,
        )
    }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun HlSetup(
    videoUri: Uri?, mode: HighlightMode, onMode: (HighlightMode) -> Unit,
    lengthSec: Int, onLength: (Int) -> Unit, count: Int, onCount: (Int) -> Unit,
    error: String?, onPick: () -> Unit, onFind: () -> Unit,
    query: String = "", onQuery: (String) -> Unit = {},
    lang: com.vibecut.app.audio.Subtitles.Lang = com.vibecut.app.audio.Subtitles.Lang.RU,
    onLang: (com.vibecut.app.audio.Subtitles.Lang) -> Unit = {},
    llm: @Composable () -> Unit = {},
) {
    var editQuery by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        error?.let { Text(it, color = VC.Fx, fontSize = 14.sp) }

        HlSection("1. Видео")
        Row(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = 72.dp).clip(RoundedCornerShape(16.dp)).background(VC.Card)
                .border(1.dp, if (videoUri == null) VC.Lime else VC.Line, RoundedCornerShape(16.dp))
                .clickable(onClick = onPick).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (videoUri != null) HlThumb(videoUri, 1000L, Modifier.size(56.dp, 56.dp).clip(RoundedCornerShape(10.dp)))
            if (videoUri != null) Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (videoUri == null) "Выбрать видео" else "Видео выбрано", color = VC.Fg, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (videoUri == null) "Длинный подкаст, интервью, фильм или стрим" else "Нажмите, чтобы выбрать другое",
                    color = VC.Mute, fontSize = 13.sp,
                )
            }
        }

        HlSection("2. Что это за видео")
        HighlightMode.entries.forEach { m ->
            val on = m == mode
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(VC.Card)
                    .border(if (on) 2.dp else 1.dp, if (on) VC.Lime else VC.Line, RoundedCornerShape(16.dp))
                    .clickable { onMode(m) }.padding(16.dp),
            ) {
                Text(m.title, color = if (on) VC.LimeFg else VC.Fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (m == HighlightMode.PODCAST) "Ищу яркие фразы, вопросы и эмоции, вырезаю паузы, наезжаю на акценты, добавляю субтитры по словам"
                    else "Ищу самое динамичное: движение, громкие моменты и частые смены кадра, ставлю переходы",
                    color = VC.Mute, fontSize = 13.sp,
                )
            }
        }

        HlSection("3. Настройки")
        Text("Длина ролика", color = VC.Mute, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60).forEach { HlChoice("$it с", it == lengthSec, Modifier.weight(1f)) { onLength(it) } }
        }
        Text("Сколько роликов", color = VC.Mute, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(3, 5, 10).forEach { HlChoice("$it", it == count, Modifier.weight(1f)) { onCount(it) } }
        }

        if (mode == HighlightMode.PODCAST) {
            Text("Язык речи", color = VC.Mute, fontSize = 13.sp)
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                com.vibecut.app.audio.Subtitles.Lang.entries.forEach { l -> VcChip(l.title, l == lang) { onLang(l) } }
            }
            // «Что найти»: например «деньги и бизнес» — моменты, где об этом говорят, пойдут первыми.
            Text("Что найти (необязательно)", color = VC.Mute, fontSize = 13.sp)
            Column(
                Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                    .border(1.dp, VC.Line, RoundedCornerShape(12.dp)).clickable { editQuery = true }.padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    query.ifBlank { "Например: деньги, первый бизнес, ошибки" },
                    color = if (query.isBlank()) VC.Mute else VC.Fg, fontSize = 15.sp,
                )
            }
            if (editQuery) TextEditDialog("Что найти в видео", query, maxLen = 80, onChange = onQuery, onDone = { editQuery = false })
            llm()
        }

        Spacer(Modifier.height(4.dp))
        HlButton("Найти моменты", primary = true, enabled = videoUri != null, onClick = onFind)
        if (videoUri == null) Text("Сначала выберите видео", color = VC.Mute, fontSize = 13.sp)
    }
}

/**
 * «Умный выбор»: маленькая нейросеть прямо на телефоне читает расшифровку и выбирает законченные, интересные
 * моменты. Бесплатно и без интернета после скачивания (~630 МБ один раз).
 */
@Composable
private fun HlSmart(
    ready: Boolean, on: Boolean, progress: Float?, error: String?,
    onToggle: (Boolean) -> Unit, onDownload: () -> Unit, onCancel: () -> Unit, onDelete: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(VC.Card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Умный выбор моментов", color = VC.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Нейросеть на телефоне читает речь и выбирает законченные, интересные куски. Без интернета и бесплатно.", color = VC.Mute, fontSize = 12.sp, lineHeight = 15.sp)
            }
            if (ready) androidx.compose.material3.Switch(
                checked = on, onCheckedChange = onToggle,
                colors = androidx.compose.material3.SwitchDefaults.colors(checkedThumbColor = VC.Ink, checkedTrackColor = VC.Lime),
            )
        }
        when {
            progress != null -> {
                Text("Скачиваю нейросеть… ${(progress * 100).toInt()}%", color = VC.Fg, fontSize = 13.sp)
                androidx.compose.material3.LinearProgressIndicator(progress = { progress }, color = VC.LimeFg, trackColor = VC.Line, modifier = Modifier.fillMaxWidth())
                Text("Можно уйти с экрана или свернуть приложение — скачивание продолжится", color = VC.Mute, fontSize = 12.sp)
                HlButton("Остановить", primary = false, onClick = onCancel)
            }
            !ready -> HlButton("Скачать нейросеть · ${com.vibecut.app.ai.LocalLlm.DOWNLOAD_MB} МБ, один раз", primary = false, onClick = onDownload)
            else -> Text(
                "Нейросеть скачана. Удалить (${com.vibecut.app.ai.LocalLlm.DOWNLOAD_MB} МБ)",
                color = VC.Mute, fontSize = 12.sp, modifier = Modifier.clickable(onClick = onDelete).padding(vertical = 6.dp),
            )
        }
        error?.let { Text(it, color = VC.Fx, fontSize = 12.sp) }
    }
}

/** Облачный ИИ: сильнее нейросети на телефоне, но нужен интернет. Нет сети — поиск идёт без него. */
@Composable
private fun HlCloud(on: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(VC.Card)
            .border(1.dp, if (on) VC.Lime else VC.Line, RoundedCornerShape(14.dp))
            .clickable { onToggle(!on) }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Облачный ИИ", color = VC.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Читает расшифровку, выбирает самые сильные куски и придумывает названия. Нужен интернет; отправляется только текст речи, не видео.",
                color = VC.Mute, fontSize = 12.sp, lineHeight = 15.sp,
            )
        }
        androidx.compose.material3.Switch(
            checked = on, onCheckedChange = onToggle,
            colors = androidx.compose.material3.SwitchDefaults.colors(checkedThumbColor = VC.Ink, checkedTrackColor = VC.Lime),
        )
    }
}

/** Наезды: камера за лицом плюс приближение на сильных словах и громких местах. */
@Composable
private fun HlZoom(on: Boolean, podcast: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(VC.Card)
            .clickable { onToggle(!on) }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Наезды на акцентах", color = VC.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (podcast) "Камера держит лицо и приближается на сильных словах; на новой мысли — смена плана общий ↔ крупный"
                else "Камера держит лицо и приближается на громких моментах",
                color = VC.Mute, fontSize = 12.sp, lineHeight = 15.sp,
            )
        }
        androidx.compose.material3.Switch(
            checked = on, onCheckedChange = onToggle,
            colors = androidx.compose.material3.SwitchDefaults.colors(checkedThumbColor = VC.Ink, checkedTrackColor = VC.Lime),
        )
    }
}

@Composable
private fun HlSection(text: String) {
    Text(text, color = VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun HlChoice(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(12.dp))
            .background(if (on) VC.Lime else VC.Card)
            .border(BorderStroke(1.dp, if (on) VC.Lime else VC.Line), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) VC.Ink else VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun HlButton(text: String, primary: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(16.dp))
            .background(if (!primary) VC.Card else if (enabled) VC.Lime else VC.Line)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            color = if (!primary) VC.Fg else if (enabled) VC.Ink else VC.Mute,
        )
    }
}

@Composable
private fun HlMomentCard(h: Highlight, uri: Uri?, checked: Boolean, onToggle: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(VC.Card)
            .border(1.dp, if (checked) VC.Lime else VC.Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onToggle).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (uri != null) HlThumb(uri, h.startMs, Modifier.size(width = 72.dp, height = 96.dp).clip(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(h.title, color = VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text("${hlTime(h.startMs)} – ${hlTime(h.endMs)} · ${(h.endMs - h.startMs) / 1000} с", color = VC.Mute, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(VC.Line)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(h.score.coerceIn(0f, 1f)).background(VC.Lime))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("${(h.score * 100).toInt()}", color = VC.LimeFg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            Checkbox(
                checked = checked, onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(checkedColor = VC.Lime, checkmarkColor = VC.Ink, uncheckedColor = VC.Mute),
                modifier = Modifier.size(48.dp),
            )
        }
        if (h.reasons.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                h.reasons.forEach { r ->
                    Text(
                        r, color = VC.Fg, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(VC.Line).padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

/** Кадр видео в момент [ms]; пока грузится — тёмная плашка. */
@Composable
private fun HlThumb(uri: Uri, ms: Long, modifier: Modifier) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, uri, ms) {
        value = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let {
                    Bitmap.createScaledBitmap(it, 144, (144f * it.height / it.width).toInt().coerceAtLeast(1), true)
                }
            } catch (e: Exception) {
                null
            } finally {
                r.release()
            }
        }
    }
    Box(modifier.background(VC.Line)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

private fun hlTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
