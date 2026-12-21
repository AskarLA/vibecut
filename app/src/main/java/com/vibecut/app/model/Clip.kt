package com.vibecut.app.model

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.MediaItem
import java.util.concurrent.atomic.AtomicLong

/**
 * Клип на основной дорожке: кусок исходного видео [startMs, endMs).
 * Один и тот же файл может лежать на дорожке несколько раз (после разреза или дублирования).
 */
data class Clip(
    val id: Long = nextId(),
    val uri: Uri,
    val sourceMs: Long,
    val startMs: Long = 0L,
    val endMs: Long = sourceMs,
    /** Кривая скорости; null — обычная скорость 1×. */
    val speed: SpeedCurve? = null,
    /** Ключевые кадры положения/масштаба/поворота; время — от начала клипа в готовом видео. */
    val keyframes: List<Keyframe> = emptyList(),
    /** Тряска; null — без тряски. */
    val shake: Shake? = null,
    /** Эффекты клипа (свечение, смаз движения…); порядок применения задаёт FxType. */
    val effects: List<ClipEffect> = emptyList(),
    /** Переход на стыке со СЛЕДУЮЩИМ клипом; null — простая склейка. */
    val transitionOut: Transition? = null,
    /** Шумоподавление голоса (RNNoise). */
    val denoise: Boolean = false,
) {
    /** Есть ли у клипа что-то, что двигает кадр. */
    val hasMotion: Boolean get() = keyframes.isNotEmpty() || (shake != null && !shake.isOff)

    /**
     * Итоговое положение кадра в момент [outOffsetMs] от начала клипа.
     * Тряска считается по времени проекта, чтобы попадать в биты музыки.
     */
    fun transformAt(outOffsetMs: Long, clipStartInProjectMs: Long, beatsMs: List<Long>): Transform {
        val k = Keyframes.at(keyframes, outOffsetMs)
        val s = shake?.takeUnless { it.isOff } ?: return k
        return k + s.offsetAt(clipStartInProjectMs + outOffsetMs, beatsMs)
    }

    /** Длина исходного куска (без учёта скорости). */
    val sourceLengthMs: Long get() = endMs - startMs

    // Таблица перевода времени считается один раз на клип.
    private val table: DoubleArray? by lazy { speed?.outputTable(sourceLengthMs) }

    /** Длина клипа в готовом видео — с учётом кривой скорости. */
    val lengthMs: Long get() = table?.last()?.toLong()?.coerceAtLeast(1L) ?: sourceLengthMs

    /** Смещение в исходнике (от startMs) → смещение в результате. */
    fun outOffsetAt(srcOffsetMs: Long): Long {
        val t = table ?: return srcOffsetMs
        val f = (srcOffsetMs.toDouble() / sourceLengthMs * SpeedCurve.STEPS).coerceIn(0.0, SpeedCurve.STEPS.toDouble())
        val i = f.toInt().coerceAtMost(SpeedCurve.STEPS - 1)
        return (t[i] + (t[i + 1] - t[i]) * (f - i)).toLong()
    }

    /** Смещение в результате → смещение в исходнике (от startMs). */
    fun srcOffsetAt(outOffsetMs: Long): Long {
        val t = table ?: return outOffsetMs
        val target = outOffsetMs.toDouble().coerceIn(0.0, t.last())
        var lo = 0
        var hi = SpeedCurve.STEPS
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (t[mid] <= target) lo = mid else hi = mid
        }
        val seg = t[hi] - t[lo]
        val frac = if (seg > 0) (target - t[lo]) / seg else 0.0
        return ((lo + frac) / SpeedCurve.STEPS * sourceLengthMs).toLong()
    }

    /** Скорость в момент исходника (смещение от startMs). */
    fun speedAtSrc(srcOffsetMs: Long): Float =
        speed?.speedAt(srcOffsetMs.toFloat() / sourceLengthMs) ?: 1f

    fun toMediaItem(): MediaItem = MediaItem.Builder()
        .setUri(uri)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs)
                .setEndPositionMs(endMs)
                .build()
        )
        .build()

    companion object {
        /** Самый короткий допустимый кусок после обрезки или разреза. */
        const val MIN_MS = 300L

        private val counter = AtomicLong(1)
        fun nextId(): Long = counter.getAndIncrement()

        /** Читает длительность файла. Вызывать не на главном потоке. */
        /**
         * Клип из файла. Фрагментированный MP4 (загрузчики с YouTube) сначала пересобирается в обычный
         * (Remux) — иначе ни длительности, ни перемотки, ни экспорта куска из середины.
         */
        fun load(context: Context, uri: Uri, onPrepare: (Float) -> Unit = {}): Clip? {
            val src = com.vibecut.app.util.Remux.seekableUri(context, uri, onPrepare)
            val r = MediaMetadataRetriever()
            val ms = try {
                r.setDataSource(context, src)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } catch (e: Exception) {
                com.vibecut.app.util.Diagnostics.log("Клип", "Видео не открылось", e)
                null
            } finally {
                runCatching { r.release() }
            }
            if (ms == null || ms <= 0) {
                com.vibecut.app.util.Diagnostics.log("Клип", "Не удалось узнать длительность видео")
                return null
            }
            return Clip(uri = src, sourceMs = ms)
        }
    }
}

/** Операции над дорожкой. Все возвращают новый список, исходный не меняется. */
object Track {
    /** Начало каждого клипа на общей шкале проекта. */
    fun starts(clips: List<Clip>): List<Long> = clips.runningFold(0L) { acc, c -> acc + c.lengthMs }

    fun total(clips: List<Clip>): Long = clips.sumOf { it.lengthMs }

    /** Индекс клипа под позицией проекта. */
    fun indexAt(clips: List<Clip>, posMs: Long): Int {
        val s = starts(clips)
        for (i in clips.indices) if (posMs < s[i + 1]) return i
        return clips.lastIndex
    }

    /** Разрезает клип под позицией. null — если плейхед слишком близко к краю клипа. */
    fun split(clips: List<Clip>, posMs: Long): List<Clip>? {
        if (clips.isEmpty()) return null
        val i = indexAt(clips, posMs)
        val c = clips[i]
        val cut = c.startMs + c.srcOffsetAt(posMs - starts(clips)[i])
        if (cut - c.startMs < Clip.MIN_MS || c.endMs - cut < Clip.MIN_MS) return null
        // Кривая скорости делится вместе с клипом.
        val u = (cut - c.startMs).toFloat() / c.sourceLengthMs
        // Ключевые кадры тоже делятся по точке разреза (в выходном времени клипа).
        val outCut = posMs - starts(clips)[i]
        val a = c.copy(
            endMs = cut, speed = c.speed?.sub(0f, u), keyframes = Keyframes.slice(c.keyframes, 0, outCut),
            effects = Fx.slice(c.effects, 0, outCut),
            // Новый стык внутри клипа — простая склейка; переход клипа остаётся на его конце.
            transitionOut = null
        )
        val b = c.copy(
            id = Clip.nextId(), startMs = cut, speed = c.speed?.sub(u, 1f),
            keyframes = Keyframes.slice(c.keyframes, outCut, c.lengthMs),
            effects = Fx.slice(c.effects, outCut, c.lengthMs)
        )
        return clips.toMutableList().apply { set(i, a); add(i + 1, b) }
    }

    fun trim(clips: List<Clip>, index: Int, startMs: Long, endMs: Long): List<Clip> {
        val c = clips[index]
        val s = startMs.coerceIn(0L, c.sourceMs - Clip.MIN_MS)
        val e = endMs.coerceIn(s + Clip.MIN_MS, c.sourceMs)
        // Ключи привязаны к началу клипа: сдвигаем их на столько, на сколько сдвинулось начало,
        // чтобы движение осталось на тех же кадрах видео. Кадры, ушедшие за края, отрезаем.
        val moved = c.copy(startMs = s, endMs = e)
        val shift = c.lengthMs * (c.startMs - s) / c.sourceLengthMs.coerceAtLeast(1L)
        val keys = if (c.keyframes.isEmpty() || shift == 0L) c.keyframes
        else Keyframes.shift(c.keyframes, shift).filter { it.timeMs in 0..moved.lengthMs }
        val fx = Fx.shift(c.effects, shift, moved.lengthMs)
        return clips.toMutableList().apply { set(index, moved.copy(keyframes = keys, effects = fx)) }
    }

    /**
     * Режет дорожку на каждом [every]-м бите. Биты слишком близко к краю клипа пропускаются.
     * Возвращает новую дорожку и сколько разрезов получилось.
     */
    fun splitAtBeats(clips: List<Clip>, beatsProjectMs: List<Long>, every: Int): Pair<List<Clip>, Int> {
        var cur = clips
        var cuts = 0
        beatsProjectMs.filterIndexed { i, _ -> i % every == 0 }.forEach { t ->
            split(cur, t)?.let { cur = it; cuts++ }
        }
        return cur to cuts
    }

    fun duplicate(clips: List<Clip>, index: Int): List<Clip> =
        clips.toMutableList().apply { add(index + 1, clips[index].copy(id = Clip.nextId())) }

    fun delete(clips: List<Clip>, index: Int): List<Clip> =
        clips.toMutableList().apply { removeAt(index) }
}
