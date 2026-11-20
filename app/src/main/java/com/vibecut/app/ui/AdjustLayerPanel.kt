package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import com.vibecut.app.model.AdjustLayer
import com.vibecut.app.model.AdjustLayers

private fun adjSec(ms: Long): String = "%.1f с".format(ms / 1000f)

/**
 * Панель корректирующего слоя. Своей прокрутки у корня нет — её даёт родитель.
 * lookEditor — сюда ведущий кладёт панель луков.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdjustLayerPanel(
    layer: AdjustLayer,
    projectMs: Long,
    onChange: (AdjustLayer) -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
    lookEditor: @Composable () -> Unit,
) {
    val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
    val minLen = AdjustLayers.MIN_MS
    val maxMs = projectMs.coerceAtLeast(minLen)
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        VcPanelHeader("Корректирующий слой", onDone)
        VcHint("Слой красит всё видео под собой на своём отрезке.")

        Row {
            Text("Время слоя", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(
                "${adjSec(layer.atMs)} – ${adjSec(layer.endMs)}",
                color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
            )
        }
        RangeSlider(
            value = layer.atMs.toFloat()..layer.endMs.toFloat(),
            onValueChange = { r ->
                var s = r.start.toLong().coerceIn(0L, maxMs)
                var e = r.endInclusive.toLong().coerceIn(0L, maxMs)
                // Минимум 300 мс: двигаем ту границу, что не тащат.
                if (e - s < minLen) {
                    if (s != layer.atMs) s = (e - minLen).coerceAtLeast(0L) else e = (s + minLen).coerceAtMost(maxMs)
                }
                onChange(layer.copy(atMs = s, endMs = e))
            },
            valueRange = 0f..maxMs.toFloat(),
            colors = colors,
            modifier = Modifier.height(30.dp),
        )

        Row {
            Text("Плавный вход/выход", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(adjSec(layer.fadeMs), color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = layer.fadeMs.toFloat().coerceIn(0f, 1000f),
            onValueChange = { onChange(layer.copy(fadeMs = it.toLong())) },
            valueRange = 0f..1000f,
            colors = colors,
            modifier = Modifier.height(30.dp),
        )

        lookEditor()

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VcButton("Дублировать", Modifier.weight(1f), primary = false, onClick = onDuplicate)
            val red = Color(0xFFFF5C5C)
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(shape).border(1.dp, red, shape).clickable(onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) { Text("Удалить", color = red, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        }
    }
}
