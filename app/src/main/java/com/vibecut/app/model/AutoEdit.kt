package com.vibecut.app.model

import kotlinx.coroutines.ensureActive
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

/** Автонарезка под бит: режет исходники на куски по долям музыки и берёт самые динамичные. */
object AutoEdit {
    enum class Pace(val title: String, val beatsPerCut: Int) {
        FAST("Быстро", 1), MEDIUM("Средне", 2), SLOW("Спокойно", 4)
    }

    /** Шаг профиля динамичности по умолчанию. */
    const val PROFILE_STEP_MS = 250L
    private const val SIDE = 32

    /**
     * Динамичность кусков исходника (0..1): разница соседних миниатюр. Элемент i описывает
     * отрезок [startMs + i*stepMs, +stepMs) клипа. Вызывать не на главном потоке.
     */
    /** Не больше стольких миниатюр на клип при оценке динамичности. */
    private const val MAX_SAMPLES = 400

    suspend fun motionProfile(context: Context, clip: Clip, stepMs: Long = PROFILE_STEP_MS): FloatArray =
        withContext(Dispatchers.IO) {
            val n = ((clip.sourceLengthMs + stepMs - 1) / stepMs).toInt().coerceAtLeast(1)
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, clip.uri)
                // На длинных видео кадр каждые 250 мс — это тысячи миниатюр и минуты ожидания.
                // Берём не больше ~400 точек, а значения между ними заполняем ближайшей.
                val every = ((n + MAX_SAMPLES - 1) / MAX_SAMPLES).coerceAtLeast(1)
                val m = (n + every - 1) / every
                val frames = ArrayList<IntArray?>(m + 1)
                for (j in 0..m) {
                    ensureActive()
                    val t = (clip.startMs + j.toLong() * every * stepMs).coerceAtMost(clip.endMs - 1)
                    frames.add(thumbPixels(r, t))
                }
                val sampled = FloatArray(m) { j -> diff(frames[j], frames[j + 1]) }
                val raw = FloatArray(n) { i -> sampled[(i / every).coerceAtMost(m - 1)] }
                val peak = raw.maxOrNull()?.takeIf { it > 0f } ?: 1f
                FloatArray(n) { (raw[it] / peak).coerceIn(0f, 1f) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e   // «Отмена» должна останавливать анализ, а не подменять его средним значением
            } catch (e: Exception) {
                FloatArray(n) { 0.5f }
            } finally {
                r.release()
            }
        }

    private fun thumbPixels(r: MediaMetadataRetriever, ms: Long): IntArray? {
        val us = ms * 1000L
        val bmp = (if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, SIDE, SIDE)
        else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { Bitmap.createScaledBitmap(it, SIDE, SIDE, true) })
            ?: return null
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        bmp.recycle()
        return IntArray(px.size) { i ->
            val c = px[i]
            ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10
        }
    }

    private fun diff(a: IntArray?, b: IntArray?): Float {
        if (a == null || b == null || a.size != b.size) return 0f
        var s = 0L
        for (i in a.indices) s += abs(a[i] - b[i])
        return s.toFloat() / a.size / 255f
    }

    /**
     * Собирает новую дорожку. Разрезы ровно на битах (время проекта = время трека − startMs).
     * Длина = музыка от startMs или сумма исходников (если музыки нет или битов мало — сетка 500 мс).
     * У кусков сбрасываются скорость, ключи, эффекты: берётся только сырой диапазон исходника.
     * Если ни один исходник не длиннее куска, берётся самый длинный целиком (стык сдвигается).
     */
    fun build(
        sources: List<Clip>,
        profiles: List<FloatArray>,
        music: Music,
        pace: Pace,
        withTransitions: Boolean,
        transitions: List<TransitionType>,
    ): List<Clip> {
        if (sources.isEmpty()) return emptyList()
        val hasMusic = music.durationMs > 0
        val total = if (hasMusic) (music.durationMs - music.startMs).coerceAtLeast(Clip.MIN_MS)
        else sources.sumOf { it.sourceLengthMs }

        // Границы кусков: каждый pace-й бит внутри (0, total).
        val beats = music.beatsMs.map { it - music.startMs }.filter { it > 0 && it < total }
        val grid = if (beats.size >= 2) beats else generateSequence(500L) { it + 500 }.takeWhile { it < total }.toList()
        val downs = music.beats.filter { it.downbeat }.map { it.ms - music.startMs }.toHashSet()
        // Счёт разрезов начинаем с той фазы, при которой больше разрезов попадает на сильные доли:
        // иначе при сдвинутой песне каждый 4-й бит мог ни разу не совпасть с сильной долей.
        val n = pace.beatsPerCut
        val phase = (0 until n).maxByOrNull { ph -> grid.filterIndexed { i, _ -> i % n == ph }.count { it in downs } } ?: 0
        val cutsAll = grid.filterIndexed { i, _ -> i % n == phase }
        val bounds = ArrayList<Long>().apply { add(0L) }
        for (t in cutsAll) if (t - bounds.last() >= Clip.MIN_MS && total - t >= Clip.MIN_MS) bounds.add(t)
        bounds.add(total)

        val used = List(sources.size) { ArrayList<LongRange>() }
        val out = ArrayList<Clip>()
        var trIdx = 0

        for (k in 0 until bounds.size - 1) {
            val len = bounds[k + 1] - bounds[k]
            val piece = pick(sources, profiles, used, k, len) ?: continue
            val atDown = bounds[k + 1] in downs && k < bounds.size - 2
            val tr = if (withTransitions && atDown && transitions.isNotEmpty())
                Transition(transitions[trIdx++ % transitions.size]) else null
            out.add(piece.copy(transitionOut = tr))
        }
        return out
    }

    /** Лучшее свободное окно длиной [len]: сначала у «своего» по очереди исходника, потом у остальных. */
    private fun pick(
        sources: List<Clip>, profiles: List<FloatArray>, used: List<ArrayList<LongRange>>, turn: Int, len: Long,
    ): Clip? {
        val order = sources.indices.map { (turn + it) % sources.size }
        for (allowReuse in listOf(false, true)) {
            for (si in order) {
                val c = sources[si]
                if (c.sourceLengthMs < len) continue
                val prof = profiles.getOrNull(si)
                var best = -1L
                var bestScore = -1f
                var off = 0L
                val last = c.sourceLengthMs - len
                while (off <= last) {
                    val range = (c.startMs + off) until (c.startMs + off + len)
                    val free = allowReuse || used[si].none { it.first < range.last + 1 && range.first < it.last + 1 }
                    if (free) {
                        val sc = score(prof, off, len)
                        if (sc > bestScore) { bestScore = sc; best = off }
                    }
                    off += PROFILE_STEP_MS
                }
                if (best < 0 && last >= 0 && allowReuse) best = 0
                if (best >= 0) {
                    used[si].add((c.startMs + best) until (c.startMs + best + len))
                    return plain(c, c.startMs + best, c.startMs + best + len)
                }
            }
        }
        // Нет исходника длиннее куска — берём самый длинный целиком.
        val si = sources.indices.maxByOrNull { sources[it].sourceLengthMs } ?: return null
        val c = sources[si]
        return plain(c, c.startMs, c.endMs)
    }

    private fun score(p: FloatArray?, offMs: Long, lenMs: Long): Float {
        if (p == null || p.isEmpty()) return 0.5f
        val a = (offMs / PROFILE_STEP_MS).toInt().coerceIn(0, p.lastIndex)
        val b = ((offMs + lenMs - 1) / PROFILE_STEP_MS).toInt().coerceIn(a, p.lastIndex)
        var s = 0f
        for (i in a..b) s += p[i]
        return s / max(1, b - a + 1)
    }

    private fun plain(c: Clip, start: Long, end: Long) =
        Clip(uri = c.uri, sourceMs = c.sourceMs, startMs = start, endMs = end)
}
