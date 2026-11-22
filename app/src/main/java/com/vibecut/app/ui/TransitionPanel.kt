package com.vibecut.app.ui

import androidx.compose.ui.graphics.BlendMode
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.clipPath
import com.vibecut.app.model.TrCategory
import com.vibecut.app.model.Transform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.TrFrame
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import com.vibecut.app.model.Transitions
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Цикл превью: клип A 0.6 с, переход 0.6 с, клип B 0.6 с.
private const val TP_CYCLE_MS = 1800
private const val TP_A_END = 600f / TP_CYCLE_MS
private const val TP_B_START = 1200f / TP_CYCLE_MS

/** Панель выбора перехода на стыке: сетка с живым превью, длительность, «применить ко всем». */
@Composable
fun TransitionPanel(
    current: Transition?,
    maxMs: Long,
    onChange: (Transition?) -> Unit,
    onApplyToAll: (Transition?) -> Unit,
    onDone: () -> Unit,
    /** Кадры уходящего и входящего клипов для живых превью (null — условные картинки). */
    frameA: ImageBitmap? = null,
    frameB: ImageBitmap? = null,
) {
    val hi = min(Transition.MAX_MS, maxMs).coerceAtLeast(Transition.MIN_MS)
    val canSlide = current != null && hi > Transition.MIN_MS
    // Одни часы на все плитки.
    val infinite = rememberInfiniteTransition(label = "tpClock")
    val clock = infinite.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(TP_CYCLE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "tpClockValue"
    )
    var cat by remember { mutableStateOf<TrCategory?>(null) }
    val items: List<TransitionType?> = listOf(null) + TransitionType.entries.filter { cat == null || it.category == cat }
    val color = current?.color ?: Transition.DEFAULT_COLOR

    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        VcPanelHeader("Переход", onDone)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VcChip("Все", cat == null) { cat = null }
            TrCategory.entries.forEach { c -> VcChip(c.title, cat == c) { cat = c } }
        }

        items.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { type ->
                    TpTile(
                        type = type,
                        selected = current?.type == type,
                        clock = clock,
                        frameA = frameA, frameB = frameB,
                        modifier = Modifier.weight(1f),
                        color = color,
                    ) {
                        onChange(type?.let { Transition(it, (current?.durationMs ?: Transition.DEFAULT_MS).coerceIn(Transition.MIN_MS, hi), color) })
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        if (current?.type == TransitionType.DIP_COLOR) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Цвет", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.width(48.dp))
                Transition.COLORS.forEach { c ->
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(Color(c))
                            .border(if (c == current.color) 3.dp else 1.dp, if (c == current.color) VC.Lime else VC.Line, CircleShape)
                            .clickable { onChange(current.copy(color = c)) }
                    )
                }
            }
        }
        if (current?.type?.isDissolve == true && !current.type.fadesOverlay) {
            VcHint("Оба клипа видны сразу: после стыка старый клип продолжается поверх нового. Нужен запас видео после точки склейки.")
        }

        val ms = current?.durationMs?.coerceIn(Transition.MIN_MS, hi) ?: Transition.DEFAULT_MS.coerceIn(Transition.MIN_MS, hi)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Длительность", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.width(96.dp))
            Slider(
                value = ms.toFloat(),
                onValueChange = { v ->
                    val c = current ?: return@Slider
                    onChange(c.copy(durationMs = ((v / 10f).roundToLong() * 10L).coerceIn(Transition.MIN_MS, hi)))
                },
                valueRange = Transition.MIN_MS.toFloat()..(if (hi > Transition.MIN_MS) hi.toFloat() else Transition.MIN_MS + 1f),
                enabled = canSlide,
                colors = SliderDefaults.colors(
                    thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line,
                    disabledThumbColor = VC.Mute, disabledActiveTrackColor = VC.Line, disabledInactiveTrackColor = VC.Line
                ),
                modifier = Modifier.weight(1f).heightIn(min = 44.dp)
            )
            Text(
                if (current == null) "—" else "${((ms / 100f).roundToInt() / 10f).toString().replace('.', ',')} с",
                color = if (current == null) VC.Mute else VC.Fg,
                fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                textAlign = TextAlign.End, modifier = Modifier.width(48.dp)
            )
        }

        Box(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card)
                .clickable { onApplyToAll(current) },
            contentAlignment = Alignment.Center
        ) { Text("Применить ко всем стыкам", color = VC.Fg, fontSize = 13.sp) }

        Text(
            current?.type?.hint ?: "Без перехода: жёсткая склейка клипов.",
            color = VC.Mute, fontSize = 11.sp, lineHeight = 15.sp
        )
    }
}

@Composable
private fun TpTile(
    type: TransitionType?,
    selected: Boolean,
    clock: State<Float>,
    frameA: ImageBitmap?,
    frameB: ImageBitmap?,
    modifier: Modifier,
    color: Int = Transition.DEFAULT_COLOR,
    onClick: () -> Unit,
) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(VC.Card)
            .border(2.dp, if (selected) VC.Lime else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable { onClick() }.padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(8.dp))) {
            drawRect(Color.Black)
            val h = size.height
            val w = h * 9f / 16f
            val box = Rect(Offset((size.width - w) / 2f, 0f), Size(w, h))
            tpDrawPreview(box, type, clock.value, frameA, frameB, color)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            type?.title ?: "Нет", color = VC.Fg, fontSize = 11.sp, lineHeight = 13.sp,
            textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.heightIn(min = 28.dp)
        )
    }
}

/** Один кадр цикла: A, переход (уход A, приход B) или B. */
private fun DrawScope.tpDrawPreview(box: Rect, type: TransitionType?, t: Float, a: ImageBitmap?, b: ImageBitmap?, color: Int = Transition.DEFAULT_COLOR) {
    // Кадры клипов «по краям» стыка: A — уходящий, B — входящий. Цвет «Через цвет» — выбранный.
    fun DrawScope.tpDrawClip(box: Rect, isA: Boolean, f: TrFrame) =
        tpDrawClipImg(box, isA, if (f.fadeColor != 0) f.copy(fadeColor = color) else f, if (isA) a else b)
    when {
        t < TP_A_END -> tpDrawClip(box, true, TrFrame.NONE)
        t >= TP_B_START -> tpDrawClip(box, false, TrFrame.NONE)
        else -> {
            val p = (t - TP_A_END) / (TP_B_START - TP_A_END)
            if (type == null) {
                tpDrawClip(box, p < 0.5f, TrFrame.NONE)
            } else {
                val seed = (t * TP_CYCLE_MS / 40f).toLong()
                if (type.isDissolve && !type.fadesOverlay) {
                    // Наложение с маской или движением: B снизу, A сверху — сдвинут, повёрнут гранью или вырезан фигурой.
                    tpDrawClip(box, false, Transitions.half(type, false, p, seed))
                    val ov = Transitions.overlap(type, p)
                    when (val m = ov?.mask ?: 0) {
                        0 -> tpDrawClip(box, true, TrFrame(move = Transform(x = ov?.shiftX ?: 0f, y = ov?.shiftY ?: 0f), face = ov?.face ?: 0, faceDeg = ov?.faceDeg ?: 0f))
                        5 -> {
                            drawContext.canvas.saveLayer(box, Paint().apply { alpha = 1f - (ov?.e ?: p) })
                            tpDrawClip(box, true, TrFrame.NONE)
                            drawContext.canvas.restore()
                        }
                        else -> {
                            tpDrawClip(box, true, TrFrame.NONE)
                            clipPath(tpShapePath(m, ov?.e ?: p, box)) { tpDrawClip(box, false, TrFrame.NONE) }
                        }
                    }
                } else if (type.isDissolve) {
                    // Растворение: B снизу, A сверху тает — оба «клипа» видны одновременно.
                    tpDrawClip(box, false, Transitions.half(type, false, p, seed))
                    drawContext.canvas.saveLayer(box, Paint().apply { alpha = Transitions.dissolveAlpha((p * 1000).toLong(), 1000L) })
                    tpDrawClip(box, true, TrFrame.NONE)
                    drawContext.canvas.restore()
                } else if (p < 0.5f) tpDrawClip(box, true, Transitions.half(type, true, p * 2f, seed))
                else tpDrawClip(box, false, Transitions.half(type, false, (p - 0.5f) * 2f, seed))
            }
        }
    }
}

/** Рисует «клип» с применённым кадром перехода внутри обрезанной рамки 9:16. */
private fun DrawScope.tpDrawClipImg(box: Rect, isA: Boolean, f: TrFrame, img: ImageBitmap?) {
    fun DrawScope.tpBody(box: Rect, isA: Boolean, alpha: Float, tint: Color?) = tpBodyImg(box, isA, alpha, tint, img)
    clipRect(box.left, box.top, box.right, box.bottom) {
        withTransform({
            translate(f.move.x * box.width, f.move.y * box.height)
            scale(f.move.scale, f.move.scale * f.move.sy, box.center)
            rotate(f.move.rotation, box.center)
            // 3D-грань условно: сжатие по ширине (переворот — у центра, куб — у своего ребра).
            val th = Math.toRadians(f.faceDeg.toDouble())
            when (f.face) {
                Transitions.FACE_FLIP -> scale(abs(cos(th)).toFloat().coerceAtLeast(0.001f), 1f, box.center)
                Transitions.FACE_CUBE_OLD -> scale(cos(th).toFloat().coerceAtLeast(0.001f), 1f, Offset(box.left, box.center.y))
                Transitions.FACE_CUBE_NEW -> scale(sin(th).toFloat().coerceAtLeast(0.001f), 1f, Offset(box.right, box.center.y))
            }
        }) {
            tpBody(box, isA, 1f, null)
            val w = box.width
            val hh = box.height
            if (f.blur > 0f) {
                val d = f.blur * w * 0.10f
                for ((dx, dy) in listOf(-d to 0f, d to 0f, 0f to -d, 0f to d)) {
                    translate(dx, dy) { tpBody(box, isA, 0.22f, null) }
                }
            }
            if (f.zoomBlur > 0f) {
                for (k in 1..3) {
                    val s = 1f + f.zoomBlur * 0.10f * k
                    scale(s, s, box.center) { tpBody(box, isA, 0.22f, null) }
                }
            }
            if (f.dirBlurX != 0f || f.dirBlurY != 0f) {
                for (k in 1..4) {
                    val q = k / 4f
                    translate(-f.dirBlurX * hh * q * 0.6f, -f.dirBlurY * hh * q * 0.6f) { tpBody(box, isA, 0.2f, null) }
                }
            }
            if (f.rgb > 0f) {
                val d = f.rgb * w * 0.10f
                translate(-d, 0f) { tpBody(box, isA, 0.6f, Color(0xFFFF2A2A)) }
                translate(d, 0f) { tpBody(box, isA, 0.6f, Color(0xFF2A6BFF)) }
            }
            if (f.glitch > 0f) {
                // Полосы со сдвигом: положение и величина зависят от зерна.
                for (i in 0 until 4) {
                    val r = abs((f.seed * 31 + i * 17) * 7919 % 100) / 100f
                    val top = box.top + box.height * ((i * 0.25f + r * 0.1f).coerceIn(0f, 0.9f))
                    val band = box.height * (0.06f + 0.06f * r)
                    val dx = (if ((f.seed + i) % 2 == 0) 1f else -1f) * f.glitch * w * (0.15f + 0.3f * r)
                    clipRect(box.left - w, top, box.right + w, top + band) {
                        translate(dx, 0f) { tpBody(box, isA, 1f, null) }
                    }
                }
            }
        }
        if (f.pixel > 0f) {
            // Пикселизация условно: сетка крупных клеток поверх кадра.
            val cell = box.height * 0.1f * f.pixel * f.pixel + 2f
            var x = box.left
            while (x < box.right) { drawLine(Color.Black.copy(alpha = .35f * f.pixel), Offset(x, box.top), Offset(x, box.bottom), 1f); x += cell }
            var y = box.top
            while (y < box.bottom) { drawLine(Color.Black.copy(alpha = .35f * f.pixel), Offset(box.left, y), Offset(box.right, y), 1f); y += cell }
        }
        if (f.leak > 0f) {
            drawRect(
                Brush.radialGradient(listOf(Color(0xFFFFA040).copy(alpha = f.leak), Color(0xFFFF4060).copy(alpha = f.leak * .5f), Color.Transparent),
                    center = Offset(box.left + box.width * (0.1f + 0.7f * f.leak), box.top + box.height * 0.35f), radius = box.height * 0.6f),
                box.topLeft, box.size, blendMode = BlendMode.Screen
            )
        }
        if (f.burn > 0f) {
            drawRect(
                Brush.radialGradient(listOf(Color(0xFFFFF4D8), Color(0xFFFF6A10), Color.Transparent),
                    center = box.center, radius = box.height * (0.05f + 0.7f * f.burn)),
                box.topLeft, box.size, alpha = f.burn.coerceIn(0f, 1f)
            )
        }
        if (f.fade > 0f) {
            val c = when {
                f.fadeColor != 0 -> Color(f.fadeColor)
                f.fadeWhite -> Color.White
                else -> Color.Black
            }
            drawRect(c.copy(alpha = f.fade.coerceIn(0f, 1f)), box.topLeft, box.size)
        }
    }
}

/** Тело «клипа»: градиент и простые фигуры, чтобы было видно движение. tint — только силуэт фигур. */
private fun DrawScope.tpBodyImg(box: Rect, isA: Boolean, alpha: Float, tint: Color?, img: ImageBitmap?) {
    // Есть кадр клипа — показываем его (с цветным оттенком для RGB-сдвига), иначе условную картинку.
    if (img != null) {
        drawFrameCover(img, box, alpha, tint, if (tint != null) BlendMode.Plus else BlendMode.SrcOver)
        return
    }
    val c1 = if (isA) Color(0xFFB6FF3C) else Color(0xFF7C5CFF)
    val c2 = if (isA) Color(0xFF3C8F2A) else Color(0xFFFF5C8A)
    if (tint == null) {
        drawRect(
            Brush.linearGradient(listOf(c1, c2), start = box.topLeft, end = box.bottomRight),
            box.topLeft, box.size, alpha = alpha
        )
    }
    val shapeColor = tint ?: Color.White.copy(alpha = 0.85f)
    val r = box.width * 0.26f
    drawCircle(shapeColor, r, box.center, alpha = alpha)
    drawRect(
        shapeColor,
        Offset(box.left + box.width * 0.12f, box.bottom - box.height * 0.22f),
        Size(box.width * 0.76f, box.height * 0.07f),
        alpha = alpha
    )
}

/** Фигура шторки в превью панели: B виден внутри. Размеры — как в шейдере наложения (OverlapEffect). */
private fun tpShapePath(mask: Int, e: Float, box: Rect): androidx.compose.ui.graphics.Path {
    val path = androidx.compose.ui.graphics.Path()
    val c = box.center
    val hh = box.height / 2f
    val fa = box.width / box.height
    val big = (kotlin.math.hypot(fa, 1f) * hh)
    val k = e.toDouble().pow(1.3).toFloat()
    when (mask) {
        1 -> path.addOval(Rect(c, big * 1.03f * e))
        2 -> {
            // Полуплоскость слева от косой линии; линия едет слева направо.
            val dx = 1f; val dy = -0.35f
            val n = kotlin.math.hypot(dx, dy)
            val ux = dx / n; val uy = dy / n
            val l = (kotlin.math.abs(fa * ux) + kotlin.math.abs(uy) + 0.03f) * hh
            val edge = -l + 2f * l * e
            val px = c.x + ux * edge; val py = c.y + uy * edge
            val far = box.height * 4f
            path.moveTo(px - uy * far, py + ux * far)
            path.lineTo(px + uy * far, py - ux * far)
            path.lineTo(px + uy * far - ux * far, py - ux * far - uy * far)
            path.lineTo(px - uy * far - ux * far, py + ux * far - uy * far)
            path.close()
        }
        3 -> {
            val r = k * big * 2.9f
            val ri = r * 0.38f
            for (i in 0 until 10) {
                val a = -PI / 2 + i * PI / 5
                val rr = if (i % 2 == 0) r else ri
                val x = c.x + (cos(a) * rr).toFloat(); val y = c.y + (sin(a) * rr).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
        4 -> {
            val sc = k * big * 2.6f / 17f
            for (i in 0..64) {
                val t = i / 64.0 * 2 * PI
                val x = 16 * sin(t).pow(3)
                val y = 13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)
                val px = c.x + (x * sc).toFloat(); val py = c.y - (y * sc).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
        }
    }
    return path
}
