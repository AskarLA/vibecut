package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.OverlayClip
import com.vibecut.app.model.Transform
import kotlin.math.roundToInt

/** Панель выбранного слоя: прозрачность, звук, быстрые положения и действия. */
@Composable
fun LayerPanel(
    layer: OverlayClip,
    onChange: (OverlayClip) -> Unit,
    onKeyframes: () -> Unit,
    onSplit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Слой", color = VC.Fg, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Lime)
                    .clickable { onDone() }.padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) { Text("Готово", color = VC.Ink, fontWeight = FontWeight.Bold) }
        }
        Text(
            "Двигайте и масштабируйте слой пальцами на превью",
            color = VC.Mute, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )

        LpSlider("Прозрачность", layer.opacity) { onChange(layer.copy(opacity = it)) }
        LpSlider("Звук слоя", layer.volume) { onChange(layer.copy(volume = it)) }

        Spacer8()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LpButton("Кадры ◆", Modifier.weight(1f), accent = true, onClick = onKeyframes)
            LpButton("Во весь кадр", Modifier.weight(1f)) {
                onChange(layer.copy(transform = Transform.IDENTITY, keyframes = emptyList()))
            }
        }
        Spacer8()
        LpButton("Картинка в картинке", Modifier.fillMaxWidth()) {
            onChange(layer.copy(transform = Transform(x = 0.22f, y = -0.25f, scale = 0.45f)))
        }
        Spacer8()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LpButton("Разрезать", Modifier.weight(1f), onClick = onSplit)
            LpButton("Дублировать", Modifier.weight(1f), onClick = onDuplicate)
        }
        Spacer8()
        LpButton("Удалить", Modifier.fillMaxWidth(), color = Color(0xFFFF5C5C), onClick = onDelete)
    }
}

@Composable
private fun Spacer8() = androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))

@Composable
private fun LpSlider(title: String, value: Float, onValue: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text(title, color = VC.Fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("${(value * 100).roundToInt()} %", color = VC.Mute, fontSize = 14.sp)
        }
        Slider(
            value = value.coerceIn(0f, 1f),
            onValueChange = onValue,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line),
            modifier = Modifier.height(44.dp)
        )
    }
}

@Composable
private fun LpButton(
    text: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    color: Color = VC.Fg,
    onClick: () -> Unit,
) {
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
            .background(if (accent) VC.Lime else VC.Card)
            .clickable { onClick() }.padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (accent) VC.Ink else color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
