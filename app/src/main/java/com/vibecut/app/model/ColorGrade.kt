package com.vibecut.app.model

/**
 * Цветовой круг (Lift / Gamma / Gain / Offset), как в DaVinci.
 * x, y — положение точки в круге, -1..1, длина вектора ≤ 1; угол задаёт оттенок:
 * 0° (вправо) — красный, 120° — зелёный, 240° — синий; y растёт ВНИЗ, как на экране.
 * luma — яркость диапазона, -1..1.
 */
data class ColorWheel(val x: Float = 0f, val y: Float = 0f, val luma: Float = 0f) {
    val isNeutral: Boolean get() = x == 0f && y == 0f && luma == 0f
}

/**
 * Кривая: значения y в 5 точках x = 0, 0.25, 0.5, 0.75, 1 (всё 0..1).
 * Прямая [IDENTITY] ничего не меняет.
 */
data class GradeCurve(val points: List<Float> = IDENTITY) {
    val isIdentity: Boolean get() = points == IDENTITY

    companion object {
        val IDENTITY = listOf(0f, .25f, .5f, .75f, 1f)
    }
}

/**
 * Цветокор проекта: применяется ко всему ролику одинаково в превью и экспорте.
 * Все «ползунковые» значения в диапазоне -100..100 (0 — без изменений), кроме отмеченных.
 */
data class ColorGrade(
    // Основное
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    // Круги
    val lift: ColorWheel = ColorWheel(),
    val gamma: ColorWheel = ColorWheel(),
    val gain: ColorWheel = ColorWheel(),
    val offset: ColorWheel = ColorWheel(),
    // Кривые
    val master: GradeCurve = GradeCurve(),
    val red: GradeCurve = GradeCurve(),
    val green: GradeCurve = GradeCurve(),
    val blue: GradeCurve = GradeCurve(),
    /** Название готового лука или null. Сам лук добавляется поверх ручных настроек. */
    val look: String? = null,
    /** Сила лука, 0..100. */
    val lookAmount: Float = 80f,
    /** Виньетка, 0..100. */
    val vignette: Float = 0f,
) {
    /** Ничего не меняет — эффекты можно не включать вовсе. */
    val isNeutral: Boolean get() = this == NEUTRAL

    companion object {
        val NEUTRAL = ColorGrade()
    }
}
