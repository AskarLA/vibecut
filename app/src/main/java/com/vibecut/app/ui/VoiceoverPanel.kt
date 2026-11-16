package com.vibecut.app.ui

import android.content.Intent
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.audio.Voiceovers

/**
 * Панель «Озвучка»: текст, голос, скорость и тон. Вертикальную прокрутку даёт родитель.
 * Реплика добавляется в позицию плейхеда (это решает вызывающий).
 */
@Composable
fun VoiceoverPanel(
    initialText: String,
    onAdd: (text: String, voiceName: String?, rate: Float, pitch: Float) -> Unit,
    onPreview: (text: String, voiceName: String?, rate: Float, pitch: Float) -> Unit,
    voices: List<Voiceovers.VoiceInfo>,
    busy: Boolean,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(initialText) }
    var voice by remember(voices) { mutableStateOf(voices.firstOrNull()?.name) }
    var rate by remember { mutableFloatStateOf(1f) }
    var pitch by remember { mutableFloatStateOf(1f) }
    val canGo = text.isNotBlank() && !busy

    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Озвучка", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Box(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Lime)
                    .clickable { onDone() }.padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) { Text("Готово", color = VC.Ink, fontWeight = FontWeight.Bold) }
        }

        Box(
            Modifier.fillMaxWidth().heightIn(min = 96.dp).clip(RoundedCornerShape(12.dp))
                .background(VC.Card).border(1.dp, VC.Line, RoundedCornerShape(12.dp)).padding(12.dp)
        ) {
            if (text.isEmpty()) Text("Введите текст для озвучки", color = VC.Mute, fontSize = 14.sp)
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = TextStyle(color = VC.Fg, fontSize = 14.sp),
                cursorBrush = SolidColor(VC.Lime),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (voices.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(VC.Card).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Русский голос не установлен. Установите его в настройках синтеза речи — тогда озвучка заработает.",
                    color = VC.Mute, fontSize = 13.sp
                )
                VoPill("Настройки синтеза речи", false) {
                    // Если экрана с таким действием нет, открываем общие настройки.
                    try {
                        context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) {
                        runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                }
            }
        } else {
            Text("Голос", color = VC.Mute, fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                voices.forEachIndexed { i, v ->
                    val label = "Голос ${i + 1}" + if (v.offline) "" else " · нужен интернет"
                    VoPill(label, voice == v.name) { voice = v.name }
                }
            }
        }

        VoSlider("Скорость", rate) { rate = it }
        VoSlider("Тон", pitch) { pitch = it }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card)
                    .border(1.dp, VC.Line, RoundedCornerShape(14.dp))
                    .clickable(enabled = canGo) { onPreview(text.trim(), voice, rate, pitch) },
                contentAlignment = Alignment.Center
            ) { Text("Прослушать", color = if (canGo) VC.Fg else VC.Mute, fontWeight = FontWeight.Bold) }
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (canGo) VC.Lime else VC.Line)
                    .clickable(enabled = canGo) { onAdd(text.trim(), voice, rate, pitch) },
                contentAlignment = Alignment.Center
            ) { Text(if (busy) "Синтез…" else "Добавить в ролик", color = if (canGo) VC.Ink else VC.Mute, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun VoPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp))
            .background(if (selected) VC.Lime else VC.Card)
            .clickable { onClick() }.padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (selected) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
}

@Composable
private fun VoSlider(title: String, value: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = VC.Mute, fontSize = 12.sp, modifier = Modifier.width(76.dp))
        Slider(
            value = value, onValueChange = onChange, valueRange = 0.5f..2f,
            colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line),
            modifier = Modifier.weight(1f).heightIn(min = 44.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text("%.2f×".format(value), color = VC.Fg, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.width(52.dp))
    }
}
