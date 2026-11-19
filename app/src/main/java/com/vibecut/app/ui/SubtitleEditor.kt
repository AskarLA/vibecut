package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.TextAnim
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers
import kotlin.math.roundToInt

/**
 * Редактор субтитров: все фразы списком (нажал — перемотка и правка текста, ✕ — удалить) и общий стиль
 * на все субтитры сразу. Обычные текстовые слои не трогает. Вертикальную прокрутку даёт родитель.
 * [focusId] — фраза, по которой нажали на таймлайне: она сразу открыта для правки.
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
            VcChip("Стиль для всех", tab == 1) { tab = 1 }
        }
        if (subs.isEmpty()) {
            VcHint("Субтитров пока нет: распознайте речь в «Автосубтитрах»")
            return@Column
        }
        if (tab == 0) SubList(texts, subs, positionMs, focusId, onChange, onSeek)
        else SubStyle(texts, subs.first(), onChange)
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
    VcHint("Нажмите на фразу, чтобы исправить текст. Время видео перемотается к ней.")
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
                l.text, color = if (isEditing) VC.Lime else VC.Fg, fontSize = 14.sp,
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

/** Стиль первого субтитра — образец; любое изменение сразу ложится на все субтитры. */
@Composable
private fun SubStyle(texts: List<TextLayer>, sample: TextLayer, onChange: (List<TextLayer>) -> Unit) {
    val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
    fun set(style: TextLayer) = onChange(TextLayers.applySubtitleStyle(texts, style))

    VcSectionTitle("Готовые стили")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VcChip("Шортс", false) { set(TextLayers.subtitle(0, "", 0, 0)) }
        VcChip("КАПС на плашке", false) {
            set(TextLayers.subtitle(0, "", 0, 0).copy(uppercase = true, boxEnabled = true, boxOpacity = 0.55f, outline = false, size = 0.7f))
        }
        VcChip("Жёлтый", false) {
            set(TextLayers.subtitle(0, "", 0, 0).copy(colorArgb = 0xFFFFE600.toInt(), accentColor = 0xFFFFFFFF.toInt()))
        }
    }
    TxtSlider("Размер", "${(sample.size * 100).roundToInt()}%", sample.size * 100f, 35f..130f, colors) { set(sample.copy(size = it / 100f)) }
    TxtSlider("Высота на экране", "${(-sample.y * 100).roundToInt()}%", -sample.y * 100f, -45f..45f, colors) { set(sample.copy(y = -it / 100f)) }
    TxtSwitch("ВСЕ ЗАГЛАВНЫЕ", sample.uppercase) { set(sample.copy(uppercase = it)) }
    TxtSwitch("Плашка за текстом", sample.boxEnabled) { set(sample.copy(boxEnabled = it, boxOpacity = if (it) 0.55f else sample.boxOpacity)) }
    TxtSwitch("Обводка", sample.outline) { set(sample.copy(outline = it)) }
    TxtSwitch("Выскок при появлении", sample.animIn == TextAnim.POP) { set(sample.copy(animIn = if (it) TextAnim.POP else TextAnim.NONE)) }
    Text("Цвет текста", color = VC.Mute, fontSize = 12.sp)
    TxtColorPicker(sample.colorArgb) { set(sample.copy(colorArgb = it)) }
    Text("Цвет выделенного слова", color = VC.Mute, fontSize = 12.sp)
    TxtColorPicker(sample.accentColor) { set(sample.copy(accentColor = it)) }
    Text("Шрифт", color = VC.Mute, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    TxtFontGrid(sample.fontId) { set(sample.copy(fontId = it)) }
}

/** Куда перематывать: чуть после начала фразы — анимация появления уже закончилась, видно итоговый вид. */
internal fun seekPoint(l: TextLayer): Long = minOf(l.startMs + 250, (l.endMs - 1).coerceAtLeast(l.startMs))

private fun timeLabel(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d.%d".format(s / 60, s % 60, (ms % 1000) / 100)
}
