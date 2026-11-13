package com.vibecut.app.model

/**
 * Положение слоя в кадре. Общий тип для ключевых кадров, тряски и текста.
 *
 * x, y — сдвиг центра в долях кадра: 0 = по центру, +1 по x = на ширину кадра вправо,
 * +1 по y = на высоту кадра ВНИЗ (как на экране).
 * scale — 1 = исходный размер. rotation — градусы по часовой стрелке.
 */
data class Transform(
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
) {
    /** Сложение двух трансформаций: сдвиги и повороты складываются, масштабы перемножаются. */
    operator fun plus(o: Transform) = Transform(x + o.x, y + o.y, scale * o.scale, rotation + o.rotation)

    val isIdentity: Boolean get() = x == 0f && y == 0f && scale == 1f && rotation == 0f

    companion object {
        val IDENTITY = Transform()

        fun lerp(a: Transform, b: Transform, t: Float) = Transform(
            a.x + (b.x - a.x) * t,
            a.y + (b.y - a.y) * t,
            a.scale + (b.scale - a.scale) * t,
            a.rotation + (b.rotation - a.rotation) * t,
        )
    }
}
