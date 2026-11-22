package com.vibecut.app.model

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Плавность движения между двумя ключевыми кадрами. Одна функция apply — и для превью, и для экспорта.
 *
 * kind:
 *  - BEZIER — кривая Безье, как cubic-bezier в CSS и графы в After Effects / Alight Motion.
 *    Точки (0,0) и (1,1) фиксированы, (x1,y1) и (x2,y2) — ручки; y может выходить за 0..1 (перелёт).
 *  - HOLD — ступенька: значение держится до следующего ключа и меняется скачком.
 *  - SAMPLED — кривая по точкам (elastic, bounce, expo, velocity): одной кривой Безье их не описать.
 *    points — значения в равномерных долях времени, первая 0, последняя 1, между ними линейно.
 */
data class Easing(
    val name: String,
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val kind: Kind = Kind.BEZIER,
    val points: List<Float> = emptyList(),
) {
    enum class Kind { BEZIER, HOLD, SAMPLED }

    /** Доля изменения значения в момент t (0..1). */
    fun apply(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return when (kind) {
            Kind.HOLD -> if (x >= 1f) 1f else 0f
            Kind.SAMPLED -> sampled(x)
            Kind.BEZIER -> bezierAt(x)
        }
    }

    private fun sampled(x: Float): Float {
        val n = points.size - 1
        if (n < 1) return x
        val f = x * n
        val i = f.toInt().coerceAtMost(n - 1)
        val k = f - i
        return points[i] + (points[i + 1] - points[i]) * k
    }

    /** Решаем x(s) = t бисекцией (ручки x в 0..1 — x(s) монотонна) и берём y(s), как CSS cubic-bezier. */
    private fun bezierAt(x: Float): Float {
        if (x1 == 0f && y1 == 0f && x2 == 1f && y2 == 1f) return x
        var lo = 0f
        var hi = 1f
        var s = x
        repeat(30) {
            val bx = bezier(s, x1, x2)
            if (kotlin.math.abs(bx - x) < 1e-5f) return bezier(s, y1, y2)
            if (bx < x) lo = s else hi = s
            s = (lo + hi) / 2f
        }
        return bezier(s, y1, y2)
    }

    /** Скорость изменения значения (производная по t) — для графика скорости. */
    fun slope(t: Float): Float {
        val h = 0.004f
        val a = (t - h).coerceIn(0f, 1f)
        val b = (t + h).coerceIn(0f, 1f)
        if (b <= a) return 0f
        return (apply(b) - apply(a)) / (b - a)
    }

    val isBezier: Boolean get() = kind == Kind.BEZIER

    /** Та же кривая с новыми ручками — название меняется на «Своя». */
    fun withHandles(x1: Float, y1: Float, x2: Float, y2: Float) =
        Easing(CUSTOM, x1.coerceIn(0f, 1f), y1, x2.coerceIn(0f, 1f), y2)

    companion object {
        const val CUSTOM = "Своя"
        private const val SAMPLES = 64

        val LINEAR = Easing("Линейно", 0f, 0f, 1f, 1f)
        val HOLD = Easing("Ступенька", 0f, 0f, 1f, 1f, Kind.HOLD)
        val EASE_IN = Easing("Разгон", .42f, 0f, 1f, 1f)
        val EASE_OUT = Easing("Торможение", 0f, 0f, .58f, 1f)
        val EASE_IN_OUT = Easing("Плавно", .42f, 0f, .58f, 1f)

        /** Как «Easy Ease» в After Effects: влияние ручек 33% на обоих концах, скорость 0. */
        val EASY_EASE = Easing("Easy Ease", .33f, 0f, .67f, 1f)
        val EASY_EASE_IN = Easing("Easy Ease In", 0f, 0f, .67f, 1f)
        val EASY_EASE_OUT = Easing("Easy Ease Out", .33f, 0f, 1f, 1f)
        val SHARP = Easing("Резко", .9f, 0f, .1f, 1f)
        val BACK = Easing("Пружина", .34f, 1.56f, .64f, 1f)
        val ANTICIPATE = Easing("Замах", .36f, -0.5f, .66f, 1f)
        val BACK_IN_OUT = Easing("Замах и пружина", .68f, -0.6f, .32f, 1.6f)

        private fun sampledOf(name: String, f: (Float) -> Float): Easing {
            val pts = List(SAMPLES + 1) { i -> if (i == 0) 0f else if (i == SAMPLES) 1f else f(i.toFloat() / SAMPLES) }
            return Easing(name, 0f, 0f, 1f, 1f, Kind.SAMPLED, pts)
        }

        /** Кривая по профилю скорости: значение — накопленная скорость, нормированная к 1. */
        private fun fromSpeed(name: String, speed: (Float) -> Float): Easing {
            val fine = 512
            val acc = DoubleArray(fine + 1)
            for (i in 1..fine) acc[i] = acc[i - 1] + speed((i - 0.5f) / fine).coerceAtLeast(0.001f)
            val total = acc[fine]
            return sampledOf(name) { t -> (acc[(t * fine).toInt().coerceIn(0, fine)] / total).toFloat() }
        }

        val EXPO_IN = sampledOf("Expo разгон") { t -> 2f.pow(10f * t - 10f) }
        val EXPO_OUT = sampledOf("Expo торможение") { t -> 1f - 2f.pow(-10f * t) }
        val EXPO_IN_OUT = sampledOf("Expo плавно") { t ->
            if (t < .5f) 2f.pow(20f * t - 10f) / 2f else (2f - 2f.pow(-20f * t + 10f)) / 2f
        }
        val ELASTIC = sampledOf("Резинка") { t ->
            2f.pow(-10f * t) * sin((t * 10f - 0.75f) * (2f * PI.toFloat() / 3f)) + 1f
        }
        val BOUNCE = sampledOf("Отскок") { t -> bounceOut(t) }

        // Velocity: как в эдитах — профиль скорости движения.
        val VEL_SLOW_FAST_SLOW = Easing("Медленно-быстро-медленно", .8f, 0f, .2f, 1f)
        val VEL_FAST_SLOW_FAST = Easing("Быстро-медленно-быстро", .05f, .7f, .95f, .3f)
        val VEL_HERO = fromSpeed("Hero") { t -> 1f - 0.92f * plateau(t, .3f, .7f, .12f) }
        val VEL_BULLET = fromSpeed("Bullet") { t -> 1f - 0.95f * plateau(t, .15f, .85f, .06f) }

        val PRESETS = listOf(
            LINEAR, HOLD, EASY_EASE, EASY_EASE_IN, EASY_EASE_OUT, EASE_IN, EASE_OUT, EASE_IN_OUT,
            SHARP, BACK, ANTICIPATE, BACK_IN_OUT, EXPO_IN, EXPO_OUT, EXPO_IN_OUT, ELASTIC, BOUNCE,
            VEL_SLOW_FAST_SLOW, VEL_FAST_SLOW_FAST, VEL_HERO, VEL_BULLET,
        )

        /** По умолчанию — «Плавно»: так ключи вели себя до появления графа. */
        val DEFAULT = EASE_IN_OUT

        private fun bounceOut(t: Float): Float {
            val n = 7.5625f
            val d = 2.75f
            return when {
                t < 1f / d -> n * t * t
                t < 2f / d -> { val x = t - 1.5f / d; n * x * x + 0.75f }
                t < 2.5f / d -> { val x = t - 2.25f / d; n * x * x + 0.9375f }
                else -> { val x = t - 2.625f / d; n * x * x + 0.984375f }
            }
        }

        /** Плавная «полка»: 0 снаружи [a, b], 1 внутри, края шириной w. */
        private fun plateau(t: Float, a: Float, b: Float, w: Float): Float {
            fun smooth(e0: Float, e1: Float, x: Float): Float {
                val k = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
                return k * k * (3f - 2f * k)
            }
            return smooth(a - w, a + w, t) * (1f - smooth(b - w, b + w, t))
        }

        /** Кубическая Безье с концами 0 и 1 по одной оси. */
        private fun bezier(s: Float, p1: Float, p2: Float): Float {
            val u = 1f - s
            return 3f * u * u * s * p1 + 3f * u * s * s * p2 + s * s * s
        }

        // ---- Сохранение (проект и свои кривые) ----

        fun toJson(e: Easing): JSONObject = JSONObject().apply {
            put("name", e.name)
            put("x1", e.x1.toDouble()); put("y1", e.y1.toDouble())
            put("x2", e.x2.toDouble()); put("y2", e.y2.toDouble())
            if (e.kind != Kind.BEZIER) put("kind", e.kind.name)
            if (e.points.isNotEmpty()) put("points", JSONArray().also { a -> e.points.forEach { a.put(it.toDouble()) } })
        }

        /** Готовые кривые узнаются по имени (так старые проекты получают точные кривые); остальное — как сохранено. */
        fun fromJson(o: JSONObject): Easing {
            val name = o.optString("name")
            PRESETS.firstOrNull { it.name == name }?.let { return it }
            val kind = runCatching { Kind.valueOf(o.optString("kind", "BEZIER")) }.getOrDefault(Kind.BEZIER)
            val pts = o.optJSONArray("points")?.let { a -> List(a.length()) { a.getDouble(it).toFloat() } } ?: emptyList()
            return Easing(
                name.ifEmpty { CUSTOM },
                o.optDouble("x1", 0.0).toFloat(), o.optDouble("y1", 0.0).toFloat(),
                o.optDouble("x2", 1.0).toFloat(), o.optDouble("y2", 1.0).toFloat(),
                if (kind == Kind.SAMPLED && pts.size < 2) Kind.BEZIER else kind, pts,
            )
        }
    }
}
