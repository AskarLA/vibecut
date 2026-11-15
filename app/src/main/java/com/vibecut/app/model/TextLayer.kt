package com.vibecut.app.model

import java.util.concurrent.atomic.AtomicLong

enum class TextAlignment { LEFT, CENTER, RIGHT }

/** Анимация появления/исчезновения текста. */
enum class TextAnim(val label: String) {
    NONE("Нет"), FADE("Появление"), POP("Выскок"), SLIDE_UP("Снизу"),
    TYPEWRITER("Печать"), BLUR_IN("Из размытия"), SCALE("Наезд"), BOUNCE("Пружина"),
}

/** Градиентная заливка: angleDeg 0 — слева направо, 90 — сверху вниз. */
data class TextGradient(val from: Int, val to: Int, val angleDeg: Float = 90f)

/**
 * Текстовый слой поверх видео. Время — ПРОЕКТНОЕ (мс).
 * x, y — центр текста в долях кадра от центра: 0,0 — центр, +0.5 — правый/нижний край.
 * size 1f ≈ высота текста 1/14 высоты кадра.
 * Все размеры эффектов (обводка, тень, свечение, отступ фона) — в «em», то есть в долях размера шрифта,
 * чтобы вид не зависел от разрешения кадра.
 * keyframes: время от начала слоя; Transform — добавка: x/y складываются с x/y слоя, scale умножает,
 * rotation прибавляется к rotation слоя.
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
    /** Обводка включена (для старых проектов — просто флаг, ширина и цвет ниже). */
    val outline: Boolean = false,
    val shadow: Boolean = true,
    val fontId: String = "sans",
    val italic: Boolean = false,
    val uppercase: Boolean = false,
    /** Межбуквенный интервал, em (−0.1..0.5). */
    val letterSpacing: Float = 0f,
    /** Множитель высоты строки (0.8..2). */
    val lineHeight: Float = 1f,
    val align: TextAlignment = TextAlignment.CENTER,
    val opacity: Float = 1f,
    /** Поворот, градусы по часовой. */
    val rotation: Float = 0f,
    val outlineColor: Int = 0xFF000000.toInt(),
    val outlineWidth: Float = 0.14f,
    val shadowColor: Int = 0xCC000000.toInt(),
    val shadowBlur: Float = 0.12f,
    val shadowDx: Float = 0f,
    val shadowDy: Float = 0.05f,
    val glow: Boolean = false,
    val glowColor: Int = 0xFFB6FF3C.toInt(),
    val glowRadius: Float = 0.3f,
    val boxEnabled: Boolean = false,
    val boxColor: Int = 0xFF000000.toInt(),
    val boxOpacity: Float = 0.6f,
    val boxPadding: Float = 0.3f,
    val boxRadius: Float = 0.25f,
    val gradient: TextGradient? = null,
    val animIn: TextAnim = TextAnim.NONE,
    val animInMs: Long = 500L,
    val animOut: TextAnim = TextAnim.NONE,
    val animOutMs: Long = 500L,
    val keyframes: List<Keyframe> = emptyList(),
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
            letterSpacing = layer.letterSpacing.coerceIn(-0.1f, 0.5f),
            lineHeight = layer.lineHeight.coerceIn(0.8f, 2f),
            opacity = layer.opacity.coerceIn(0f, 1f),
        )
    }
}
