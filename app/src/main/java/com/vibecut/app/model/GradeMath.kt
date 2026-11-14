package com.vibecut.app.model

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Круг из макета: угол в градусах, длина вектора, яркость. */
private fun wv(angleDeg: Float, dist: Float, l: Float = 0f): ColorWheel {
    val a = angleDeg * PI.toFloat() / 180f
    return ColorWheel(cos(a) * dist, sin(a) * dist, l)
}

/** Готовые луки (из макета, без зерна) — как добавки к ручным значениям. */
val LOOKS: Map<String, ColorGrade> = linkedMapOf(
    "Teal & Orange" to ColorGrade(contrast = 15f, saturation = 10f,
        lift = wv(190f, .5f), gain = wv(30f, .45f, .05f)),
    "Кинопечать" to ColorGrade(contrast = 22f, highlights = -15f, blacks = -12f, saturation = -5f,
        lift = wv(200f, .28f, -.04f), gamma = wv(40f, .18f), gain = wv(45f, .25f)),
    "Мягкая плёнка" to ColorGrade(contrast = -18f, saturation = -25f, highlights = -20f,
        lift = wv(160f, .25f, .06f), gain = wv(60f, .12f)),
    "Bleach Bypass" to ColorGrade(contrast = 40f, saturation = -60f, highlights = 10f, shadows = -10f),
    "Зелёный код" to ColorGrade(contrast = 15f, saturation = -20f,
        lift = wv(120f, .4f), gamma = wv(120f, .35f), gain = wv(100f, .2f)),
    "Day for Night" to ColorGrade(exposure = -55f, temperature = -60f, saturation = -40f,
        lift = wv(230f, .4f, -.05f), gain = wv(220f, .3f, -.1f)),
    "Neon Noir" to ColorGrade(contrast = 25f, saturation = 25f,
        lift = wv(250f, .45f, -.05f), gain = wv(20f, .5f)),
    "Пастель" to ColorGrade(contrast = -25f, saturation = -15f,
        lift = wv(330f, .2f, .12f), gain = wv(50f, .15f)),
    "Винтаж 70-х" to ColorGrade(temperature = 35f, saturation = -20f, vignette = 30f,
        lift = wv(40f, .3f, .1f), gain = wv(60f, .2f)),
    "Лунный свет" to ColorGrade(temperature = -40f, saturation = -30f,
        gamma = wv(210f, .3f, -.05f)),
)

/** Два цвета ARGB для градиента плитки лука (поле sw макета; у Neon Noir взяты крайние). */
val LOOK_SWATCHES: Map<String, Pair<Long, Long>> = mapOf(
    "Teal & Orange" to (0xFF0F6B73L to 0xFFF39A4BL),
    "Кинопечать" to (0xFF1D2B2AL to 0xFFC98A4BL),
    "Мягкая плёнка" to (0xFF6F8580L to 0xFFD9D4C2L),
    "Bleach Bypass" to (0xFF3B3F42L to 0xFFC9C9C0L),
    "Зелёный код" to (0xFF0B2410L to 0xFF6FD17AL),
    "Day for Night" to (0xFF06101FL to 0xFF3D6FA8L),
    "Neon Noir" to (0xFF2A0F4AL to 0xFFFF9E3DL),
    "Пастель" to (0xFFF3C6D8L to 0xFFCFE8E0L),
    "Винтаж 70-х" to (0xFF7A3B12L to 0xFFF2C879L),
    "Лунный свет" to (0xFF0D1B2EL to 0xFF9FB4CFL),
)

private fun ColorWheel.plus(o: ColorWheel, k: Float) =
    ColorWheel(x + o.x * k, y + o.y * k, luma + o.luma * k)

/**
 * Ручные значения + лук × (lookAmount/100), как gradeEff в макете.
 * Кривые остаются ручными. В результате look = null: лук уже «вшит».
 */
fun ColorGrade.effective(): ColorGrade {
    val l = look?.let { LOOKS[it] } ?: return this
    val a = lookAmount / 100f
    return copy(
        exposure = exposure + l.exposure * a,
        contrast = contrast + l.contrast * a,
        highlights = highlights + l.highlights * a,
        shadows = shadows + l.shadows * a,
        whites = whites + l.whites * a,
        blacks = blacks + l.blacks * a,
        temperature = temperature + l.temperature * a,
        tint = tint + l.tint * a,
        saturation = saturation + l.saturation * a,
        vibrance = vibrance + l.vibrance * a,
        lift = lift.plus(l.lift, a),
        gamma = gamma.plus(l.gamma, a),
        gain = gain.plus(l.gain, a),
        offset = offset.plus(l.offset, a),
        vignette = vignette + l.vignette * a,
        look = null,
    )
}

private const val N = 17
private val PH = floatArrayOf(0f, 2f * PI.toFloat() / 3f, 4f * PI.toFloat() / 3f)

private fun clamp01(v: Float) = if (v < 0f) 0f else if (v > 1f) 1f else v

private fun sstep(a: Float, b: Float, x: Float): Float {
    val t = clamp01((x - a) / (b - a))
    return t * t * (3f - 2f * t)
}

/** Отклонение круга по каналу i (0=R, 1=G, 2=B). */
private fun wdev(w: ColorWheel, i: Int): Float {
    val d = min(1.2f, hypot(w.x, w.y))
    return if (d != 0f) d * cos(atan2(w.y, w.x) - PH[i]) else 0f
}

/**
 * Значение кривой в точке x (Catmull-Rom через равномерные точки).
 * Общая для цвета видео и для рисования кривой в панели — чтобы на экране было то же, что в кадре.
 * За краями недостающую точку продолжаем по прямой: иначе даже прямая кривая проседала бы у 0 и 1.
 */
fun curveAt(ys: List<Float>, x: Float): Float {
    val n = ys.size - 1
    val f = clamp01(x) * n
    val i = min(n - 1, floor(f).toInt())
    val u = f - i
    val p1 = ys[i]
    val p2 = ys[i + 1]
    val p0 = if (i > 0) ys[i - 1] else 2 * p1 - p2
    val p3 = if (i + 2 <= n) ys[i + 2] else 2 * p2 - p1
    return clamp01(
        0.5f * ((2 * p1) + (-p0 + p2) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u * u +
            (-p0 + 3 * p1 - 3 * p2 + p3) * u * u * u)
    )
}

/** Линейная выборка из таблицы на 0..1. */
private fun tbl(arr: FloatArray, v: Float): Float {
    val f = clamp01(v) * (arr.size - 1)
    val i = min(arr.size - 2, floor(f).toInt())
    return arr[i] + (arr[i + 1] - arr[i]) * (f - i)
}

/**
 * Предрасчитанный цветокор: единственный источник правды для экспорта, превью и скопов.
 * Порядок как в gradePx макета: баланс белого → тоновая таблица → LGG → кривые → насыщенность.
 */
class GradeLut(grade: ColorGrade) {
    private val e = grade.effective()
    private val wb = floatArrayOf(1f + e.temperature / 350f, 1f - e.tint / 400f, 1f - e.temperature / 350f)
    private val sat = max(0f, 1f + e.saturation / 100f + e.vibrance / 200f)
    private val tone = FloatArray(N)
    private val la = FloatArray(3) // амплитуда
    private val le = FloatArray(3) // показатель степени
    private val lo = FloatArray(3) // смещение
    private val curves = Array(3) { FloatArray(N) }

    init {
        for (k in 0 until N) {
            val x = k / (N - 1f)
            var y = x * 2f.pow(e.exposure / 100f * 1.5f)
            y = (y - .5f) * (1f + e.contrast / 100f) + .5f
            y += e.shadows / 100f * .22f * (1f - sstep(0f, .55f, x)) +
                e.highlights / 100f * .22f * sstep(.45f, 1f, x) +
                e.blacks / 100f * .15f * (1f - x).pow(3) +
                e.whites / 100f * .15f * x.pow(3)
            tone[k] = clamp01(y)
        }
        val chans = listOf(e.red, e.green, e.blue)
        for (i in 0 until 3) {
            val lift = e.lift.luma * .12f + wdev(e.lift, i) * .12f
            val off = e.offset.luma * .1f + wdev(e.offset, i) * .1f
            val gain = 1f + e.gain.luma * .4f + wdev(e.gain, i) * .35f
            val gam = max(.25f, 1f + e.gamma.luma * .5f + wdev(e.gamma, i) * .4f)
            la[i] = gain * (1f - lift)
            le[i] = 1f / gam
            lo[i] = lift + off
            for (k in 0 until N) {
                val x = k / (N - 1f)
                curves[i][k] = curveAt(chans[i].points, curveAt(e.master.points, x))
            }
        }
    }

    /** Преобразует RGB 0..1 на месте. */
    fun apply(rgb: FloatArray) {
        for (i in 0 until 3) {
            var v = tbl(tone, rgb[i] * wb[i])
            v = clamp01(la[i] * clamp01(v).pow(le[i]) + lo[i])
            rgb[i] = tbl(curves[i], v)
        }
        val l = .2126f * rgb[0] + .7152f * rgb[1] + .0722f * rgb[2]
        for (i in 0 until 3) rgb[i] = clamp01(l + (rgb[i] - l) * sat)
    }
}

/**
 * 3D-LUT из ARGB-int. Раскладка Media3 (проверена по SingleColorLut.transformCubeIntoBitmap
 * и fragment_shader_lut_es2.glsl): cube[R][G][B], то есть первый индекс — красный,
 * второй — зелёный, третий — синий; значение — непрозрачный ARGB.
 */
fun GradeLut.toCube(size: Int = 33): Array<Array<IntArray>> {
    val px = FloatArray(3)
    val last = (size - 1).toFloat()
    return Array(size) { r ->
        Array(size) { g ->
            IntArray(size) { b ->
                px[0] = r / last
                px[1] = g / last
                px[2] = b / last
                apply(px)
                val ri = (px[0] * 255f).roundToInt()
                val gi = (px[1] * 255f).roundToInt()
                val bi = (px[2] * 255f).roundToInt()
                (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
    }
}
