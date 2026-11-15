package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Автонарезка", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Box(
                Modifier.heightIn(min = 44.dp).clickable { onDone() }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) { Text("Готово", color = VC.Lime, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        }
        if (!hasMusic) {
            Text(
                "Сначала нужна музыка: нарезка идёт по её битам", color = VC.Mute, fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 6.dp)
            )
            Box(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                    .background(VC.Card).border(1.dp, VC.Line, RoundedCornerShape(14.dp)).clickable { onPickMusic() },
                contentAlignment = Alignment.Center
            ) { Text("Выбрать музыку", color = VC.Fg, fontWeight = FontWeight.Bold) }
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AutoEdit.Pace.entries.forEach { p ->
                val on = pace == p
                Box(
                    Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(50))
                        .background(if (on) VC.Lime else VC.Card)
                        .border(1.dp, if (on) VC.Lime else VC.Line, RoundedCornerShape(50))
                        .clickable { pace = p }.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(p.title, color = if (on) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                }
            }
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
        Box(
            Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)
                .clip(RoundedCornerShape(14.dp)).background(if (busy) VC.Card else VC.Lime)
                .clickable(enabled = !busy) { onRun(pace, withTr) },
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (analyzing != null) "Анализ… ${(analyzing * 100).toInt()}%" else "Нарезать под бит",
                color = if (busy) VC.Mute else VC.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp
            )
        }
    }
}
