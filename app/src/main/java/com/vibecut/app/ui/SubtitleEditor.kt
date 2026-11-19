package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.audio.SubtitleTranslate
import com.vibecut.app.model.AutoEmoji
import com.vibecut.app.model.KaraokeMode
import com.vibecut.app.model.TextAnim
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Оранжевый — «проверьте слово»: Whisper в нём не уверен. */
private val Unsure = Color(0xFFFFA43A)

/**
 * Редактор субтитров: все фразы списком (нажал — перемотка и правка, ✕ — удалить), общий стиль на все
 * субтитры сразу (караоке, плашка на слове, автоэмодзи…) и перевод на другой язык. Обычные тексты не трогает.
 * Вертикальную прокрутку даёт родитель. [focusId] — фраза, по которой нажали на таймлайне: она сразу открыта.
 */
@Composable
fun SubtitleEditor(
    texts: List<TextLayer>,
    positionMs: Long,
    focusId: Long?,
    onChange: (List<TextLayer>) -> Unit,
    onSeek: (Long) -> Unit,
    onDone: () -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    val subs = texts.filter { it.subtitle }.sortedBy { it.startMs }
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VcPanelHeader("Субтитры · ${subs.size}", onDone)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VcChip("Текст", tab == 0) { tab = 0 }
            VcChip("Стиль", tab == 1) { tab = 1 }
            VcChip("Перевод", tab == 2) { tab = 2 }
        }
        if (subs.isEmpty()) {
            VcHint("Субтитров пока нет: распознайте речь в «Автосубтитрах»")
            return@Column
        }
        when (tab) {
            0 -> SubList(texts, subs, positionMs, focusId, onChange, onSeek)
            1 -> SubStyle(texts, subs.first(), onChange)
            else -> SubTranslate(texts, onChange)
        }
    }
}

@Composable
private fun SubList(
    texts: List<TextLayer>, subs: List<TextLayer>, positionMs: Long, focusId: Long?,
    onChange: (List<TextLayer>) -> Unit, onSeek: (Long) -> Unit,
) {
    var editing by remember { mutableStateOf(focusId) }
    // Окно правки: над клавиатурой, поэтому видно, что печатаешь. Открывается сразу, если нажали фразу на таймлайне.
    var dialogFor by remember { mutableStateOf(focusId) }
    var confirmClear by remember { mutableStateOf(false) }
    val unsureCount = subs.count { it.unsure.isNotEmpty() }
    VcHint("Нажмите на фразу, чтобы исправить текст. Время видео перемотается к ней.")
    if (unsureCount > 0) {
        Text(
            "Оранжевым — слова, в которых нейросеть не уверена ($unsureCount фраз): проверьте их",
            color = Unsure, fontSize = 12.sp, lineHeight = 16.sp,
        )
    }
    subs.forEach { l ->
        val playing = positionMs >= l.startMs && positionMs < l.endMs
        val isEditing = editing == l.id
        val shape = RoundedCornerShape(12.dp)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape)
                .background(if (isEditing) VC.Card else Color.Transparent)
                .border(1.dp, if (playing) VC.Lime else VC.Line, shape)
                .clickable { editing = l.id; dialogFor = l.id; onSeek(seekPoint(l)) }
                .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                timeLabel(l.startMs), color = if (playing) VC.Lime else VC.Mute, fontSize = 12.sp,
                fontFamily = FontFamily.Monospace, modifier = Modifier.width(52.dp),
            )
            Text(
                phraseText(l, if (isEditing) VC.Lime else VC.Fg), fontSize = 14.sp,
                modifier = Modifier.weight(1f), maxLines = 2,
            )
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(50))
                    .clickable(onClickLabel = "Удалить фразу") {
                        onChange(texts.filterNot { it.id == l.id })
                        if (editing == l.id) editing = null
                    },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Close, "Удалить фразу", tint = VC.Mute, modifier = Modifier.size(18.dp)) }
        }
    }
    subs.firstOrNull { it.id == dialogFor }?.let { l ->
        TextEditDialog(
            title = "Фраза · ${timeLabel(l.startMs)}",
            text = l.text,
            onChange = { v -> onChange(texts.map { if (it.id == l.id) TextLayers.withText(it, v) else it }) },
            onDone = { dialogFor = null },
        )
    }
    // Удаление всех — в два нажатия, чтобы не стереть случайно.
    VcButton(
        if (confirmClear) "Точно удалить все ${subs.size}?" else "Удалить все субтитры",
        Modifier.fillMaxWidth(), primary = false,
    ) {
        if (confirmClear) onChange(texts.filterNot { it.subtitle }) else confirmClear = true
    }
}

/** Текст фразы для списка: сомнительные слова — оранжевым с подчёркиванием, эмодзи — в конце. */
private fun phraseText(l: TextLayer, base: Color) = buildAnnotatedString {
    val ranges = TextLayers.wordRanges(l.text)
    var pos = 0
    ranges.forEachIndexed { i, r ->
        withStyle(SpanStyle(color = base)) { append(l.text.substring(pos, r.first)) }
        val style = if (i in l.unsure) SpanStyle(color = Unsure, textDecoration = TextDecoration.Underline) else SpanStyle(color = base)
        withStyle(style) { append(l.text.substring(r.first, r.last + 1)) }
        pos = r.last + 1
    }
    withStyle(SpanStyle(color = base)) { append(l.text.substring(pos)) }
    if (l.emoji.isNotEmpty()) append(" " + l.emoji)
}

/** Стиль первого субтитра — образец; любое изменение сразу ложится на все субтитры. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubStyle(texts: List<TextLayer>, sample: TextLayer, onChange: (List<TextLayer>) -> Unit) {
    val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
    fun set(style: TextLayer) = onChange(TextLayers.applySubtitleStyle(texts, style))
    val base = TextLayers.subtitle(0, "", 0, 0)

    VcSectionTitle("Готовые стили")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VcChip("Шортс", false) { set(base) }
        VcChip("Караоке", false) { set(base.copy(karaoke = KaraokeMode.COLOR, accentColor = 0xFFB6FF3C.toInt(), animIn = TextAnim.NONE)) }
        VcChip("Плашка на слове", false) {
            set(base.copy(karaoke = KaraokeMode.BOX, accentColor = 0xFFB6FF3C.toInt(), animIn = TextAnim.NONE, uppercase = true, size = 0.66f))
        }
        VcChip("КАПС на плашке", false) {
            set(base.copy(uppercase = true, boxEnabled = true, boxOpacity = 0.55f, outline = false, size = 0.7f))
        }
        VcChip("Жёлтый", false) { set(base.copy(colorArgb = 0xFFFFE600.toInt(), accentColor = 0xFFFFFFFF.toInt())) }
        VcChip("Неон", false) {
            set(base.copy(glow = true, glowColor = 0xFFB6FF3C.toInt(), glowRadius = 0.35f, outline = false, colorArgb = 0xFFFFFFFF.toInt()))
        }
    }

    VcSectionTitle("Звучащее слово")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VcChip("Не выделять", sample.karaoke == KaraokeMode.NONE) { set(sample.copy(karaoke = KaraokeMode.NONE)) }
        VcChip("Цветом", sample.karaoke == KaraokeMode.COLOR) { set(sample.copy(karaoke = KaraokeMode.COLOR)) }
        VcChip("Плашкой", sample.karaoke == KaraokeMode.BOX) { set(sample.copy(karaoke = KaraokeMode.BOX)) }
    }
    VcHint(
        if (sample.karaoke == KaraokeMode.NONE) "Без караоке: цветом выделено одно главное слово фразы"
        else "Слово подсвечивается в тот момент, когда его произносят"
    )
    val emojiOn = texts.any { it.subtitle && it.emoji.isNotEmpty() }
    TxtSwitch("Автоэмодзи", emojiOn) { onChange(AutoEmoji.apply(texts, it)) }

    TxtSlider("Размер", "${(sample.size * 100).roundToInt()}%", sample.size * 100f, 35f..130f, colors) { set(sample.copy(size = it / 100f)) }
    TxtSlider("Высота на экране", "${(-sample.y * 100).roundToInt()}%", -sample.y * 100f, -45f..45f, colors) { set(sample.copy(y = -it / 100f)) }
    TxtSwitch("ВСЕ ЗАГЛАВНЫЕ", sample.uppercase) { set(sample.copy(uppercase = it)) }
    TxtSwitch("Плашка за текстом", sample.boxEnabled) { set(sample.copy(boxEnabled = it, boxOpacity = if (it) 0.55f else sample.boxOpacity)) }
    TxtSwitch("Обводка", sample.outline) { set(sample.copy(outline = it)) }
    TxtSwitch("Свечение", sample.glow) { set(sample.copy(glow = it)) }
    TxtSwitch("Выскок при появлении", sample.animIn == TextAnim.POP) { set(sample.copy(animIn = if (it) TextAnim.POP else TextAnim.NONE)) }
    Text("Цвет текста", color = VC.Mute, fontSize = 12.sp)
    TxtColorPicker(sample.colorArgb) { set(sample.copy(colorArgb = it)) }
    Text("Цвет выделения", color = VC.Mute, fontSize = 12.sp)
    TxtColorPicker(sample.accentColor) { set(sample.copy(accentColor = it, glowColor = if (sample.glow) it else sample.glowColor)) }
    Text("Шрифт", color = VC.Mute, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    TxtFontGrid(sample.fontId) { set(sample.copy(fontId = it)) }
}

/** Перевод всех субтитров (ML Kit на телефоне). Оригинал можно вернуть, пока панель открыта. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubTranslate(texts: List<TextLayer>, onChange: (List<TextLayer>) -> Unit) {
    val scope = rememberCoroutineScope()
    var from by remember { mutableStateOf("ru") }
    var to by remember { mutableStateOf("en") }
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var backup by remember { mutableStateOf<List<TextLayer>?>(null) }

    VcHint("Перевод работает на телефоне. В первый раз скачается модель языка (~30 МБ), дальше — без интернета.")
    VcSectionTitle("С языка")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SubtitleTranslate.LANGS.forEach { (code, name) -> VcChip(name, from == code) { from = code } }
    }
    VcSectionTitle("На язык")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SubtitleTranslate.LANGS.forEach { (code, name) -> VcChip(name, to == code) { to = code } }
    }
    val p = progress
    if (p != null) {
        Text("Перевожу… ${(p * 100).roundToInt()}%", color = VC.Fg, fontSize = 13.sp)
        LinearProgressIndicator(progress = { p }, color = VC.Lime, trackColor = VC.Line, modifier = Modifier.fillMaxWidth())
    } else {
        VcButton("Перевести субтитры", Modifier.fillMaxWidth(), enabled = from != to) {
            val before = texts
            val subs = before.filter { it.subtitle }
            error = null
            progress = 0f
            scope.launch {
                try {
                    val tr = SubtitleTranslate.translate(subs.map { it.text }, from, to) { progress = it }
                    val byId = subs.map { it.id }.zip(tr).toMap()
                    // Новый текст — старое главное слово и время слов к нему не подходят: караоке поделит время поровну.
                    onChange(before.map { l ->
                        byId[l.id]?.let { l.copy(text = it, accentFrom = -1, accentTo = -1, wordTimes = emptyList(), unsure = emptyList()) } ?: l
                    })
                    backup = before
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = "Не получилось перевести: ${e.message ?: "нет интернета для скачивания модели?"}"
                } finally {
                    progress = null
                }
            }
        }
    }
    error?.let { Text(it, color = Color(0xFFFF5C5C), fontSize = 12.sp, lineHeight = 16.sp) }
    backup?.let { b ->
        VcButton("Вернуть оригинал", Modifier.fillMaxWidth(), primary = false) { onChange(b); backup = null }
    }
}

/** Куда перематывать: чуть после начала фразы — анимация появления уже закончилась, видно итоговый вид. */
internal fun seekPoint(l: TextLayer): Long = minOf(l.startMs + 250, (l.endMs - 1).coerceAtLeast(l.startMs))

private fun timeLabel(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d.%d".format(s / 60, s % 60, (ms % 1000) / 100)
}
