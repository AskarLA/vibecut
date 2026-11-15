package com.vibecut.app.model

import kotlin.math.abs
import kotlin.math.max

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
            if (h > 0 && clipMs < h) inF = half(t.type, false, clipMs.coerceAtLeast(0L).toFloat() / h, clipMs)
        }
        // Растворение не трогает конец старого клипа: он продолжается поверх нового.
        if (i < clips.lastIndex) clips[i].transitionOut?.takeUnless { it.type.isDissolve }?.let { t ->
            val h = halfMs(t, len)
            if (h > 0 && clipMs > len - h) outF = half(t.type, true, (clipMs - (len - h)).toFloat() / h, clipMs)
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
    )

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
        )
    }

    /**
     * Одна половина отдельно: out = true — уходящий клип (p=1 — стык), false — приходящий (p=0 — стык).
     * p — доля пройденной половины 0..1 по времени.
     */
    fun half(type: TransitionType, out: Boolean, p: Float, seedMs: Long): TrFrame {
        val x = p.coerceIn(0f, 1f)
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
