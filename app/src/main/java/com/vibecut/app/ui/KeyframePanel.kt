package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Diamond
import androidx.compose.material.icons.rounded.Diamond
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.MOTION_PRESETS
import com.vibecut.app.model.Transform
import kotlin.math.roundToInt

/**
 * Панель «Кадры»: значения под плейхедом, график движения с плавностью и готовые анимации.
 * Все правки приходят списком ключей целиком — редактор сам решает, как писать историю.
 */
@Composable
fun KeyframePanel(
    keys: List<Keyframe>,
    clipLengthMs: Long,
    /** Плейхед от начала клипа, мс. */
    playheadMs: Long,
    onKeysChange: (List<Keyframe>) -> Unit,
    onSeek: (clipMs: Long) -> Unit,
    onDone: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var property by remember { mutableStateOf(KfProperty.SCALE) }
    // Участок графа по умолчанию — тот, где стоит плейхед.
    val segUnder = keys.indexOfLast { it.timeMs <= playheadMs }.coerceIn(0, (keys.size - 2).coerceAtLeast(0))
    var segment by remember { mutableIntStateOf(-1) }
    val seg = if (segment in 0 until keys.size - 1) segment else segUnder
    val near = Keyframes.indexNear(keys, playheadMs)
    val hasKeyHere = near >= 0

    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Кадры", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.width(10.dp))
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Значения", "График", "Анимации").forEachIndexed { i, t -> KpTab(t, tab == i) { tab = i } }
            }
            Text("◆ ${keys.size}", color = VC.Mute, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }

        // Кнопки сверху: графики ловят свайпы, и до кнопок внизу было бы не долистать.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val tint = if (hasKeyHere) VC.Ink else VC.Fg
            Row(
                Modifier.weight(1.4f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (hasKeyHere) VC.Lime else VC.Card)
                    .clickable {
                        onKeysChange(
                            if (hasKeyHere) Keyframes.removeNear(keys, playheadMs)
                            else Keyframes.upsert(keys, playheadMs, Keyframes.at(keys, playheadMs))
                        )
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (hasKeyHere) Icons.Rounded.Diamond else Icons.Outlined.Diamond, null, tint = tint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (hasKeyHere) "Убрать кадр" else "Поставить кадр", color = tint, fontSize = 13.sp)
            }
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card)
                    .clickable { onKeysChange(emptyList()); segment = -1 },
                contentAlignment = Alignment.Center
            ) { Text("Сбросить", color = VC.Fg, fontSize = 13.sp) }
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Lime).clickable { onDone() },
                contentAlignment = Alignment.Center
            ) { Text("Готово", color = VC.Ink, fontWeight = FontWeight.Bold) }
        }

        when (tab) {
            0 -> {
                val t = Keyframes.at(keys, playheadMs)
                fun set(nt: Transform) = onKeysChange(Keyframes.upsert(keys, playheadMs, nt))
                val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
                Text(
                    "Двигайте видео пальцем по превью: один палец — сдвиг, два — масштаб и поворот. Кадр ◆ запишется сам.",
                    color = VC.Mute, fontSize = 11.sp, lineHeight = 15.sp
                )
                KfSlider("Позиция X", "${(t.x * 100).roundToInt()}%", t.x * 100, -100f..100f, colors) { set(t.copy(x = it / 100f)) }
                KfSlider("Позиция Y", "${(t.y * 100).roundToInt()}%", t.y * 100, -100f..100f, colors) { set(t.copy(y = it / 100f)) }
                KfSlider("Масштаб", "${(t.scale * 100).roundToInt()}%", t.scale * 100, 10f..400f, colors) { set(t.copy(scale = it / 100f)) }
                KfSlider("Поворот", "${t.rotation.roundToInt()}°", t.rotation, -180f..180f, colors) { set(t.copy(rotation = it)) }
            }
            1 -> KeyframeGraph(
                keys = keys,
                clipLengthMs = clipLengthMs,
                playheadMs = playheadMs,
                property = property,
                onPropertyChange = { property = it },
                selectedSegment = seg,
                onSelectSegment = { segment = it },
                onEasingChange = { i, e -> onKeysChange(Keyframes.setEasing(keys, i, e)) },
                onSeek = onSeek,
            )
            else -> {
                Text(
                    "Готовое движение на весь клип. Старые ключи заменятся — потом их можно поправить.",
                    color = VC.Mute, fontSize = 11.sp, lineHeight = 15.sp
                )
                MOTION_PRESETS.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { p ->
                            Box(
                                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                                    .clickable { onKeysChange(p.build(clipLengthMs)); segment = -1 },
                                contentAlignment = Alignment.Center
                            ) { Text(p.name, color = VC.Fg, fontSize = 13.sp) }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

    }
}

@Composable
private fun KpTab(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(50)).background(if (on) VC.Lime else VC.Card)
            .clickable { onClick() }.padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (on) VC.Ink else VC.Fg, fontSize = 12.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal) }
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

/** То же, но положение читается в фазе отрисовки: смена кадра не перестраивает экран, только перерисовывает слой. */
fun Modifier.previewTransformLive(t: () -> Transform): Modifier = graphicsLayer {
    val v = t()
    translationX = v.x * size.width
    translationY = v.y * size.height
    scaleX = v.scale
    scaleY = v.scale
    rotationZ = v.rotation
}
