package com.vibecut.app.model

/** Ключевой кадр: timeMs — смещение от начала клипа во ВЫХОДНОМ времени (мс). */
data class Keyframe(val timeMs: Long, val t: Transform)

/** Чистые функции над списком ключевых кадров. Список всегда отсортирован по timeMs. */
object Keyframes {

    /** Transform в момент timeMs; между кадрами — кубический smoothstep (плавный разгон и торможение). */
    fun at(list: List<Keyframe>, timeMs: Long): Transform {
        if (list.isEmpty()) return Transform.IDENTITY
        if (timeMs <= list.first().timeMs) return list.first().t
        if (timeMs >= list.last().timeMs) return list.last().t
        val i = list.indexOfLast { it.timeMs <= timeMs }
        val a = list[i]
        val b = list[i + 1]
        val span = (b.timeMs - a.timeMs).coerceAtLeast(1L)
        val f = ((timeMs - a.timeMs).toFloat() / span).coerceIn(0f, 1f)
        val e = f * f * (3f - 2f * f)
        return Transform.lerp(a.t, b.t, e)
    }

    fun indexNear(list: List<Keyframe>, timeMs: Long, toleranceMs: Long = 80): Int {
        var best = -1
        var bestDist = Long.MAX_VALUE
        list.forEachIndexed { i, k ->
            val d = kotlin.math.abs(k.timeMs - timeMs)
            if (d <= toleranceMs && d < bestDist) {
                best = i
                bestDist = d
            }
        }
        return best
    }

    fun upsert(list: List<Keyframe>, timeMs: Long, t: Transform, toleranceMs: Long = 80): List<Keyframe> {
        val i = indexNear(list, timeMs, toleranceMs)
        // При замене сохраняем время существующего кадра, чтобы он не «дрейфовал» от правок.
        val result = if (i >= 0) list.toMutableList().also { it[i] = Keyframe(list[i].timeMs, t) }
        else list + Keyframe(timeMs, t)
        return result.sortedBy { it.timeMs }
    }

    fun removeNear(list: List<Keyframe>, timeMs: Long, toleranceMs: Long = 80): List<Keyframe> {
        val i = indexNear(list, timeMs, toleranceMs)
        return if (i < 0) list else list.filterIndexed { idx, _ -> idx != i }
    }

    fun shift(list: List<Keyframe>, deltaMs: Long): List<Keyframe> =
        list.map { Keyframe(it.timeMs + deltaMs, it.t) }

    /**
     * Вырезает [fromMs, toMs] и сдвигает так, чтобы fromMs стал 0. На обоих концах добавляются
     * интерполированные кадры — иначе после разреза анимация «поплыла» бы.
     */
    fun slice(list: List<Keyframe>, fromMs: Long, toMs: Long): List<Keyframe> {
        if (list.isEmpty()) return list
        val inside = list.filter { it.timeMs in fromMs..toMs }.toMutableList()
        if (inside.none { it.timeMs == fromMs }) inside.add(Keyframe(fromMs, at(list, fromMs)))
        if (inside.none { it.timeMs == toMs }) inside.add(Keyframe(toMs, at(list, toMs)))
        return shift(inside.sortedBy { it.timeMs }, -fromMs)
    }
}
