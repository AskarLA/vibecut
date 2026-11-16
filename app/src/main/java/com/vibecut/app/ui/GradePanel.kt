package com.vibecut.app.ui

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.curveAt
import com.vibecut.app.model.ColorWheel
import com.vibecut.app.model.GradeCurve
import com.vibecut.app.model.LOOKS
import com.vibecut.app.model.LOOK_SWATCHES
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val GrTabs = listOf("Основное", "Круги", "Кривые", "Луки", "Виньетка")

/** Описание ползунка вкладки «Основное». */
private class GrSliderDef(
    val label: String,
    val get: (ColorGrade) -> Float,
    val set: (ColorGrade, Float) -> ColorGrade,
)

private val GrBasic = listOf(
    GrSliderDef("Экспозиция", { it.exposure }, { g, v -> g.copy(exposure = v) }),
    GrSliderDef("Контраст", { it.contrast }, { g, v -> g.copy(contrast = v) }),
    GrSliderDef("Света", { it.highlights }, { g, v -> g.copy(highlights = v) }),
    GrSliderDef("Тени", { it.shadows }, { g, v -> g.copy(shadows = v) }),
    GrSliderDef("Белые", { it.whites }, { g, v -> g.copy(whites = v) }),
    GrSliderDef("Чёрные", { it.blacks }, { g, v -> g.copy(blacks = v) }),
    GrSliderDef("Температура", { it.temperature }, { g, v -> g.copy(temperature = v) }),
    GrSliderDef("Оттенок", { it.tint }, { g, v -> g.copy(tint = v) }),
    GrSliderDef("Насыщенность", { it.saturation }, { g, v -> g.copy(saturation = v) }),
    GrSliderDef("Красочность", { it.vibrance }, { g, v -> g.copy(vibrance = v) }),
)

@Composable
fun GradePanel(
    grade: ColorGrade,
    onChange: (ColorGrade) -> Unit,
    bypass: Boolean,
    onBypassChange: (Boolean) -> Unit,
    onDone: () -> Unit,
    scopes: @Composable () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(
        Modifier
            .fillMaxWidth()
            // Не выше ~40% экрана телефона, чтобы превью цвета оставалось крупным.
            .heightIn(max = 340.dp)
            .background(VC.Panel)
            .padding(16.dp)
    ) {
        // Шапка
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Цветокор", color = VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            GrChip("До / После", bypass) { onBypassChange(!bypass) }
            GrChip("Сбросить", false) { onChange(ColorGrade.NEUTRAL) }
            Box(
                Modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(VC.Lime)
                    .clickable { onDone() }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) { Text("Готово", color = VC.Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(8.dp))
            scopes()
            Spacer(Modifier.height(8.dp))
            GrSegmented(GrTabs, tab) { tab = it }
            Spacer(Modifier.height(8.dp))
            when (tab) {
                0 -> GrBasicTab(grade, onChange)
                1 -> GrWheelsTab(grade, onChange)
                2 -> GrCurvesTab(grade, onChange)
                3 -> GrLooksTab(grade, onChange)
                else -> GrSlider(
                    "Виньетка", grade.vignette.roundToInt().toString(), grade.vignette, 0f..100f,
                    onReset = { onChange(grade.copy(vignette = 0f)) },
                ) { onChange(grade.copy(vignette = it)) }
            }
        }
    }
}

@Composable
private fun GrChip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(44.dp).clip(RoundedCornerShape(12.dp))
            .background(if (on) VC.Lime else VC.Card)
            .clickable { onClick() }.padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (on) VC.Ink else VC.Fg, fontSize = 12.sp, maxLines = 1) }
}

@Composable
private fun GrSegmented(items: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(VC.Card).padding(3.dp)) {
        items.forEachIndexed { i, s ->
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (i == selected) VC.Lime else Color.Transparent)
                    .clickable { onSelect(i) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    s, color = if (i == selected) VC.Ink else VC.Mute, fontSize = 11.sp,
                    maxLines = 1, textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun grSliderColors() = SliderDefaults.colors(
    thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line,
)

/** Подпись + значение; двойной тап по подписи вызывает [onReset]. */
@Composable
private fun GrSlider(
    label: String,
    valueText: String,
    v: Float,
    range: ClosedFloatingPointRange<Float>,
    onReset: (() -> Unit)? = null,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, color = VC.Mute, fontSize = 12.sp,
                modifier = Modifier.weight(1f).heightIn(min = 24.dp).pointerInput(onReset) {
                    detectTapGestures(onDoubleTap = { onReset?.invoke() })
                }
            )
            Text(valueText, color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = v.coerceIn(range.start, range.endInclusive), onValueChange = onChange,
            valueRange = range, colors = grSliderColors(), modifier = Modifier.height(32.dp)
        )
    }
}

@Composable
private fun GrBasicTab(grade: ColorGrade, onChange: (ColorGrade) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Двойной тап по названию — сбросить ползунок", color = VC.Mute, fontSize = 11.sp)
        GrBasic.forEach { d ->
            val v = d.get(grade)
            GrSlider(d.label, v.roundToInt().toString(), v, -100f..100f,
                onReset = { onChange(d.set(grade, 0f)) }) { onChange(d.set(grade, it)) }
        }
    }
}

// ---------- Круги ----------

@Composable
private fun GrWheelsTab(grade: ColorGrade, onChange: (ColorGrade) -> Unit) {
    val items = listOf(
        Triple("Lift · тени", grade.lift) { w: ColorWheel -> grade.copy(lift = w) },
        Triple("Gamma · средние", grade.gamma) { w: ColorWheel -> grade.copy(gamma = w) },
        Triple("Gain · света", grade.gain) { w: ColorWheel -> grade.copy(gain = w) },
        Triple("Offset · всё", grade.offset) { w: ColorWheel -> grade.copy(offset = w) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (title, wheel, apply) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(title, color = VC.Mute, fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        GrWheel(wheel) { onChange(apply(it)) }
                        GrSlider(
                            "Яркость", "%.2f".format(wheel.luma), wheel.luma, -1f..1f,
                            onReset = { onChange(apply(wheel.copy(luma = 0f))) },
                        ) { onChange(apply(wheel.copy(luma = it))) }
                        Box(
                            Modifier.height(44.dp).clip(RoundedCornerShape(10.dp))
                                .clickable { onChange(apply(ColorWheel())) }.padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) { Text("Сброс", color = VC.Lime, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GrWheel(wheel: ColorWheel, onWheel: (ColorWheel) -> Unit) {
    val cur by rememberUpdatedState(wheel)
    val cb by rememberUpdatedState(onWheel)
    // Перевод точки касания в координаты круга с ограничением радиусом 1
    fun move(pos: Offset, size: androidx.compose.ui.unit.IntSize) {
        val r = size.width / 2f
        var x = (pos.x - r) / r
        var y = (pos.y - r) / r
        val len = sqrt(x * x + y * y)
        if (len > 1f) { x /= len; y /= len }
        cb(cur.copy(x = x, y = y))
    }
    Canvas(
        Modifier.size(116.dp)
            .pointerInput(Unit) { detectTapGestures { move(it, size) } }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { move(it, size) },
                    onDrag = { change, _ -> change.consume(); move(change.position, size) },
                )
            }
    ) {
        val c = center
        val r = size.width / 2f
        val hues = listOf(
            Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
            Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF), Color(0xFFFF0000),
        )
        drawCircle(Brush.sweepGradient(hues, c), radius = r, center = c)
        // Затемнение к центру
        drawCircle(
            Brush.radialGradient(0f to Color(0xF2121212), 0.8f to Color.Transparent, center = c, radius = r),
            radius = r, center = c
        )
        drawCircle(Color(0x66FFFFFF), radius = r - 0.5f, center = c, style = Stroke(1f))
        val line = Color(0x55FFFFFF)
        drawLine(line, Offset(c.x - r, c.y), Offset(c.x + r, c.y), 1f)
        drawLine(line, Offset(c.x, c.y - r), Offset(c.x, c.y + r), 1f)
        val p = Offset(c.x + cur.x * (r - 8.dp.toPx()), c.y + cur.y * (r - 8.dp.toPx()))
        drawCircle(Color.White, 7.dp.toPx(), p)
        drawCircle(Color(0x99000000), 7.dp.toPx(), p, style = Stroke(1.5f))
    }
}

// ---------- Кривые ----------

@Composable
private fun GrCurvesTab(grade: ColorGrade, onChange: (ColorGrade) -> Unit) {
    var ch by rememberSaveable { mutableIntStateOf(0) }
    val curve = when (ch) { 0 -> grade.master; 1 -> grade.red; 2 -> grade.green; else -> grade.blue }
    val color = when (ch) { 0 -> VC.Fg; 1 -> Color(0xFFFF5C5C); 2 -> Color(0xFF5CE05C); else -> Color(0xFF5C8CFF) }
    fun apply(c: GradeCurve): ColorGrade = when (ch) {
        0 -> grade.copy(master = c)
        1 -> grade.copy(red = c)
        2 -> grade.copy(green = c)
        else -> grade.copy(blue = c)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GrSegmented(listOf("Master", "R", "G", "B"), ch) { ch = it }
        GrCurveEditor(curve, color) { onChange(apply(it)) }
        Box(
            Modifier.height(44.dp).clip(RoundedCornerShape(10.dp))
                .clickable { onChange(apply(GradeCurve())) }.padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) { Text("Сбросить кривую", color = VC.Lime, fontSize = 13.sp) }
    }
}

@Composable
private fun GrCurveEditor(curve: GradeCurve, color: Color, onCurve: (GradeCurve) -> Unit) {
    val cur by rememberUpdatedState(curve)
    val cb by rememberUpdatedState(onCurve)
    var active by remember { mutableIntStateOf(-1) }
    Canvas(
        Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
            .pointerInput(Unit) {
                val pad = 14.dp.toPx()
                fun setY(i: Int, py: Float) {
                    val h = size.height - 2 * pad
                    val v = (1f - (py - pad) / h).coerceIn(0f, 1f)
                    cb(GradeCurve(cur.points.toMutableList().also { it[i] = v }))
                }
                detectDragGestures(
                    onDragStart = { o ->
                        val w = size.width - 2 * pad
                        val t = ((o.x - pad) / w).coerceIn(0f, 1f)
                        active = (t * 4f).roundToInt().coerceIn(0, 4)
                        setY(active, o.y)
                    },
                    onDragEnd = { active = -1 },
                    onDragCancel = { active = -1 },
                    onDrag = { change, _ ->
                        change.consume()
                        if (active >= 0) setY(active, change.position.y)
                    },
                )
            }
    ) {
        val pad = 14.dp.toPx()
        val w = size.width - 2 * pad
        val h = size.height - 2 * pad
        fun pt(i: Int, v: Float) = Offset(pad + w * i / 4f, pad + h * (1f - v))
        // Сетка
        for (i in 0..4) {
            drawLine(VC.Line, Offset(pad + w * i / 4f, pad), Offset(pad + w * i / 4f, pad + h), 1f)
            drawLine(VC.Line, Offset(pad, pad + h * i / 4f), Offset(pad + w, pad + h * i / 4f), 1f)
        }
        // Пунктирная диагональ
        drawLine(
            VC.Mute, Offset(pad, pad + h), Offset(pad + w, pad), 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
        )
        // Кривую рисуем той же формулой, что красит видео (curveAt), — линия на экране = цвет в кадре.
        val p = cur.points.mapIndexed { i, v -> pt(i, v) }
        val path = Path().apply {
            for (k in 0..64) {
                val x = k / 64f
                val o = Offset(p[0].x + (p[4].x - p[0].x) * x, 0f)
                val y = pt(0, curveAt(cur.points, x)).y
                if (k == 0) moveTo(o.x, y) else lineTo(o.x, y)
            }
        }
        drawPath(path, color, style = Stroke(2.5f))
        p.forEachIndexed { i, o ->
            drawCircle(color, if (i == active) 9.dp.toPx() else 7.dp.toPx(), o)
            drawCircle(VC.Ink, 3.dp.toPx(), o)
        }
    }
}

// ---------- Луки ----------

@Composable
private fun GrLooksTab(grade: ColorGrade, onChange: (ColorGrade) -> Unit) {
    val names: List<String?> = listOf<String?>(null) + LOOKS.keys.toList()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        names.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { name ->
                    val sel = grade.look == name
                    val sw = name?.let { LOOK_SWATCHES[it] }
                    Column(
                        Modifier.weight(1f).clickable { onChange(grade.copy(look = name)) },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (sw != null) Brush.linearGradient(listOf(Color(sw.first), Color(sw.second)))
                                    else Brush.linearGradient(listOf(VC.Card, VC.Card))
                                )
                                .border(
                                    if (sel) BorderStroke(2.dp, VC.Lime) else BorderStroke(1.dp, VC.Line),
                                    RoundedCornerShape(10.dp)
                                )
                        )
                        Text(
                            name ?: "Нет", color = if (sel) VC.Lime else VC.Mute, fontSize = 11.sp,
                            maxLines = 1, modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }
                // Добиваем ряд пустыми ячейками, чтобы плитки были одной ширины
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        GrSlider(
            "Сила лука", grade.lookAmount.roundToInt().toString(), grade.lookAmount, 0f..100f,
        ) { onChange(grade.copy(lookAmount = it)) }
    }
}
