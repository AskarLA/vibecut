package com.vibecut.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.Transform
import kotlin.math.abs
import kotlin.math.roundToInt

/** Какое свойство показывает график значений. */
enum class KfProperty(val title: String) {
    POS_X("Позиция X"), POS_Y("Позиция Y"), SCALE("Масштаб"), ROTATION("Поворот"),
}

private fun KfProperty.read(t: Transform): Float = when (this) {
    KfProperty.POS_X -> t.x
    KfProperty.POS_Y -> t.y
    KfProperty.SCALE -> t.scale
    KfProperty.ROTATION -> t.rotation
}

private fun KfProperty.format(v: Float): String = when (this) {
    KfProperty.SCALE -> "${(v * 100).roundToInt()}%"
    KfProperty.ROTATION -> "${(v).roundToInt()}°".replace("-", "−")
    else -> "%.2f".format(java.util.Locale.US, v).replace("-", "−")
}

/** Диапазон оси Y для графика значений: min..max по ключам с отступом 10%. */
private fun KfProperty.range(keys: List<Keyframe>): Pair<Float, Float> {
    val vs = keys.map { read(it.t) }
    val lo = vs.min()
    val hi = vs.max()
    if (hi - lo < 1e-4f) {
        val d = if (this == KfProperty.ROTATION) 10f else 0.1f
        return (lo - d) to (hi + d)
    }
    val pad = (hi - lo) * 0.1f
    return (lo - pad) to (hi + pad)
}

@Composable
fun KeyframeGraph(
    keys: List<Keyframe>,
    clipLengthMs: Long,
    playheadMs: Long,
    property: KfProperty,
    onPropertyChange: (KfProperty) -> Unit,
    selectedSegment: Int,
    onSelectSegment: (Int) -> Unit,
    onEasingChange: (index: Int, easing: Easing) -> Unit,
    onSeek: (ms: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KfProperty.values().forEach { p ->
                KgChip(p.title, p == property) { onPropertyChange(p) }
            }
        }

        if (keys.size < 2) {
            Box(
                Modifier.fillMaxWidth().background(VC.Card, RoundedCornerShape(12.dp)).padding(16.dp),
            ) {
                Text(
                    "Поставьте два ключевых кадра ◆ в разных местах клипа — между ними появится движение и его график",
                    color = VC.Mute, fontSize = 13.sp, lineHeight = 18.sp,
                )
            }
            return@Column
        }

        KgValueGraph(keys, clipLengthMs, playheadMs, property, selectedSegment, onSelectSegment, onSeek)

        val seg = selectedSegment
        if (seg in 0 until keys.size - 1) {
            KgEasingEditor(keys[seg].easing) { onEasingChange(seg, it) }
        } else {
            Text(
                "Нажмите на участок графика между ключами, чтобы настроить плавность",
                color = VC.Mute, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun KgChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .background(if (selected) VC.Lime else VC.Card, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) VC.Ink else VC.Fg, fontSize = 13.sp)
    }
}

@Composable
private fun KgValueGraph(
    keys: List<Keyframe>,
    clipLengthMs: Long,
    playheadMs: Long,
    property: KfProperty,
    selectedSegment: Int,
    onSelectSegment: (Int) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val len = clipLengthMs.coerceAtLeast(1L)
    val (lo, hi) = property.range(keys)
    val curKeys by rememberUpdatedState(keys)
    val curSeg by rememberUpdatedState(selectedSegment)

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(140.dp)
            .background(VC.Card, RoundedCornerShape(12.dp))
            .pointerInput(len) {
                detectTapGestures { pos ->
                    val padL = 44.dp.toPx()
                    val padR = 12.dp.toPx()
                    val w = size.width - padL - padR
                    fun px(ms: Long) = padL + ms.toFloat() / len * w
                    val ks = curKeys
                    // Ромбик ближе к пальцу — перемотка на него (радиус 24dp).
                    val near = ks.minByOrNull { abs(px(it.timeMs) - pos.x) }
                    if (near != null && abs(px(near.timeMs) - pos.x) <= 24.dp.toPx()) {
                        onSeek(near.timeMs)
                        return@detectTapGestures
                    }
                    val ms = ((pos.x - padL) / w * len).toLong().coerceIn(0L, len)
                    val i = ks.indexOfLast { it.timeMs <= ms }
                    if (i in 0 until ks.size - 1) onSelectSegment(i)
                    onSeek(ms)
                }
            },
    ) {
        val padL = 44.dp.toPx()
        val padR = 12.dp.toPx()
        val padV = 12.dp.toPx()
        val w = size.width - padL - padR
        val h = size.height - 2 * padV
        val span = (hi - lo).coerceAtLeast(1e-4f)
        fun px(ms: Long) = padL + ms.toFloat() / len * w
        fun py(v: Float) = padV + (hi - v) / span * h

        val label = TextStyle(color = VC.Mute, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        // Сетка и подписи: верх, середина, низ.
        for (k in 0..2) {
            val v = hi - (hi - lo) * k / 2f
            val y = py(v)
            drawLine(VC.Line, Offset(padL, y), Offset(padL + w, y), 1.dp.toPx())
            drawText(measurer, property.format(v), Offset(4.dp.toPx(), y - 7.dp.toPx()), label)
        }

        // Реальная кривая движения: 120 отсчётов Keyframes.at (с учётом плавности).
        val n = 120
        val firstMs = keys.first().timeMs
        val lastMs = keys.last().timeMs
        fun curve(from: Long, to: Long, color: Color, width: Float) {
            if (to <= from) return
            val path = Path()
            for (s in 0..n) {
                val ms = from + (to - from) * s / n
                val p = Offset(px(ms), py(property.read(Keyframes.at(keys, ms))))
                if (s == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, color, style = Stroke(width, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        // Хвосты до первого и после последнего ключа — ровные линии.
        curve(0L, firstMs, VC.Mute, 2.dp.toPx())
        curve(lastMs, len, VC.Mute, 2.dp.toPx())
        for (i in 0 until keys.size - 1) {
            val sel = i == selectedSegment
            curve(
                keys[i].timeMs, keys[i + 1].timeMs,
                if (sel) VC.Lime else VC.Mute,
                if (sel) 3.5.dp.toPx() else 2.dp.toPx(),
            )
        }

        // Плейхед.
        val phX = px(playheadMs.coerceIn(0L, len))
        drawLine(VC.Fg, Offset(phX, padV / 2), Offset(phX, size.height - padV / 2), 1.dp.toPx())

        // Ключи — ромбики.
        keys.forEach { k ->
            kgDiamond(Offset(px(k.timeMs), py(property.read(k.t))), 6.dp.toPx())
        }
    }
}

private fun DrawScope.kgDiamond(c: Offset, r: Float) {
    val p = Path().apply {
        moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close()
    }
    drawPath(p, VC.Lime)
    drawPath(p, VC.Ink, style = Stroke(1.dp.toPx()))
}

// Диапазон оси Y редактора плавности — чтобы влез перелёт.
private const val KG_Y_MIN = -0.6f
private const val KG_Y_MAX = 1.6f

@Composable
private fun KgEasingEditor(easing: Easing, onChange: (Easing) -> Unit) {
    val cur by rememberUpdatedState(easing)
    val change by rememberUpdatedState(onChange)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(170.dp)
                .background(VC.Card, RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    val pad = 16.dp.toPx()
                    var active = 0 // 1 — первая ручка, 2 — вторая
                    // Квадратная область по центру.
                    fun box(): Triple<Float, Float, Float> {
                        val side = minOf(size.width - 2 * pad, size.height - 2 * pad)
                        return Triple((size.width - side) / 2f, pad, side)
                    }
                    fun toUnit(o: Offset): Pair<Float, Float> {
                        val (l, t, s) = box()
                        val x = ((o.x - l) / s).coerceIn(0f, 1f)
                        val y = (KG_Y_MAX - (o.y - t) / s * (KG_Y_MAX - KG_Y_MIN)).coerceIn(KG_Y_MIN, KG_Y_MAX)
                        return x to y
                    }
                    fun handle(x: Float, y: Float): Offset {
                        val (l, t, s) = box()
                        return Offset(l + x * s, t + (KG_Y_MAX - y) / (KG_Y_MAX - KG_Y_MIN) * s)
                    }
                    // Палец берём, только если он лёг на ручку — иначе свайп достаётся прокрутке панели.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val e0 = cur
                        val d1 = (handle(e0.x1, e0.y1) - down.position).getDistance()
                        val d2 = (handle(e0.x2, e0.y2) - down.position).getDistance()
                        val reach = 32.dp.toPx()
                        active = when {
                            d1 <= d2 && d1 <= reach -> 1
                            d2 < d1 && d2 <= reach -> 2
                            else -> 0
                        }
                        if (active == 0) return@awaitEachGesture
                        down.consume()
                        drag(down.id) { ch ->
                            ch.consume()
                            val (x, y) = toUnit(ch.position)
                            val e = cur
                            change(
                                if (active == 1) e.withHandles(x, y, e.x2, e.y2)
                                else e.withHandles(e.x1, e.y1, x, y),
                            )
                        }
                        active = 0
                    }
                },
        ) {
            val pad = 16.dp.toPx()
            val side = minOf(size.width - 2 * pad, size.height - 2 * pad)
            val l = (size.width - side) / 2f
            val t = pad
            fun pt(x: Float, y: Float) =
                Offset(l + x * side, t + (KG_Y_MAX - y) / (KG_Y_MAX - KG_Y_MIN) * side)

            // Сетка: единичный квадрат и полоски перелёта.
            val thin = 1.dp.toPx()
            for (k in 0..4) {
                val x = l + side * k / 4f
                drawLine(VC.Line, Offset(x, t), Offset(x, t + side), thin)
            }
            for (yv in listOf(KG_Y_MIN + 0.1f, 0f, 0.5f, 1f, KG_Y_MAX - 0.1f)) {
                val o = pt(0f, yv)
                drawLine(VC.Line, Offset(l, o.y), Offset(l + side, o.y), thin)
            }
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
            drawLine(VC.Mute, pt(0f, 0f), pt(1f, 1f), thin, pathEffect = dash)

            val e = easing
            val p0 = pt(0f, 0f)
            val p1 = pt(e.x1, e.y1)
            val p2 = pt(e.x2, e.y2)
            val p3 = pt(1f, 1f)
            drawLine(VC.Mute, p0, p1, thin)
            drawLine(VC.Mute, p3, p2, thin)

            // Кривая по Easing.apply (источник правды).
            val path = Path()
            for (s in 0..100) {
                val x = s / 100f
                val o = pt(x, e.apply(x))
                if (s == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            }
            drawPath(path, VC.Lime, style = Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))

            drawCircle(VC.Fg, 3.dp.toPx(), p0)
            drawCircle(VC.Fg, 3.dp.toPx(), p3)
            for (h in listOf(p1, p2)) {
                drawCircle(VC.Lime, 10.dp.toPx(), h)
                drawCircle(VC.Ink, 4.dp.toPx(), h)
            }
        }

        // Пресеты.
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Easing.PRESETS.forEach { p ->
                KgChip(p.name, p.name == easing.name) { onChange(p) }
            }
        }

        // «Ощущение» кривой: точка едет слева направо с выбранной плавностью.
        val infinite = rememberInfiniteTransition(label = "kgDemo")
        val prog by infinite.animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
            label = "kgDemoProg",
        )
        // Короткая пауза на концах: растягиваем 0..1 до 0..1.25 и обрезаем.
        val u = (prog * 1.25f).coerceAtMost(1f)
        val v = easing.apply(u)
        Canvas(Modifier.fillMaxWidth().height(24.dp)) {
            val r = 6.dp.toPx()
            val y = size.height / 2f
            drawLine(VC.Line, Offset(r, y), Offset(size.width - r, y), 2.dp.toPx())
            drawCircle(VC.Lime, r, Offset(r + v * (size.width - 2 * r), y))
        }

        Text(
            "cubic-bezier(%.2f, %.2f, %.2f, %.2f)".format(
                java.util.Locale.US, easing.x1, easing.y1, easing.x2, easing.y2,
            ),
            color = VC.Mute, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
        )
    }
}
