package com.vibecut.app.ui

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.Easing
import com.vibecut.app.model.KProp
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Keyframes
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.roundToInt

/** Что показывает график: значение свойства или скорость его изменения (как Speed Graph в After Effects). */
enum class GraphMode(val title: String) { VALUE("Значение"), SPEED("Скорость") }

/** Буфер ключей: общий для всех клипов и слоёв — так ключи переносятся между ними. */
object KeyClipboard {
    var keys: List<Keyframe> = emptyList()
}

/** Свои кривые пользователя — в настройках приложения, видны во всех проектах. */
object UserCurves {
    private const val PREFS = "user_curves"

    fun load(context: Context): List<Easing> = runCatching {
        val s = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", null) ?: return emptyList()
        val a = JSONArray(s)
        List(a.length()) { Easing.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun save(context: Context, list: List<Easing>) {
        val a = JSONArray().also { arr -> list.forEach { arr.put(Easing.toJson(it)) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("list", a.toString()).apply()
    }
}

fun KProp.format(v: Float): String = when (this) {
    KProp.ROTATION -> "${v.roundToInt()}°".replace("-", "−")
    else -> "${(v * 100).roundToInt()}%".replace("-", "−")
}

private fun KProp.speedUnit(): String = if (this == KProp.ROTATION) "°/с" else "%/с"

/** Значение свойства для подписи скорости: проценты или градусы в секунду. */
private fun KProp.speedLabel(v: Float): String {
    val shown = if (this == KProp.ROTATION) v else v * 100f
    return "${shown.roundToInt()}${speedUnit()}".replace("-", "−")
}

/**
 * График ключей одного свойства (prop) или лента всех ключей (prop = null).
 * Палец на ромбике: вбок — перенос (вместе с выделенными, с прилипанием к битам, меткам и плейхеду),
 * вверх-вниз — значение ключа (в режиме «Значение»). Касание ромбика — выделение и перемотка,
 * касание участка — выбор участка для кривой.
 */
@Composable
fun KeyframeGraph(
    keys: List<Keyframe>,
    clipLengthMs: Long,
    playheadMs: Long,
    prop: KProp?,
    mode: GraphMode,
    beatsMs: List<Long>,
    snapMs: List<Long>,
    selected: Set<Long>,
    multiSelect: Boolean,
    selectedSegment: Int,
    onSelect: (Set<Long>) -> Unit,
    onSelectSegment: (Int) -> Unit,
    onKeysChange: (List<Keyframe>) -> Unit,
    onSeek: ((Long) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val len = clipLengthMs.coerceAtLeast(1L)
    val curKeys by rememberUpdatedState(keys)
    val curSel by rememberUpdatedState(selected)
    val curMulti by rememberUpdatedState(multiSelect)
    val curPlay by rememberUpdatedState(playheadMs)
    val curSnap by rememberUpdatedState(beatsMs + snapMs)
    val change by rememberUpdatedState(onKeysChange)
    val select by rememberUpdatedState(onSelect)
    val selectSeg by rememberUpdatedState(onSelectSegment)
    val seek by rememberUpdatedState(onSeek)

    // Индексы ключей этого свойства в общем списке.
    fun propIdx(ks: List<Keyframe>): List<Int> = ks.indices.filter { prop == null || ks[it].has(prop) }

    fun range(ks: List<Keyframe>): Pair<Float, Float> {
        if (prop == null) return -1f to 1f
        val vs = ArrayList<Float>()
        if (mode == GraphMode.VALUE) {
            for (s in 0..80) vs += Keyframes.valueAt(ks, prop, len * s / 80)
        } else {
            for (s in 0..80) vs += speedAt(ks, prop, len * s / 80)
            vs += 0f
        }
        var lo = vs.min()
        var hi = vs.max()
        if (hi - lo < 1e-4f) {
            val d = if (prop == KProp.ROTATION) 10f else 0.1f
            lo -= d; hi += d
        }
        val pad = (hi - lo) * 0.1f
        return (lo - pad) to (hi + pad)
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(if (prop == null) 64.dp else 150.dp)
            .background(VC.Card, RoundedCornerShape(12.dp))
            .pointerInput(len, prop, mode) {
                val padL = 44.dp.toPx()
                val padR = 12.dp.toPx()
                val padV = 12.dp.toPx()
                val reach = 22.dp.toPx()
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width - padL - padR
                    val h = size.height - 2 * padV
                    fun px(ms: Long) = padL + ms.toFloat() / len * w
                    val ks = curKeys
                    val (lo, hi) = range(ks)
                    val span = (hi - lo).coerceAtLeast(1e-4f)
                    fun py(i: Int): Float =
                        if (prop == null || mode == GraphMode.SPEED) size.height / 2f
                        else padV + (hi - prop.read(ks[i].t)) / span * h
                    val idx = propIdx(ks)
                    val hit = idx.minByOrNull { (Offset(px(ks[it].timeMs), py(it)) - down.position).getDistance() }
                        ?.takeIf { (Offset(px(ks[it].timeMs), py(it)) - down.position).getDistance() <= reach }
                    if (hit != null) {
                        down.consume()
                        val start = ks
                        val hitMs = start[hit].timeMs
                        val sel0 = if (hitMs in curSel) curSel else setOf(hitMs)
                        var total = Offset.Zero
                        var dir = 0 // 1 — вбок (время), 2 — вверх-вниз (значение)
                        drag(down.id) { ch ->
                            ch.consume()
                            total += ch.positionChange()
                            if (dir == 0 && total.getDistance() > slop) {
                                dir = if (abs(total.x) >= abs(total.y) || prop == null || mode == GraphMode.SPEED) 1 else 2
                            }
                            if (dir == 1) {
                                val raw = hitMs + (total.x / w * len).toLong()
                                // Прилипание к битам, меткам и плейхеду — в радиусе 12dp.
                                val radius = (12.dp.toPx() / w * len).toLong()
                                val snapped = Keyframes.snap(raw, curSnap + curPlay, radius)
                                val ids = start.indices.filter { start[it].timeMs in sel0 }.toSet()
                                val moved = Keyframes.moveMany(start, ids, snapped - hitMs, len)
                                if (moved !== start) {
                                    // Тот же сдвиг, что сделал moveMany (он упирается в края клипа).
                                    val d = (snapped - hitMs).coerceIn(-sel0.min(), len - sel0.max())
                                    change(moved)
                                    select(sel0.map { it + d }.toSet())
                                }
                            } else if (dir == 2 && prop != null) {
                                val v0 = prop.read(start[hit].t)
                                val v = v0 - total.y / h * span
                                change(Keyframes.upsert(start, hitMs, prop.write(start[hit].t, v), 1, KProp.maskOf(prop)))
                            }
                        }
                        if (dir == 0) {
                            // Касание ромбика: выделение (несколько — в режиме «Выбор»), перемотка к ключу.
                            select(if (curMulti) (if (hitMs in curSel) curSel - hitMs else curSel + hitMs) else setOf(hitMs))
                            seek?.invoke(hitMs)
                        }
                        return@awaitEachGesture
                    }
                    // Не ромбик: касание без сдвига — участок и перемотка; свайп остаётся прокрутке панели.
                    var moved = 0f
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        moved += c.positionChange().getDistance()
                        if (moved > slop) return@awaitEachGesture
                        if (!c.pressed) break
                    }
                    val ms = ((down.position.x - padL) / w * len).toLong().coerceIn(0L, len)
                    val seg = idx.lastOrNull { ks[it].timeMs <= ms }
                    val segNext = idx.firstOrNull { ks[it].timeMs > ms }
                    if (seg != null && segNext != null) selectSeg(seg)
                    if (!curMulti) select(emptySet())
                    seek?.invoke(ms)
                }
            },
    ) {
        val padL = 44.dp.toPx()
        val padR = 12.dp.toPx()
        val padV = 12.dp.toPx()
        val w = size.width - padL - padR
        val h = size.height - 2 * padV
        fun px(ms: Long) = padL + ms.toFloat() / len * w
        val (lo, hi) = range(keys)
        val span = (hi - lo).coerceAtLeast(1e-4f)
        fun py(v: Float) = padV + (hi - v) / span * h
        val label = TextStyle(color = VC.Mute, fontSize = 10.sp, fontFamily = FontFamily.Monospace)

        // Биты — фиолетовые пунктирные линии; метки — белые.
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
        beatsMs.filter { it in 0..len }.forEach { b ->
            drawLine(VC.Aud.copy(alpha = .7f), Offset(px(b), padV / 2), Offset(px(b), size.height - padV / 2), 1.dp.toPx(), pathEffect = dash)
        }
        snapMs.filter { it in 0..len }.forEach { b ->
            drawLine(VC.Fg.copy(alpha = .35f), Offset(px(b), padV / 2), Offset(px(b), size.height - padV / 2), 1.dp.toPx(), pathEffect = dash)
        }

        if (prop != null) {
            for (k in 0..2) {
                val v = hi - (hi - lo) * k / 2f
                val y = py(v)
                drawLine(VC.Line, Offset(padL, y), Offset(padL + w, y), 1.dp.toPx())
                drawText(measurer, if (mode == GraphMode.VALUE) prop.format(v) else prop.speedLabel(v), Offset(2.dp.toPx(), y - 7.dp.toPx()), label)
            }
            if (mode == GraphMode.SPEED) drawLine(VC.Mute, Offset(padL, py(0f)), Offset(padL + w, py(0f)), 1.dp.toPx())
            val idx = propIdx(keys)
            val n = 160
            fun curve(from: Long, to: Long, color: Color, width: Float) {
                if (to <= from) return
                val path = Path()
                for (s in 0..n) {
                    val ms = from + (to - from) * s / n
                    val v = if (mode == GraphMode.VALUE) Keyframes.valueAt(keys, prop, ms) else speedAt(keys, prop, ms)
                    val p = Offset(px(ms), py(v))
                    if (s == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                drawPath(path, color, style = Stroke(width, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            if (idx.isEmpty()) curve(0, len, VC.Mute, 2.dp.toPx())
            else {
                curve(0L, keys[idx.first()].timeMs, VC.Mute, 2.dp.toPx())
                curve(keys[idx.last()].timeMs, len, VC.Mute, 2.dp.toPx())
                for (j in 0 until idx.size - 1) {
                    val sel = idx[j] == selectedSegment
                    curve(keys[idx[j]].timeMs, keys[idx[j + 1]].timeMs, if (sel) VC.Lime else VC.Fg.copy(alpha = .7f), if (sel) 3.5.dp.toPx() else 2.dp.toPx())
                }
            }
            val phX = px(playheadMs.coerceIn(0L, len))
            drawLine(VC.Fg, Offset(phX, padV / 2), Offset(phX, size.height - padV / 2), 1.dp.toPx())
            idx.forEach { i ->
                val k = keys[i]
                val y = if (mode == GraphMode.VALUE) py(prop.read(k.t)) else size.height / 2
                kgDiamond(Offset(px(k.timeMs), y), if (k.timeMs in selected) 8.dp.toPx() else 6.dp.toPx(), k.timeMs in selected, k.easing.kind == Easing.Kind.HOLD)
            }
        } else {
            val y = size.height / 2
            drawLine(VC.Line, Offset(padL, y), Offset(padL + w, y), 2.dp.toPx())
            drawText(measurer, "все", Offset(4.dp.toPx(), y - 7.dp.toPx()), label)
            val phX = px(playheadMs.coerceIn(0L, len))
            drawLine(VC.Fg, Offset(phX, padV / 2), Offset(phX, size.height - padV / 2), 1.dp.toPx())
            keys.forEach { k ->
                kgDiamond(Offset(px(k.timeMs), y), if (k.timeMs in selected) 9.dp.toPx() else 7.dp.toPx(), k.timeMs in selected, k.easing.kind == Easing.Kind.HOLD)
            }
        }
    }
}

/** Скорость изменения свойства в момент ms, единиц в секунду (центральная разность). */
fun speedAt(keys: List<Keyframe>, p: KProp, ms: Long): Float {
    // Шаг 25 мс: мельче — на графике видна дрожь от точности решения кривой Безье.
    val d = 25L
    val a = Keyframes.valueAt(keys, p, ms - d)
    val b = Keyframes.valueAt(keys, p, ms + d)
    return (b - a) / (2 * d) * 1000f
}

/** Ромбик ключа: выделенный — белый, «ступенька» — квадратом (как Hold в After Effects). */
private fun DrawScope.kgDiamond(c: Offset, r: Float, selected: Boolean, hold: Boolean) {
    val p = Path().apply {
        if (hold) { moveTo(c.x - r * .8f, c.y - r * .8f); lineTo(c.x + r * .8f, c.y - r * .8f); lineTo(c.x + r * .8f, c.y + r * .8f); lineTo(c.x - r * .8f, c.y + r * .8f) }
        else { moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y) }
        close()
    }
    drawPath(p, if (selected) VC.Fg else VC.Lime)
    drawPath(p, VC.Ink, style = Stroke(1.dp.toPx()))
}

@Composable
fun KgChip(label: String, selected: Boolean, accent: Color = VC.Lime, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .background(if (selected) accent else VC.Card, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) VC.Ink else VC.Fg, fontSize = 13.sp)
    }
}

// Диапазон оси Y редактора кривой — чтобы влез перелёт.
private const val KG_Y_MIN = -0.6f
private const val KG_Y_MAX = 1.6f

/**
 * Редактор кривой участка: ручки Безье пальцем (связанные — симметрично, или раздельно),
 * числа «влияние / скорость» как в After Effects, все готовые кривые и свои сохранённые.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KgEasingEditor(easing: Easing, onChange: (Easing) -> Unit) {
    val cur by rememberUpdatedState(easing)
    val change by rememberUpdatedState(onChange)
    var linked by remember { mutableStateOf(false) }
    val curLinked by rememberUpdatedState(linked)
    val context = LocalContext.current
    var own by remember { mutableStateOf(UserCurves.load(context)) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(170.dp)
                .background(VC.Card, RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    val pad = 16.dp.toPx()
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
                        if (!e0.isBezier) return@awaitEachGesture
                        val d1 = (handle(e0.x1, e0.y1) - down.position).getDistance()
                        val d2 = (handle(e0.x2, e0.y2) - down.position).getDistance()
                        val reach = 32.dp.toPx()
                        val active = when {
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
                            // Связанные ручки — зеркально относительно центра: плавно на входе и на выходе одинаково.
                            change(
                                when {
                                    active == 1 && curLinked -> e.withHandles(x, y, 1f - x, 1f - y)
                                    active == 1 -> e.withHandles(x, y, e.x2, e.y2)
                                    curLinked -> e.withHandles(1f - x, 1f - y, x, y)
                                    else -> e.withHandles(e.x1, e.y1, x, y)
                                },
                            )
                        }
                    }
                },
        ) {
            val pad = 16.dp.toPx()
            val side = minOf(size.width - 2 * pad, size.height - 2 * pad)
            val l = (size.width - side) / 2f
            val t = pad
            fun pt(x: Float, y: Float) = Offset(l + x * side, t + (KG_Y_MAX - y) / (KG_Y_MAX - KG_Y_MIN) * side)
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
            val path = Path()
            for (s in 0..200) {
                val x = s / 200f
                val o = pt(x, e.apply(x))
                if (s == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            }
            drawPath(path, VC.Lime, style = Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            drawCircle(VC.Fg, 3.dp.toPx(), pt(0f, 0f))
            drawCircle(VC.Fg, 3.dp.toPx(), pt(1f, 1f))
            if (e.isBezier) {
                val p1 = pt(e.x1, e.y1)
                val p2 = pt(e.x2, e.y2)
                drawLine(VC.Mute, pt(0f, 0f), p1, thin)
                drawLine(VC.Mute, pt(1f, 1f), p2, thin)
                for (h in listOf(p1, p2)) {
                    drawCircle(VC.Lime, 10.dp.toPx(), h)
                    drawCircle(VC.Ink, 4.dp.toPx(), h)
                }
            }
        }

        if (easing.isBezier) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                KgChip("Связать ручки", linked) {
                    linked = !linked
                    if (linked) change(cur.withHandles(cur.x1, cur.y1, 1f - cur.x1, 1f - cur.y1))
                }
                Text("Раздельно — вход и выход независимы", color = VC.Mute, fontSize = 11.sp, modifier = Modifier.weight(1f))
            }
            KgHandleNumbers(easing, linked) { change(it) }
        }

        Text("Готовые кривые", color = VC.Mute, fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Easing.PRESETS.forEach { p -> KgChip(p.name, p == easing) { change(p) } }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            KgChip("＋ Сохранить кривую", false, VC.Aud) {
                val name = "Моя кривая ${own.size + 1}"
                own = own + easing.copy(name = name)
                UserCurves.save(context, own)
            }
            own.forEach { p ->
                Box(
                    Modifier.heightIn(min = 44.dp)
                        .background(if (p == easing) VC.Aud else VC.Card, RoundedCornerShape(22.dp))
                        .border(1.dp, VC.Aud, RoundedCornerShape(22.dp))
                        .combinedClickable(
                            onClick = { change(p) },
                            onLongClick = { own = own - p; UserCurves.save(context, own) },
                        )
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(p.name, color = if (p == easing) VC.Ink else VC.Fg, fontSize = 13.sp) }
            }
        }
        if (own.isNotEmpty()) Text("Своя кривая: удержите, чтобы удалить", color = VC.Mute, fontSize = 11.sp)

        // «Ощущение» кривой: точка едет слева направо с выбранной плавностью.
        val infinite = rememberInfiniteTransition(label = "kgDemo")
        val prog by infinite.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "kgDemoProg")
        val u = (prog * 1.25f).coerceAtMost(1f)
        val v = easing.apply(u)
        Canvas(Modifier.fillMaxWidth().height(24.dp)) {
            val r = 6.dp.toPx()
            val y = size.height / 2f
            drawLine(VC.Line, Offset(r, y), Offset(size.width - r, y), 2.dp.toPx())
            drawCircle(VC.Lime, r, Offset(r + v.coerceIn(-0.2f, 1.2f) * (size.width - 2 * r), y))
        }
        Text(
            when (easing.kind) {
                Easing.Kind.BEZIER -> "cubic-bezier(%.2f, %.2f, %.2f, %.2f)".format(java.util.Locale.US, easing.x1, easing.y1, easing.x2, easing.y2)
                Easing.Kind.HOLD -> "Ступенька: значение держится до следующего ключа"
                Easing.Kind.SAMPLED -> "Кривая по точкам (${easing.points.size})"
            },
            color = VC.Mute, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
        )
    }
}

/**
 * Числа ручек в терминах After Effects: влияние (доля участка, %) и скорость у ключа
 * (1 — средняя скорость участка, 0 — остановка). Выход — у левого ключа, вход — у правого.
 */
@Composable
private fun KgHandleNumbers(e: Easing, linked: Boolean, onChange: (Easing) -> Unit) {
    val colors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = VC.Fg, unfocusedTextColor = VC.Fg,
        focusedContainerColor = VC.Card, unfocusedContainerColor = VC.Card,
        focusedBorderColor = VC.Lime, unfocusedBorderColor = VC.Line, cursorColor = VC.Lime,
        focusedLabelColor = VC.Lime, unfocusedLabelColor = VC.Mute,
    )
    val infOut = e.x1 * 100f
    val spdOut = if (e.x1 > 1e-4f) e.y1 / e.x1 else 0f
    val infIn = (1f - e.x2) * 100f
    val spdIn = if (1f - e.x2 > 1e-4f) (1f - e.y2) / (1f - e.x2) else 0f
    fun build(io: Float, so: Float, ii: Float, si: Float): Easing {
        val x1 = (io / 100f).coerceIn(0f, 1f)
        val x2 = (1f - ii / 100f).coerceIn(0f, 1f)
        return e.withHandles(x1, so * x1, x2, 1f - si * (1f - x2))
    }
    @Composable
    fun field(label: String, value: Float, digits: Int, modifier: Modifier, apply: (Float) -> Unit) {
        var text by remember(value) { mutableStateOf("%.${digits}f".format(java.util.Locale.US, value)) }
        OutlinedTextField(
            value = text,
            onValueChange = { s ->
                text = s
                s.replace(',', '.').toFloatOrNull()?.let(apply)
            },
            label = { Text(label, fontSize = 11.sp) }, singleLine = true, colors = colors, modifier = modifier,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        field("Выход: влияние %", infOut, 0, Modifier.weight(1f)) { v ->
            onChange(if (linked) build(v, spdOut, v, spdOut) else build(v, spdOut, infIn, spdIn))
        }
        field("Выход: скорость", spdOut, 2, Modifier.weight(1f)) { v ->
            onChange(if (linked) build(infOut, v, infOut, v) else build(infOut, v, infIn, spdIn))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        field("Вход: влияние %", infIn, 0, Modifier.weight(1f)) { v ->
            onChange(if (linked) build(v, spdIn, v, spdIn) else build(infOut, spdOut, v, spdIn))
        }
        field("Вход: скорость", spdIn, 2, Modifier.weight(1f)) { v ->
            onChange(if (linked) build(infIn, v, infIn, v) else build(infOut, spdOut, infIn, v))
        }
    }
}
