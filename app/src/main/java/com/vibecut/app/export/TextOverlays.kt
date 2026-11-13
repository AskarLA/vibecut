package com.vibecut.app.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers

private const val LINE_SPACING = 1.15f

private fun layerPaint(l: TextLayer, height: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = height / 14f * l.size
    typeface = if (l.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    textAlign = Paint.Align.CENTER
}

/** Границы текстового блока слоя в пикселях кадра (для рамки выделения в превью). */
fun textLayerBounds(l: TextLayer, width: Int, height: Int): RectF {
    val p = layerPaint(l, height)
    val lines = l.text.split('\n')
    val lh = p.textSize * LINE_SPACING
    val w = lines.maxOf { p.measureText(it) }
    val h = lh * lines.size
    val cx = width / 2f + l.x * width
    val cy = height / 2f + l.y * height
    return RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
}

/** Единственный источник правды о виде текста: им рисуют и превью, и экспорт. */
fun drawTextLayers(canvas: Canvas, width: Int, height: Int, layers: List<TextLayer>) {
    for (l in layers) {
        if (l.text.isEmpty()) continue
        val p = layerPaint(l, height)
        val lines = l.text.split('\n')
        val lh = p.textSize * LINE_SPACING
        val cx = width / 2f + l.x * width
        val cy = height / 2f + l.y * height
        val top = cy - lh * lines.size / 2f
        val fm = p.fontMetrics
        val stroke = Paint(p).apply {
            style = Paint.Style.STROKE
            strokeWidth = p.textSize * 0.14f
            strokeJoin = Paint.Join.ROUND
            color = 0xFF000000.toInt()
        }
        p.style = Paint.Style.FILL
        p.color = l.colorArgb
        if (l.shadow) p.setShadowLayer(p.textSize * 0.12f, 0f, p.textSize * 0.05f, 0xCC000000.toInt())
        lines.forEachIndexed { i, line ->
            // Базовая линия так, чтобы строка визуально стояла по центру своей ячейки.
            val base = top + lh * i + lh / 2f - (fm.ascent + fm.descent) / 2f
            if (l.outline) canvas.drawText(line, cx, base, stroke)
            canvas.drawText(line, cx, base, p)
        }
    }
}

/**
 * Один полнокадровый оверлей. Время — проектное (мкс), эффект ставится на уровне композиции.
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
    private var cachedIds: List<Long>? = null

    // Настройки по умолчанию (OverlaySettings): scale = (1,1), оба якоря = (0,0), поворот 0,
    // альфа 1. Оверлей w×h на кадре w×h при scale 1 занимает весь кадр — отдельные настройки не нужны.
    @Synchronized
    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val visible = TextLayers.visibleAt(layers, presentationTimeUs / 1000)
        val ids = visible.map { it.id }
        val old = cached
        if (old != null && ids == cachedIds) return old
        // Нужен НОВЫЙ экземпляр: BitmapOverlay перезагружает текстуру только при смене ссылки.
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawTextLayers(Canvas(bmp), w, h, visible)
        cached = bmp
        cachedIds = ids
        return bmp
    }
}
