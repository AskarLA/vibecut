package com.vibecut.app.export

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import com.vibecut.app.model.KaraokeMode
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.TextAlignment
import com.vibecut.app.model.TextAnim
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers
import com.vibecut.app.model.Transform
import com.vibecut.app.ui.Fonts
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val BIG = 100000f

/** Готовая раскладка текста слоя: размеры в пикселях кадра. */
/**
 * layout — текст без цветовых выделений (для обводки и тени: иначе выделенное слово обводилось бы своим цветом);
 * fill — тот же текст с цветом выделенного слова (для заливки). Без выделения это один и тот же объект.
 */
private class TextBlock(val layout: StaticLayout, val fill: StaticLayout, val paint: TextPaint, val w: Float, val h: Float, val len: Int)

private fun displayText(l: TextLayer): String {
    val t = if (l.uppercase) l.text.uppercase() else l.text
    // Эмодзи — после текста: номера символов выделенного слова от этого не сдвигаются.
    return if (l.emoji.isEmpty()) t else "$t ${l.emoji}"
}

/**
 * Караоке: на момент timeMs выделенным словом становится звучащее. Для BOX слово ещё и тёмное —
 * плашку цвета выделения под ним рисует drawLayer. Остальные режимы — слой как есть.
 */
private fun withKaraoke(l: TextLayer, timeMs: Long?): TextLayer {
    if (l.karaoke == KaraokeMode.NONE || timeMs == null) return l
    val ranges = TextLayers.wordRanges(l.text)
    val i = TextLayers.activeWord(l, timeMs)
    val r = ranges.getOrNull(i) ?: return l
    return l.copy(accentFrom = r.first, accentTo = r.last + 1, accentColor = if (l.karaoke == KaraokeMode.BOX) 0xFF0B0C08.toInt() else l.accentColor)
}

private fun buildBlock(l: TextLayer, frameW: Int, frameH: Int): TextBlock {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = frameH / 14f * l.size
        typeface = Fonts.styled(l.fontId, l.bold, l.italic)
        letterSpacing = l.letterSpacing
    }
    val text = displayText(l)
    // Без переноса, пока текст влезает в 92% кадра; дальше переносим по словам.
    val desired = Layout.getDesiredWidth(text, paint)
    val width = kotlin.math.ceil(min(desired, frameW * 0.92f)).toInt().coerceAtLeast(1)
    val align = when (l.align) {
        TextAlignment.LEFT -> Layout.Alignment.ALIGN_NORMAL
        TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
        TextAlignment.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
    }
    fun layoutOf(t: CharSequence) = StaticLayout.Builder.obtain(t, 0, t.length, paint, width)
        .setAlignment(align)
        .setLineSpacing(0f, l.lineHeight)
        .setIncludePad(false)
        .build()
    val layout = layoutOf(text)
    val from = l.accentFrom.coerceIn(0, text.length)
    val to = l.accentTo.coerceIn(from, text.length)
    val fill = if (l.accentFrom >= 0 && to > from && l.gradient == null) {
        layoutOf(android.text.SpannableString(text).apply {
            setSpan(android.text.style.ForegroundColorSpan(l.accentColor), from, to, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        })
    } else layout
    return TextBlock(layout, fill, paint, width.toFloat(), layout.height.toFloat(), text.length)
}

private fun keyAt(l: TextLayer, timeMs: Long?): Transform =
    Keyframes.at(l.keyframes, ((timeMs ?: l.startMs) - l.startMs).coerceAtLeast(0L))

/** Границы текстового блока слоя в пикселях кадра (для рамки выделения в превью); анимации не учитываются. */
fun textLayerBounds(l: TextLayer, width: Int, height: Int, timeMs: Long? = null): RectF {
    val b = buildBlock(l, width, height)
    val kf = keyAt(l, timeMs)
    val pad = if (l.boxEnabled) l.boxPadding * b.paint.textSize else 0f
    val s = kf.scale.coerceAtLeast(0.001f)
    val hw = (b.w / 2 + pad) * s
    val hh = (b.h / 2 + pad) * s * kf.sy
    val a = Math.toRadians((l.rotation + kf.rotation).toDouble())
    val ex = abs(cos(a)).toFloat() * hw + abs(sin(a)).toFloat() * hh
    val ey = abs(sin(a)).toFloat() * hw + abs(cos(a)).toFloat() * hh
    val cx = width / 2f + (l.x + kf.x) * width
    val cy = height / 2f + (l.y + kf.y) * height
    return RectF(cx - ex, cy - ey, cx + ex, cy + ey)
}

/** Состояние анимации: что она делает с текстом в данный момент. */
private class AnimState {
    var alpha = 1f
    var scale = 1f
    var dy = 0f      // сдвиг вниз, доли высоты кадра
    var blur = 0f    // размытие, em
    var reveal = 1f  // доля показанных символов
}

private fun easeOut(p: Float) = 1f - (1f - p).pow(3)
private fun easeBack(p: Float): Float {
    val c = 1.70158f
    val q = p - 1f
    return 1f + (c + 1f) * q * q * q + c * q * q
}

/** p: 0 — скрыт, 1 — показан полностью. */
private fun applyAnim(a: TextAnim, p: Float, s: AnimState) {
    if (a == TextAnim.NONE || p >= 1f) return
    when (a) {
        TextAnim.NONE -> {}
        TextAnim.FADE -> s.alpha *= p
        TextAnim.POP -> { s.scale *= 0.4f + 0.6f * easeBack(p); s.alpha *= min(1f, p * 4f) }
        TextAnim.SLIDE_UP -> { s.dy += (1f - easeOut(p)) * 0.06f; s.alpha *= p }
        TextAnim.TYPEWRITER -> s.reveal = min(s.reveal, p)
        TextAnim.BLUR_IN -> { s.blur = max(s.blur, (1f - p) * 0.35f); s.alpha *= p }
        TextAnim.SCALE -> { s.scale *= 1f + (1f - easeOut(p)) * 1.5f; s.alpha *= min(1f, p * 3f) }
        TextAnim.BOUNCE -> {
            s.scale *= 1f - exp(-6f * p) * cos(11f * p)
            s.alpha *= min(1f, p * 5f)
        }
    }
}

/** true — вид слоя в этот момент не меняется со временем (кадр можно не перерисовывать). */
internal fun textLayerIsStaticAt(l: TextLayer, timeMs: Long): Boolean {
    val local = timeMs - l.startMs
    val dur = l.endMs - l.startMs
    // Караоке здесь «статично»: меняется только на границе слов — это учитывает ключ кадра (номер звучащего слова).
    return l.keyframes.isEmpty() &&
        (l.animIn == TextAnim.NONE || local >= l.animInMs) &&
        (l.animOut == TextAnim.NONE || dur - local >= l.animOutMs)
}

/** Рисует текст блока; reveal < 1 — только первые символы (печатная машинка). */
private fun drawRevealed(canvas: Canvas, b: TextBlock, reveal: Float, layout: StaticLayout = b.layout) {
    if (reveal >= 1f) { layout.draw(canvas); return }
    val n = (b.len * reveal).toInt()
    if (n <= 0) return
    val line = layout.getLineForOffset(n - 1)
    val cut = if (n >= layout.getLineEnd(line)) BIG else layout.getPrimaryHorizontal(n)
    val top = layout.getLineTop(line).toFloat()
    val bottom = layout.getLineBottom(line).toFloat()
    // Строки выше текущей целиком, в текущей — до правого края последнего показанного символа.
    canvas.save()
    canvas.clipRect(-BIG, -BIG, BIG, top)
    layout.draw(canvas)
    canvas.restore()
    canvas.save()
    canvas.clipRect(-BIG, top, cut, bottom)
    layout.draw(canvas)
    canvas.restore()
}

/**
 * Единственный источник правды о виде текста: им рисуют и превью, и экспорт.
 * timeMs — проектное время; null — «без анимаций» (слой в покое, ключи на нулевом кадре).
 */
fun drawTextLayers(canvas: Canvas, width: Int, height: Int, layers: List<TextLayer>, timeMs: Long? = null) {
    for (l in layers) {
        if (l.text.isEmpty()) continue
        drawLayer(canvas, width, height, l, timeMs)
    }
}

private fun drawLayer(canvas: Canvas, width: Int, height: Int, layer: TextLayer, timeMs: Long?) {
    val l = withKaraoke(layer, timeMs)
    val st = AnimState()
    if (timeMs != null) {
        val local = (timeMs - l.startMs).coerceAtLeast(0L)
        val dur = l.endMs - l.startMs
        if (l.animIn != TextAnim.NONE && l.animInMs > 0)
            applyAnim(l.animIn, (local.toFloat() / l.animInMs).coerceIn(0f, 1f), st)
        if (l.animOut != TextAnim.NONE && l.animOutMs > 0)
            applyAnim(l.animOut, ((dur - local).toFloat() / l.animOutMs).coerceIn(0f, 1f), st)
    }
    val kf0 = keyAt(l, timeMs)
    val alpha = (l.opacity * st.alpha * kf0.opacity).coerceIn(0f, 1f)
    if (alpha <= 0.002f) return
    val kf = kf0
    val b = buildBlock(l, width, height)
    val p = b.paint
    val size = p.textSize

    val cx = width / 2f + (l.x + kf.x) * width
    val cy = height / 2f + (l.y + kf.y + st.dy) * height
    val scale = (st.scale * kf.scale).coerceAtLeast(0.001f)

    // Прозрачность слоя — на всю группу (плашка, тень, текст), а не на каждый проход отдельно.
    val restore = if (alpha < 0.999f) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (alpha * 255).roundToInt())
    else canvas.save()
    canvas.translate(cx, cy)
    canvas.rotate(l.rotation + kf.rotation)
    canvas.scale(scale, scale * kf.sy)
    canvas.translate(-b.w / 2, -b.h / 2)

    // Плашка за текстом.
    if (l.boxEnabled) {
        val pad = l.boxPadding * size
        val r = l.boxRadius * size
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = l.boxColor
            this.alpha = (android.graphics.Color.alpha(l.boxColor) * l.boxOpacity).roundToInt().coerceIn(0, 255)
        }
        canvas.drawRoundRect(-pad, -pad, b.w + pad, b.h + pad, r, r, boxPaint)
    }

    // Караоке «плашка»: скруглённый прямоугольник цвета выделения под звучащим словом (для каждой его строки).
    if (layer.karaoke == KaraokeMode.BOX && l.accentFrom >= 0 && l.accentTo > l.accentFrom) {
        val lay = b.layout
        val from = l.accentFrom.coerceIn(0, b.len)
        val to = l.accentTo.coerceIn(from, b.len)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = layer.accentColor }
        val padX = size * 0.12f
        val r = size * 0.18f
        var line = lay.getLineForOffset(from)
        val last = lay.getLineForOffset((to - 1).coerceAtLeast(from))
        while (line <= last) {
            val s = maxOf(from, lay.getLineStart(line))
            val e = minOf(to, lay.getLineEnd(line))
            val x1 = lay.getPrimaryHorizontal(s)
            val x2 = if (e >= lay.getLineEnd(line)) lay.getLineRight(line) else lay.getPrimaryHorizontal(e)
            canvas.drawRoundRect(minOf(x1, x2) - padX, lay.getLineTop(line).toFloat(), maxOf(x1, x2) + padX, lay.getLineBottom(line).toFloat(), r, r, boxPaint)
            line++
        }
    }

    // Свечение: размытая копия за текстом, два прохода для яркости.
    if (l.glow) {
        p.style = Paint.Style.FILL
        p.shader = null
        p.clearShadowLayer()
        p.color = l.glowColor
        p.maskFilter = BlurMaskFilter((l.glowRadius * size).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        drawRevealed(canvas, b, st.reveal)
        drawRevealed(canvas, b, st.reveal)
    }

    p.maskFilter = if (st.blur > 0.01f) BlurMaskFilter(st.blur * size, BlurMaskFilter.Blur.NORMAL) else null

    val hasStroke = l.outline && l.outlineWidth > 0f
    fun shadowOn() {
        if (l.shadow) p.setShadowLayer((l.shadowBlur * size).coerceAtLeast(0.5f), l.shadowDx * size, l.shadowDy * size, l.shadowColor)
        else p.clearShadowLayer()
    }
    // Обводка (тень отбрасывает она, чтобы не двоилась), затем заливка.
    if (hasStroke) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = l.outlineWidth * size
        p.strokeJoin = Paint.Join.ROUND
        p.shader = null
        p.color = l.outlineColor
        shadowOn()
        drawRevealed(canvas, b, st.reveal)
    }
    p.style = Paint.Style.FILL
    val g = l.gradient
    if (g != null) {
        val a = Math.toRadians(g.angleDeg.toDouble())
        val dx = cos(a).toFloat()
        val dy = sin(a).toFloat()
        val half = abs(dx) * b.w / 2 + abs(dy) * b.h / 2
        val mx = b.w / 2
        val my = b.h / 2
        p.shader = LinearGradient(mx - dx * half, my - dy * half, mx + dx * half, my + dy * half, g.from, g.to, Shader.TileMode.CLAMP)
        p.color = 0xFF000000.toInt()
    } else {
        p.shader = null
        p.color = l.colorArgb
    }
    if (hasStroke) p.clearShadowLayer() else shadowOn()
    drawRevealed(canvas, b, st.reveal, b.fill)

    canvas.restoreToCount(restore)
}

/**
 * Один полнокадровый оверлей. Время — проектное (мкс), эффект ставится на уровне композиции.
 * Шрифты должны быть загружены заранее: Fonts.preload(context, ids) перед запуском экспорта.
 */
fun textOverlayEffect(layers: List<TextLayer>, width: Int = 1080, height: Int = 1920): Effect? {
    if (layers.isEmpty()) return null
    return OverlayEffect(listOf(TextFrameOverlay(layers, width, height)))
}

@androidx.annotation.OptIn(UnstableApi::class)
private class TextFrameOverlay(
    private val layers: List<TextLayer>,
    private val w: Int,
    private val h: Int,
) : BitmapOverlay() {
    private var cached: Bitmap? = null
    private var cachedKey: String? = null
    // Два холста по очереди: новый кадр текста рисуется в свободный, без выделения 8 МБ памяти на каждый кадр.
    // Чередование нужно потому, что BitmapOverlay перезагружает текстуру только при смене ссылки на Bitmap;
    // прошлый холст к этому моменту уже загружен в текстуру, его можно перерисовывать.
    private val buffers = arrayOfNulls<Bitmap>(2)
    private var current = 0

    // Настройки по умолчанию (OverlaySettings): scale = (1,1), оба якоря = (0,0), поворот 0,
    // альфа 1. Оверлей w×h на кадре w×h при scale 1 занимает весь кадр — отдельные настройки не нужны.
    @Synchronized
    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val t = presentationTimeUs / 1000
        val visible = TextLayers.visibleAt(layers, t)
        // Пока ничего не движется — кадр общий; иначе перерисовываем каждые ~33 мс.
        val dynamic = visible.any { !textLayerIsStaticAt(it, t) }
        // Караоке: кадр меняется, только когда загорается следующее слово.
        val words = visible.filter { it.karaoke != KaraokeMode.NONE }.joinToString(",") { "${it.id}:${TextLayers.activeWord(it, t)}" }
        val key = visible.joinToString(",") { it.id.toString() } + "|$words" + if (dynamic) "@${t / 33}" else ""
        val old = cached
        if (old != null && key == cachedKey) return old
        val next = 1 - current
        val bmp = buffers[next] ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { buffers[next] = it }
        bmp.eraseColor(android.graphics.Color.TRANSPARENT)
        current = next
        drawTextLayers(Canvas(bmp), w, h, visible, t)
        cached = bmp
        cachedKey = key
        return bmp
    }
}
