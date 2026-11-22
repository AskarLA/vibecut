package com.vibecut.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.Clip
import com.vibecut.app.model.SpeedCurve
import kotlin.math.abs

/**
 * Редактор кривой скорости клипа (velocity): готовые кривые и точки пальцем.
 * Один и тот же — в панели «Скорость» и в графике ключей (свойство «Скорость клипа»).
 * beatsInClip — биты во времени исходника от начала куска.
 */
@Composable
fun SpeedCurveEditor(clip: Clip, beatsInClip: List<Long>, onChange: (SpeedCurve?) -> Unit) {
    // Точки правятся локально и уходят в клип в конце жеста — плеер не пересобирается на каждый пиксель.
    val points = remember(clip.id) { mutableStateListOf<Float>().apply { addAll(clip.speed?.values ?: List(6) { .5f }) } }
    var dragIndex by remember { mutableIntStateOf(-1) }
    fun pushPoints() = onChange(SpeedCurve("Своя", points.toList()).takeUnless { it.isFlat })
    fun setCurve(c: SpeedCurve?) {
        points.clear()
        points.addAll(c?.values ?: List(6) { .5f })
        onChange(c)
    }
    Column {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val current = clip.speed?.name
            SpeedChip("Нет", current == null) { setCurve(null) }
            if (beatsInClip.isNotEmpty()) {
                SpeedChip("Авто по битам", current == "Авто-бит", accent = VC.Aud) {
                    setCurve(SpeedCurve.fromBeats(clip.sourceLengthMs, beatsInClip))
                }
            }
            SpeedCurve.PRESETS.forEach { p -> SpeedChip(p.name, current == p.name) { setCurve(p) } }
            listOf(0.5f, 2f).forEach { v ->
                val c = SpeedCurve.constant(v)
                SpeedChip(c.name, current == c.name) { setCurve(c) }
            }
        }
        // График: тяните точки вверх (быстрее) и вниз (медленнее).
        Canvas(
            Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(14.dp)).background(VC.Bg)
                .pointerInput(clip.id) {
                    val pad = 14.dp.toPx()
                    fun xOf(i: Int) = pad + i * (size.width - 2 * pad) / (points.size - 1)
                    fun valueAt(y: Float) = (1f - (y - pad) / (size.height - 2 * pad)).coerceIn(0f, 1f)
                    detectDragGestures(
                        onDragStart = { o -> dragIndex = points.indices.minByOrNull { abs(xOf(it) - o.x) } ?: -1 },
                        onDrag = { change, _ -> if (dragIndex >= 0) points[dragIndex] = valueAt(change.position.y) },
                        onDragEnd = { dragIndex = -1; pushPoints() },
                        onDragCancel = { dragIndex = -1 }
                    )
                }
        ) {
            val pad = 14.dp.toPx()
            val w = size.width - 2 * pad
            val h = size.height - 2 * pad
            fun x(u: Float) = pad + u * w
            fun y(v: Float) = pad + (1 - v) * h
            drawLine(VC.Line, Offset(pad, y(.5f)), Offset(size.width - pad, y(.5f)), strokeWidth = 1.dp.toPx())
            beatsInClip.forEach { b ->
                val bx = x(b.toFloat() / clip.sourceLengthMs.coerceAtLeast(1L))
                drawLine(VC.Aud.copy(alpha = .5f), Offset(bx, pad), Offset(bx, size.height - pad), 1.dp.toPx())
            }
            val tmp = SpeedCurve("", points.toList())
            val path = Path()
            for (k in 0..100) {
                val u = k / 100f
                val v = SpeedCurve.toValue(tmp.speedAt(u))
                if (k == 0) path.moveTo(x(u), y(v)) else path.lineTo(x(u), y(v))
            }
            drawPath(path, VC.Lime, style = Stroke(width = 3.dp.toPx()))
            points.forEachIndexed { i, v ->
                val c = Offset(x(i.toFloat() / (points.size - 1)), y(v))
                drawCircle(VC.Bg, 9.dp.toPx(), c)
                drawCircle(if (i == dragIndex) VC.Fg else VC.Lime, 9.dp.toPx(), c, style = Stroke(3.dp.toPx()))
            }
        }
        Row(Modifier.padding(top = 4.dp)) {
            Text("вверх — быстрее (до 4×), вниз — медленнее (до ¼×), середина — 1×", color = VC.Mute, fontSize = 10.5.sp)
        }
    }
}

@Composable
private fun SpeedChip(label: String, on: Boolean, accent: Color = VC.Lime, onClick: () -> Unit) {
    Box(
        Modifier.height(34.dp).clip(RoundedCornerShape(50))
            .background(if (on) accent else VC.Card)
            .border(1.dp, if (on) accent else VC.Line, RoundedCornerShape(50))
            .clickable { onClick() }.padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (on) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}
