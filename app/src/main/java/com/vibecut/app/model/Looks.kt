package com.vibecut.app.model

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Готовый лук: название и подсказка для плитки, параметры для шейдера. */
data class LookPreset(val id: String, val title: String, val hint: String, val params: LookParams)

private const val GRAY = 0xFF808080.toInt()

object Looks {
    // Константы силы эффектов — те же числа стоят в шейдере LookEffect (держать синхронно).
    internal const val TEMP_GAIN = 0.12f
    internal const val TINT_G = 0.09f
    internal const val TINT_RB = 0.04f
    internal const val GRAIN_GAIN = 0.16f
    internal const val CHROMA_GAIN = 0.012f
    internal const val BLUR_RADIUS = 0.035f // доля высоты кадра
    internal const val DIFF_GAIN = 1.8f
    internal const val HAL_GAIN = 2.0f

    val PRESETS: List<LookPreset> = listOf(
        LookPreset("none", "Без лука", "Исходный цвет", LookParams.NEUTRAL),
        LookPreset(
            "cinema", "Кино", "Бирюзовые тени, тёплые света",
            LookParams(
                contrast = 0.3f, saturation = 0.1f, temperature = 0.1f,
                shadowColor = 0xFF0A7E96.toInt(), highlightColor = 0xFFFFA24A.toInt(), split = 0.9f,
                halation = 0.15f, vignette = 0.25f,
            ),
        ),
        LookPreset(
            "film_warm", "Плёнка тёплая", "Матовая, зерно, красный ореол",
            LookParams(
                exposure = 0.05f, contrast = 0.15f, saturation = -0.05f, temperature = 0.55f, tint = 0.1f,
                shadowColor = 0xFF2E6B5E.toInt(), highlightColor = 0xFFFFB366.toInt(), split = 0.5f,
                fade = 0.35f, halation = 0.6f, grain = 0.55f, vignette = 0.3f,
            ),
        ),
        LookPreset(
            "film_cold", "Плёнка холодная", "Синеватая, зерно",
            LookParams(
                contrast = 0.15f, saturation = -0.1f, temperature = -0.5f, tint = -0.1f,
                shadowColor = 0xFF1A4A8C.toInt(), highlightColor = 0xFFB8D8FF.toInt(), split = 0.6f,
                fade = 0.3f, halation = 0.35f, grain = 0.5f,
            ),
        ),
        LookPreset(
            "bleach", "Блич-байпас", "Серебро: меньше цвета, жёстче",
            LookParams(contrast = 0.35f, saturation = -0.2f, bleach = 0.9f, grain = 0.25f, vignette = 0.2f),
        ),
        LookPreset(
            "dream", "Мечта", "Мягкое свечение, тепло",
            LookParams(
                exposure = 0.2f, contrast = -0.2f, saturation = 0.1f, temperature = 0.3f, tint = 0.1f,
                fade = 0.1f, diffusion = 1f, halation = 0.3f,
            ),
        ),
        LookPreset(
            "noir", "Нуар", "Ч/б, контраст, виньетка",
            LookParams(exposure = -0.1f, contrast = 0.6f, saturation = -1f, fade = 0.05f, grain = 0.6f, vignette = 0.7f),
        ),
        LookPreset(
            "neon", "Неон-ночь", "Пурпур и бирюза",
            LookParams(
                exposure = -0.15f, contrast = 0.3f, saturation = 0.55f, tint = 0.3f,
                shadowColor = 0xFF7B2CFF.toInt(), highlightColor = 0xFF00E5E5.toInt(), split = 1f,
                halation = 0.4f, vignette = 0.35f, chroma = 0.4f,
            ),
        ),
        LookPreset(
            "sunset", "Закат", "Тёплые оранжевые света",
            LookParams(
                exposure = 0.05f, contrast = 0.2f, saturation = 0.25f, temperature = 0.8f, tint = 0.15f,
                shadowColor = 0xFF7A2E5A.toInt(), highlightColor = 0xFFFF8A2B.toInt(), split = 0.7f,
                diffusion = 0.3f, vignette = 0.25f,
            ),
        ),
        LookPreset(
            "matte", "Матовый", "Поднятые чёрные, мягкий цвет",
            LookParams(contrast = -0.1f, saturation = -0.25f, fade = 0.8f, grain = 0.15f),
        ),
        LookPreset(
            "vintage70", "Винтаж 70-х", "Жёлто-зелёные тени, зерно",
            LookParams(
                contrast = 0.1f, saturation = -0.1f, temperature = 0.4f, tint = -0.3f,
                shadowColor = 0xFF5E7A1E.toInt(), highlightColor = 0xFFFFD27A.toInt(), split = 0.8f,
                fade = 0.5f, halation = 0.3f, grain = 0.65f, vignette = 0.35f,
            ),
        ),
        LookPreset(
            "summer", "Летний", "Яркий, сочный, тёплый",
            LookParams(
                exposure = 0.15f, contrast = 0.2f, saturation = 0.5f, temperature = 0.45f,
                highlightColor = 0xFFFFE0A0.toInt(), split = 0.3f, diffusion = 0.3f,
            ),
        ),
        LookPreset(
            "gloomy", "Мрачный", "Тёмный, холодный, блеклый",
            LookParams(
                exposure = -0.35f, contrast = 0.3f, saturation = -0.5f, temperature = -0.4f, tint = -0.1f,
                shadowColor = 0xFF1F3A5A.toInt(), split = 0.5f, grain = 0.25f, vignette = 0.6f,
            ),
        ),
        LookPreset(
            "vhs", "Ретро VHS", "Разъезд цвета, шум, блёклость",
            LookParams(
                contrast = -0.05f, saturation = -0.3f, temperature = 0.15f, tint = 0.1f,
                fade = 0.35f, diffusion = 0.3f, grain = 0.7f, vignette = 0.15f, chroma = 0.9f,
            ),
        ),
        LookPreset(
            "punch", "Чистый контраст", "Плотный контраст и цвет",
            LookParams(contrast = 0.55f, saturation = 0.25f, vignette = 0.1f),
        ),
    )

    /** Линейно между нейтральным и p; цвета тинтов — к серому 0x808080. */
    fun mix(p: LookParams, amount: Float): LookParams {
        if (amount <= 0f) return LookParams.NEUTRAL
        if (amount >= 1f) return p
        val a = amount
        fun ch(c: Int, shift: Int): Int {
            val v = (c shr shift) and 0xFF
            return (128 + (v - 128) * a).roundToInt().coerceIn(0, 255)
        }
        fun col(c: Int) = (0xFF shl 24) or (ch(c, 16) shl 16) or (ch(c, 8) shl 8) or ch(c, 0)
        return LookParams(
            exposure = p.exposure * a, contrast = p.contrast * a, saturation = p.saturation * a,
            temperature = p.temperature * a, tint = p.tint * a,
            shadowColor = col(p.shadowColor), highlightColor = col(p.highlightColor), split = p.split * a,
            fade = p.fade * a, bleach = p.bleach * a, diffusion = p.diffusion * a, halation = p.halation * a,
            grain = p.grain * a, vignette = p.vignette * a, chroma = p.chroma * a,
            lut = p.lut, lutAmount = p.lutAmount * a,
        )
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun luma(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b

    /** Размытие коробкой в два прохода по трёхканальному массиву (для миниатюр). */
    private fun blur3(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        var a = src
        repeat(2) {
            val tmp = FloatArray(a.size)
            val n = (2 * r + 1).toFloat()
            for (y in 0 until h) for (x in 0 until w) for (c in 0..2) {
                var s = 0f
                for (k in -r..r) s += a[(y * w + (x + k).coerceIn(0, w - 1)) * 3 + c]
                tmp[(y * w + x) * 3 + c] = s / n
            }
            val out = FloatArray(a.size)
            for (y in 0 until h) for (x in 0 until w) for (c in 0..2) {
                var s = 0f
                for (k in -r..r) s += tmp[((y + k).coerceIn(0, h - 1) * w + x) * 3 + c]
                out[(y * w + x) * 3 + c] = s / n
            }
            a = out
        }
        return a
    }

    /**
     * Лук на растре — та же формула, что в шейдере LookEffect (для живых миниатюр).
     * timeSeed меняет зерно.
     */
    fun applyCpu(src: Bitmap, p: LookParams, timeSeed: Int = 0): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val srcF = FloatArray(w * h * 3)
        for (i in px.indices) {
            srcF[i * 3] = ((px[i] shr 16) and 0xFF) / 255f
            srcF[i * 3 + 1] = ((px[i] shr 8) and 0xFF) / 255f
            srcF[i * 3 + 2] = (px[i] and 0xFF) / 255f
        }
        // Своя таблица .cube — первой, как в шейдере LookEffect.
        val lut = p.lut?.let { LutLibrary.cached(it) }
        if (lut != null && p.lutAmount > 0f) {
            val c = FloatArray(3)
            for (i in px.indices) {
                c[0] = srcF[i * 3]; c[1] = srcF[i * 3 + 1]; c[2] = srcF[i * 3 + 2]
                lut.apply(c)
                for (k in 0 until 3) srcF[i * 3 + k] += (c[k] - srcF[i * 3 + k]) * p.lutAmount
            }
        }
        val useGlow = p.diffusion > 0f || p.halation > 0f
        var bFull = srcF
        var bD = srcF
        var bH = srcF
        if (useGlow) {
            val rad = max(1, (BLUR_RADIUS * h * 0.5f).roundToInt())
            val d = FloatArray(srcF.size)
            val hl = FloatArray(srcF.size)
            for (i in 0 until w * h) {
                val r = srcF[i * 3]; val g = srcF[i * 3 + 1]; val b = srcF[i * 3 + 2]
                val l = luma(r, g, b)
                val kd = smooth(0.25f, 1f, l)
                val kh = ((l - 0.7f) / 0.3f).coerceIn(0f, 1f)
                for (c in 0..2) { d[i * 3 + c] = srcF[i * 3 + c] * kd; hl[i * 3 + c] = srcF[i * 3 + c] * kh }
            }
            bFull = blur3(srcF, w, h, rad)
            bD = blur3(d, w, h, rad)
            bH = blur3(hl, w, h, rad)
        }
        fun chan(c: Int, shift: Int) = ((c shr shift) and 0xFF) / 255f
        val sh = floatArrayOf(chan(p.shadowColor, 16), chan(p.shadowColor, 8), chan(p.shadowColor, 0))
        val hi = floatArrayOf(chan(p.highlightColor, 16), chan(p.highlightColor, 8), chan(p.highlightColor, 0))
        // Тинт без изменения яркости: только цветовой сдвиг относительно серого той же яркости.
        val shL = luma(sh[0], sh[1], sh[2])
        val hiL = luma(hi[0], hi[1], hi[2])
        val exp = 2f.pow(p.exposure)
        val seed = (timeSeed % 997) / 997f
        for (y in 0 until h) for (x in 0 until w) {
            val u = (x + 0.5f) / w
            val v = (y + 0.5f) / h
            val i = y * w + x
            // Хроматическая аберрация: красный и синий разъезжаются от центра.
            var r = srcF[i * 3]; var g = srcF[i * 3 + 1]; var b = srcF[i * 3 + 2]
            if (p.chroma > 0f) {
                val ox = (u - 0.5f) * 2f * p.chroma * CHROMA_GAIN
                val oy = (v - 0.5f) * 2f * p.chroma * CHROMA_GAIN
                val ri = (((v + oy) * h - 0.5f).roundToInt().coerceIn(0, h - 1)) * w + ((u + ox) * w - 0.5f).roundToInt().coerceIn(0, w - 1)
                val bi = (((v - oy) * h - 0.5f).roundToInt().coerceIn(0, h - 1)) * w + ((u - ox) * w - 0.5f).roundToInt().coerceIn(0, w - 1)
                r = srcF[ri * 3]; b = srcF[bi * 3 + 2]
            }
            // Экспозиция, температура, оттенок.
            r *= exp; g *= exp; b *= exp
            r += TEMP_GAIN * p.temperature; b -= TEMP_GAIN * p.temperature
            g -= TINT_G * p.tint; r += TINT_RB * p.tint; b += TINT_RB * p.tint
            // Контраст с мягкой S-кривой для плюса.
            val k = max(p.contrast, 0f) * 0.5f
            fun con(c: Float): Float {
                val lin = (c - 0.5f) * (1f + p.contrast) + 0.5f
                return lin + (smooth(0f, 1f, lin) - lin) * k
            }
            r = con(r); g = con(g); b = con(b)
            // Насыщенность.
            var l = luma(r, g, b)
            r = l + (r - l) * (1f + p.saturation); g = l + (g - l) * (1f + p.saturation); b = l + (b - l) * (1f + p.saturation)
            r = r.coerceIn(0f, 1f); g = g.coerceIn(0f, 1f); b = b.coerceIn(0f, 1f)
            // Сплит-тонинг.
            if (p.split > 0f) {
                l = luma(r, g, b)
                val ws = (1f - l) * (1f - l) * p.split * 0.7f
                val wh = l * l * p.split * 0.7f
                r += (sh[0] - shL) * ws + (hi[0] - hiL) * wh
                g += (sh[1] - shL) * ws + (hi[1] - hiL) * wh
                b += (sh[2] - shL) * ws + (hi[2] - hiL) * wh
            }
            // Матовость.
            r = r * (1f - 0.15f * p.fade) + 0.12f * p.fade
            g = g * (1f - 0.15f * p.fade) + 0.12f * p.fade
            b = b * (1f - 0.15f * p.fade) + 0.12f * p.fade
            r = r.coerceIn(0f, 1f); g = g.coerceIn(0f, 1f); b = b.coerceIn(0f, 1f)
            // Блич-байпас: overlay с яркостью и частичная десатурация.
            if (p.bleach > 0f) {
                l = luma(r, g, b)
                fun ov(a: Float) = if (a < 0.5f) 2f * a * l else 1f - 2f * (1f - a) * (1f - l)
                val q = p.bleach * 0.8f
                r += (ov(r) - r) * q; g += (ov(g) - g) * q; b += (ov(b) - b) * q
                l = luma(r, g, b)
                val s = 1f - 0.5f * p.bleach
                r = l + (r - l) * s; g = l + (g - l) * s; b = l + (b - l) * s
                r = r.coerceIn(0f, 1f); g = g.coerceIn(0f, 1f); b = b.coerceIn(0f, 1f)
            }
            // Дымка: мягкая подмешка размытия и экранное свечение светлого.
            if (p.diffusion > 0f) {
                val m = 0.35f * p.diffusion
                r += (bFull[i * 3] - r) * m; g += (bFull[i * 3 + 1] - g) * m; b += (bFull[i * 3 + 2] - b) * m
                val s = p.diffusion * 0.9f
                val gr = (bD[i * 3] * DIFF_GAIN).coerceIn(0f, 1f) * s
                val gg = (bD[i * 3 + 1] * DIFF_GAIN).coerceIn(0f, 1f) * s
                val gb = (bD[i * 3 + 2] * DIFF_GAIN).coerceIn(0f, 1f) * s
                r = 1f - (1f - r) * (1f - gr); g = 1f - (1f - g) * (1f - gg); b = 1f - (1f - b) * (1f - gb)
            }
            // Ореол: красно-оранжевое свечение от ярких мест.
            if (p.halation > 0f) {
                val bl = luma(bH[i * 3], bH[i * 3 + 1], bH[i * 3 + 2])
                val gr = (bl * HAL_GAIN * 1.0f * p.halation).coerceIn(0f, 1f)
                val gg = (bl * HAL_GAIN * 0.35f * p.halation).coerceIn(0f, 1f)
                val gb = (bl * HAL_GAIN * 0.15f * p.halation).coerceIn(0f, 1f)
                r = 1f - (1f - r) * (1f - gr); g = 1f - (1f - g) * (1f - gg); b = 1f - (1f - b) * (1f - gb)
            }
            // Виньетка.
            if (p.vignette > 0f) {
                val dx = (u - 0.5f) * 2f
                val dy = (v - 0.5f) * 2f
                val vm = 1f - p.vignette * 0.6f * smooth(0.35f, 0.95f, sqrt(dx * dx + dy * dy))
                r *= vm; g *= vm; b *= vm
            }
            // Зерно.
            if (p.grain > 0f) {
                val t = sin((u * w * 12.9898 + v * h * 78.233 + seed * 37.719)) * 43758.5453
                val n = (t - floor(t)).toFloat() - 0.5f
                val d = n * GRAIN_GAIN * p.grain
                r += d; g += d; b += d
            }
            val ir = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val ig = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val ib = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            out[i] = (px[i] and 0xFF000000.toInt()) or (ir shl 16) or (ig shl 8) or ib
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, w, 0, 0, w, h)
        return bmp
    }
}
