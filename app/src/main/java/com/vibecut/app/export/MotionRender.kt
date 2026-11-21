package com.vibecut.app.export

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import com.vibecut.app.model.MgDoc
import com.vibecut.app.model.MgEl
import com.vibecut.app.model.MgKind
import com.vibecut.app.model.MgState
import com.vibecut.app.model.Motion
import com.vibecut.app.model.MotionLayer
import com.vibecut.app.ui.Fonts
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val FAR = 100000f

private class MgBlock(val layout: StaticLayout, val paint: TextPaint, val w: Float, val h: Float, val len: Int)

private fun displayOf(el: MgEl, doc: MgDoc): String {
    val raw = el.literal ?: el.text?.let { doc.texts[it] } ?: ""
    return if (el.upper) raw.uppercase() else raw
}

/**
 * Раскладка текста элемента. w > 0 — перенос по словам на этой ширине; иначе строка по своей ширине,
 * а если она шире maxW — шрифт уменьшается (длинный текст не вылезает за кадр).
 */
private fun blockOf(el: MgEl, str: String, u: Float, maxW: Float): MgBlock {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = u * 0.1f * el.size
        typeface = Fonts.styled(el.font, el.font == "black", false)
    }
    val align = when {
        el.anchor < 0.25f -> Layout.Alignment.ALIGN_NORMAL
        el.anchor > 0.75f -> Layout.Alignment.ALIGN_OPPOSITE
        else -> Layout.Alignment.ALIGN_CENTER
    }
    val width = if (el.w > 0f) {
        (el.w * u).toInt().coerceAtLeast(1)
    } else {
        val natural = str.split('\n').maxOfOrNull { Layout.getDesiredWidth(it, paint) } ?: 0f
        if (natural > maxW && natural > 0f) {
            paint.textSize *= maxW / natural
            ceil(maxW).toInt().coerceAtLeast(1)
        } else ceil(natural).toInt().coerceAtLeast(1)
    }
    val layout = StaticLayout.Builder.obtain(str, 0, str.length, paint, width)
        .setAlignment(align).setIncludePad(false).setLineSpacing(0f, 0.95f).build()
    return MgBlock(layout, paint, width.toFloat(), layout.height.toFloat(), str.length)
}

/** Печать: только первые символы (как у текстовых слоёв). */
private fun drawRevealed(c: Canvas, b: MgBlock, reveal: Float) {
    if (reveal >= 1f) { b.layout.draw(c); return }
    val n = (b.len * reveal).toInt()
    if (n <= 0) return
    val lay = b.layout
    val line = lay.getLineForOffset(n - 1)
    val cut = if (n >= lay.getLineEnd(line)) FAR else lay.getPrimaryHorizontal(n)
    val top = lay.getLineTop(line).toFloat()
    val bottom = lay.getLineBottom(line).toFloat()
    c.save(); c.clipRect(-FAR, -FAR, FAR, top); lay.draw(c); c.restore()
    c.save(); c.clipRect(-FAR, top, cut, bottom); lay.draw(c); c.restore()
}

/**
 * Рисует один документ: начало координат — центр кадра (W/2, H/2) плюс сдвиг ox, oy (доли кадра),
 * масштаб scale. localMs — время от начала анимации. Единственный источник правды: превью, миниатюры и экспорт.
 */
fun drawMotionDoc(canvas: Canvas, width: Int, height: Int, doc: MgDoc, localMs: Long, ox: Float = 0f, oy: Float = 0f, scale: Float = 1f) {
    val W = width.toFloat()
    val H = height.toFloat()
    val u = min(W, H)
    val s = scale.coerceAtLeast(0.01f)
    val maxW = 0.92f * W / s
    // Раскладки текстов по ключу: по ним же меряются плашки fitText (ширина плашки = ширина ИТОГОВОГО текста).
    val blocks = HashMap<String, MgBlock>()
    fun keyBlock(key: String): MgBlock? = blocks[key] ?: run {
        val el = doc.els.firstOrNull { it.kind == MgKind.TEXT && it.text == key } ?: return null
        blockOf(el, displayOf(el, doc), u, maxW).also { blocks[key] = it }
    }
    val save = canvas.save()
    canvas.translate(W / 2 + ox * W, H / 2 + oy * H)
    canvas.scale(s, s)
    for (el in doc.els) drawEl(canvas, W, H, u, doc, el, Motion.stateAt(el, localMs), ::keyBlock, maxW)
    canvas.restoreToCount(save)
}

private fun drawEl(
    c: Canvas, W: Float, H: Float, u: Float, doc: MgDoc, el: MgEl, st: MgState,
    keyBlock: (String) -> MgBlock?, maxW: Float,
) {
    if (st.alpha <= 0.002f || st.scale <= 0.0005f) return
    val color = doc.colors[el.color] ?: 0xFFFFFFFF.toInt()
    val ux = if (el.frame) W else u
    val uy = if (el.frame) H else u
    val save = if (st.alpha < 0.999f) c.saveLayerAlpha(-FAR, -FAR, FAR, FAR, (st.alpha * 255).roundToInt())
    else c.save()
    c.translate((el.x + st.dx) * ux, (el.y + st.dy) * uy)
    c.rotate(el.rotation + st.rot)
    c.scale(st.scale, st.scale)

    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    fun withWipe(left: Float, top: Float, w: Float, h: Float, draw: () -> Unit) {
        if (st.wipe >= 1f) { draw(); return }
        if (st.wipe <= 0f) return
        c.save()
        val cut = w * st.wipe
        if (st.wipeDir > 0) c.clipRect(left - FAR / 10, -FAR, left + cut, FAR)
        else c.clipRect(left + w - cut, -FAR, left + w + FAR / 10, FAR)
        draw()
        c.restore()
    }
    fun glowPass(draw: (Paint) -> Unit, size: Float) {
        if (!el.glow) return
        val g = Paint(paint).apply { maskFilter = BlurMaskFilter(max(1f, size), BlurMaskFilter.Blur.NORMAL) }
        draw(g); draw(g)
    }
    fun shadowOn(p: Paint, size: Float) {
        if (el.shadow) p.setShadowLayer(max(1f, size * 0.12f), 0f, size * 0.05f, 0x99000000.toInt())
    }

    when (el.kind) {
        MgKind.TEXT -> {
            val raw = displayOf(el, doc)
            if (raw.isEmpty()) { c.restoreToCount(save); return }
            val shown = if (el.counter) Motion.counterText(raw, st.count) else raw
            // Счётчик раскладывается заново на каждом кадре (цифры меняются), остальное — по ключу.
            val b = if (el.counter || el.text == null) blockOf(el, shown, u, maxW) else (keyBlock(el.text) ?: blockOf(el, shown, u, maxW))
            val left = -el.anchor * b.w
            val top = -b.h / 2
            c.translate(left, top)
            val p = b.paint
            p.color = color
            withWipe(0f, 0f, b.w, b.h) {
                if (el.glow) {
                    p.maskFilter = BlurMaskFilter(max(1f, p.textSize * 0.3f), BlurMaskFilter.Blur.NORMAL)
                    drawRevealed(c, b, st.reveal); drawRevealed(c, b, st.reveal)
                    p.maskFilter = null
                }
                shadowOn(p, p.textSize)
                drawRevealed(c, b, st.reveal)
                p.clearShadowLayer()
            }
        }
        MgKind.BOX -> {
            val bw = el.fitText?.let { k -> keyBlock(k)?.let { it.w + 2 * el.pad * u } } ?: (el.w * ux)
            val bh = el.h * uy
            if (bw <= 0f || bh <= 0f) { c.restoreToCount(save); return }
            val left = -el.anchor * bw
            val r = el.radius * u
            val rect = RectF(left, -bh / 2, left + bw, bh / 2)
            if (el.stroke > 0f) { paint.style = Paint.Style.STROKE; paint.strokeWidth = el.stroke * u }
            withWipe(left, -bh / 2, bw, bh) {
                glowPass({ g -> c.drawRoundRect(rect, r, r, g) }, u * 0.03f)
                shadowOn(paint, u * 0.12f)
                c.drawRoundRect(rect, r, r, paint)
            }
        }
        MgKind.CIRCLE -> {
            val d = if (el.frame) max(el.w * W, el.h * H) else el.w * u
            glowPass({ g -> c.drawCircle(0f, 0f, d / 2, g) }, u * 0.03f)
            shadowOn(paint, u * 0.12f)
            c.drawCircle(0f, 0f, d / 2, paint)
        }
        MgKind.RING -> {
            val d = if (el.frame) max(el.w * W, el.h * H) else el.w * u
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = el.stroke * u
            paint.strokeCap = Paint.Cap.ROUND
            val rect = RectF(-d / 2, -d / 2, d / 2, d / 2)
            if (st.draw > 0f) {
                glowPass({ g -> c.drawArc(rect, -90f, 360f * st.draw, false, g) }, u * 0.03f)
                c.drawArc(rect, -90f, 360f * st.draw, false, paint)
            }
        }
        MgKind.LINE -> {
            val len = el.w * ux
            val left = -el.anchor * len
            paint.strokeWidth = el.h * uy
            paint.strokeCap = Paint.Cap.ROUND
            if (st.draw > 0f) {
                glowPass({ g -> c.drawLine(left, 0f, left + len * st.draw, 0f, g) }, u * 0.02f)
                c.drawLine(left, 0f, left + len * st.draw, 0f, paint)
            }
        }
    }
    c.restoreToCount(save)
}

/** Все видимые слои анимаций в момент timeMs (проектное время). */
fun drawMotionLayers(canvas: Canvas, width: Int, height: Int, layers: List<MotionLayer>, timeMs: Long) {
    for (l in layers) {
        if (timeMs < l.startMs || timeMs >= l.endMs) continue
        drawMotionDoc(canvas, width, height, Motion.docOf(l), timeMs - l.startMs, l.x, l.y, l.scale)
    }
}

/** Полнокадровый оверлей для экспорта: время — проектное (мкс), поверх ролика. */
fun motionOverlayEffect(layers: List<MotionLayer>, width: Int, height: Int): Effect? {
    if (layers.isEmpty()) return null
    return OverlayEffect(listOf(MotionFrameOverlay(layers, width, height)))
}

@androidx.annotation.OptIn(UnstableApi::class)
private class MotionFrameOverlay(
    private val layers: List<MotionLayer>,
    private val w: Int,
    private val h: Int,
) : BitmapOverlay() {
    private var cached: Bitmap? = null
    private var cachedKey: String? = null
    // Два холста по очереди: BitmapOverlay перезагружает текстуру только при смене ссылки на Bitmap.
    private val buffers = arrayOfNulls<Bitmap>(2)
    private var current = 0

    @Synchronized
    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val t = presentationTimeUs / 1000
        val visible = Motion.visibleAt(layers, t)
        // Анимации движутся всё время, пока видны: перерисовываем каждые ~16 мс (до 60 к/с).
        val key = if (visible.isEmpty()) "" else visible.joinToString(",") { it.id.toString() } + "@" + (t / 16)
        val old = cached
        if (old != null && key == cachedKey) return old
        val next = 1 - current
        val bmp = buffers[next] ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { buffers[next] = it }
        bmp.eraseColor(android.graphics.Color.TRANSPARENT)
        current = next
        drawMotionLayers(Canvas(bmp), w, h, visible, t)
        cached = bmp
        cachedKey = key
        return bmp
    }
}
