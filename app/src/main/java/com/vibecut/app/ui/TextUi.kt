package com.vibecut.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.export.drawTextLayers
import com.vibecut.app.export.textLayerBounds
import com.vibecut.app.model.TEXT_COLORS
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers

@Composable
fun TextPreviewLayer(
    layers: List<TextLayer>,
    positionMs: Long,
    selectedId: Long?,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (w <= 0 || h <= 0) return@Canvas
        val visible = TextLayers.visibleAt(layers, positionMs)
        // Та же функция, что и в экспорте, — превью совпадает с результатом.
        drawTextLayers(drawContext.canvas.nativeCanvas, w, h, visible)
        visible.firstOrNull { it.id == selectedId }?.let { l ->
            val r = textLayerBounds(l, w, h)
            val pad = 6.dp.toPx()
            drawRect(
                VC.Lime,
                topLeft = Offset(r.left - pad, r.top - pad),
                size = Size(r.width() + pad * 2, r.height() + pad * 2),
                style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))),
            )
        }
    }
}

@Composable
fun TextTrackRow(
    layers: List<TextLayer>,
    selectedId: Long?,
    dpPerMs: Dp,
    totalMs: Long,
    onTap: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.width(dpPerMs * totalMs.toFloat()).height(28.dp)) {
        layers.forEach { l ->
            val selected = l.id == selectedId
            val shape = RoundedCornerShape(8.dp)
            Row(
                Modifier
                    .offset(x = dpPerMs * l.startMs.toFloat())
                    .width(dpPerMs * (l.endMs - l.startMs).toFloat())
                    .height(28.dp)
                    .clip(shape)
                    .background(VC.Text)
                    .then(if (selected) Modifier.border(2.dp, VC.Fg, shape) else Modifier)
                    .clickable { onTap(l.id) }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.TextFields, null, tint = VC.Ink, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    l.text.replace('\n', ' '), color = VC.Ink, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextPanel(
    layer: TextLayer,
    projectMs: Long,
    onChange: (TextLayer) -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
    val minLen = 500L
    val maxMs = projectMs.coerceAtLeast(minLen)
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).heightIn(max = 360.dp)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedTextField(
            value = layer.text,
            onValueChange = { if (it.length <= 60) onChange(layer.copy(text = it)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Текст", fontSize = 12.sp) },
            maxLines = 3,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = VC.Fg, unfocusedTextColor = VC.Fg,
                focusedContainerColor = VC.Card, unfocusedContainerColor = VC.Card,
                focusedBorderColor = VC.Lime, unfocusedBorderColor = VC.Line,
                cursorColor = VC.Lime, focusedLabelColor = VC.Lime, unfocusedLabelColor = VC.Mute,
            ),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TEXT_COLORS.forEach { c ->
                val sel = c == layer.colorArgb
                // Область нажатия 44dp, сам кружок меньше.
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable { onChange(layer.copy(colorArgb = c)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(Color(c))
                            .then(if (sel) Modifier.border(BorderStroke(3.dp, VC.Lime), CircleShape) else Modifier)
                    )
                }
            }
        }
        TxtSlider("Размер", "${(layer.size * 100).toInt()}%", layer.size * 100f, 30f..300f, colors) {
            onChange(layer.copy(size = it / 100f))
        }
        TxtSlider("Позиция X", "${(layer.x * 100).toInt()}%", layer.x * 100f, -50f..50f, colors) {
            onChange(layer.copy(x = it / 100f))
        }
        TxtSlider("Позиция Y", "${(layer.y * 100).toInt()}%", layer.y * 100f, -50f..50f, colors) {
            onChange(layer.copy(y = it / 100f))
        }
        Row {
            Text("Время на таймлайне", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(
                "${txtSec(layer.startMs)} – ${txtSec(layer.endMs)}",
                color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
            )
        }
        RangeSlider(
            value = layer.startMs.toFloat()..layer.endMs.toFloat(),
            onValueChange = { r ->
                var s = r.start.toLong().coerceIn(0L, maxMs)
                var e = r.endInclusive.toLong().coerceIn(0L, maxMs)
                // Минимальная длина слоя 500 мс: двигаем ту границу, что не тащат.
                if (e - s < minLen) {
                    if (s != layer.startMs) s = (e - minLen).coerceAtLeast(0L) else e = (s + minLen).coerceAtMost(maxMs)
                }
                onChange(layer.copy(startMs = s, endMs = e))
            },
            valueRange = 0f..maxMs.toFloat(),
            colors = colors,
            modifier = Modifier.height(30.dp),
        )
        TxtSwitch("Жирный", layer.bold) { onChange(layer.copy(bold = it)) }
        TxtSwitch("Обводка", layer.outline) { onChange(layer.copy(outline = it)) }
        TxtSwitch("Тень", layer.shadow) { onChange(layer.copy(shadow = it)) }
        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val red = Color(0xFFFF5C5C)
            TxtButton("Удалить", red, Color.Transparent, red, Modifier.weight(1f), onDelete)
            TxtButton("Готово", VC.Ink, VC.Lime, VC.Lime, Modifier.weight(1f), onDone)
        }
    }
}

private fun txtSec(ms: Long): String = "%.1f с".format(ms / 1000f)

@Composable
private fun TxtSlider(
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
        Slider(value = v.coerceIn(range), onValueChange = onChange, valueRange = range, colors = colors, modifier = Modifier.height(30.dp))
    }
}

@Composable
private fun TxtSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = VC.Fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = VC.Ink, checkedTrackColor = VC.Lime,
                uncheckedThumbColor = VC.Mute, uncheckedTrackColor = VC.Card, uncheckedBorderColor = VC.Line,
            ),
        )
    }
}

@Composable
private fun TxtButton(text: String, fg: Color, bg: Color, border: Color, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.height(44.dp).clip(shape).background(bg).border(1.dp, border, shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
}
