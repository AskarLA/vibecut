package com.vibecut.app.model

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow

/**
 * Кривая скорости клипа (velocity). Точки стоят равномерно по исходному куску видео,
 * между точками скорость меняется плавно.
 *
 * Значение точки v в 0..1 — это положение на графике: 0.5 = 1×, 1 = [MAX]×, 0 = 1/[MAX]×.
 * Так верх и низ графика симметричны: замедление в 4 раза и ускорение в 4 раза.
 */
data class SpeedCurve(val name: String, val values: List<Float>) {

    /** Скорость в доле u (0..1) исходного куска. */
    fun speedAt(u: Float): Float {
        val n = values.size - 1
        val f = (u.coerceIn(0f, 1f) * n)
        val i = f.toInt().coerceAtMost(n - 1)
        val t = f - i
        val s = (1 - cos(t * Math.PI).toFloat()) / 2 // плавный переход между точками
        return toSpeed(values[i] + (values[i + 1] - values[i]) * s)
    }

    /**
     * Таблица соответствия: out[k] — сколько мс результата проходит к моменту k/STEPS исходника.
     * Нужна, чтобы быстро переводить время туда и обратно.
     */
    fun outputTable(sourceMs: Long): DoubleArray {
        val out = DoubleArray(STEPS + 1)
        val ds = sourceMs.toDouble() / STEPS
        for (k in 1..STEPS) {
            val u = (k - 0.5f) / STEPS
            out[k] = out[k - 1] + ds / speedAt(u)
        }
        return out
    }

    /** Кусок кривой между долями u0..u1 — для разреза клипа. */
    fun sub(u0: Float, u1: Float): SpeedCurve {
        val n = maxOf(4, values.size)
        return SpeedCurve(name, List(n) { i -> toValue(speedAt(u0 + (u1 - u0) * i / (n - 1))) })
    }

    val isFlat: Boolean get() = values.all { abs(it - 0.5f) < 0.01f }

    companion object {
        const val MAX = 4f
        const val STEPS = 200

        fun toSpeed(v: Float): Float = MAX.pow((v.coerceIn(0f, 1f) - 0.5f) * 2f)
        fun toValue(speed: Float): Float = (ln(speed) / ln(MAX) / 2f + 0.5f).coerceIn(0f, 1f)

        /** Готовые кривые, как в эдитах. */
        val PRESETS: List<SpeedCurve> = listOf(
            SpeedCurve("Montage", listOf(.25f, .25f, .9f, .9f, .25f, .25f)),
            SpeedCurve("Hero", listOf(.9f, .9f, .12f, .12f, .9f, .9f)),
            SpeedCurve("Bullet", listOf(.9f, .2f, .2f, .2f, .2f, .9f)),
            SpeedCurve("Flash in", listOf(.08f, .3f, .9f, .9f, .9f, .9f)),
            SpeedCurve("Flash out", listOf(.9f, .9f, .9f, .9f, .3f, .08f)),
            SpeedCurve("Jump cut", listOf(.9f, .1f, .9f, .1f, .9f, .1f)),
        )

        fun constant(speed: Float) = SpeedCurve("${"%.2f".format(speed).trimEnd('0').trimEnd('.', ',')}×", List(6) { toValue(speed) })

        /**
         * Авто по битам: возле каждого бита замедление (~0.35×), между битами разгон (~2.5×).
         * [beatsInClipMs] — биты в миллисекундах от начала исходного куска.
         */
        fun fromBeats(sourceMs: Long, beatsInClipMs: List<Long>): SpeedCurve {
            val n = 24
            val slow = toValue(0.35f)
            val fast = toValue(2.5f)
            return SpeedCurve("Авто-бит", List(n) { i ->
                val t = sourceMs * i / (n - 1)
                val d = beatsInClipMs.minOfOrNull { abs(it - t) } ?: Long.MAX_VALUE
                val k = ((d - 50f) / 200f).coerceIn(0f, 1f)
                slow + (fast - slow) * k * k * (3 - 2 * k)
            })
        }
    }
}
