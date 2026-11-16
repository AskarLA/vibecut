package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.AutoEdit

/** Панель «Автонарезка»: темп нарезки, переходы на сильных долях, запуск. */
@Composable
fun AutoEditPanel(
    hasMusic: Boolean,
    analyzing: Float?,
    onPickMusic: () -> Unit,
    onRun: (AutoEdit.Pace, Boolean) -> Unit,
    onDone: () -> Unit,
) {
    var pace by remember { mutableStateOf(AutoEdit.Pace.MEDIUM) }
    var withTr by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp)) {
        VcPanelHeader("Автонарезка", onDone)
        if (!hasMusic) {
            VcHint("Сначала нужна музыка: нарезка идёт по её битам", Modifier.padding(vertical = 8.dp))
            VcButton("Выбрать музыку", Modifier.fillMaxWidth(), onClick = onPickMusic)
            return@Column
        }
        VcHint("Чем быстрее темп, тем чаще разрезы")
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AutoEdit.Pace.entries.forEach { p -> VcChip(p.title, pace == p) { pace = p } }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Переходы на сильных долях", color = VC.Fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = withTr, onCheckedChange = { withTr = it },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = VC.Ink, checkedTrackColor = VC.Lime,
                    uncheckedThumbColor = VC.Mute, uncheckedTrackColor = VC.Card, uncheckedBorderColor = VC.Line,
                ),
            )
        }
        val busy = analyzing != null
        VcButton(
            if (analyzing != null) "Анализ… ${(analyzing * 100).toInt()}%" else "Нарезать под бит",
            Modifier.fillMaxWidth().padding(top = 8.dp), primary = !busy, enabled = !busy,
        ) { onRun(pace, withTr) }
        if (busy) VcHint("Анализ звука идёт на телефоне, подождите", Modifier.padding(top = 4.dp))
    }
}
