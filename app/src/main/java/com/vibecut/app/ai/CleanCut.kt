package com.vibecut.app.ai

import android.content.Context
import com.vibecut.app.audio.Subtitles
import com.vibecut.app.model.Clip
import kotlinx.coroutines.CancellationException
import kotlin.math.max
import kotlin.math.min

/**
 * «Чистый монтаж»: из клипов с речью вырезаются паузы и заминки («э-э», «м-м»).
 * Паузы — по громкости звука (тот же порог речи, что у «Лучших моментов»), заминки — по словам Whisper.
 * Клип со своей кривой скоростью или ключами движения не режется: при разрезе их время поехало бы.
 */
object CleanCut {
    /** Заминки, которые Whisper пишет словами. «Ну», «вот», «типа» не трогаем — бывают по смыслу. */
    val FILLERS = setOf("м", "мм", "ммм", "м-м", "м-м-м", "э", "ээ", "эээ", "э-э", "э-э-э", "эм", "а-а", "хм", "мгм", "uh", "um", "umm", "erm", "hmm")

    /** Поля вокруг вырезанной заминки: чтобы не съесть начало соседнего слова. */
    private const val FILLER_PAD_MS = 40L

    fun isFiller(word: String): Boolean =
        word.lowercase().trim().trimStart('-', '—', '–').trimEnd('.', ',', '!', '?', '…', ';', ':') in FILLERS

    class Result(
        val clips: List<Clip>,
        /** Вырезанные куски в СТАРОМ проектном времени, по возрастанию, без пересечений. */
        val removed: List<LongRange>,
        val pauses: Int,
        val fillers: Int,
        /** Клипы, которые пропущены (скорость или ключи). */
        val skipped: Int,
    ) {
        val removedMs: Long get() = removed.sumOf { it.last + 1 - it.first }
    }

    /**
     * Чистая часть (её проверяет тест): какие куски клипа [startMs, endMs) оставить, если вырезать
     * [cuts] (исходное время). Куски короче [Clip.MIN_MS] выбрасываются, соседние вырезы склеиваются.
     */
    fun keepAfterCuts(startMs: Long, endMs: Long, cuts: List<LongRange>): List<LongRange> {
        val merged = ArrayList<LongRange>()
        for (c in cuts.map { max(it.first, startMs)..min(it.last, endMs - 1) }.filter { !it.isEmpty() }.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && c.first <= last.last + 1) merged[merged.size - 1] = last.first..max(last.last, c.last)
            else merged.add(c)
        }
        val keep = ArrayList<LongRange>()
        var pos = startMs
        for (c in merged) {
            if (c.first > pos) keep.add(pos until c.first)
            pos = c.last + 1
        }
        if (pos < endMs) keep.add(pos until endMs)
        return keep.filter { it.last + 1 - it.first >= Clip.MIN_MS }
    }

    /** Старое проектное время → новое; null — момент вырезан. [removed] — из [Result.removed]. */
    fun mapTime(t: Long, removed: List<LongRange>): Long? {
        var shift = 0L
        for (r in removed) {
            if (t < r.first) break
            if (t <= r.last) return null
            shift += r.last + 1 - r.first
        }
        return t - shift
    }

    /** Старый отрезок [s, e) → новый; null — вырезан целиком. Начало внутри выреза сдвигается к концу выреза. */
    fun mapRange(s: Long, e: Long, removed: List<LongRange>): LongRange? {
        val ns = mapTime(s, removed) ?: removed.firstOrNull { s in it }?.let { mapTime(it.last + 1, removed) } ?: return null
        val ne = mapTime(e - 1, removed)?.plus(1) ?: removed.firstOrNull { (e - 1) in it }?.let { mapTime(it.first - 1, removed)?.plus(1) } ?: return null
        return if (ne > ns) ns until ne else null
    }

    /**
     * Анализ и разрез. Прогресс 0..1. lang — язык речи для поиска заминок (Whisper).
     * Без звука или без речи клип остаётся как есть.
     */
    suspend fun run(
        context: Context, clips: List<Clip>, pauses: Boolean, fillers: Boolean, lang: Subtitles.Lang,
        onProgress: (Float) -> Unit,
    ): Result {
        val out = ArrayList<Clip>()
        val removed = ArrayList<LongRange>()
        var nPauses = 0
        var nFillers = 0
        var skipped = 0
        var projectStart = 0L
        clips.forEachIndexed { i, c ->
            val base = i.toFloat() / clips.size
            val span = 1f / clips.size
            if (c.speed != null || c.keyframes.isNotEmpty()) {
                skipped++
                out.add(c); projectStart += c.lengthMs; return@forEachIndexed
            }
            val cuts = ArrayList<LongRange>()
            if (pauses) {
                val env = try {
                    Highlights.decodeEnvelope(context, c.uri, c.startMs, c.endMs) { p -> onProgress(base + span * 0.3f * p) }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                if (env != null && env.rms.size > 10) {
                    val len = c.endMs - c.startMs
                    val keep = Highlights.keepRanges(env.rms, env.stepMs, 0L, len)
                    // Паузы — промежутки между оставленными кусками.
                    var pos = 0L
                    for (k in keep) {
                        if (k.first > pos) { cuts.add((c.startMs + pos) until (c.startMs + k.first)); nPauses++ }
                        pos = k.last + 1
                    }
                    if (pos < len) { cuts.add((c.startMs + pos) until c.endMs); nPauses++ }
                }
            }
            if (fillers) {
                val lines = try {
                    Subtitles.recognize(context, listOf(c), { p -> onProgress(base + span * (0.3f + 0.7f * p)) }, language = lang)
                } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
                // Время слов здесь — от начала клипа (клип один, без скорости): исходное = startMs + t.
                for (w in lines.flatMap { it.words }) if (isFiller(w.text)) {
                    cuts.add((c.startMs + w.startMs - FILLER_PAD_MS) until (c.startMs + w.endMs + FILLER_PAD_MS))
                    nFillers++
                }
            }
            val keep = keepAfterCuts(c.startMs, c.endMs, cuts)
            if (keep.isEmpty()) {
                // Всё оказалось тишиной — клип не трогаем, вдруг это нарочно (музыкальная вставка).
                out.add(c); projectStart += c.lengthMs; return@forEachIndexed
            }
            var pos = c.startMs
            for (k in keep) {
                if (k.first > pos) removed.add((projectStart + pos - c.startMs) until (projectStart + k.first - c.startMs))
                pos = k.last + 1
            }
            if (pos < c.endMs) removed.add((projectStart + pos - c.startMs) until (projectStart + c.endMs - c.startMs))
            keep.forEachIndexed { j, k ->
                out.add(c.copy(
                    id = if (j == 0) c.id else Clip.nextId(),
                    startMs = k.first, endMs = k.last + 1,
                    // Переход на стыке со следующим клипом — только у последнего куска.
                    transitionOut = if (j == keep.size - 1) c.transitionOut else null,
                ))
            }
            projectStart += c.lengthMs
            onProgress(base + span)
        }
        return Result(out, removed, nPauses, nFillers, skipped)
    }
}
