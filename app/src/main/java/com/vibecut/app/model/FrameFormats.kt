package com.vibecut.app.model

import android.content.Context
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Пресеты формата кадра и чистые функции над ним (без UI). */
object FrameFormats {
    const val MIN_SIDE = 240
    const val MAX_SIDE = 4096

    /** Подпись и формат. */
    val PRESETS: List<Pair<String, FrameFormat>> = listOf(
        "9:16" to FrameFormat.VERTICAL,
        "16:9" to FrameFormat.HORIZONTAL,
        "1:1" to FrameFormat.SQUARE,
        "4:5" to FrameFormat.PORTRAIT,
        "3:4" to FrameFormat.CLASSIC,
        "21:9" to FrameFormat.CINEMA,
    )

    /** Короткое назначение для плиток, в том же порядке, что PRESETS. */
    val PURPOSES: List<String> = listOf("TikTok, Reels", "YouTube", "Квадрат", "Лента Instagram", "Классика", "Кино")

    // Номинальные пропорции: 21:9 у нас 2560×1080 (2.37), поэтому сравниваем и с номиналом, и с самим пресетом.
    private val NOMINAL = listOf(
        "9:16" to 9f / 16, "16:9" to 16f / 9, "1:1" to 1f, "4:5" to 4f / 5, "3:4" to 3f / 4, "21:9" to 21f / 9,
    )

    private fun near(a: Float, b: Float) = abs(a / b - 1f) <= 0.01f

    fun label(f: FrameFormat): String {
        val a = f.aspect
        PRESETS.firstOrNull { near(a, it.second.aspect) }?.let { return it.first }
        NOMINAL.firstOrNull { near(a, it.second) }?.let { return it.first }
        return "${f.width}×${f.height}"
    }

    /** Размер для экспорта: короткая сторона = [shortSide], стороны чётные (кодеки), длинная ≤ 4096. */
    fun exportSize(f: FrameFormat, shortSide: Int): Pair<Int, Int> {
        val lo = min(f.width, f.height).toDouble()
        val hi = max(f.width, f.height).toDouble()
        var s = shortSide.toDouble()
        var l = s * hi / lo
        if (l > MAX_SIDE) { s = s * MAX_SIDE / l; l = MAX_SIDE.toDouble() }
        val se = even(s.roundToInt()).coerceAtLeast(2)
        val le = even(l.roundToInt()).coerceIn(2, MAX_SIDE)
        return if (f.width >= f.height) le to se else se to le
    }

    private fun even(v: Int) = v / 2 * 2

    fun sanitize(w: Int, h: Int): FrameFormat =
        FrameFormat(even(w.coerceIn(MIN_SIDE, MAX_SIDE)), even(h.coerceIn(MIN_SIDE, MAX_SIDE)))

    private const val PREFS = "vibecut_prefs"
    private const val KEY = "frame_format"

    fun load(context: Context): FrameFormat {
        val s = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val p = s?.split("x")?.mapNotNull { it.toIntOrNull() }
        return if (p != null && p.size == 2) sanitize(p[0], p[1]) else FrameFormat.VERTICAL
    }

    fun save(context: Context, f: FrameFormat) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, "${f.width}x${f.height}").apply()
    }
}
