package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.audio.Subtitles
import com.vibecut.app.audio.WhisperModel

/** Состояние панели «Автосубтитры». */
sealed interface SubtitlesUiState {
    object Ready : SubtitlesUiState
    data class Working(val p: Float) : SubtitlesUiState
    data class Result(val lines: List<Subtitles.SubLine>) : SubtitlesUiState
    data class Failed(val message: String) : SubtitlesUiState
}

private val SbRed = Color(0xFFFF5252)

/** Панель «Автосубтитры». Вертикальную прокрутку даёт родитель. */
@Composable
fun SubtitlesPanel(
    state: SubtitlesUiState,
    model: WhisperModel,
    onModelChange: (WhisperModel) -> Unit,
    onRecognize: () -> Unit,
    onApply: (List<Subtitles.SubLine>) -> Unit,
    onDone: () -> Unit,
    /** Сколько субтитров уже есть в проекте: тогда наверху кнопка «Править». */
    existing: Int = 0,
    onEdit: () -> Unit = {},
    lang: Subtitles.Lang = Subtitles.Lang.RU,
    onLang: (Subtitles.Lang) -> Unit = {},
    toEnglish: Boolean = false,
    onToEnglish: (Boolean) -> Unit = {},
) {
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        VcPanelHeader("Автосубтитры", onDone)
        if (existing > 0) VcButton("Править субтитры ($existing)", Modifier.fillMaxWidth(), onClick = onEdit)
        when (state) {
            SubtitlesUiState.Ready -> {
                SbHint("Речь распознаётся на телефоне, без интернета. На длинном видео это займёт время")
                VcSectionTitle("Язык речи")
                SbLangPicker(lang, onLang)
                TxtSwitch("Сразу перевести на английский", toEnglish, onToEnglish)
                SbModelPicker(model, onModelChange)
                SbButton("Распознать речь", onRecognize)
            }
            is SubtitlesUiState.Working -> SbProgress("Распознаём речь…", state.p)
            is SubtitlesUiState.Result -> SbResult(state.lines, onApply)
            is SubtitlesUiState.Failed -> {
                Text(state.message, color = SbRed, fontSize = 13.sp, lineHeight = 18.sp)
                SbModelPicker(model, onModelChange)
                SbButton("Повторить", onRecognize)
            }
        }
    }
}

@Composable
private fun SbHint(text: String) {
    Text(text, color = VC.Mute, fontSize = 12.sp, lineHeight = 17.sp)
}

private fun sbModelHint(m: WhisperModel) = when (m) {
    WhisperModel.FAST -> "для чистой речи, ~60 МБ"
    WhisperModel.ACCURATE -> "лучше с музыкой и шумом, ~190 МБ, дольше"
}

/** Язык речи: «Авто» — Whisper определит сам (надёжнее указать, если язык известен). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SbLangPicker(lang: Subtitles.Lang, onLang: (Subtitles.Lang) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Subtitles.Lang.entries.forEach { l -> VcChip(l.title, l == lang) { onLang(l) } }
    }
}

/** Выбор модели: две карточки, выбранная подсвечена лаймом. */
@Composable
private fun SbModelPicker(model: WhisperModel, onChange: (WhisperModel) -> Unit) {
    WhisperModel.values().forEach { m ->
        val sel = m == model
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp))
                .background(VC.Card).border(1.5.dp, if (sel) VC.Lime else VC.Line, RoundedCornerShape(12.dp))
                .clickable { onChange(m) }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(m.title, color = if (sel) VC.Lime else VC.Fg, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(sbModelHint(m), color = VC.Mute, fontSize = 12.sp, lineHeight = 16.sp)
            }
            if (sel) Text("✓", color = VC.Lime, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SbButton(title: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(VC.Lime)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(title, color = VC.Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
}

@Composable
private fun SbProgress(title: String, p: Float) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = VC.Fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text("${(p * 100).toInt().coerceIn(0, 100)}%", color = VC.Mute, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
    LinearProgressIndicator(
        progress = { p.coerceIn(0f, 1f) },
        color = VC.Lime, trackColor = VC.Line,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    )
}

@Composable
private fun SbResult(lines: List<Subtitles.SubLine>, onApply: (List<Subtitles.SubLine>) -> Unit) {
    // Правим копию: исходный результат не меняется, пока не нажата кнопка.
    val edited = remember(lines) { mutableStateListOf<Subtitles.SubLine>().apply { addAll(lines) } }

    if (edited.isEmpty()) {
        SbHint("Речь не найдена. Проверьте, что в клипах есть звук с голосом")
        return
    }
    SbHint("Найдено фраз: ${edited.size}. Исправьте текст или удалите лишнее")

    edited.forEachIndexed { i, line ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(VC.Card).padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${sbTime(line.startMs)}–${sbTime(line.endMs)}",
                color = VC.Mute, fontSize = 11.sp, fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = line.text,
                onValueChange = { edited[i] = line.copy(text = it) },
                textStyle = TextStyle(color = VC.Fg, fontSize = 14.sp),
                cursorBrush = SolidColor(VC.Lime),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 14.dp)
            )
            Box(
                Modifier.heightIn(min = 48.dp).width(48.dp).clickable { edited.removeAt(i) },
                contentAlignment = Alignment.Center
            ) { Text("✕", color = SbRed, fontSize = 16.sp) }
        }
    }

    SbButton("Добавить субтитры на видео") { onApply(edited.toList()) }
}

/** 75 300 мс → «1:15.3». */
private fun sbTime(ms: Long): String {
    val t = ms.coerceAtLeast(0L)
    return "%d:%02d.%d".format(t / 60_000, t / 1000 % 60, t % 1000 / 100)
}
