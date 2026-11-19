package com.vibecut.app.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.export.drawTextLayers
import com.vibecut.app.export.textLayerBounds
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.TEXT_COLORS
import com.vibecut.app.model.TextAlignment
import com.vibecut.app.model.TextAnim
import com.vibecut.app.model.TextGradient
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers
import com.vibecut.app.model.Transform
import kotlin.math.roundToInt

@Composable
fun TextPreviewLayer(
    layers: List<TextLayer>,
    positionMs: Long,
    selectedId: Long?,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    // Google-шрифты качаются в фоне; когда придут, Fonts.version изменится и холст перерисуется.
    val fontIds = layers.map { it.fontId }.distinct()
    LaunchedEffect(fontIds) { fontIds.forEach { Fonts.typeface(ctx, it) } }
    Canvas(modifier) {
        @Suppress("UNUSED_VARIABLE") val fontsVersion = Fonts.version
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (w <= 0 || h <= 0) return@Canvas
        val visible = TextLayers.visibleAt(layers, positionMs)
        // Та же функция, что и в экспорте, — превью совпадает с результатом.
        drawTextLayers(drawContext.canvas.nativeCanvas, w, h, visible, positionMs)
        visible.firstOrNull { it.id == selectedId }?.let { l ->
            val r = textLayerBounds(l, w, h, positionMs)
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

private val TXT_TABS = listOf("Текст", "Шрифт", "Стиль", "Обводка/тень", "Фон", "Анимация", "Кадры")

/** Палитра: фирменные цвета + базовые. */
private val TXT_PALETTE: List<Int> = TEXT_COLORS + listOf(
    0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFF3B30.toInt(), 0xFFFFE600.toInt(), 0xFF2D7BFF.toInt(), 0xFF2EE59D.toInt(),
)

/**
 * Панель текста. Родитель даёт прокручиваемую область фиксированной высоты — своей прокрутки у корня нет.
 * positionMs — плейхед в проектном времени (нужен для вкладки «Кадры»).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextPanel(
    layer: TextLayer,
    projectMs: Long,
    onChange: (TextLayer) -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
    positionMs: Long = 0L,
) {
    val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
    val minLen = 500L
    val maxMs = projectMs.coerceAtLeast(minLen)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Готово — наверху: внизу длинных вкладок до неё не добраться.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TXT_TABS.forEachIndexed { i, t -> TxtChip(t, tab == i) { tab = i } }
            }
            TxtButton("Готово", VC.Ink, VC.Lime, VC.Lime, Modifier.width(96.dp), onDone)
        }

        when (tab) {
            0 -> {
                // Правка в окне над клавиатурой: поле внутри панели клавиатура закрывала целиком.
                var editingText by remember { mutableStateOf(false) }
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                        .border(1.dp, VC.Line, RoundedCornerShape(12.dp))
                        .clickable(onClickLabel = "Изменить текст") { editingText = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text("Текст · нажмите, чтобы изменить", color = VC.Mute, fontSize = 11.sp)
                    Text(layer.text.ifBlank { " " }, color = VC.Fg, fontSize = 15.sp, maxLines = 3)
                }
                if (editingText) {
                    TextEditDialog(
                        title = "Текст",
                        text = layer.text,
                        onChange = { onChange(com.vibecut.app.model.TextLayers.withText(layer, it)) },
                        onDone = { editingText = false },
                    )
                }
                TxtSwitch("ВСЕ ЗАГЛАВНЫЕ", layer.uppercase) { onChange(layer.copy(uppercase = it)) }
                TxtSlider("Позиция X", "${(layer.x * 100).roundToInt()}%", layer.x * 100f, -50f..50f, colors) {
                    onChange(layer.copy(x = it / 100f))
                }
                TxtSlider("Позиция Y", "${(layer.y * 100).roundToInt()}%", layer.y * 100f, -50f..50f, colors) {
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
                val red = Color(0xFFFF5C5C)
                TxtButton("Удалить", red, Color.Transparent, red, Modifier.fillMaxWidth(), onDelete)
            }

            1 -> TxtFontGrid(layer.fontId) { onChange(layer.copy(fontId = it)) }

            2 -> {
                Text("Цвет", color = VC.Mute, fontSize = 12.sp)
                TxtColorPicker(layer.colorArgb) { onChange(layer.copy(colorArgb = it)) }
                val g = layer.gradient
                TxtSwitch("Градиент", g != null) {
                    onChange(layer.copy(gradient = if (it) TextGradient(layer.colorArgb, 0xFFFF5C8A.toInt(), 90f) else null))
                }
                if (g != null) {
                    Text("Второй цвет градиента", color = VC.Mute, fontSize = 12.sp)
                    TxtColorPicker(g.to) { onChange(layer.copy(gradient = g.copy(to = it))) }
                    Text("Первый цвет градиента", color = VC.Mute, fontSize = 12.sp)
                    TxtColorPicker(g.from) { onChange(layer.copy(gradient = g.copy(from = it))) }
                    TxtSlider("Угол градиента", "${g.angleDeg.roundToInt()}°", g.angleDeg, 0f..360f, colors) {
                        onChange(layer.copy(gradient = g.copy(angleDeg = it)))
                    }
                }
                TxtSlider("Прозрачность", "${(layer.opacity * 100).roundToInt()}%", layer.opacity * 100f, 0f..100f, colors) {
                    onChange(layer.copy(opacity = it / 100f))
                }
                TxtSlider("Размер", "${(layer.size * 100).roundToInt()}%", layer.size * 100f, 30f..300f, colors) {
                    onChange(layer.copy(size = it / 100f))
                }
                TxtSlider("Поворот", "${layer.rotation.roundToInt()}°", layer.rotation, -180f..180f, colors) {
                    onChange(layer.copy(rotation = it))
                }
                TxtSlider("Расстояние между буквами", "${(layer.letterSpacing * 100).roundToInt()}%", layer.letterSpacing * 100f, -10f..50f, colors) {
                    onChange(layer.copy(letterSpacing = it / 100f))
                }
                TxtSlider("Высота строки", "${(layer.lineHeight * 100).roundToInt()}%", layer.lineHeight * 100f, 80f..200f, colors) {
                    onChange(layer.copy(lineHeight = it / 100f))
                }
                Text("Выравнивание", color = VC.Mute, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TxtChip("По левому", layer.align == TextAlignment.LEFT) { onChange(layer.copy(align = TextAlignment.LEFT)) }
                    TxtChip("По центру", layer.align == TextAlignment.CENTER) { onChange(layer.copy(align = TextAlignment.CENTER)) }
                    TxtChip("По правому", layer.align == TextAlignment.RIGHT) { onChange(layer.copy(align = TextAlignment.RIGHT)) }
                }
                TxtSwitch("Жирный", layer.bold) { onChange(layer.copy(bold = it)) }
                TxtSwitch("Курсив", layer.italic) { onChange(layer.copy(italic = it)) }
            }

            3 -> {
                TxtSwitch("Обводка", layer.outline) { onChange(layer.copy(outline = it)) }
                if (layer.outline) {
                    TxtColorPicker(layer.outlineColor) { onChange(layer.copy(outlineColor = it)) }
                    TxtSlider("Толщина обводки", "${(layer.outlineWidth * 100).roundToInt()}%", layer.outlineWidth * 100f, 1f..40f, colors) {
                        onChange(layer.copy(outlineWidth = it / 100f))
                    }
                }
                TxtSwitch("Тень", layer.shadow) { onChange(layer.copy(shadow = it)) }
                if (layer.shadow) {
                    val alpha = android.graphics.Color.alpha(layer.shadowColor)
                    TxtColorPicker(layer.shadowColor) {
                        onChange(layer.copy(shadowColor = (alpha shl 24) or (it and 0xFFFFFF)))
                    }
                    TxtSlider("Прозрачность тени", "${(alpha * 100 / 255f).roundToInt()}%", alpha * 100 / 255f, 5f..100f, colors) {
                        val a = (it * 255 / 100f).roundToInt().coerceIn(0, 255)
                        onChange(layer.copy(shadowColor = (a shl 24) or (layer.shadowColor and 0xFFFFFF)))
                    }
                    TxtSlider("Размытие тени", "${(layer.shadowBlur * 100).roundToInt()}%", layer.shadowBlur * 100f, 0f..50f, colors) {
                        onChange(layer.copy(shadowBlur = it / 100f))
                    }
                    TxtSlider("Сдвиг тени по X", "${(layer.shadowDx * 100).roundToInt()}%", layer.shadowDx * 100f, -30f..30f, colors) {
                        onChange(layer.copy(shadowDx = it / 100f))
                    }
                    TxtSlider("Сдвиг тени по Y", "${(layer.shadowDy * 100).roundToInt()}%", layer.shadowDy * 100f, -30f..30f, colors) {
                        onChange(layer.copy(shadowDy = it / 100f))
                    }
                }
                TxtSwitch("Свечение", layer.glow) { onChange(layer.copy(glow = it)) }
                if (layer.glow) {
                    TxtColorPicker(layer.glowColor) { onChange(layer.copy(glowColor = it)) }
                    TxtSlider("Радиус свечения", "${(layer.glowRadius * 100).roundToInt()}%", layer.glowRadius * 100f, 5f..100f, colors) {
                        onChange(layer.copy(glowRadius = it / 100f))
                    }
                }
            }

            4 -> {
                TxtSwitch("Плашка за текстом", layer.boxEnabled) { onChange(layer.copy(boxEnabled = it)) }
                if (layer.boxEnabled) {
                    TxtColorPicker(layer.boxColor) { onChange(layer.copy(boxColor = it or (0xFF shl 24))) }
                    TxtSlider("Прозрачность плашки", "${(layer.boxOpacity * 100).roundToInt()}%", layer.boxOpacity * 100f, 0f..100f, colors) {
                        onChange(layer.copy(boxOpacity = it / 100f))
                    }
                    TxtSlider("Отступ", "${(layer.boxPadding * 100).roundToInt()}%", layer.boxPadding * 100f, 0f..100f, colors) {
                        onChange(layer.copy(boxPadding = it / 100f))
                    }
                    TxtSlider("Скругление", "${(layer.boxRadius * 100).roundToInt()}%", layer.boxRadius * 100f, 0f..80f, colors) {
                        onChange(layer.copy(boxRadius = it / 100f))
                    }
                }
            }

            5 -> {
                Text("Появление", color = VC.Mute, fontSize = 12.sp)
                TxtAnimRow(layer.animIn) { onChange(layer.copy(animIn = it)) }
                if (layer.animIn != TextAnim.NONE) {
                    TxtSlider("Длительность появления", txtSec(layer.animInMs), layer.animInMs.toFloat(), 100f..2000f, colors) {
                        onChange(layer.copy(animInMs = it.toLong()))
                    }
                }
                Text("Исчезновение", color = VC.Mute, fontSize = 12.sp)
                TxtAnimRow(layer.animOut) { onChange(layer.copy(animOut = it)) }
                if (layer.animOut != TextAnim.NONE) {
                    TxtSlider("Длительность исчезновения", txtSec(layer.animOutMs), layer.animOutMs.toFloat(), 100f..2000f, colors) {
                        onChange(layer.copy(animOutMs = it.toLong()))
                    }
                }
                Text("Анимацию видно, когда плейхед стоит в пределах слоя.", color = VC.Mute, fontSize = 11.sp)
            }

            else -> TxtKeysTab(layer, positionMs, colors, onChange)
        }
    }
}

/** Вкладка «Кадры ◆»: ключевые кадры сдвига, масштаба и поворота относительно начала слоя. */
@Composable
private fun TxtKeysTab(layer: TextLayer, positionMs: Long, colors: SliderColors, onChange: (TextLayer) -> Unit) {
    val dur = layer.endMs - layer.startMs
    val inside = positionMs in layer.startMs..layer.endMs
    val local = (positionMs - layer.startMs).coerceIn(0L, dur)
    val keys = layer.keyframes
    val has = Keyframes.indexNear(keys, local) >= 0
    val t = Keyframes.at(keys, local)
    fun set(nt: Transform) = onChange(layer.copy(keyframes = Keyframes.upsert(keys, local, nt)))

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val tint = if (has) VC.Ink else VC.Fg
        Row(
            Modifier.weight(1.4f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                .background(if (has) VC.Lime else VC.Card)
                .clickable(enabled = inside) {
                    onChange(
                        layer.copy(
                            keyframes = if (has) Keyframes.removeNear(keys, local) else Keyframes.upsert(keys, local, t)
                        )
                    )
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (has) VcIcons.Rhombus else VcIcons.RhombusOutline, null, tint = tint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (has) "Убрать кадр" else "Поставить кадр", color = tint, fontSize = 13.sp)
        }
        Box(
            Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card)
                .clickable { onChange(layer.copy(keyframes = emptyList())) },
            contentAlignment = Alignment.Center,
        ) { Text("Сбросить", color = VC.Fg, fontSize = 13.sp) }
        Text("◆ ${keys.size}", color = VC.Mute, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
    Text(
        if (inside) "Поставьте плейхед в нужный момент слоя и двигайте ползунки: кадр ◆ запишется сам."
        else "Плейхед вне слоя — перемотайте в пределы слоя.",
        color = VC.Mute, fontSize = 11.sp, lineHeight = 15.sp,
    )
    if (inside) {
        TxtSlider("Сдвиг по X", "${(t.x * 100).roundToInt()}%", t.x * 100f, -100f..100f, colors) { set(t.copy(x = it / 100f)) }
        TxtSlider("Сдвиг по Y", "${(t.y * 100).roundToInt()}%", t.y * 100f, -100f..100f, colors) { set(t.copy(y = it / 100f)) }
        TxtSlider("Масштаб", "${(t.scale * 100).roundToInt()}%", t.scale * 100f, 10f..400f, colors) { set(t.copy(scale = it / 100f)) }
        TxtSlider("Поворот", "${t.rotation.roundToInt()}°", t.rotation, -360f..360f, colors) { set(t.copy(rotation = it)) }
    }
}

@Composable
private fun TxtAnimRow(current: TextAnim, onPick: (TextAnim) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextAnim.entries.forEach { a -> TxtChip(a.label, current == a) { onPick(a) } }
    }
}

/** Сетка шрифтов 2 в ряд; каждая плитка набрана своим шрифтом. */
@Composable
internal fun TxtFontGrid(current: String, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    Fonts.all.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { f ->
                LaunchedEffect(f.id) { Fonts.typeface(ctx, f.id) }
                // Чтение version заставляет плитку обновиться, когда шрифт скачается.
                @Suppress("UNUSED_VARIABLE") val v = Fonts.version
                val tf = Fonts.cached(f.id)
                val sel = f.id == current
                val shape = RoundedCornerShape(12.dp)
                Column(
                    Modifier.weight(1f).heightIn(min = 64.dp).clip(shape).background(VC.Card)
                        .border(if (sel) 2.dp else 1.dp, if (sel) VC.Lime else VC.Line, shape)
                        .clickable { onPick(f.id) }.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        "Аа Привет", color = VC.Fg, fontSize = 20.sp, maxLines = 1,
                        fontFamily = tf?.let { FontFamily(it) },
                    )
                    Text(f.label, color = VC.Mute, fontSize = 11.sp, maxLines = 1)
                }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** Палитра кружков и свой цвет через HSV-ползунки. Возвращает непрозрачный цвет. */
@Composable
internal fun TxtColorPicker(color: Int, onPick: (Int) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) }
    // Оттенок помним отдельно: у серых и чёрного он из цвета не восстановить.
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
    Column {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            TXT_PALETTE.forEach { c ->
                val sel = (c and 0xFFFFFF) == (color and 0xFFFFFF)
                // Область нажатия 44dp, сам кружок меньше.
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable { onPick(c or (0xFF shl 24)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(Color(c))
                            .border(BorderStroke(if (sel) 3.dp else 1.dp, if (sel) VC.Lime else VC.Line), CircleShape)
                    )
                }
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable { custom = !custom },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(VC.Card)
                        .border(BorderStroke(if (custom) 3.dp else 1.dp, if (custom) VC.Lime else VC.Line), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Text("+", color = VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            }
        }
        if (custom) {
            fun pick(h: Float, s: Float, v: Float) = onPick(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))
            TxtSlider("Оттенок", "${hue.roundToInt()}°", hue, 0f..360f, colors) { hue = it; pick(it, hsv[1], hsv[2]) }
            TxtSlider("Насыщенность", "${(hsv[1] * 100).roundToInt()}%", hsv[1] * 100f, 0f..100f, colors) { pick(hue, it / 100f, hsv[2]) }
            TxtSlider("Яркость", "${(hsv[2] * 100).roundToInt()}%", hsv[2] * 100f, 0f..100f, colors) { pick(hue, hsv[1], it / 100f) }
        }
    }
}

private fun txtSec(ms: Long): String = "%.1f с".format(ms / 1000f)

@Composable
internal fun TxtChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.heightIn(min = 44.dp).clip(shape)
            .background(if (selected) VC.Lime else VC.Card)
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) VC.Ink else VC.Fg, fontSize = 13.sp, maxLines = 1) }
}

@Composable
internal fun TxtSlider(
    label: String,
    value: String,
    v: Float,
    range: ClosedFloatingPointRange<Float>,
    colors: SliderColors,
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
internal fun TxtSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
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
