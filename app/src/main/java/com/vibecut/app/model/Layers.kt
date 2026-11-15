package com.vibecut.app.model

import kotlin.math.abs

/** Операции над видеослоями (дорожки над основной). Все возвращают новый список. */
object Layers {

    private fun free(others: List<OverlayClip>, row: Int, at: Long, len: Long) =
        others.none { it.row == row && it.atMs < at + len && at < it.endAtMs }

    private fun replace(list: List<OverlayClip>, c: OverlayClip) = list.map { if (it.id == c.id) c else it }

    /** Новый слой в позиции atMs на самой нижней свободной дорожке; null — все дорожки заняты. */
    fun add(list: List<OverlayClip>, clip: OverlayClip, atMs: Long, totalMs: Long): List<OverlayClip>? {
        val at = atMs.coerceIn(0L, (totalMs - 1).coerceAtLeast(0L))
        var c = clip
        // Слой не должен торчать за конец проекта.
        if (at + c.lengthMs > totalMs) c = c.copy(endMs = c.startMs + (totalMs - at))
        if (c.lengthMs < Clip.MIN_MS) return null
        for (r in 0 until OverlayClip.MAX_ROWS) {
            if (free(list, r, at, c.lengthMs)) return list + c.copy(atMs = at, row = r)
        }
        return null
    }

    /** Сдвиг и/или смена дорожки; при пересечении — ближайшее свободное место на целевой дорожке. */
    fun move(list: List<OverlayClip>, id: Long, atMs: Long, row: Int, totalMs: Long): List<OverlayClip> {
        val c = list.firstOrNull { it.id == id } ?: return list
        val len = c.lengthMs
        val r = row.coerceIn(0, OverlayClip.MAX_ROWS - 1)
        val maxAt = (totalMs - len).coerceAtLeast(0L)
        val want = atMs.coerceIn(0L, maxAt)
        val others = list.filter { it.id != id }
        // Кандидаты: желаемое место и «встык» к каждому соседу.
        val cands = buildList {
            add(want)
            others.filter { it.row == r }.forEach { add(it.endAtMs); add(it.atMs - len) }
        }
        val best = cands.filter { it in 0L..maxAt && free(others, r, it, len) }
            .minByOrNull { abs(it - want) } ?: return list
        return replace(list, c.copy(atMs = best, row = r))
    }

    /**
     * Обрезка куска исходника. При сдвиге начала atMs сдвигается вместе с ним (кадры остаются
     * на своих местах шкалы), ключи сдвигаются как у клипа. Края ограничены соседями и нулём шкалы.
     */
    fun trim(list: List<OverlayClip>, id: Long, startMs: Long, endMs: Long): List<OverlayClip> {
        val c = list.firstOrNull { it.id == id } ?: return list
        var s = startMs.coerceIn(0L, c.sourceMs - Clip.MIN_MS)
        val others = list.filter { it.id != id && it.row == c.row }
        val lo = others.filter { it.endAtMs <= c.atMs }.maxOfOrNull { it.endAtMs } ?: 0L
        val hi = others.filter { it.atMs >= c.endAtMs }.minOfOrNull { it.atMs } ?: Long.MAX_VALUE
        // Начало не уходит левее соседа или нуля шкалы.
        s = s.coerceAtLeast(c.startMs + (lo - c.atMs))
        if (s + Clip.MIN_MS > c.sourceMs) return list
        val newAt = c.atMs + (s - c.startMs)
        var e = endMs.coerceIn(s + Clip.MIN_MS, c.sourceMs)
        if (hi != Long.MAX_VALUE) e = e.coerceAtMost(s + (hi - newAt))
        if (e - s < Clip.MIN_MS) return list
        val moved = c.copy(startMs = s, endMs = e, atMs = newAt)
        val shift = c.startMs - s
        val keys = if (c.keyframes.isEmpty() || shift == 0L) c.keyframes
        else Keyframes.shift(c.keyframes, shift).filter { it.timeMs in 0..moved.lengthMs }
        return replace(list, moved.copy(keyframes = keys))
    }

    /** Разрез под позицией проекта; null — слишком близко к краю. */
    fun split(list: List<OverlayClip>, id: Long, posMs: Long): List<OverlayClip>? {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return null
        val c = list[i]
        val out = posMs - c.atMs
        if (out < Clip.MIN_MS || c.lengthMs - out < Clip.MIN_MS) return null
        val cut = c.startMs + out
        val a = c.copy(endMs = cut, keyframes = Keyframes.slice(c.keyframes, 0, out))
        val b = c.copy(
            id = Clip.nextId(), startMs = cut, atMs = posMs,
            keyframes = Keyframes.slice(c.keyframes, out, c.lengthMs),
        )
        return list.toMutableList().apply { set(i, a); add(i + 1, b) }
    }

    fun delete(list: List<OverlayClip>, id: Long): List<OverlayClip> = list.filter { it.id != id }

    /** Копия встык после оригинала: на той же дорожке, иначе на свободной выше. */
    fun duplicate(list: List<OverlayClip>, id: Long, totalMs: Long): List<OverlayClip>? {
        val c = list.firstOrNull { it.id == id } ?: return null
        val at = c.endAtMs
        if (at + c.lengthMs > totalMs) return null
        for (r in c.row until OverlayClip.MAX_ROWS) {
            if (free(list, r, at, c.lengthMs)) return list + c.copy(id = Clip.nextId(), atMs = at, row = r)
        }
        return null
    }

    /** Урезает слои по концу проекта; вышедшие целиком (или оставшиеся короче MIN_MS) удаляются. */
    fun clampTo(list: List<OverlayClip>, totalMs: Long): List<OverlayClip> = list.mapNotNull { c ->
        when {
            c.endAtMs <= totalMs -> c
            totalMs - c.atMs < Clip.MIN_MS -> null
            else -> c.copy(endMs = c.startMs + (totalMs - c.atMs))
        }
    }

    fun row(list: List<OverlayClip>, row: Int): List<OverlayClip> =
        list.filter { it.row == row }.sortedBy { it.atMs }

    fun rowCount(list: List<OverlayClip>): Int = (list.maxOfOrNull { it.row } ?: -1) + 1

    fun activeAt(list: List<OverlayClip>, posMs: Long): List<OverlayClip> =
        list.filter { it.activeAt(posMs) }.sortedBy { it.row }
}
