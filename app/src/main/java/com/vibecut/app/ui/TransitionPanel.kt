package com.vibecut.app.ui

import androidx.compose.ui.graphics.BlendMode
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
    val items: List<TransitionType?> = listOf(null) + TransitionType.entries

    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        VcPanelHeader("Переход", onDone)

        items.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { type ->
                    TpTile(
                        type = type,
                        selected = current?.type == type,
                        clock = clock,
                        frameA = frameA, frameB = frameB,
                        modifier = Modifier.weight(1f),
                    ) {
                        onChange(type?.let { Transition(it, (current?.durationMs ?: Transition.DEFAULT_MS).coerceIn(Transition.MIN_MS, hi)) })
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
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
            tpDrawPreview(box, type, clock.value, frameA, frameB)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            type?.title ?: "Нет", color = VC.Fg, fontSize = 11.sp, lineHeight = 13.sp,
            textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.heightIn(min = 28.dp)
        )
    }
}

/** Один кадр цикла: A, переход (уход A, приход B) или B. */
private fun DrawScope.tpDrawPreview(box: Rect, type: TransitionType?, t: Float, a: ImageBitmap?, b: ImageBitmap?) {
    // Кадры клипов «по краям» стыка: A — уходящий, B — входящий.
    fun DrawScope.tpDrawClip(box: Rect, isA: Boolean, f: TrFrame) = tpDrawClipImg(box, isA, f, if (isA) a else b)
    when {
        t < TP_A_END -> tpDrawClip(box, true, TrFrame.NONE)
        t >= TP_B_START -> tpDrawClip(box, false, TrFrame.NONE)
        else -> {
            val p = (t - TP_A_END) / (TP_B_START - TP_A_END)
            if (type == null) {
                tpDrawClip(box, p < 0.5f, TrFrame.NONE)
            } else {
                val seed = (t * TP_CYCLE_MS / 40f).toLong()
                if (type.isDissolve) {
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
            scale(f.move.scale, f.move.scale, box.center)
            rotate(f.move.rotation, box.center)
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
        if (f.fade > 0f) {
            drawRect(
                (if (f.fadeWhite) Color.White else Color.Black).copy(alpha = f.fade.coerceIn(0f, 1f)),
                box.topLeft, box.size
            )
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
