package com.vibecut.app.model

import kotlin.math.roundToInt

/** Операции над списком корректирующих слоёв. Время — проектные мс. Чистые функции, без Android. */
object AdjustLayers {
    const val MIN_MS = 300L

    /** Новый слой с плейхеда: обрезан по концу проекта, при нехватке места начало сдвигается назад. */
    fun add(list: List<AdjustLayer>, atMs: Long, projectMs: Long, lengthMs: Long = 3000L): List<AdjustLayer> {
        val total = projectMs.coerceAtLeast(0L)
        val start = atMs.coerceIn(0L, total)
        val end = (start + lengthMs.coerceAtLeast(MIN_MS)).coerceAtMost(total)
        val s = if (end - start < MIN_MS) (end - MIN_MS).coerceAtLeast(0L) else start
        return list + AdjustLayer(atMs = s, endMs = end)
    }

    fun update(list: List<AdjustLayer>, layer: AdjustLayer): List<AdjustLayer> =
        list.map { if (it.id == layer.id) layer else it }

    fun delete(list: List<AdjustLayer>, id: Long): List<AdjustLayer> = list.filter { it.id != id }

    /** Копия сразу после оригинала; если справа нет места — ставится вплотную к концу проекта. */
    fun duplicate(list: List<AdjustLayer>, id: Long, projectMs: Long): List<AdjustLayer> {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return list
        val src = list[i]
        val len = src.lengthMs
        val total = projectMs.coerceAtLeast(0L)
        var s = src.endMs
        var e = s + len
        if (e > total) {
            e = total
            s = (e - len).coerceAtLeast(0L)
        }
        val copy = src.copy(id = Clip.nextId(), atMs = s, endMs = e)
        return list.toMutableList().apply { add(i + 1, copy) }
    }

    /** Разрез в atMs; если любая из частей короче минимума — список не меняется. */
    fun split(list: List<AdjustLayer>, id: Long, atMs: Long): List<AdjustLayer> {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return list
        val l = list[i]
        if (atMs - l.atMs < MIN_MS || l.endMs - atMs < MIN_MS) return list
        val a = l.copy(endMs = atMs)
        val b = l.copy(id = Clip.nextId(), atMs = atMs)
        return list.toMutableList().apply { set(i, a); add(i + 1, b) }
    }

    /** Новые границы: внутри проекта, длина не меньше минимума. */
    fun setRange(list: List<AdjustLayer>, id: Long, atMs: Long, endMs: Long, projectMs: Long): List<AdjustLayer> {
        val total = projectMs.coerceAtLeast(0L)
        val s = atMs.coerceIn(0L, (total - MIN_MS).coerceAtLeast(0L))
        val e = endMs.coerceIn(minOf(s + MIN_MS, total), total)
        return list.map { if (it.id == id) it.copy(atMs = s, endMs = e) else it }
    }

    /** После укорачивания проекта: слои за концом уходят, остальные обрезаются. */
    fun clampTo(list: List<AdjustLayer>, projectMs: Long): List<AdjustLayer> {
        val total = projectMs.coerceAtLeast(0L)
        return list.filter { it.atMs < total }.map { l ->
            if (l.endMs <= total) l else {
                val e = total
                val s = if (e - l.atMs < MIN_MS) (e - MIN_MS).coerceAtLeast(0L) else l.atMs
                l.copy(atMs = s, endMs = e)
            }
        }
    }

    /**
     * Итоговые параметры лука в момент ms. При пересечении побеждает последний в списке (добавлен позже).
     * Учитывает amount и плавный вход/выход. null — нет активных слоёв или результат нейтральный.
     */
    fun lookAt(list: List<AdjustLayer>, ms: Long): LookParams? {
        val l = list.lastOrNull { it.activeAt(ms) } ?: return null
        if (l.look.isOff) return null
        // Вход и выход не длиннее половины слоя, чтобы они не перекрывались.
        val f = minOf(l.fadeMs, l.lengthMs / 2)
        var k = l.look.amount.coerceIn(0f, 1f)
        if (f > 0) {
            val fin = (ms - l.atMs).toFloat() / f
            val fout = (l.endMs - ms).toFloat() / f
            k *= minOf(1f, fin, fout).coerceIn(0f, 1f)
        }
        if (k <= 0f) return null
        val p = blend(l.look.params, k)
        return if (p.isNeutral) null else p
    }

    /** Смешение с нейтральным: t=0 — нейтрально, t=1 — params. Цвета — по каналам к серому 0xFF808080. */
    fun blend(p: LookParams, t: Float): LookParams {
        val n = LookParams.NEUTRAL
        fun f(a: Float, b: Float) = a + (b - a) * t
        return LookParams(
            exposure = f(n.exposure, p.exposure),
            contrast = f(n.contrast, p.contrast),
            saturation = f(n.saturation, p.saturation),
            temperature = f(n.temperature, p.temperature),
            tint = f(n.tint, p.tint),
            shadowColor = mixColor(n.shadowColor, p.shadowColor, t),
            highlightColor = mixColor(n.highlightColor, p.highlightColor, t),
            split = f(n.split, p.split),
            fade = f(n.fade, p.fade),
            bleach = f(n.bleach, p.bleach),
            diffusion = f(n.diffusion, p.diffusion),
            halation = f(n.halation, p.halation),
            grain = f(n.grain, p.grain),
            vignette = f(n.vignette, p.vignette),
            chroma = f(n.chroma, p.chroma),
        )
    }

    private fun mixColor(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val x = (a ushr shift) and 0xFF
            val y = (b ushr shift) and 0xFF
            return (x + (y - x) * t).roundToInt().coerceIn(0, 255)
        }
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
