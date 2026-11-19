package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.audio.Subtitles

/**
 * Панель «Чистый монтаж»: вырезать паузы и заминки из клипов с речью одним нажатием.
 * [result] — итог последнего прогона (показывается вместе с кнопкой «Вернуть как было»).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CleanCutPanel(
    busy: Boolean,
    result: String?,
    canRevert: Boolean,
    lang: Subtitles.Lang,
    onLang: (Subtitles.Lang) -> Unit,
    onRun: (pauses: Boolean, fillers: Boolean) -> Unit,
    onRevert: () -> Unit,
    onDone: () -> Unit,
) {
    var pauses by remember { mutableStateOf(true) }
    var fillers by remember { mutableStateOf(true) }
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VcPanelHeader("Чистый монтаж", onDone)
        VcHint("Для видео, где говорят в камеру: нейросеть находит тишину и заминки и вырезает их. Тексты, слои и маркеры сдвигаются вместе с видео.")
        TxtSwitch("Вырезать паузы", pauses) { pauses = it }
        TxtSwitch("Вырезать «э-э», «м-м»", fillers) { fillers = it }
        if (fillers) {
            Text("Язык речи", color = VC.Mute, fontSize = 12.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Subtitles.Lang.entries.forEach { l -> VcChip(l.title, l == lang) { onLang(l) } }
            }
        }
        VcButton(
            if (busy) "Ищу паузы и заминки…" else "Вырезать",
            Modifier.fillMaxWidth().height(48.dp),
            enabled = !busy && (pauses || fillers),
        ) { onRun(pauses, fillers) }
        VcHint("Клипы с кривой скорости или ключами движения не режутся — их время поехало бы.")
        result?.let { Text(it, color = VC.Lime, fontSize = 13.sp, lineHeight = 18.sp) }
        if (canRevert) VcButton("Вернуть как было", Modifier.fillMaxWidth(), primary = false, onClick = onRevert)
    }
}
