package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Diamond
import androidx.compose.material.icons.rounded.Diamond
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.Transform
import kotlin.math.roundToInt

@Composable
fun KeyframePanel(
    transform: Transform,
    hasKeyframeHere: Boolean,
    keyframeCount: Int,
    onChange: (Transform) -> Unit,
    onToggleKeyframe: () -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ключевые кадры", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text("кадров: $keyframeCount", color = VC.Mute, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        KfSlider("Позиция X", "${(transform.x * 100).roundToInt()}%", transform.x * 100, -100f..100f, colors) {
            onChange(transform.copy(x = it / 100f))
        }
        KfSlider("Позиция Y", "${(transform.y * 100).roundToInt()}%", transform.y * 100, -100f..100f, colors) {
            onChange(transform.copy(y = it / 100f))
        }
        KfSlider("Масштаб", "${(transform.scale * 100).roundToInt()}%", transform.scale * 100, 10f..400f, colors) {
            onChange(transform.copy(scale = it / 100f))
        }
        KfSlider("Поворот", "${transform.rotation.roundToInt()}°", transform.rotation, -180f..180f, colors) {
            onChange(transform.copy(rotation = it))
        }
        Text(
            "Передвиньте плейхед, измените значения и поставьте ещё один кадр — между кадрами движение будет плавным",
            color = VC.Mute, fontSize = 10.5.sp, modifier = Modifier.padding(vertical = 4.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val tint = if (hasKeyframeHere) VC.Ink else VC.Fg
            Row(
                Modifier.weight(1.4f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (hasKeyframeHere) VC.Lime else VC.Card)
                    .clickable { onToggleKeyframe() },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (hasKeyframeHere) Icons.Rounded.Diamond else Icons.Outlined.Diamond,
                    null, tint = tint, modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (hasKeyframeHere) "Убрать кадр" else "Поставить кадр", color = tint, fontSize = 13.sp)
            }
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card).clickable { onReset() },
                contentAlignment = Alignment.Center
            ) { Text("Сбросить", color = VC.Fg, fontSize = 13.sp) }
        }
        Box(
            Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                .background(VC.Lime).clickable { onDone() },
            contentAlignment = Alignment.Center
        ) { Text("Готово", color = VC.Ink, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun KfSlider(
    label: String,
    value: String,
    v: Float,
    range: ClosedFloatingPointRange<Float>,
    colors: androidx.compose.material3.SliderColors,
    onChange: (Float) -> Unit,
) {
    Column {
        Row {
            Text(label, color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(value, color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        // 44dp: минимальная зона касания.
        Slider(
            value = v.coerceIn(range.start, range.endInclusive), onValueChange = onChange,
            valueRange = range, colors = colors, modifier = Modifier.height(44.dp)
        )
    }
}

/** Превью с тем же положением, что и в экспорте: сдвиг в долях размера слоя, поворот по часовой. */
fun Modifier.previewTransform(t: Transform): Modifier = graphicsLayer {
    translationX = t.x * size.width
    translationY = t.y * size.height
    scaleX = t.scale
    scaleY = t.scale
    rotationZ = t.rotation
}
