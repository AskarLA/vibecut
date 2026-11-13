package com.vibecut.app.model

import java.util.concurrent.atomic.AtomicLong

/**
 * Текстовый слой поверх видео. Время — ПРОЕКТНОЕ (мс).
 * x, y — центр текста в долях кадра от центра: 0,0 — центр, +0.5 — правый/нижний край.
 * size 1f ≈ высота текста 1/14 высоты кадра.
 */
data class TextLayer(
    val id: Long,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val x: Float = 0f,
    val y: Float = 0f,
    val size: Float = 1f,
    val colorArgb: Int = 0xFFF4F5F0.toInt(),
    val bold: Boolean = true,
    val outline: Boolean = false,
    val shadow: Boolean = true,
)

val TEXT_COLORS: List<Int> = listOf(
    0xFFF4F5F0.toInt(),
    0xFFB6FF3C.toInt(),
    0xFF22C7C7.toInt(),
    0xFFFF5C8A.toInt(),
    0xFFFFB020.toInt(),
    0xFF7C5CFF.toInt(),
)

object TextLayers {
    private const val MIN_LEN_MS = 500L
    private const val DEFAULT_LEN_MS = 3000L
    private val counter = AtomicLong(1)

    fun nextId(): Long = counter.getAndIncrement()

    fun visibleAt(layers: List<TextLayer>, timeMs: Long): List<TextLayer> =
        layers.filter { timeMs >= it.startMs && timeMs < it.endMs && it.text.isNotBlank() }

    fun newAt(timeMs: Long, projectMs: Long): TextLayer {
        val total = projectMs.coerceAtLeast(MIN_LEN_MS)
        val start = timeMs.coerceIn(0L, total - MIN_LEN_MS)
        val end = (start + DEFAULT_LEN_MS).coerceAtMost(total)
        return clamp(TextLayer(nextId(), "Текст", start, end), projectMs)
    }

    /** Держит слой внутри проекта и не даёт ему стать короче 500 мс. */
    fun clamp(layer: TextLayer, projectMs: Long): TextLayer {
        val total = projectMs.coerceAtLeast(MIN_LEN_MS)
        val start = layer.startMs.coerceIn(0L, total - MIN_LEN_MS)
        val end = layer.endMs.coerceIn(start + MIN_LEN_MS, total)
        return layer.copy(
            startMs = start,
            endMs = end,
            x = layer.x.coerceIn(-0.5f, 0.5f),
            y = layer.y.coerceIn(-0.5f, 0.5f),
            size = layer.size.coerceIn(0.3f, 3f),
        )
    }
}
