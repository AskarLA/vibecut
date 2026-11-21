package com.vibecut.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.ai.MotionPrompt
import com.vibecut.app.export.drawMotionDoc
import com.vibecut.app.export.drawMotionLayers
import com.vibecut.app.model.MOTION_COLOR_LABELS
import com.vibecut.app.model.MOTION_SWATCHES
import com.vibecut.app.model.MOTION_TEXT_LABELS
import com.vibecut.app.model.Motion
import com.vibecut.app.model.MotionLayer
import com.vibecut.app.model.MotionTemplates

private fun mSec(ms: Long): String = "%.1f с".format(ms / 1000f)

/** Слои анимаций поверх превью: та же функция, что и в экспорте. */
@Composable
fun MotionPreviewLayer(layers: List<MotionLayer>, positionMs: Long, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (w <= 0 || h <= 0) return@Canvas
        drawIntoCanvas { drawMotionLayers(it.nativeCanvas, w, h, layers, positionMs) }
    }
}

@Composable
fun MotionTrackRow(
    layers: List<MotionLayer>,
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
                    .width(dpPerMs * l.lengthMs.toFloat())
                    .height(28.dp)
                    .clip(shape)
                    .background(VC.Sticker)
                    .then(if (selected) Modifier.border(2.dp, VC.Fg, shape) else Modifier)
                    .clickable { onTap(l.id) }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Animation, null, tint = VC.Ink, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    Motion.title(l), color = VC.Ink, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Живая миниатюра шаблона: анимация крутится по кругу на тёмном фоне. phase — общие часы 0..1. */
@Composable
private fun MotionThumb(templateId: String, phase: State<Float>, aspect: Float, modifier: Modifier = Modifier) {
    val t = MotionTemplates.byId(templateId)
    val doc = remember(templateId) { t.build(t.defaultMs) }
    val cycle = t.defaultMs + 500L
    Canvas(modifier.aspectRatio(aspect).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A2D31))) {
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (w <= 0 || h <= 0) return@Canvas
        // Часы идут в секундах: 1000 за 1000 с.
        val local = (phase.value * 1000f).toLong() % cycle
        drawIntoCanvas { drawMotionDoc(it.nativeCanvas, w, h, doc, local, 0f, if (t.defaultY != 0f) t.defaultY * 0.6f else 0f, 1f) }
    }
}

@Composable
private fun rememberClock(): State<Float> = rememberInfiniteTransition(label = "mgClock").animateFloat(
    0f, 1000f, infiniteRepeatable(tween(1_000_000, easing = LinearEasing), RepeatMode.Restart), label = "mgClockValue",
)

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = VC.Fg, unfocusedTextColor = VC.Fg,
    focusedContainerColor = VC.Card, unfocusedContainerColor = VC.Card,
    focusedBorderColor = VC.Lime, unfocusedBorderColor = VC.Line, cursorColor = VC.Lime,
    focusedLabelColor = VC.Lime, unfocusedLabelColor = VC.Mute,
)

/**
 * Создание анимации: описание словами (разбор на телефоне) или готовый шаблон.
 * onCreate получает новый слой и строку «что понято».
 */
@Composable
fun MotionCreatePanel(
    atMs: Long,
    projectMs: Long,
    aspect: Float,
    onCreate: (MotionLayer, String) -> Unit,
    onDone: () -> Unit,
) {
    var prompt by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(MotionTemplates.categories.first()) }
    val clock = rememberClock()
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VcPanelHeader("ИИ-анимация", onDone)
        OutlinedTextField(
            value = prompt, onValueChange = { if (it.length <= 300) prompt = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Опишите анимацию") },
            placeholder = { Text("Например: неоновый заголовок «Ночной вайб» сверху", color = VC.Mute) },
            colors = fieldColors(), maxLines = 3,
        )
        VcButton("Создать по описанию", Modifier.fillMaxWidth(), enabled = prompt.isNotBlank()) {
            val r = MotionPrompt.parse(prompt, atMs, projectMs)
            onCreate(r.layer, r.summary)
        }
        VcHint("Работает без интернета. Текст пишите в кавычках, можно указать цвет, число, «сверху» или «5 секунд».")

        VcSectionTitle("Шаблоны", Modifier.padding(top = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MotionTemplates.categories.forEach { c -> VcChip(c, c == category) { category = c } }
        }
        MotionTemplates.all.filter { it.category == category }.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                            .clickable { onCreate(Motion.newLayer(t.id, atMs, projectMs), "Шаблон «${t.title}»") }
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        MotionThumb(t.id, clock, aspect.coerceIn(0.5f, 1.8f), Modifier.fillMaxWidth())
                        Text(t.title, color = VC.Fg, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Правка слоя анимации без пересоздания: тексты, цвета, время, место, размер, шаблон. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MotionEditPanel(
    layer: MotionLayer,
    projectMs: Long,
    onChange: (MotionLayer) -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
) {
    val sliders = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
    val doc = Motion.docOf(layer)
    val template = MotionTemplates.byId(layer.templateId)
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VcPanelHeader("Анимация · ${template.title}", onDone)

        if (doc.texts.isNotEmpty()) {
            doc.texts.forEach { (key, value) ->
                OutlinedTextField(
                    value = value,
                    onValueChange = { v -> if (v.length <= 120) onChange(layer.copy(texts = layer.texts + (key to v))) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(MOTION_TEXT_LABELS[key] ?: key) },
                    colors = fieldColors(), maxLines = 3,
                )
            }
            if ("count" in doc.texts) VcHint("Число считается от нуля до указанного; знаки и слова рядом остаются.")
        }

        doc.colors.keys.forEach { key ->
            Text(MOTION_COLOR_LABELS[key] ?: key, color = VC.Mute, fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val cur = doc.colors[key]
                MOTION_SWATCHES.forEach { sw ->
                    // Прозрачность фона шаблона сохраняется: меняется только оттенок.
                    val alpha = (cur ?: -1) ushr 24
                    val v = (alpha shl 24) or (sw and 0xFFFFFF)
                    val on = cur != null && (cur and 0xFFFFFF) == (sw and 0xFFFFFF)
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).clickable { onChange(layer.copy(colors = layer.colors + (key to v))) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(30.dp).clip(CircleShape).background(Color(sw))
                                .border(if (on) 3.dp else 1.dp, if (on) VC.Lime else VC.Line, CircleShape)
                        )
                    }
                }
            }
        }

        Row {
            Text("Время", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("${mSec(layer.startMs)} – ${mSec(layer.endMs)}", color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        val maxMs = projectMs.coerceAtLeast(Motion.MIN_MS)
        RangeSlider(
            value = layer.startMs.toFloat()..layer.endMs.toFloat(),
            onValueChange = { r ->
                var s = r.start.toLong().coerceIn(0L, maxMs)
                var e = r.endInclusive.toLong().coerceIn(0L, maxMs)
                if (e - s < Motion.MIN_MS) {
                    if (s != layer.startMs) s = (e - Motion.MIN_MS).coerceAtLeast(0L) else e = (s + Motion.MIN_MS).coerceAtMost(maxMs)
                }
                onChange(layer.copy(startMs = s, endMs = e))
            },
            valueRange = 0f..maxMs.toFloat(), colors = sliders, modifier = Modifier.height(30.dp),
        )

        if (template.category != "Переходы") {
            Text("Размер ${"%.0f".format(layer.scale * 100)}%", color = VC.Mute, fontSize = 12.sp)
            Slider(layer.scale, { onChange(layer.copy(scale = it)) }, valueRange = 0.4f..2f, colors = sliders, modifier = Modifier.height(30.dp))
            Text("По вертикали", color = VC.Mute, fontSize = 12.sp)
            Slider(layer.y, { onChange(layer.copy(y = it)) }, valueRange = -0.45f..0.45f, colors = sliders, modifier = Modifier.height(30.dp))
            Text("По горизонтали", color = VC.Mute, fontSize = 12.sp)
            Slider(layer.x, { onChange(layer.copy(x = it)) }, valueRange = -0.45f..0.45f, colors = sliders, modifier = Modifier.height(30.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VcChip("Свечение", layer.glow) { onChange(layer.copy(glow = !layer.glow)) }
                VcChip("По центру", layer.x == 0f && layer.y == 0f) { onChange(layer.copy(x = 0f, y = 0f)) }
            }
        }

        VcSectionTitle("Другой шаблон", Modifier.padding(top = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MotionTemplates.all.forEach { t ->
                VcChip(t.title, t.id == layer.templateId) { if (t.id != layer.templateId) onChange(Motion.switchTemplate(layer, t.id)) }
            }
        }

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
