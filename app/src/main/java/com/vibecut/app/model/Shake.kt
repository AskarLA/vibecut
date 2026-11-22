package com.vibecut.app.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Тряска камеры для клипа. Все четыре параметра в 0..1 (в интерфейсе — 0..100 %).
 * Результат — Transform, который прибавляется к трансформации клипа (и в превью, и в экспорте).
 */
data class Shake(
    val name: String,
    val amplitude: Float,
    val frequency: Float,
    val rotation: Float,
    val zoom: Float,
    val onBeat: Boolean,
    /** Увеличить кадр, чтобы края не показывались. false — с «Плиткой»: края закрывают зеркальные копии. */
    val cover: Boolean = true,
) {
    /** Тряски нет: все три силы нулевые. */
    val isOff: Boolean get() = amplitude < 0.005f && rotation < 0.005f && zoom < 0.005f

    /**
     * Смещение в момент [timeMs]. Без Random: превью и экспорт обязаны давать одно и то же.
     * [beatsMs] отсортирован по возрастанию и в той же шкале времени, что и [timeMs].
     */
    fun offsetAt(timeMs: Long, beatsMs: List<Long>): Transform {
        if (isOff) return Transform.IDENTITY

        // Запас масштаба считаем по настройкам, а не по текущему значению — иначе кадр «дышит».
        val maxShift = amplitude * MAX_SHIFT
        val rad = Math.toRadians((rotation * MAX_ROT_DEG).toDouble())
        val rotCover = (cos(rad) + ASPECT * sin(rad)).toFloat()
        val baseScale = if (cover) rotCover * (1f + 2f * maxShift) else 1f

        // Огибающая для режима «на бит»: 1 на бите, до 0 за ENV_MS.
        var env = 1f
        if (onBeat) {
            val b = latestBeat(timeMs, beatsMs)
            env = if (b == null) 0f else {
                val d = ((timeMs - b).toFloat() / ENV_MS).coerceIn(0f, 1f)
                (1f - d) * (1f - d)
            }
        }

        val t = timeMs / 1000.0
        val hz = (MIN_HZ + (MAX_HZ - MIN_HZ) * frequency).toDouble()
        val w = 2.0 * PI * hz
        // Несоизмеримые множители частоты и фазы — движение не зацикливается заметно.
        val sx = 0.6 * sin(w * t) + 0.4 * sin(w * 2.31 * t + 1.3)
        val sy = 0.6 * sin(w * 1.37 * t + 0.7) + 0.4 * sin(w * 3.07 * t + 2.1)
        val sr = 0.6 * sin(w * 0.83 * t + 4.0) + 0.4 * sin(w * 2.71 * t + 0.4)
        // На бит зум — чистый удар (максимум на бите); иначе пульсирует в 0..1, scale не уходит ниже 1.
        val pulse = if (onBeat) 1f else (0.5 + 0.5 * sin(w * 1.13 * t + 2.5)).toFloat()
        val zoomK = 1f + zoom * MAX_ZOOM * pulse * env

        return Transform(
            x = (sx * maxShift * env).toFloat(),
            y = (sy * maxShift * env).toFloat(),
            scale = baseScale * zoomK,
            rotation = (sr * rotation * MAX_ROT_DEG * env).toFloat(),
        )
    }

    /** Последний бит <= timeMs (бинарный поиск) или null. */
    private fun latestBeat(timeMs: Long, beats: List<Long>): Long? {
        var lo = 0
        var hi = beats.size - 1
        var res = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (beats[mid] <= timeMs) {
                res = mid
                lo = mid + 1
            } else hi = mid - 1
        }
        return if (res >= 0) beats[res] else null
    }

    companion object {
        private const val MAX_SHIFT = 0.06f
        private const val MAX_ROT_DEG = 6f
        private const val MAX_ZOOM = 0.15f
        private const val MIN_HZ = 1f
        private const val MAX_HZ = 14f
        private const val ENV_MS = 300f

        // Запас на худший случай: пропорции кадра 16:9.
        private const val ASPECT = 1.78f

        val PRESETS: List<Shake> = listOf(
            Shake("Ручная камера", 0.25f, 0.15f, 0.15f, 0f, false),
            Shake("Удар", 0.7f, 0.65f, 0.3f, 0.35f, false),
            Shake("Землетрясение", 1f, 0.9f, 0.85f, 0.1f, false),
            Shake("Бас на бит", 0.5f, 0.5f, 0.25f, 0.8f, true),
        )
    }
}
