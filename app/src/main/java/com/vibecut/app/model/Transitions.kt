package com.vibecut.app.model

import android.graphics.Matrix
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Математика переходов на стыке клипов. Клипы не накладываются, поэтому каждая половина
 * считается сама по себе, а вместе они дают одно непрерывное движение через стык.
 * Сила эффекта s: 0 на дальнем конце половины, 1 ровно на стыке.
 * Уходящая половина разгоняется к стыку (ease-in), приходящая тормозит от него (ease-out).
 */
object Transitions {

    // Сильный разгон к стыку и долгое торможение после него — так монтаж «щёлкает».
    private val EASE_INTO_CUT = Easing("Разгон", .75f, 0f, 1f, 1f)
    private val EASE_OUT_OF_CUT = Easing("Торможение", 0f, 0f, .25f, 1f)

    private const val WHIP_SHIFT = .3f
    private const val WHIP_ZOOM = .25f
    private const val WHIP_BLUR = .25f

    /** Длина половины перехода, урезанная так, чтобы не занять больше половины клипа. */
    fun halfMs(t: Transition, clipLengthMs: Long): Long =
        minOf(t.durationMs / 2, clipLengthMs / 2).coerceAtLeast(0L)

    /** Есть ли на дорожке хоть один переход. */
    fun any(clips: List<Clip>): Boolean =
        clips.dropLast(1).any { it.transitionOut != null }

    /**
     * Что переходы делают с клипом i в момент clipMs (выходное время от начала клипа):
     * IN-половина от перехода clips[i-1] и OUT-половина от clips[i].
     */
    fun frame(clips: List<Clip>, i: Int, clipMs: Long): TrFrame {
        if (i !in clips.indices) return TrFrame.NONE
        val len = clips[i].lengthMs
        var inF: TrFrame? = null
        var outF: TrFrame? = null

        clips.getOrNull(i - 1)?.transitionOut?.let { t ->
            // У растворения «половина» на новом клипе длится всё наложение.
            val h = if (t.type.isDissolve) dissolveMs(clips, i - 1) else halfMs(t, len)
            if (h > 0 && clipMs < h) inF = half(t.type, false, clipMs.coerceAtLeast(0L).toFloat() / h, clipMs).colored(t)
        }
        // Растворение не трогает конец старого клипа: он продолжается поверх нового.
        if (i < clips.lastIndex) clips[i].transitionOut?.takeUnless { it.type.isDissolve }?.let { t ->
            val h = halfMs(t, len)
            if (h > 0 && clipMs > len - h) outF = half(t.type, true, (clipMs - (len - h)).toFloat() / h, clipMs).colored(t)
        }
        val a = inF
        val b = outF
        return when {
            a == null && b == null -> TrFrame.NONE
            a == null -> b!!
            b == null -> a
            else -> combine(a, b)
        }
    }

    /**
     * Длина растворения на стыке после клипа i: не больше половины следующего клипа и не больше
     * «хвоста» исходника клипа i — наложение показывает кадры ПОСЛЕ точки склейки, их должно хватить.
     */
    fun dissolveMs(clips: List<Clip>, i: Int): Long {
        val t = clips.getOrNull(i)?.transitionOut ?: return 0L
        if (!t.type.isDissolve) return 0L
        val c = clips[i]
        val next = clips.getOrNull(i + 1) ?: return 0L
        return minOf(t.durationMs, next.lengthMs / 2, c.sourceMs - c.endMs).coerceAtLeast(0L)
    }

    /** Цвет «Через цвет» берётся из самого перехода — half() его не знает. */
    fun TrFrame.colored(t: Transition): TrFrame =
        if (t.type == TransitionType.DIP_COLOR && fade > 0f) copy(fadeColor = t.color) else this

    /**
     * Непрозрачность всего наложения старого клипа в tMs после стыка: растворения тают,
     * остальные виды с наложением непрозрачны (их маску и движение рисует OverlapGlEffect).
     */
    fun overlayAlpha(type: TransitionType, tMs: Long, durationMs: Long): Float = when {
        durationMs <= 0L || tMs >= durationMs || tMs < 0L -> 0f
        type.fadesOverlay -> dissolveAlpha(tMs, durationMs)
        // Последний кадр окна: кусок старого клипа может кончиться на кадр раньше окна, и компоновщик
        // показал бы чёрный кадр паузы. Маска к этому моменту уже всё открыла — прячем наложение.
        tMs >= durationMs - OVERLAP_TAIL_MS -> 0f
        else -> 1f
    }

    private const val OVERLAP_TAIL_MS = 40L

    /** Ход наложения 0..1 (стык -> конец) — один и тот же для старого клипа и нового. */
    fun overlapEase(p: Float): Float = Easing.EASE_IN_OUT.apply(p.coerceIn(0f, 1f))

    /** Продолжение старого клипа в доле p окна наложения; null — вид без маски и движения (растворения). */
    fun overlap(type: TransitionType, p: Float): OverlapFrame? {
        val e = overlapEase(p)
        return when (type) {
            TransitionType.PUSH_LEFT -> OverlapFrame(e, shiftX = -e)
            TransitionType.PUSH_RIGHT -> OverlapFrame(e, shiftX = e)
            TransitionType.PUSH_UP -> OverlapFrame(e, shiftY = -e)
            TransitionType.PUSH_DOWN -> OverlapFrame(e, shiftY = e)
            TransitionType.CUBE -> OverlapFrame(e, face = FACE_CUBE_OLD, faceDeg = 90f * e)
            TransitionType.WIPE_CIRCLE -> OverlapFrame(e, mask = 1)
            TransitionType.WIPE_LINE -> OverlapFrame(e, mask = 2)
            TransitionType.WIPE_STAR -> OverlapFrame(e, mask = 3)
            TransitionType.WIPE_HEART -> OverlapFrame(e, mask = 4)
            TransitionType.LUMA -> OverlapFrame(e, mask = 5)
            else -> null
        }
    }

    // ---- 3D-грани (переворот, куб) ----

    const val FACE_FLIP = 1
    const val FACE_CUBE_OLD = 2
    const val FACE_CUBE_NEW = 3

    /** Расстояние до камеры в высотах кадра: умеренная перспектива, как у переходов в эдитах. */
    private const val CAMERA = 3.0

    /**
     * Обратная перспективная матрица 3D-грани в NDC кадра (9 чисел построчно, как android.graphics.Matrix):
     * точка экрана -> точка на грани (-1..1 — сама грань). null — грань видна ребром (рисовать нечего).
     * FLIP — кадр вращается вокруг вертикальной оси через центр. Куб со стороной в ширину кадра
     * поворачивается на deg: CUBE_OLD — передняя грань (старый клип), CUBE_NEW — правая (новый).
     * Одна функция для превью и экспорта (шейдеры переходов и наложения).
     */
    fun faceInverse(face: Int, deg: Float, aspect: Float): FloatArray? {
        val w = aspect.toDouble() // полуширина кадра в полувысотах
        val th = Math.toRadians(deg.toDouble())
        val c = cos(-th)
        val s = sin(-th)
        val local = floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f)
        val dst = FloatArray(8)
        for (k in 0 until 4) {
            val u = local[k * 2].toDouble()
            val v = local[k * 2 + 1].toDouble()
            // Точка грани относительно оси поворота (x, z) и положение оси по глубине.
            val (rx, rz, axisZ) = when (face) {
                FACE_FLIP -> Triple(u * w, 0.0, 0.0)
                FACE_CUBE_OLD -> Triple(u * w, w, -w)
                FACE_CUBE_NEW -> Triple(w, -u * w, -w)
                else -> return null
            }
            val x = rx * c + rz * s
            val z = -rx * s + rz * c + axisZ
            if (CAMERA - z < 0.05) return null
            val k3 = CAMERA / (CAMERA - z)
            dst[k * 2] = (x * k3 / w).toFloat()
            dst[k * 2 + 1] = (v * k3).toFloat()
        }
        // Грань ребром к камере — площадь почти нулевая, матрица вырождена.
        val area = abs((dst[2] - dst[0]) * (dst[7] - dst[1]) - (dst[6] - dst[0]) * (dst[3] - dst[1]))
        if (area < 1e-3f) return null
        val m = Matrix()
        if (!m.setPolyToPoly(local, 0, dst, 0, 4)) return null
        val inv = Matrix()
        if (!m.invert(inv)) return null
        val out = FloatArray(9)
        inv.getValues(out)
        return out
    }

    /** Непрозрачность наложения старого клипа через tMs после стыка: 1 на стыке, 0 к концу растворения. */
    fun dissolveAlpha(tMs: Long, durationMs: Long): Float =
        if (durationMs <= 0L || tMs >= durationMs) 0f
        else 1f - Easing.EASE_IN_OUT.apply(tMs.coerceAtLeast(0L).toFloat() / durationMs)

    /**
     * Окно растворения на шкале проекта: с startMs в течение durationMs поверх клипа cutIndex+1 идёт
     * продолжение клипа from с srcStartMs исходника (обычная скорость), положение кадра — как в конце from.
     */
    data class DissolveWindow(
        val cutIndex: Int,
        val startMs: Long,
        val durationMs: Long,
        val from: Clip,
        val srcStartMs: Long,
        val motion: Transform,
    ) {
        /** Вид перехода этого окна (растворение, сдвиг, куб, шторка…). */
        val type: TransitionType get() = from.transitionOut?.type ?: TransitionType.DISSOLVE

        /** Кадр наложения через tMs после стыка; null — без маски и движения. */
        fun overlapAt(tMs: Long): OverlapFrame? = overlap(type, tMs.toFloat() / durationMs.coerceAtLeast(1L))
    }

    /** Все окна растворения дорожки; starts — начала клипов на шкале проекта. */
    fun dissolveWindows(clips: List<Clip>, starts: List<Long>, beatsMs: List<Long>): List<DissolveWindow> =
        clips.indices.mapNotNull { i ->
            val d = dissolveMs(clips, i)
            if (d <= 0L) null
            else {
                val c = clips[i]
                DissolveWindow(i, starts[i + 1], d, c, c.endMs, c.transformAt(c.lengthMs, starts[i], beatsMs))
            }
        }

    /** Две половины в одном клипе (короткий клип): сдвиги складываем, остальное — максимум. */
    private fun combine(a: TrFrame, b: TrFrame): TrFrame {
        fun big(x: Float, y: Float) = if (abs(x) >= abs(y)) x else y
        val moreFade = if (a.fade >= b.fade) a else b
        return TrFrame(
            move = a.move + b.move,
            fade = max(a.fade, b.fade),
            fadeWhite = moreFade.fadeWhite,
            zoomBlur = max(a.zoomBlur, b.zoomBlur),
            dirBlurX = big(a.dirBlurX, b.dirBlurX),
            dirBlurY = big(a.dirBlurY, b.dirBlurY),
            blur = max(a.blur, b.blur),
            rgb = max(a.rgb, b.rgb),
            glitch = max(a.glitch, b.glitch),
            seed = if (a.seed != 0) a.seed else b.seed,
            fadeColor = moreFade.fadeColor,
            pixel = max(a.pixel, b.pixel),
            leak = max(a.leak, b.leak),
            burn = max(a.burn, b.burn),
            face = if (a.face != 0) a.face else b.face,
            faceDeg = if (a.face != 0) a.faceDeg else b.faceDeg,
        )
    }

    /**
     * Одна половина отдельно: out = true — уходящий клип (p=1 — стык), false — приходящий (p=0 — стык).
     * p — доля пройденной половины 0..1 по времени.
     */
    fun half(type: TransitionType, out: Boolean, p: Float, seedMs: Long): TrFrame {
        val x = p.coerceIn(0f, 1f)
        // Наложение: новый клип движется в такт старому (тот же ход overlapEase), старый рисует OverlapGlEffect.
        if (type.isDissolve && type != TransitionType.DISSOLVE_ZOOM) {
            if (out) return TrFrame.NONE
            val e = overlapEase(x)
            val r = 1f - e
            return when (type) {
                TransitionType.PUSH_LEFT -> TrFrame(move = Transform(x = r))
                TransitionType.PUSH_RIGHT -> TrFrame(move = Transform(x = -r))
                TransitionType.PUSH_UP -> TrFrame(move = Transform(y = r))
                TransitionType.PUSH_DOWN -> TrFrame(move = Transform(y = -r))
                TransitionType.CUBE -> if (e >= 1f) TrFrame.NONE else TrFrame(face = FACE_CUBE_NEW, faceDeg = 90f * e)
                else -> TrFrame.NONE
            }
        }
        val s = if (out) {
            if (x >= 1f) 1f else EASE_INTO_CUT.apply(x)
        } else {
            if (x <= 0f) 1f else 1f - EASE_OUT_OF_CUT.apply(x)
        }
        if (s <= 0.0005f) return TrFrame.NONE
        val seed = (seedMs / 40L).toInt() + 1 // шаг ~40 мс, всегда не 0
        // Уходящий клип едет в сторону, приходящий приезжает с противоположной — движение непрерывно.
        val side = if (out) 1f else -1f

        fun whip(dx: Float, dy: Float) = TrFrame(
            move = Transform(dx * side * WHIP_SHIFT * s, dy * side * WHIP_SHIFT * s, 1f + WHIP_ZOOM * s),
            dirBlurX = dx * WHIP_BLUR * s, dirBlurY = dy * WHIP_BLUR * s,
        )

        return when (type) {
            TransitionType.DIP_BLACK -> TrFrame(fade = s)
            TransitionType.FLASH -> TrFrame(fade = s, fadeWhite = true)
            // Наезд: A летит до 1.8x, B стартует с 1.8x и оседает в 1x.
            TransitionType.PUNCH_IN -> TrFrame(move = Transform(scale = 1f + .8f * s), zoomBlur = s)
            // Отъезд без чёрных краёв: A лишь чуть подаётся вперёд, а B влетает крупным (1.7x)
            // и отъезжает до 1x — ощущение «камера отпрыгнула назад». Уменьшать кадр нельзя: видны края.
            TransitionType.PULL_OUT -> TrFrame(move = Transform(scale = if (out) 1f + .12f * s else 1f + .7f * s), zoomBlur = s)
            TransitionType.WHIP_LEFT -> whip(-1f, 0f)
            TransitionType.WHIP_RIGHT -> whip(1f, 0f)
            TransitionType.WHIP_UP -> whip(0f, -1f)
            TransitionType.WHIP_DOWN -> whip(0f, 1f)
            // A докручивается до +60, B стартует с -60 и доворачивает до 0: вращение непрерывно.
            TransitionType.TWIST -> TrFrame(
                move = Transform(scale = 1f + .5f * s, rotation = 60f * s * side), zoomBlur = s,
            )
            TransitionType.GLITCH -> TrFrame(
                move = Transform(x = noise(seed, 1) * .03f * s),
                rgb = s, glitch = s, seed = seed,
            )
            TransitionType.BLUR -> TrFrame(blur = s)
            // Растворение делает наложение, а не шейдер; «с наездом» — новый клип мягко подъезжает.
            TransitionType.DISSOLVE -> TrFrame.NONE
            TransitionType.DISSOLVE_ZOOM -> if (out) TrFrame.NONE else TrFrame(move = Transform(scale = 1f + .12f * s))
            TransitionType.DIP_COLOR -> TrFrame(fade = s, fadeColor = Transition.DEFAULT_COLOR)
            // Растяжение вширь: масштаб растёт, высота остаётся (sy гасит рост по вертикали).
            TransitionType.STRETCH -> TrFrame(
                move = Transform(scale = 1f + 1.4f * s, sy = 1f / (1f + 1.4f * s)),
                dirBlurX = .18f * s,
            )
            TransitionType.SHAKE -> TrFrame(
                move = Transform(noise(seed, 1) * .05f * s, noise(seed, 2) * .05f * s, 1f + .14f * s, rotation = noise(seed, 3) * 4f * s),
                dirBlurX = noise(seed, 4) * .04f * s, dirBlurY = noise(seed, 5) * .04f * s,
            )
            TransitionType.PIXELATE -> TrFrame(pixel = s)
            TransitionType.LIGHT_LEAK -> TrFrame(leak = s, move = Transform(scale = 1f + .05f * s))
            TransitionType.FILM_BURN -> TrFrame(burn = s)
            // Карточка: A доворачивается до ребра (+90), B выходит из ребра с другой стороны (-90 -> 0).
            TransitionType.FLIP -> TrFrame(face = FACE_FLIP, faceDeg = 90f * s * side)
            // Виды с наложением обработаны выше.
            TransitionType.CUBE, TransitionType.PUSH_LEFT, TransitionType.PUSH_RIGHT, TransitionType.PUSH_UP, TransitionType.PUSH_DOWN,
            TransitionType.WIPE_CIRCLE, TransitionType.WIPE_LINE, TransitionType.WIPE_STAR, TransitionType.WIPE_HEART, TransitionType.LUMA -> TrFrame.NONE
            TransitionType.IMPACT ->
                if (out) TrFrame(move = Transform(scale = 1f + .04f * s)) // A почти не меняется
                else TrFrame(
                    move = Transform(noise(seed, 1) * .02f * s, noise(seed, 2) * .02f * s, 1f + .15f * s),
                    fade = .6f * s, fadeWhite = true,
                )
        }
    }

    /** Детерминированный шум -1..1 по зерну. */
    private fun noise(seed: Int, k: Int): Float {
        var h = seed * -0x61c88647 + k * 0x2545F491
        h = h xor (h ushr 15)
        h *= -0x7a143595
        h = h xor (h ushr 13)
        return ((h ushr 8) and 0xFFFF) / 32767.5f - 1f
    }
}
