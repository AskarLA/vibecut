package com.vibecut.app.model

/** Ключевой кадр: timeMs — смещение от начала клипа во ВЫХОДНОМ времени (мс). */
data class Keyframe(val timeMs: Long, val t: Transform, val easing: Easing = Easing.DEFAULT)

/** Чистые функции над списком ключевых кадров. Список всегда отсортирован по timeMs. */
object Keyframes {

    /** Transform в момент timeMs; между кадрами — кривая easing левого кадра. */
    fun at(list: List<Keyframe>, timeMs: Long): Transform {
        if (list.isEmpty()) return Transform.IDENTITY
        if (timeMs <= list.first().timeMs) return list.first().t
        if (timeMs >= list.last().timeMs) return list.last().t
        val i = list.indexOfLast { it.timeMs <= timeMs }
        val a = list[i]
        val b = list[i + 1]
        val span = (b.timeMs - a.timeMs).coerceAtLeast(1L)
        val f = ((timeMs - a.timeMs).toFloat() / span).coerceIn(0f, 1f)
        // Перелёт (e вне 0..1) допустим — lerp не ограничивает.
        return Transform.lerp(a.t, b.t, a.easing.apply(f))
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
        val result = if (i >= 0) list.toMutableList().also { it[i] = list[i].copy(t = t) }
        else list + Keyframe(timeMs, t, easingBefore(list, timeMs))
        return result.sortedBy { it.timeMs }
    }

    fun removeNear(list: List<Keyframe>, timeMs: Long, toleranceMs: Long = 80): List<Keyframe> {
        val i = indexNear(list, timeMs, toleranceMs)
        return if (i < 0) list else list.filterIndexed { idx, _ -> idx != i }
    }

    fun shift(list: List<Keyframe>, deltaMs: Long): List<Keyframe> =
        list.map { it.copy(timeMs = it.timeMs + deltaMs) }

    /**
     * Вырезает [fromMs, toMs] и сдвигает так, чтобы fromMs стал 0. На обоих концах добавляются
     * интерполированные кадры — иначе после разреза анимация «поплыла» бы.
     */
    fun slice(list: List<Keyframe>, fromMs: Long, toMs: Long): List<Keyframe> {
        if (list.isEmpty()) return list
        val inside = list.filter { it.timeMs in fromMs..toMs }.toMutableList()
        if (inside.none { it.timeMs == fromMs }) inside.add(Keyframe(fromMs, at(list, fromMs), easingBefore(list, fromMs)))
        if (inside.none { it.timeMs == toMs }) inside.add(Keyframe(toMs, at(list, toMs), easingBefore(list, toMs)))
        return shift(inside.sortedBy { it.timeMs }, -fromMs)
    }

    /** Easing сегмента, внутри которого лежит timeMs (кадр строго левее), иначе DEFAULT. */
    private fun easingBefore(list: List<Keyframe>, timeMs: Long): Easing =
        list.lastOrNull { it.timeMs < timeMs }?.easing ?: Easing.DEFAULT

    fun setEasing(list: List<Keyframe>, index: Int, easing: Easing): List<Keyframe> =
        if (index !in list.indices) list
        else list.toMutableList().also { it[index] = it[index].copy(easing = easing) }

    /** Переносит кадр во времени; при столкновении (< 1 мс до другого кадра) возвращает список как есть. */
    fun move(list: List<Keyframe>, index: Int, newTimeMs: Long, maxMs: Long): List<Keyframe> {
        if (index !in list.indices) return list
        val t = newTimeMs.coerceIn(0L, maxMs.coerceAtLeast(0L))
        if (list.withIndex().any { (i, k) -> i != index && kotlin.math.abs(k.timeMs - t) < 1L }) return list
        return list.toMutableList().also { it[index] = it[index].copy(timeMs = t) }.sortedBy { it.timeMs }
    }
}
