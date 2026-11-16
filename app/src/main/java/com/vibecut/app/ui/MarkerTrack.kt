package com.vibecut.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.vibecut.app.model.MARKER_COLORS
import com.vibecut.app.model.Marker
import kotlin.math.roundToInt

private val FlagRowHeight = 28.dp
private val FlagTouch = 44.dp

private fun markerColor(m: Marker) = Color(MARKER_COLORS[m.color.coerceIn(0, MARKER_COLORS.lastIndex)])

/** Флажки маркеров в строке над шкалой: нажатие — выбрать, долгое нажатие и перетаскивание — сдвинуть. */
@Composable
fun MarkerFlags(
    markers: List<Marker>,
    dpPerMs: Dp,
    width: Dp,
    selectedId: Long?,
    onSelect: (Long?) -> Unit,
    onMove: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pxPerMs = with(LocalDensity.current) { dpPerMs.toPx() }
    Box(modifier.width(width).height(FlagRowHeight)) {
        for (m in markers) androidx.compose.runtime.key(m.id) {
            MarkerFlag(m, pxPerMs, m.id == selectedId, onSelect, onMove)
        }
    }
}

@Composable
private fun MarkerFlag(
    m: Marker,
    pxPerMs: Float,
    selected: Boolean,
    onSelect: (Long?) -> Unit,
    onMove: (Long, Long) -> Unit,
) {
    // Черновик сдвига: модель меняется только по отпусканию пальца.
    var dragPx by remember(m.id, m.ms) { mutableStateOf(0f) }
    val touchPx = with(LocalDensity.current) { FlagTouch.toPx() }
    val col = markerColor(m)
    Box(
        Modifier
            .offset { IntOffset((m.ms * pxPerMs + dragPx - touchPx / 2).roundToInt(), 0) }
            .zIndex(if (selected || dragPx != 0f) 2f else 1f)
            .width(FlagTouch).height(FlagRowHeight)
            .pointerInput(m.id, m.ms) { detectTapGestures { onSelect(if (selected) null else m.id) } }
            .pointerInput(m.id, m.ms, pxPerMs) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { onSelect(m.id) },
                    onDragEnd = {
                        val to = (m.ms + (dragPx / pxPerMs).toLong()).coerceAtLeast(0L)
                        dragPx = 0f
                        onMove(m.id, to)
                    },
                    onDragCancel = { dragPx = 0f },
                ) { ch, d ->
                    ch.consume()
                    dragPx += d.x
                }
            },
        contentAlignment = Alignment.TopCenter
    ) {
        val s = if (selected) 1.25f else 1f
        Canvas(Modifier.size(width = 20.dp, height = FlagRowHeight)) {
            val cx = size.width / 2
            val w = 12.dp.toPx() * s
            val h = 12.dp.toPx() * s
            // Флажок-вымпел: древко вниз до шкалы + треугольный значок сверху.
            val path = Path().apply {
                moveTo(cx - w / 2, 0f); lineTo(cx + w / 2, 0f); lineTo(cx, h); close()
            }
            drawPath(path, col)
            if (selected) drawPath(path, Color.White, style = Stroke(1.5.dp.toPx()))
            drawLine(col, Offset(cx, h), Offset(cx, size.height), strokeWidth = 2.dp.toPx())
        }
    }
}

/** Тонкие вертикальные линии маркеров через все дорожки (нажатия не перехватывает). */
@Composable
fun MarkerLines(markers: List<Marker>, dpPerMs: Dp, modifier: Modifier = Modifier) {
    val pxPerMs = with(LocalDensity.current) { dpPerMs.toPx() }
    Canvas(modifier) {
        val w = 1.dp.toPx()
        for (m in markers) {
            val x = m.ms * pxPerMs
            drawLine(markerColor(m).copy(alpha = 0.6f), Offset(x, 0f), Offset(x, size.height), strokeWidth = w)
        }
    }
}

/** Маленькая панель выбранного маркера: цвет, подпись, «Удалить», «Перейти». */
@Composable
fun MarkerPanel(
    marker: Marker,
    onChange: (Marker) -> Unit,
    onDelete: () -> Unit,
    onSeek: () -> Unit,
    onDone: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Маркер", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(markerTime(marker.ms), color = VC.Mute, fontSize = 12.sp)
            }
            MarkerButton("Готово", true, Modifier.width(96.dp), onDone)
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MARKER_COLORS.forEachIndexed { i, argb ->
                val on = marker.color == i
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable { onChange(marker.copy(color = i)) },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(Color(argb))
                            .then(if (on) Modifier.border(2.dp, VC.Fg, CircleShape) else Modifier)
                    )
                }
            }
        }
        OutlinedTextField(
            value = marker.label,
            onValueChange = { onChange(marker.copy(label = it.take(40))) },
            singleLine = true,
            placeholder = { Text("Подпись", color = VC.Mute, fontSize = 13.sp) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = VC.Fg, unfocusedTextColor = VC.Fg,
                focusedBorderColor = VC.Lime, unfocusedBorderColor = VC.Line, cursorColor = VC.Lime,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MarkerButton("Перейти", false, Modifier.weight(1f), onSeek)
            MarkerButton("Удалить", false, Modifier.weight(1f), onDelete)
        }
    }
}

@Composable
private fun MarkerButton(label: String, accent: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
            .background(if (accent) VC.Lime else VC.Card)
            .border(1.dp, if (accent) VC.Lime else VC.Line, RoundedCornerShape(12.dp))
            .clickable { onClick() }.padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (accent) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
}

private fun markerTime(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d.%d".format(s / 60, s % 60, (ms % 1000) / 100)
}
