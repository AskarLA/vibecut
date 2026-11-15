package com.vibecut.app.model

/**
 * Плавность движения между двумя ключевыми кадрами — кривая Безье, как cubic-bezier в CSS
 * и графы в Alight Motion. Точки (0,0) и (1,1) фиксированы, (x1,y1) и (x2,y2) — ручки.
 * x — доля времени между кадрами, y — доля изменения значения; y может выходить за 0..1
 * (перелёт и возврат, как у «Пружины»).
 */
data class Easing(
    val name: String,
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
) {
    /** Доля изменения значения в момент t (0..1) — решаем x(s) = t бисекцией и берём y(s). */
    fun apply(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        if (this == LINEAR) return x
        var lo = 0f
        var hi = 1f
        var s = x
        repeat(24) {
            val bx = bezier(s, x1, x2)
            if (kotlin.math.abs(bx - x) < 1e-4f) return bezier(s, y1, y2)
            if (bx < x) lo = s else hi = s
            s = (lo + hi) / 2f
        }
        return bezier(s, y1, y2)
    }

    /** Та же кривая с новыми ручками — название меняется на «Своя». */
    fun withHandles(x1: Float, y1: Float, x2: Float, y2: Float) =
        Easing(CUSTOM, x1.coerceIn(0f, 1f), y1, x2.coerceIn(0f, 1f), y2)

    companion object {
        const val CUSTOM = "Своя"

        val LINEAR = Easing("Линейно", 0f, 0f, 1f, 1f)
        val EASE_IN = Easing("Разгон", .42f, 0f, 1f, 1f)
        val EASE_OUT = Easing("Торможение", 0f, 0f, .58f, 1f)
        val EASE_IN_OUT = Easing("Плавно", .42f, 0f, .58f, 1f)
        val SHARP = Easing("Резко", .9f, 0f, .1f, 1f)
        val BACK = Easing("Пружина", .34f, 1.56f, .64f, 1f)
        val ANTICIPATE = Easing("Замах", .36f, -0.5f, .66f, 1f)

        /** По умолчанию — «Плавно»: так ключи вели себя до появления графа. */
        val DEFAULT = EASE_IN_OUT

        val PRESETS = listOf(LINEAR, EASE_IN, EASE_OUT, EASE_IN_OUT, SHARP, BACK, ANTICIPATE)

        /** Кубическая Безье с концами 0 и 1 по одной оси. */
        private fun bezier(s: Float, p1: Float, p2: Float): Float {
            val u = 1f - s
            return 3f * u * u * s * p1 + 3f * u * s * s * p2 + s * s * s
        }
    }
}
