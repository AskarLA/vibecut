package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.vibecut.app.model.Clip
import com.vibecut.app.model.OverlayClip
import kotlin.math.roundToInt

private val LayerRowHeight = 40.dp

/** Одна дорожка слоёв на шкале: плитки с кадрами, перенос долгим нажатием, обрезка краёв у выбранного. */
@Composable
fun LayerTrackRow(
    layers: List<OverlayClip>,
    dpPerMs: Dp,
    totalMs: Long,
    selectedId: Long?,
    onSelect: (Long) -> Unit,
    onMove: (id: Long, atMs: Long, rowDelta: Int) -> Unit,
    onTrim: (id: Long, startMs: Long, endMs: Long) -> Unit,
    modifier: Modifier = Modifier,
    /** Прилипание проектного времени к целям (маркеры, биты, края клипов). */
    snap: (Long) -> Long = { it },
) {
    val density = LocalDensity.current
    val pxPerMs = with(density) { dpPerMs.toPx() }
    val rowPx = with(density) { LayerRowHeight.toPx() }
    Box(modifier.width(dpPerMs * totalMs.toFloat() + 60.dp).height(LayerRowHeight)) {
        for (layer in layers) key(layer.id) {
            LayerBox(layer, dpPerMs, pxPerMs, rowPx, layer.id == selectedId, onSelect, onMove, onTrim, snap)
        }
    }
}

@Composable
private fun LayerBox(
    layer: OverlayClip,
    dpPerMs: Dp,
    pxPerMs: Float,
    rowPx: Float,
    selected: Boolean,
    onSelect: (Long) -> Unit,
    onMove: (id: Long, atMs: Long, rowDelta: Int) -> Unit,
    onTrim: (id: Long, startMs: Long, endMs: Long) -> Unit,
    snap: (Long) -> Long,
) {
    // Черновики: пока палец на экране, меняем только их, модель — по отпусканию.
    var trim by remember(layer.id, layer.startMs, layer.endMs) { mutableStateOf(layer.startMs to layer.endMs) }
    var drag by remember(layer.id, layer.atMs, layer.row) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val dragging = drag != androidx.compose.ui.geometry.Offset.Zero
    val shownAt = layer.atMs + (trim.first - layer.startMs)
    val shownLen = (trim.second - trim.first).coerceAtLeast(1L)
    val shape = RoundedCornerShape(9.dp)
    // Позиция прилипания (проектное время) для короткой лаймовой черты, пока палец на экране.
    var tick by remember { mutableStateOf<Long?>(null) }
    val len = layer.endMs - layer.startMs
    val name = layer.uri.lastPathSegment?.substringAfterLast('/') ?: "Слой"

    Box(
        Modifier
            .offset { IntOffset((shownAt * pxPerMs + drag.x).roundToInt(), drag.y.roundToInt()) }
            .zIndex(if (dragging || selected) 2f else 1f)
            .width(dpPerMs * shownLen.toFloat())
            .height(LayerRowHeight)
            .padding(end = 1.dp)
            .clip(shape)
            .background(VC.Aud)
            .then(if (selected) Modifier.border(2.dp, VC.Fg, shape) else Modifier)
            .clickable { onSelect(layer.id) }
            // Долгое нажатие + перенос; обычные горизонтальные свайпы не трогаем — шкала листается.
            .pointerInput(layer.id, layer.atMs, layer.row, pxPerMs) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { onSelect(layer.id) },
                    onDragEnd = {
                        val at = snapMove((layer.atMs + (drag.x / pxPerMs).toLong()).coerceAtLeast(0L), len, snap).first.coerceAtLeast(0L)
                        tick = null
                        val rows = (drag.y / rowPx).roundToInt()
                        drag = androidx.compose.ui.geometry.Offset.Zero
                        onMove(layer.id, at, rows)
                    },
                    onDragCancel = { drag = androidx.compose.ui.geometry.Offset.Zero; tick = null },
                ) { ch, d ->
                    ch.consume()
                    drag += d
                    tick = snapMove((layer.atMs + (drag.x / pxPerMs).toLong()).coerceAtLeast(0L), len, snap).second
                }
            }
    ) {
        Filmstrip(layer.uri, trim.first, trim.second, dpPerMs * shownLen.toFloat(), LayerRowHeight)
        Box(Modifier.fillMaxHeight().width(dpPerMs * shownLen.toFloat()).background(VC.Aud.copy(alpha = 0.25f)))
        Text(
            name, color = VC.Fg, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart).padding(start = if (selected) 14.dp else 5.dp, top = 2.dp, end = 14.dp)
        )
        if (selected) {
            for (left in listOf(true, false)) {
                Box(
                    Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                        .width(28.dp).fillMaxHeight()
                        .pointerInput(layer, left, pxPerMs) {
                            var base = trim
                            var dx = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { base = trim; dx = 0f },
                                onDragEnd = { tick = null; if (trim != (layer.startMs to layer.endMs)) onTrim(layer.id, trim.first, trim.second) },
                                onDragCancel = { trim = layer.startMs to layer.endMs; tick = null },
                            ) { ch, d ->
                                ch.consume()
                                dx += d
                                var dSrc = (dx / pxPerMs).toLong()
                                // Край на шкале проекта: слой начинается в atMs при источнике startMs.
                                val edgeSrc = if (left) base.first else base.second
                                val rawEdge = layer.atMs + (edgeSrc + dSrc - layer.startMs)
                                val snapped = snap(rawEdge)
                                dSrc += snapped - rawEdge
                                tick = if (snapped != rawEdge) snapped else null
                                trim = if (left) (base.first + dSrc).coerceIn(0L, base.second - Clip.MIN_MS) to base.second
                                else base.first to (base.second + dSrc).coerceIn(base.first + Clip.MIN_MS, layer.sourceMs)
                            }
                        },
                    contentAlignment = if (left) Alignment.CenterStart else Alignment.CenterEnd
                ) {
                    Box(
                        Modifier.width(12.dp).fillMaxHeight()
                            .clip(RoundedCornerShape(if (left) 9.dp else 0.dp, if (left) 0.dp else 9.dp, if (left) 0.dp else 9.dp, if (left) 9.dp else 0.dp))
                            .background(VC.Fg),
                        contentAlignment = Alignment.Center
                    ) { Box(Modifier.width(2.dp).height(16.dp).background(VC.Ink)) }
                }
            }
        }
    }
    tick?.let { t ->
        Box(
            Modifier.offset { IntOffset((t * pxPerMs).roundToInt() - 1, 0) }
                .zIndex(3f).width(2.dp).height(LayerRowHeight).background(VC.Lime)
        )
    }
}

/** Прилипание переноса: к началу или к концу слоя — что ближе. Второе значение — позиция черты или null. */
private fun snapMove(at: Long, len: Long, snap: (Long) -> Long): Pair<Long, Long?> {
    val s = snap(at)
    val e = snap(at + len) - len
    val ds = kotlin.math.abs(s - at)
    val de = kotlin.math.abs(e - at)
    return when {
        ds == 0L && de == 0L -> at to null
        ds != 0L && (de == 0L || ds <= de) -> s to s
        de != 0L -> e to e + len
        else -> at to null
    }
}
