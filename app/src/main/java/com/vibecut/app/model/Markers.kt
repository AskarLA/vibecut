package com.vibecut.app.model

/** Маркер на шкале времени проекта. [color] — индекс в [MARKER_COLORS]. */
data class Marker(
    val id: Long = Clip.nextId(),
    val ms: Long,
    val color: Int = 0,
    val label: String = "",
)

/** Жёлтый, бирюзовый, розовый, лаймовый, фиолетовый (ARGB). */
val MARKER_COLORS: List<Int> = listOf(
    0xFFFFD43B.toInt(), 0xFF22C7C7.toInt(), 0xFFFF5C8A.toInt(), 0xFFB6FF3C.toInt(), 0xFF9B7BFF.toInt(),
)

object Markers {
    /** Минимальный зазор между маркерами, мс. */
    const val MIN_GAP_MS = 40L

    private fun sorted(l: List<Marker>) = l.sortedBy { it.ms }

    /** Не ставит второй маркер ближе [MIN_GAP_MS] к существующему. */
    fun add(list: List<Marker>, ms: Long): List<Marker> {
        val t = ms.coerceAtLeast(0L)
        if (list.any { kotlin.math.abs(it.ms - t) < MIN_GAP_MS }) return list
        return sorted(list + Marker(ms = t))
    }

    fun remove(list: List<Marker>, id: Long): List<Marker> = list.filter { it.id != id }

    /** Двигает маркер; если место занято соседом — оставляет как было. */
    fun move(list: List<Marker>, id: Long, ms: Long, totalMs: Long): List<Marker> {
        val t = ms.coerceIn(0L, totalMs.coerceAtLeast(0L))
        if (list.none { it.id == id }) return list
        if (list.any { it.id != id && kotlin.math.abs(it.ms - t) < MIN_GAP_MS }) return list
        return sorted(list.map { if (it.id == id) it.copy(ms = t) else it })
    }

    /** Добавляет маркеры на биты (проектное время) без дублей. */
    fun fromBeats(list: List<Marker>, beatsProjectMs: List<Long>): List<Marker> {
        var out = sorted(list)
        for (b in beatsProjectMs.sorted()) out = add(out, b)
        return out
    }

    /** Убирает маркеры за концом проекта и ограничивает остальные. */
    fun clampTo(list: List<Marker>, totalMs: Long): List<Marker> =
        sorted(list.filter { it.ms in 0L..totalMs })

    /** Прилипание: ближайшая цель в пределах [tolMs], иначе [ms] как есть. */
    fun snap(ms: Long, targets: List<Long>, tolMs: Long): Long {
        var best = ms
        var bestD = Long.MAX_VALUE
        for (t in targets) {
            val d = kotlin.math.abs(t - ms)
            if (d <= tolMs && d < bestD) { best = t; bestD = d }
        }
        return best
    }
}
