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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.Shake

private const val CUSTOM_NAME = "Своя"

/** Панель «Тряска»: пресеты, четыре ползунка и режим «только на бит». */
@Composable
fun ShakePanel(
    shake: Shake?,
    hasBeats: Boolean,
    onChange: (Shake?) -> Unit,
    onDone: () -> Unit,
) {
    // Пока тряски нет, ползунки показывают нули, а первое движение создаёт свою тряску.
    val cur = shake ?: Shake(CUSTOM_NAME, 0f, 0f, 0f, 0f, false)
    // Правка вручную превращает любой пресет в «Своя».
    fun edit(f: (Shake) -> Shake) = onChange(f(cur).copy(name = CUSTOM_NAME))
    val colors = SliderDefaults.colors(
        thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line,
    )

    Column(Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Тряска", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ShakeChip("Нет", shake == null) { onChange(null) }
            Shake.PRESETS.forEach { p -> ShakeChip(p.name, shake?.name == p.name) { onChange(p) } }
        }
        ShakeSlider("Амплитуда", cur.amplitude, colors) { v -> edit { it.copy(amplitude = v) } }
        ShakeSlider("Частота", cur.frequency, colors) { v -> edit { it.copy(frequency = v) } }
        ShakeSlider("Поворот", cur.rotation, colors) { v -> edit { it.copy(rotation = v) } }
        ShakeSlider("Зум", cur.zoom, colors) { v -> edit { it.copy(zoom = v) } }

        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Только на бит", color = if (hasBeats) VC.Fg else VC.Mute, fontSize = 13.sp)
                if (!hasBeats) Text("Добавьте музыку, чтобы включить", color = VC.Mute, fontSize = 11.sp)
            }
            Switch(
                checked = hasBeats && cur.onBeat,
                onCheckedChange = { on -> edit { it.copy(onBeat = on) } },
                enabled = hasBeats,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = VC.Ink, checkedTrackColor = VC.Lime,
                    uncheckedThumbColor = VC.Mute, uncheckedTrackColor = VC.Card,
                    uncheckedBorderColor = VC.Line,
                ),
            )
        }

        Box(
            Modifier.fillMaxWidth().padding(top = 8.dp).height(44.dp)
                .clip(RoundedCornerShape(14.dp)).background(VC.Lime).clickable { onDone() },
            contentAlignment = Alignment.Center
        ) { Text("Готово", color = VC.Ink, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun ShakeSlider(
    label: String,
    v: Float,
    colors: SliderColors,
    onChange: (Float) -> Unit,
) {
    Column {
        Row {
            Text(label, color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("${(v * 100).toInt()}%", color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        // 44dp — минимальная зона касания.
        Slider(
            value = v, onValueChange = onChange, valueRange = 0f..1f, colors = colors,
            modifier = Modifier.heightIn(min = 44.dp)
        )
    }
}

@Composable
private fun ShakeChip(label: String, on: Boolean, accent: Color = VC.Lime, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(50))
            .background(if (on) accent else VC.Card)
            .border(1.dp, if (on) accent else VC.Line, RoundedCornerShape(50))
            .clickable { onClick() }.padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (on) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}
