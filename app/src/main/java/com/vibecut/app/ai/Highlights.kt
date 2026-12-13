package com.vibecut.app.ai

import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.vibecut.app.audio.Subtitles
import com.vibecut.app.audio.Subtitles.SubLine
import com.vibecut.app.model.Clip
import com.vibecut.app.model.AutoEmoji
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.Project
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.TextAnim
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers
import com.vibecut.app.model.Track
import com.vibecut.app.model.Transform
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class HighlightMode(val title: String) {
    PODCAST("Подкаст / интервью"), FILM("Фильм / экшен")
}

/** Найденный момент. Время — в исходном видео (мс). keepRanges — куски без пауз внутри [startMs, endMs). */
data class Highlight(
    val startMs: Long,
    val endMs: Long,
    val score: Float,
    val title: String,
    val reasons: List<String>,
    val keepRanges: List<LongRange>,
)

/**
 * Поиск лучших моментов длинного видео и сборка из них вертикальных шортов. Всё на телефоне.
 *
 * Оценка PODCAST (окна 0,6–1,25 длины ролика, границы по концам предложений; без расшифровки — по паузам):
 *  - вариативность громкости речи (коэффициент вариации энергии речевых кадров);
 *  - темп речи (слов в секунду);
 *  - «?» и «!» на 10 с;
 *  - сильные слова из списка (STRONG_STEMS) на 10 с;
 *  - всплески громкости без слов (смех, реакция);
 *  - общая громкость;
 *  - бонус «крючка», если окно начинается с вопроса, восклицания или сильного слова;
 *  - множитель за долю речи: окно, где много тишины, штрафуется.
 *  Окна не пересекаются: берём жадно по убыванию счёта.
 * Оценка FILM (окна 10–30 с): 0,45 движение (разница миниатюр) + 0,30 пики громкости + 0,25 плотность смен кадра.
 */
object Highlights {
    const val ENV_STEP_MS = 50L

    private const val MIN_PAUSE_MS = 700L   // пауза длиннее вырезается
    private const val PAUSE_PAD_MS = 100L   // сколько тишины оставляем у слов с каждой стороны
    private const val MAX_HOLE_MS = 4_000L  // дыра между предложениями внутри окна
    private const val THUMB_SIDE = 64
    private const val THUMB_STEP_MS = 500L
    private const val ACCENT_ZOOM = 0.05f
    private const val JUMP_ZOOM = 1.22f
    private const val ACCENT_UP_MS = 250L
    private const val ACCENT_DOWN_MS = 350L

    private val STRONG_STEMS = listOf(
        "невероятн", "никогда", "самое", "самый", "самая", "правда", "секрет", "смешн", "ужас", "шок",
        "кошмар", "потрясающ", "безумн", "честно", "внимание", "представь", "миллион", "лучш", "худш",
        "опасн", "главное", "всегда", "обман", "страшн", "круто", "офигенн", "вау", "ого",
    )

    /** Расшифровка по найденным моментам: нужна buildProject, чтобы не распознавать заново. Ключ — uri+диапазон. */
    private val transcripts = ConcurrentHashMap<String, List<SubLine>>()
    private fun tKey(uri: Uri, s: Long, e: Long) = "$uri|$s|$e"

    // ======================================================================================
    // Анализ
    // ======================================================================================

    /**
     * Анализ исходника. PODCAST: огибающая громкости (декодируем один раз), кандидаты по энергии,
     * Whisper только на топ-3×count окон, ранжирование по предложениям. FILM: громкость + миниатюры
     * раз в 500 мс (движение, смены кадра), без Whisper. Миниатюры для PODCAST не нужны — их нет.
     */
    suspend fun analyze(
        context: Context, uri: Uri, mode: HighlightMode, targetLenMs: Long, count: Int,
        /** «Что найти» словами: моменты, где об этом говорят, получают большой плюс. Пусто — без запроса. */
        query: String = "",
        lang: Subtitles.Lang = Subtitles.Lang.RU,
        /** «Умный выбор»: маленькая нейросеть на телефоне переоценивает кандидатов (если она скачана). */
        smart: Boolean = false,
        /** Облачный ИИ (Gemini): оценивает кандидатов и даёт им названия. Не вышло — дальше нейросеть на телефоне или правила. */
        cloud: Boolean = false,
        onProgress: (Float, String) -> Unit,
    ): List<Highlight> = withContext(Dispatchers.IO) {
        val clip = Clip.load(context, uri) ?: error("Не удалось открыть видео")
        val dur = clip.sourceMs
        onProgress(0f, "Слушаю звук…")
        val env = decodeEnvelope(context, uri, 0L, Long.MAX_VALUE) { onProgress(0.3f * it, "Слушаю звук…") }
        if (env == null && mode == HighlightMode.PODCAST) error("В файле нет звуковой дорожки")
        val rms = env?.rms ?: FloatArray((dur / ENV_STEP_MS).toInt().coerceAtLeast(1))

        if (mode == HighlightMode.FILM) {
            // Не больше ~3000 миниатюр: на очень длинных видео шаг растёт кратно 500 мс.
            val step = if (dur / THUMB_STEP_MS <= 3000) THUMB_STEP_MS else (dur / 3000 / THUMB_STEP_MS + 1) * THUMB_STEP_MS
            val scene = sceneProfile(context, uri, 0L, dur, step) { onProgress(0.3f + 0.65f * it, "Смотрю видео…") }
            onProgress(0.97f, "Ищу лучшие куски…")
            val res = rankFilm(rms, ENV_STEP_MS, scene.motion, scene.stepMs, scene.cuts, targetLenMs, count)
            onProgress(1f, "Готово")
            return@withContext res
        }

        // Кандидаты по энергии → Whisper только на них.
        onProgress(0.3f, "Расшифровываю речь…")
        val regionMs = (targetLenMs * 8 / 5).coerceIn(30_000L, 90_000L)
        val regions = if (dur <= regionMs * 6 / 5) listOf(0L until dur)
        // Кандидатов вдвое больше, чем нужно шортсов (было втрое): Whisper — самая долгая часть,
        // а лучшие по громкости и живости окна почти всегда попадают в первую половину списка.
        // С запросом — шире: нужное место может быть и не самым громким.
        else candidateRegions(rms, ENV_STEP_MS, regionMs, if (query.isBlank()) count * 2 else count * 4)
        val clips = regions.map { clip.copy(startMs = it.first, endMs = min(dur, it.last + 1)) }
        val lines = try {
            val starts = Track.starts(clips)
            val raw = Subtitles.recognize(context, clips, { onProgress(0.3f + 0.6f * it, "Расшифровываю речь…") }, language = lang)
            // Проектное время → исходное; у краёв регионов предложения обрезаны — отбрасываем.
            raw.mapNotNull { l ->
                val k = (clips.indices).lastOrNull { starts[it] <= l.startMs } ?: return@mapNotNull null
                val c = clips[k]
                val s = l.startMs - starts[k] + c.startMs
                val e = l.endMs - starts[k] + c.startMs
                val headCut = c.startMs > 0 && s < c.startMs + 3_000
                val tailCut = c.endMs < dur && e > c.endMs - 2_000
                val shift = c.startMs - starts[k]
                if (headCut || tailCut) null
                else SubLine(s, e, l.text, l.words.map { it.copy(startMs = it.startMs + shift, endMs = it.endMs + shift) })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList() // без модели — ранжируем по энергии и паузам
        }
        onProgress(0.92f, "Ищу лучшие куски…")
        val cloudRes = if (cloud && lines.isNotEmpty() && CloudAi.hasKey) {
            val cands = rankPodcast(rms, ENV_STEP_MS, lines, targetLenMs, count * 3, query)
            onProgress(0.93f, "Облачный ИИ читает расшифровку…")
            try {
                val texts = cands.map { h -> lines.filter { it.endMs > h.startMs && it.startMs < h.endMs }.joinToString(" ") { it.text } }
                val english = com.vibecut.app.ui.I18n.lang == com.vibecut.app.ui.I18n.Lang.EN
                val rates = CloudAi.rateMoments(texts, query, english)
                // Название от облака заменяет первую фразу: оно и станет именем проекта.
                val named = cands.mapIndexed { i, h -> rates[i]?.title?.takeIf { it.isNotBlank() }?.let { h.copy(title = it) } ?: h }
                rerank(named, rates.map { it?.score }, count).map { h ->
                    h.copy(reasons = h.reasons.map { r -> if (r.startsWith("Нейросеть: ")) "Облачный ИИ: " + r.removePrefix("Нейросеть: ") else r })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Нет сети или лимит — не обрываем поиск: дальше нейросеть на телефоне или правила.
                com.vibecut.app.util.Diagnostics.log("ИИ-нарезка", "облачный ИИ: ${e.message}", e)
                null
            }
        } else null
        val useLlm = cloudRes == null && smart && lines.isNotEmpty() && LocalLlm.isReady(context)
        val res = if (cloudRes != null) cloudRes
        else if (!useLlm) rankPodcast(rms, ENV_STEP_MS, lines, targetLenMs, count, query)
        else {
            // Кандидатов втрое больше; нейросеть оценивает каждого по его расшифровке.
            val cands = rankPodcast(rms, ENV_STEP_MS, lines, targetLenMs, count * 3, query)
            val rates = ArrayList<Float?>()
            try {
                LocalLlm.Model(context).use { m ->
                    cands.forEachIndexed { k, h ->
                        coroutineContext.ensureActive()
                        onProgress(0.92f + 0.07f * k / cands.size, "Нейросеть оценивает момент ${k + 1} из ${cands.size}…")
                        val text = lines.filter { it.endMs > h.startMs && it.startMs < h.endMs }.joinToString(" ") { it.text }
                        rates += if (text.isBlank()) null else m.rateMoment(text)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Нейросеть не поднялась (мало памяти и т. п.) — обычный выбор по правилам.
                com.vibecut.app.util.Diagnostics.log("ИИ-нарезка", "умный выбор: ${e.message}", e)
            }
            if (rates.size == cands.size) rerank(cands, rates, count) else cands.take(count)
        }
        for (h in res) {
            transcripts[tKey(uri, h.startMs, h.endMs)] = lines.filter { it.endMs > h.startMs && it.startMs < h.endMs }
        }
        onProgress(1f, "Готово")
        res
    }

    // ======================================================================================
    // Чистые функции оценки (без Android) — их проверяет HighlightsTest
    // ======================================================================================

    /**
     * Итог «умного выбора»: половина — оценка по правилам (нормированная среди кандидатов), половина — оценка
     * нейросети 1…9. Кандидат без оценки нейросети остаётся со своей оценкой по правилам. Берём count лучших.
     */
    fun rerank(cands: List<Highlight>, llm: List<Float?>, count: Int): List<Highlight> {
        if (cands.isEmpty()) return cands
        val lo = cands.minOf { it.score }
        val hi = cands.maxOf { it.score }
        val norm = { s: Float -> if (hi - lo < 1e-6f) 1f else (s - lo) / (hi - lo) }
        return cands.mapIndexed { i, h ->
            val r = llm.getOrNull(i)
            if (r == null) h to norm(h.score)
            else h.copy(reasons = (listOf("Нейросеть: ${Math.round(r)} из 9") + h.reasons).take(4)) to (0.5f * norm(h.score) + 0.5f * ((r - 1f) / 8f).coerceIn(0f, 1f))
        }.sortedByDescending { it.second }.take(count).map { (h, s) -> h.copy(score = s) }
    }

    /** Основы слов запроса (первые 5 букв слов от 3 букв): ловят падежи и формы — «деньги» найдёт «деньгах». */
    fun queryStems(query: String): List<String> =
        query.lowercase().split(' ', ',', '.', '!', '?', ';', ':').map { it.trim() }.filter { it.count(Char::isLetterOrDigit) >= 3 }
            .map { it.take(5) }.distinct()

    private fun matchCount(text: String, stems: List<String>): Int =
        text.lowercase().split(' ', ',', '.', '!', '?', ';', ':', '«', '»', '"').count { w -> w.length >= 3 && stems.any { w.startsWith(it) } }

    /** Порог речи: ниже — пауза. Относительный, чтобы работать и на тихих, и на громких записях. */
    fun speechThreshold(env: FloatArray): Float {
        val p95 = percentile(env, 0.95f)
        if (p95 <= 0f) return 1f
        return max(percentile(env, 0.10f) * 3f, p95 * 0.08f)
    }

    /**
     * Куски [startMs, endMs) без пауз: тишина дольше 0,7 с вырезается, у слов остаётся по 100 мс.
     * Пустой результат невозможен: если всё вырезалось, возвращается весь диапазон.
     */
    fun keepRanges(
        env: FloatArray, stepMs: Long, startMs: Long, endMs: Long, thr: Float = speechThreshold(env),
    ): List<LongRange> {
        val a = (startMs / stepMs).toInt().coerceIn(0, env.size)
        val b = ((endMs + stepMs - 1) / stepMs).toInt().coerceIn(a, env.size)
        val cuts = ArrayList<LongRange>()
        var i = a
        while (i < b) {
            if (env[i] >= thr) { i++; continue }
            var j = i
            while (j < b && env[j] < thr) j++
            if ((j - i) * stepMs > MIN_PAUSE_MS) {
                val from = if (i == a) startMs else i * stepMs + PAUSE_PAD_MS
                val to = if (j == b) endMs else j * stepMs - PAUSE_PAD_MS
                if (to > from) cuts.add(from until to)
            }
            i = j
        }
        val keeps = ArrayList<LongRange>()
        var pos = startMs
        for (c in cuts) {
            if (c.first > pos) keeps.add(pos until c.first)
            pos = c.last + 1
        }
        if (pos < endMs) keeps.add(pos until endMs)
        val res = keeps.filter { it.last + 1 - it.first >= Clip.MIN_MS }
        return res.ifEmpty { listOf(startMs until endMs) }
    }

    /** Регионы для Whisper: окна по [regionMs] с шагом 5 с, лучшие по «речь × громкость × живость», без пересечений. */
    fun candidateRegions(env: FloatArray, stepMs: Long, regionMs: Long, n: Int): List<LongRange> {
        val total = env.size * stepMs
        if (total <= regionMs) return listOf(0L until total)
        val thr = speechThreshold(env)
        val p95 = percentile(env, 0.95f).takeIf { it > 0f } ?: 1f
        val pre = Prefix(env, thr)
        val w = (regionMs / stepMs).toInt()
        val stride = (5_000L / stepMs).toInt()
        val scored = ArrayList<Pair<Float, Int>>()
        var s = 0
        while (s + w <= env.size) {
            val ratio = pre.count(s, s + w).toFloat() / w
            val mean = pre.mean(s, s + w) / p95
            val cv = pre.cv(s, s + w)
            scored.add((ratio * (0.6f * mean.coerceIn(0f, 1f) + 0.4f * cv.coerceIn(0f, 1f))) to s)
            s += stride
        }
        val chosen = ArrayList<Int>()
        for ((_, st) in scored.sortedByDescending { it.first }) {
            if (chosen.size >= n) break
            if (chosen.none { abs(it - st) < w }) chosen.add(st)
        }
        return chosen.sorted().map { (it * stepMs) until (it + w) * stepMs }
    }

    /** Предложение расшифровки (или речевой кусок между паузами, если расшифровки нет). */
    class Sentence(val startMs: Long, val endMs: Long, val text: String) {
        val words: Int get() = text.split(' ').count { it.isNotBlank() }
    }

    /** Строки Whisper → предложения: конец на «. ? ! …», на паузе > 0,7 с или после 8 строк. */
    fun sentences(lines: List<SubLine>): List<Sentence> {
        val res = ArrayList<Sentence>()
        var cur = ArrayList<SubLine>()
        fun close() {
            if (cur.isEmpty()) return
            res.add(Sentence(cur.first().startMs, cur.last().endMs, cur.joinToString(" ") { it.text.trim() }))
            cur = ArrayList()
        }
        val sorted = lines.sortedBy { it.startMs }
        for ((i, l) in sorted.withIndex()) {
            cur.add(l)
            val next = sorted.getOrNull(i + 1)
            val t = l.text.trimEnd()
            val endsSentence = t.endsWith(".") || t.endsWith("?") || t.endsWith("!") || t.endsWith("…")
            if (endsSentence || next == null || next.startMs - l.endMs > 700 || cur.size >= 8) close()
        }
        return res
    }

    private fun pseudoSentences(env: FloatArray, stepMs: Long, thr: Float): List<Sentence> {
        val res = ArrayList<Sentence>()
        var i = 0
        while (i < env.size) {
            if (env[i] < thr) { i++; continue }
            var j = i
            var quiet = 0
            var lastLoud = i
            while (j < env.size && quiet * stepMs < 400) {
                if (env[j] >= thr) { quiet = 0; lastLoud = j } else quiet++
                j++
            }
            if ((lastLoud - i + 1) * stepMs >= 500) res.add(Sentence(i * stepMs, (lastLoud + 1) * stepMs, ""))
            i = j
        }
        return res
    }

    private class Prefix(env: FloatArray, thr: Float) {
        private val cnt = IntArray(env.size + 1)
        private val sum = DoubleArray(env.size + 1)
        private val sq = DoubleArray(env.size + 1)
        init {
            for (i in env.indices) {
                val sp = env[i] >= thr
                cnt[i + 1] = cnt[i] + if (sp) 1 else 0
                sum[i + 1] = sum[i] + if (sp) env[i] else 0f
                sq[i + 1] = sq[i] + if (sp) env[i].toDouble() * env[i] else 0.0
            }
        }
        fun count(a: Int, b: Int) = cnt[b] - cnt[a]
        fun mean(a: Int, b: Int): Float {
            val n = count(a, b)
            return if (n == 0) 0f else ((sum[b] - sum[a]) / n).toFloat()
        }
        /** Коэффициент вариации энергии речевых кадров. */
        fun cv(a: Int, b: Int): Float {
            val n = count(a, b)
            if (n < 2) return 0f
            val m = (sum[b] - sum[a]) / n
            if (m <= 0.0) return 0f
            val v = ((sq[b] - sq[a]) / n - m * m).coerceAtLeast(0.0)
            return (sqrt(v) / m).toFloat()
        }
    }

    private fun strongCount(text: String): Int {
        val t = text.lowercase()
        return t.split(' ').count { w -> STRONG_STEMS.any { w.contains(it) } }
    }

    private fun clamp01(x: Float) = x.coerceIn(0f, 1f)

    /**
     * Лучшие окна подкаста. env — RMS по [stepMs] от начала видео, lines — расшифровка в исходном времени
     * (может быть пустой: тогда границы берутся по паузам, а текстовые признаки равны нулю).
     */
    fun rankPodcast(env: FloatArray, stepMs: Long, lines: List<SubLine>, targetLenMs: Long, count: Int, query: String = ""): List<Highlight> {
        val qStems = queryStems(query)
        if (env.isEmpty() || count <= 0) return emptyList()
        val total = env.size * stepMs
        val thr = speechThreshold(env)
        val p95 = percentile(env, 0.95f).takeIf { it > 0f } ?: 1f
        val loudThr = percentile(env, 0.90f)
        val pre = Prefix(env, thr)
        val sents = sentences(lines).ifEmpty { pseudoSentences(env, stepMs, thr) }
        if (sents.isEmpty()) return emptyList()

        // Всплески громкости вне слов (смех, реакция): серия громких кадров 0,25–4 с без текста.
        val bursts = ArrayList<LongRange>()
        if (lines.isNotEmpty()) {
            val covered = BooleanArray(env.size)
            for (l in lines) {
                val a = ((l.startMs - 250) / stepMs).toInt().coerceIn(0, env.size)
                val b = ((l.endMs + 250) / stepMs + 1).toInt().coerceIn(a, env.size)
                for (i in a until b) covered[i] = true
            }
            var i = 0
            while (i < env.size) {
                if (env[i] > loudThr && !covered[i]) {
                    var j = i
                    while (j < env.size && env[j] > loudThr && !covered[j]) j++
                    val len = (j - i) * stepMs
                    if (len in 250L..4000L) bursts.add((i * stepMs) until (j * stepMs))
                    i = j
                } else i++
            }
        }

        val lo = (targetLenMs * 3 / 5).coerceIn(10_000L, 90_000L)
        val hi = (targetLenMs * 5 / 4).coerceIn(lo + 5_000L, 100_000L)

        class Cand(val i: Int, val j: Int, val start: Long, val end: Long, val score: Float, val reasons: List<String>)
        val cands = ArrayList<Cand>()
        for (i in sents.indices) {
            var words = 0; var q = 0; var ex = 0; var strong = 0
            for (j in i until sents.size) {
                val s = sents[j]
                if (j > i && s.startMs - sents[j - 1].endMs > MAX_HOLE_MS) break
                val len = s.endMs - sents[i].startMs
                if (len > hi) break
                words += s.words
                q += s.text.count { it == '?' }
                ex += s.text.count { it == '!' }
                strong += strongCount(s.text)
                if (len < lo) continue

                val a = (sents[i].startMs / stepMs).toInt().coerceIn(0, env.size)
                val b = (s.endMs / stepMs + 1).toInt().coerceIn(a, env.size)
                if (b - a < 2) continue
                val sec = len / 1000f
                val speechSec = pre.count(a, b) * stepMs / 1000f
                val ratio = clamp01(speechSec * 1000f / len)
                val sVar = clamp01(pre.cv(a, b) / 1.0f)
                val wps = if (speechSec > 0) words / speechSec else 0f
                val sRate = if (words == 0) 0f else clamp01((wps - 1.5f) / 2f)
                val sPunct = clamp01((q + 0.8f * ex) / (sec / 10f) / 1.5f)
                val sStrong = clamp01(strong / (sec / 10f) / 2f)
                val nBursts = bursts.count { it.first >= sents[i].startMs && it.last < s.endMs }
                val sLaugh = clamp01(nBursts / 2f)
                val sLoud = clamp01(pre.mean(a, b) / p95)
                val first = sents[i].text
                val hook = first.contains('?') || first.contains('!') || strongCount(first) > 0
                val raw = 0.18f * sVar + 0.20f * sRate + 0.20f * sPunct + 0.18f * sStrong +
                    0.08f * sLaugh + 0.08f * sLoud + (if (hook) 0.18f else 0f)
                // Запрос важнее «живости»: окно с нужными словами почти всегда выше окна без них.
                // Важно и упоминание (хоть пара слов), и доля фраз по теме: момент целиком «про это» лучше задевшего краем.
                val win = sents.subList(i, j + 1)
                val qHits = if (qStems.isEmpty()) 0 else win.sumOf { matchCount(it.text, qStems) }
                val qFrac = if (qStems.isEmpty()) 0f else win.count { matchCount(it.text, qStems) > 0 }.toFloat() / win.size
                val sQuery = 0.4f * clamp01(qHits / 2f) + 0.6f * qFrac
                val score = ((raw * (0.5f + 0.5f * clamp01(ratio / 0.7f))) * (if (qStems.isEmpty()) 1f else 0.4f) + 0.6f * sQuery).coerceIn(0f, 1f)
                val reasons = ArrayList<String>()
                if (qHits > 0) reasons.add("По запросу")
                if (hook) reasons.add("Цепляющее начало")
                if (sPunct > 0.3f) reasons.add("Вопросы и восклицания")
                if (sStrong > 0.3f) reasons.add("Яркие слова")
                if (sRate > 0.6f) reasons.add("Быстрая речь")
                if (sVar > 0.6f) reasons.add("Эмоциональная подача")
                if (sLaugh > 0f) reasons.add("Смех / реакция")
                if (sLoud > 0.8f) reasons.add("Громко")
                cands.add(
                    Cand(i, j, (sents[i].startMs - 150).coerceAtLeast(0L), (s.endMs + 300).coerceAtMost(total), score, reasons.take(4))
                )
            }
        }
        val picked = ArrayList<Cand>()
        for (c in cands.sortedByDescending { it.score }) {
            if (picked.size >= count) break
            if (picked.none { it.start < c.end && c.start < it.end }) picked.add(c)
        }
        return picked.map { c ->
            val inside = sents.subList(c.i, c.j + 1)
            Highlight(c.start, c.end, c.score, titleOf(inside), c.reasons, keepRanges(env, stepMs, c.start, c.end, thr))
        }
    }

    /** Название: первое «сильное» предложение (вопрос, восклицание, яркое слово), иначе первое длинное; ≤ 60 символов. */
    private fun titleOf(inside: List<Sentence>): String {
        val pick = inside.firstOrNull { it.text.contains('?') || it.text.contains('!') || strongCount(it.text) > 0 }
            ?: inside.firstOrNull { it.words >= 4 } ?: inside.first()
        val t = pick.text.trim()
        if (t.isEmpty()) return "Момент"
        if (t.length <= 60) return t
        val cut = t.substring(0, 59).substringBeforeLast(' ', t.substring(0, 59))
        return cut.trimEnd(',', '.', ' ') + "…"
    }

    /**
     * Лучшие окна для фильма. motion — разница соседних миниатюр с шагом [motionStepMs], cuts — времена смен кадра.
     * Окно: 0,45 движение (нормировано по p95) + 0,30 громкость (p95 в окне / p95 всего) + 0,25 смены кадра (до 2 на 10 с).
     */
    fun rankFilm(
        env: FloatArray, envStepMs: Long, motion: FloatArray, motionStepMs: Long, cuts: List<Long>,
        targetLenMs: Long, count: Int,
    ): List<Highlight> {
        val total = max(env.size * envStepMs, motion.size * motionStepMs)
        val len = targetLenMs.coerceIn(10_000L, 30_000L).coerceAtMost(total)
        if (total <= 0 || count <= 0) return emptyList()
        val mp95 = percentile(motion, 0.95f).takeIf { it > 0f } ?: 1f
        val ep95 = percentile(env, 0.95f).takeIf { it > 0f } ?: 1f
        val stride = 1_000L
        class W(val s: Long, val score: Float, val reasons: List<String>)
        val ws = ArrayList<W>()
        var s = 0L
        while (s + len <= total) {
            val e = s + len
            val ma = (s / motionStepMs).toInt().coerceIn(0, motion.size)
            val mb = (e / motionStepMs).toInt().coerceIn(ma, motion.size)
            val mot = if (mb > ma) clamp01(motion.slice(ma until mb).average().toFloat() / mp95 * 0.6f) else 0f
            val ea = (s / envStepMs).toInt().coerceIn(0, env.size)
            val eb = (e / envStepMs).toInt().coerceIn(ea, env.size)
            val loud = if (eb > ea) clamp01(percentile(env.copyOfRange(ea, eb), 0.95f) / ep95) else 0f
            val nCuts = cuts.count { it in s until e }
            val cutD = clamp01(nCuts / (len / 10_000f) / 2f)
            val score = 0.45f * mot + 0.30f * loud + 0.25f * cutD
            val r = ArrayList<String>()
            if (mot > 0.5f) r.add("Много движения")
            if (loud > 0.8f) r.add("Громкие моменты")
            if (cutD > 0.4f) r.add("Частые смены кадра")
            ws.add(W(s, score, r))
            s += stride
        }
        val picked = ArrayList<W>()
        for (w in ws.sortedByDescending { it.score }) {
            if (picked.size >= count) break
            if (picked.none { abs(it.s - w.s) < len }) picked.add(w)
        }
        return picked.map {
            val sec = it.s / 1000
            Highlight(
                it.s, it.s + len, it.score, "Момент %d:%02d".format(sec / 60, sec % 60), it.reasons,
                listOf(it.s until it.s + len),
            )
        }
    }

    private fun percentile(a: FloatArray, p: Float): Float {
        if (a.isEmpty()) return 0f
        val s = a.copyOf().also { it.sort() }
        return s[((s.size - 1) * p).toInt().coerceIn(0, s.size - 1)]
    }

    // ======================================================================================
    // Сборка проекта
    // ======================================================================================

    /**
     * Шорт из момента: куски keepRanges подряд, кадрирование 9:16 (по говорящему через Tracking, иначе по центру),
     * для PODCAST — субтитры по словам; для FILM — переходы на сменах кадра.
     * [zoom] — наезды на акцентах и (для PODCAST) скачки общий ↔ крупный план. По умолчанию выключены:
     * спокойная камера «как оператор» нравится больше, но динамичным эдитам наезды нужны.
     */
    suspend fun buildProject(
        context: Context, uri: Uri, h: Highlight, mode: HighlightMode, store: ProjectStore, zoom: Boolean = false,
    ): Project = withContext(Dispatchers.IO) {
        val src = Clip.load(context, uri) ?: error("Не удалось открыть видео")
        val aspect = videoAspect(context, uri)
        val fill = fillScale(aspect)
        val keeps = h.keepRanges
            .map { it.first.coerceIn(0L, src.sourceMs) until it.last.plus(1).coerceIn(0L, src.sourceMs) }
            .filter { it.last + 1 - it.first >= Clip.MIN_MS }
            .ifEmpty { listOf(h.startMs.coerceAtLeast(0L) until h.endMs.coerceAtMost(src.sourceMs)) }
        val pre = keeps.runningFold(0L) { acc, r -> acc + (r.last + 1 - r.first) }

        // Куски дорожки. Для FILM каждый кусок режется по сменам кадра (потом на них будут переходы).
        var pieces: List<LongRange> = keeps
        if (mode == HighlightMode.FILM) {
            val scene = try {
                sceneProfile(context, uri, h.startMs, min(h.endMs, src.sourceMs), THUMB_STEP_MS) {}
            } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            val cuts = scene?.cuts.orEmpty()
            pieces = keeps.flatMap { r ->
                val inner = cuts.filter { it - r.first >= 1500 && r.last + 1 - it >= 1500 }
                var prev = r.first
                val out = ArrayList<LongRange>()
                var last = Long.MIN_VALUE
                for (c in inner) {
                    if (last != Long.MIN_VALUE && c - last < 1500) continue
                    out.add(prev until c); prev = c; last = c
                }
                out.add(prev until r.last + 1)
                out
            }
        }
        var clips = pieces.map { src.copy(id = Clip.nextId(), startMs = it.first, endMs = it.last + 1) }

        // Автокадрирование по говорящему: один анализ на весь момент.
        val trackClip = src.copy(id = Clip.nextId(), startMs = h.startMs.coerceAtLeast(0L), endMs = min(h.endMs, src.sourceMs))
        val track = try {
            Tracking.analyze(context, trackClip) { _ -> }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { emptyList() }

        // Транскрипт (PODCAST).
        val lines: List<SubLine> = if (mode == HighlightMode.PODCAST) loadLines(context, uri, src, h) else emptyList()

        // Наезды (по желанию): акценты — сильные слова и пики громкости; скачки плана — на новой мысли (PODCAST).
        fun toProject(t: Long): Long? {
            val k = keeps.indexOfFirst { t >= it.first && t <= it.last }
            return if (k < 0) null else pre[k] + (t - keeps[k].first)
        }
        val accentsProject = if (zoom) accentTimes(context, uri, h, lines).mapNotNull { toProject(it) } else emptyList()
        val jumps = if (zoom && mode == HighlightMode.PODCAST) jumpTimes(lines, pre.dropLast(1), ::toProject) else emptyList()

        // Ключи на каждом куске: кадрирование по лицу (масштаб постоянный) + наезды, если включены.
        val starts = Track.starts(clips)
        clips = clips.mapIndexed { i, c ->
            val base = try {
                if (track.isEmpty()) emptyList() else Tracking.autoReframe(c, track, aspect)
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { emptyList() }
            if (!zoom) {
                c.copy(keyframes = base.ifEmpty { listOf(Keyframe(0, Transform(0f, 0f, fill, 0f), Easing.LINEAR)) })
            } else {
                val local = accentsProject.map { it - starts[i] }.filter { it in 0 until c.lengthMs }
                val withAcc = withAccents(base, fill, c.lengthMs, local)
                val startLevel = jumps.count { it <= starts[i] } % 2
                c.copy(keyframes = withJumps(withAcc, c.lengthMs, jumps.map { it - starts[i] }, startLevel))
            }
        }

        // Переходы на сменах кадра (FILM): между кусками одного куска keepRanges.
        if (mode == HighlightMode.FILM) {
            val types = listOf(TransitionType.WHIP_LEFT, TransitionType.PUNCH_IN, TransitionType.WHIP_RIGHT, TransitionType.FLASH)
            var n = 0
            clips = clips.mapIndexed { i, c ->
                val next = clips.getOrNull(i + 1)
                if (next != null && pieces[i].last + 1 == pieces[i + 1].first && c.lengthMs >= 800 && next.lengthMs >= 800)
                    c.copy(transitionOut = Transition(types[n++ % types.size], 250L))
                else c
            }
        }

        val total = Track.total(clips)
        val texts = if (mode == HighlightMode.PODCAST) AutoEmoji.apply(subtitleLayers(lines, keeps, pre, total), on = true) else emptyList()

        val created = store.create("Шорт: " + h.title.take(40), clips)
        val project = created.copy(texts = texts)
        store.save(project, grabThumb(context, uri, h.startMs + 500))
        project
    }

    /** Строки момента: из кэша analyze или заново через Whisper (без модели — пусто). */
    private suspend fun loadLines(context: Context, uri: Uri, src: Clip, h: Highlight): List<SubLine> {
        transcripts[tKey(uri, h.startMs, h.endMs)]?.let { return it }
        return try {
            val c = src.copy(id = Clip.nextId(), startMs = h.startMs.coerceAtLeast(0L), endMs = min(h.endMs, src.sourceMs))
            Subtitles.recognize(context, listOf(c), {}).map { l ->
                SubLine(l.startMs + c.startMs, l.endMs + c.startMs, l.text, l.words.map { it.copy(startMs = it.startMs + c.startMs, endMs = it.endMs + c.startMs) })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Моменты акцентов (исходное время): сильные слова и пики громкости, не чаще раза в 1,5 с. */
    private suspend fun accentTimes(context: Context, uri: Uri, h: Highlight, lines: List<SubLine>): List<Long> {
        val times = ArrayList<Long>()
        for (l in lines) for (w in wordTimes(l)) {
            if (w.text.contains('!') || w.text.contains('?') || strongCount(w.text) > 0) times.add(w.startMs)
        }
        val env = try {
            decodeEnvelope(context, uri, h.startMs, h.endMs) {}
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (env != null && env.rms.size > 10) {
            val thr = percentile(env.rms, 0.9f)
            for (i in 1 until env.rms.size - 1) {
                val v = env.rms[i]
                if (v > thr && v >= env.rms[i - 1] && v > env.rms[i + 1]) times.add(h.startMs + i * env.stepMs)
            }
        }
        val res = ArrayList<Long>()
        for (t in times.sorted()) if (res.isEmpty() || t - res.last() >= 1500) res.add(t)
        return res
    }

    /**
     * Наезды для клипа в редакторе: пики громкости его собственного звука (не чаще раза в 1,5 с)
     * поверх текущих ключей клипа. Время пиков переводится из времени исходника во время клипа — с учётом кривой скорости.
     * Пустой список акцентов — null (наезжать не на что).
     */
    suspend fun clipAccentKeys(context: Context, clip: Clip): List<Keyframe>? {
        val env = decodeEnvelope(context, clip.uri, clip.startMs, clip.endMs) {} ?: return null
        if (env.rms.size <= 10) return null
        val thr = percentile(env.rms, 0.9f)
        val peaks = ArrayList<Long>()
        for (i in 1 until env.rms.size - 1) {
            val v = env.rms[i]
            if (v > thr && v >= env.rms[i - 1] && v > env.rms[i + 1]) {
                val t = clip.outOffsetAt(i * env.stepMs)
                if (t in 0 until clip.lengthMs && (peaks.isEmpty() || t - peaks.last() >= 1500)) peaks.add(t)
            }
        }
        if (peaks.isEmpty()) return null
        return withAccents(clip.keyframes, 1f, clip.lengthMs, peaks)
    }

    /**
     * Добавляет к ключам кадрирования наезд +8 % (вверх 250 мс, назад 350 мс) на каждом акценте.
     * Ключи пересэмплируются в точках исходных ключей и акцентов, интерполяция линейная.
     */
    fun withAccents(base: List<Keyframe>, fill: Float, lengthMs: Long, accentsMs: List<Long>): List<Keyframe> {
        val fallback = Transform(scale = fill)
        fun baseAt(t: Long) = if (base.isEmpty()) fallback else Keyframes.at(base, t)
        if (accentsMs.isEmpty()) {
            return base.ifEmpty { listOf(Keyframe(0, fallback, Easing.LINEAR), Keyframe(lengthMs, fallback, Easing.LINEAR)) }
        }
        fun pulse(t: Long): Float {
            var m = 0f
            for (a in accentsMs) {
                val d = t - a
                val p = when {
                    d < 0 -> 0f
                    d <= ACCENT_UP_MS -> d.toFloat() / ACCENT_UP_MS
                    d <= ACCENT_UP_MS + ACCENT_DOWN_MS -> 1f - (d - ACCENT_UP_MS).toFloat() / ACCENT_DOWN_MS
                    else -> 0f
                }
                m = max(m, p)
            }
            return m
        }
        val times = sortedSetOf(0L, lengthMs)
        base.forEach { if (it.timeMs in 0..lengthMs) times.add(it.timeMs) }
        for (a in accentsMs) {
            times.add(a)
            times.add((a + ACCENT_UP_MS).coerceAtMost(lengthMs))
            times.add((a + ACCENT_UP_MS + ACCENT_DOWN_MS).coerceAtMost(lengthMs))
        }
        return times.map { t ->
            val b = baseAt(t)
            Keyframe(t, b.copy(scale = b.scale * (1f + ACCENT_ZOOM * pulse(t))), Easing.LINEAR)
        }
    }

    private class WordT(val startMs: Long, val endMs: Long, val text: String, val p: Float = 1f)

    /** Слова строки: настоящее время от Whisper, а если его нет — пропорционально длине слов. */
    private fun wordTimes(l: SubLine): List<WordT> {
        if (l.words.isNotEmpty()) return l.words.map { WordT(it.startMs, it.endMs, it.text, it.p) }
        val ws = l.text.split(' ').filter { it.isNotBlank() }
        if (ws.isEmpty()) return emptyList()
        val weights = ws.map { it.count { c -> c.isLetterOrDigit() }.coerceAtLeast(1) + 1 }
        val sum = weights.sum().toFloat()
        var acc = 0
        return ws.mapIndexed { i, w ->
            val s = l.startMs + ((l.endMs - l.startMs) * acc / sum).toLong()
            acc += weights[i]
            val e = l.startMs + ((l.endMs - l.startMs) * acc / sum).toLong()
            WordT(s, e, w)
        }
    }

    /** Междометия и заминки, которые Whisper пишет словами: в субтитрах они только мешают. */
    private val FILLERS = CleanCut.FILLERS + setOf("угу")

    /** Служебные слова: их не выделяем цветом, даже если они длинные. */
    private val STOP = setOf(
        "это", "этот", "эта", "эти", "того", "тому", "потому", "поэтому", "который", "которая", "которые", "когда",
        "тоже", "также", "очень", "просто", "чтобы", "если", "может", "были", "было", "будет", "есть", "всего",
        "вообще", "сейчас", "теперь", "только", "можно", "нужно", "какой", "какая", "какие", "такой", "такая",
        "такие", "своей", "своих", "свой", "кстати", "значит", "короче", "типа", "потом", "здесь", "там", "тогда",
    )

    private fun letters(s: String) = s.count { it.isLetterOrDigit() }

    /** Слово без тире диалога и кавычек; null — заминка или пустое. */
    private fun cleanWord(w: String): String? {
        val t = w.trim().trimStart('-', '—', '–', '"', '«', '(', '[').trimEnd('"', '»', ')', ']')
        if (letters(t) == 0) return null
        val core = t.lowercase().trimEnd('.', ',', '!', '?', ';', ':', '…')
        return if (core in FILLERS) null else t
    }

    /**
     * Субтитры как в шортсах с подкастов: фразы по 2–4 слова, белый жирный текст с тенью под лицом,
     * главное слово фразы — лаймовым. Размер у всех фраз одинаковый: длинная фраза переносится на 2 строки,
     * а не мельчает. Фраза рвётся на знаках препинания и паузах — читается так же, как звучит.
     */
    private fun subtitleLayers(lines: List<SubLine>, keeps: List<LongRange>, pre: List<Long>, total: Long): List<TextLayer> {
        class W(val s: Long, val e: Long, val text: String, val p: Float)
        val words = lines.flatMap { wordTimes(it) }.mapNotNull { w -> cleanWord(w.text)?.let { W(w.startMs, w.endMs, it, w.p) } }

        // Фразы: до 4 слов и ~20 букв; рвём после точки, запятой, вопроса и на паузе дольше 350 мс.
        val phrases = ArrayList<List<W>>()
        var cur = ArrayList<W>()
        for ((i, w) in words.withIndex()) {
            cur.add(w)
            val next = words.getOrNull(i + 1)
            val chars = cur.sumOf { it.text.length } + cur.size - 1
            val punct = w.text.last() in ".,!?;:…"
            val pause = next != null && next.s - w.e > 350
            if (next == null || cur.size >= 4 || chars >= 20 || punct || pause) { phrases.add(cur); cur = ArrayList() }
        }
        // Одиночное короткое слово («и», «да») не мигает отдельно — приклеиваем к следующей фразе.
        val merged = ArrayList<List<W>>()
        var carry: List<W> = emptyList()
        for (ph in phrases) {
            val all = carry + ph
            if (all.size == 1 && letters(all[0].text) < 3) { carry = all; continue }
            merged.add(all); carry = emptyList()
        }
        if (carry.isNotEmpty()) merged.add(carry)

        class Placed(val s: Long, val e: Long, val text: String, val accent: IntRange?, val times: List<Long>, val unsure: List<Int>)
        val placed = ArrayList<Placed>()
        for (ph in merged) {
            val mid = (ph.first().s + ph.last().e) / 2
            val k = keeps.indexOfFirst { mid >= it.first && mid <= it.last }
            if (k < 0) continue
            val s = pre[k] + (max(ph.first().s, keeps[k].first) - keeps[k].first)
            val e = pre[k] + (min(ph.last().e, keeps[k].last + 1) - keeps[k].first)
            val parts = ph.map { it.text.trimEnd('.', ',', ';', ':', '…') }
            val text = parts.joinToString(" ")
            // Главное слово: сильное, с ! или ?, иначе самое длинное не служебное (от 6 букв).
            val best = parts.withIndex().maxByOrNull { (_, t) ->
                val low = t.lowercase().trimEnd('!', '?')
                when {
                    low in STOP -> -1
                    strongCount(t) > 0 -> 100 + letters(t)
                    t.endsWith('!') || t.endsWith('?') -> 50 + letters(t)
                    else -> letters(t)
                }
            }
            val accent = best?.let { (idx, t) ->
                val low = t.lowercase().trimEnd('!', '?')
                val strong = strongCount(t) > 0 || t.endsWith('!') || t.endsWith('?')
                if (low in STOP || (!strong && letters(t) < 6)) null
                else {
                    val from = parts.take(idx).sumOf { it.length + 1 }
                    from until from + t.length
                }
            }
            // Время каждого слова в готовом ролике — для караоке; слова, в которых Whisper не уверен, — для редактора.
            val times = ph.map { w -> pre[k] + (w.s.coerceIn(keeps[k].first, keeps[k].last) - keeps[k].first) }
            val unsure = ph.indices.filter { ph[it].p < Subtitles.UNSURE_P }
            placed.add(Placed(s, max(e, s + 250), text, accent, times, unsure))
        }
        placed.sortBy { it.s }
        return placed.mapIndexedNotNull { i, p ->
            // Фраза висит до начала следующей, но не дольше 400 мс после последнего слова.
            val nextStart = placed.getOrNull(i + 1)?.s ?: total
            val end = min(p.e + 400, nextStart).coerceAtMost(total)
            if (end - p.s < 120) return@mapIndexedNotNull null
            TextLayers.subtitle(TextLayers.nextId(), p.text, p.s, end, p.accent).copy(wordTimes = p.times, unsure = p.unsure)
        }
    }

    /**
     * Скачки кадра, как в шортсах с подкастов: на новой мысли план резко меняется — общий ↔ крупный.
     * Масштаб умножается на [JUMP_ZOOM] на каждом втором отрезке между скачками (ступенькой, без плавности).
     * x и y тоже умножаются, чтобы лицо, поставленное автокадром в центр, там и осталось; y чуть сдвигается
     * вниз — лицо обычно в верхней трети, и без сдвига крупный план срезал бы макушку.
     * [jumpsMs] — время скачков от начала клипа; [startLevel] — 1, если клип начинается крупным планом.
     */
    fun withJumps(keys: List<Keyframe>, lengthMs: Long, jumpsMs: List<Long>, startLevel: Int): List<Keyframe> {
        val js = jumpsMs.filter { it in 1 until lengthMs }.sorted()
        if (keys.isEmpty() || (js.isEmpty() && startLevel == 0)) return keys
        fun level(t: Long) = (startLevel + js.count { it <= t }) % 2
        val times = sortedSetOf<Long>()
        keys.forEach { times.add(it.timeMs) }
        for (j in js) { times.add(j - 1); times.add(j) }
        return times.filter { it in 0..lengthMs }.map { t ->
            val b = Keyframes.at(keys, t)
            if (level(t) == 0) Keyframe(t, b, Easing.LINEAR)
            else Keyframe(t, b.copy(x = b.x * JUMP_ZOOM, y = b.y * JUMP_ZOOM + (JUMP_ZOOM - 1f) * 0.15f, scale = b.scale * JUMP_ZOOM), Easing.LINEAR)
        }
    }

    /** Где менять план: новая фраза после точки, вопроса или паузы и склейки на вырезанных паузах; не чаще раза в 2,5 с. */
    private fun jumpTimes(lines: List<SubLine>, keepStartsProject: List<Long>, toProject: (Long) -> Long?): List<Long> {
        val cand = ArrayList<Long>()
        cand.addAll(keepStartsProject.drop(1))
        for ((i, l) in lines.withIndex()) {
            val prev = lines.getOrNull(i - 1) ?: continue
            val sentenceEnd = prev.text.trimEnd().lastOrNull() in setOf('.', '!', '?', '…')
            if (sentenceEnd || l.startMs - prev.endMs > 500) toProject(l.startMs)?.let { cand.add(it) }
        }
        val res = ArrayList<Long>()
        for (t in cand.sorted()) if (t >= 2500 && (res.isEmpty() || t - res.last() >= 2500)) res.add(t)
        return res
    }

    // ======================================================================================
    // Работа с медиа
    // ======================================================================================

    class Envelope(val stepMs: Long, val rms: FloatArray, val durationMs: Long)

    /**
     * Огибающая громкости (RMS по 50 мс) куска [fromMs, toMs). Декодируем в родной частоте дорожки:
     * для энергии ресемплинг до 16 кГц не нужен, а Whisper получает свой 16 кГц отдельно (Subtitles).
     * Null — нет звуковой дорожки.
     */
    suspend fun decodeEnvelope(
        context: Context, uri: Uri, fromMs: Long, toMs: Long, onProgress: (Float) -> Unit,
    ): Envelope? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            var sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (fromMs > 0) ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val endUs = if (toMs >= Long.MAX_VALUE / 2000) Long.MAX_VALUE else toMs * 1000
            val spanUs = (min(endUs, if (durUs > 0) durUs else Long.MAX_VALUE) - fromMs * 1000).coerceAtLeast(1L)

            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(fmt, null, null, 0)
                codec.start()
                var arr = FloatArray(1 shl 14)
                var n = 0
                var acc = 0.0
                var accN = 0
                var baseUs = -1L
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    currentCoroutineContext().ensureActive()
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val ib = codec.getInputBuffer(inIdx)!!
                            val sz = ex.readSampleData(ib, 0)
                            val t = ex.sampleTime
                            if (sz < 0 || t > endUs) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sz, t, 0)
                                onProgress(((t - fromMs * 1000).toFloat() / spanUs).coerceIn(0f, 1f))
                                ex.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        outIdx >= 0 -> {
                            if (baseUs < 0 && info.size > 0) baseUs = info.presentationTimeUs
                            val ob = codec.getOutputBuffer(outIdx)!!
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            val pcm = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                            val frames = pcm.remaining() / channels
                            val hop = (sampleRate * ENV_STEP_MS / 1000).toInt().coerceAtLeast(1)
                            for (f in 0 until frames) {
                                var s = 0
                                for (c in 0 until channels) s += pcm.get()
                                val v = s.toDouble() / channels / 32768.0
                                acc += v * v
                                if (++accN >= hop) {
                                    if (n == arr.size) arr = arr.copyOf(n * 2)
                                    arr[n++] = sqrt(acc / accN).toFloat()
                                    acc = 0.0
                                    accN = 0
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
                // Поток начинается с ближайшего синхрокадра до fromMs: лишнее начало отбрасываем.
                val skip = if (baseUs >= 0) ((fromMs * 1000 - baseUs) / (ENV_STEP_MS * 1000)).toInt().coerceAtLeast(0) else 0
                val want = if (toMs >= Long.MAX_VALUE / 2000) Int.MAX_VALUE else ((toMs - fromMs) / ENV_STEP_MS).toInt()
                val from = min(skip, n)
                val rms = arr.copyOfRange(from, min(n, from + want))
                val dur = if (durUs > 0 && fromMs == 0L) durUs / 1000 else rms.size * ENV_STEP_MS
                onProgress(1f)
                return Envelope(ENV_STEP_MS, rms, dur)
            } finally {
                try { codec.stop() } catch (_: Exception) {}
                codec.release()
            }
        } finally {
            ex.release()
        }
    }

    class Scene(val stepMs: Long, val motion: FloatArray, val cuts: List<Long>)

    /**
     * Движение и смены кадра по миниатюрам 64 px (OPTION_CLOSEST_SYNC — быстро, но кадры только ключевые).
     * motion[i] — разница кадров на отрезке [fromMs + i*step, +step); смена кадра — резкий скачок.
     */
    suspend fun sceneProfile(
        context: Context, uri: Uri, fromMs: Long, toMs: Long, stepMs: Long, onProgress: (Float) -> Unit,
    ): Scene {
        val n = ((toMs - fromMs) / stepMs).toInt().coerceAtLeast(1)
        val diffs = FloatArray(n)
        var prev: IntArray? = null
        val times = LongArray(n + 1) { i -> min(fromMs + i * stepMs, toMs - 1).coerceAtLeast(0L) }
        // Ключевые кадры одним декодером (VideoFrames.readSync) — во много раз быстрее, чем по кадру через retriever.
        VideoFrames.readSync(context, uri, times, THUMB_SIDE, THUMB_SIDE) { i, bmp ->
            val px = bmp?.let { grayPixels(it) }
            if (i > 0) diffs[i - 1] = diffOf(prev, px)
            if (px != null) prev = px
            if (i % 20 == 0) onProgress(i.toFloat() / n)
        }
        val mean = diffs.average().toFloat()
        val thr = max(0.22f, mean * 3f)
        val cuts = diffs.indices.filter { diffs[it] > thr }.map { fromMs + it * stepMs + stepMs / 2 }
        onProgress(1f)
        return Scene(stepMs, diffs, cuts)
    }

    /** Яркость пикселей миниатюры (0..255) — по ней сравниваются соседние кадры. */
    private fun grayPixels(bmp: Bitmap): IntArray {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return IntArray(px.size) { i ->
            val c = px[i]
            ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10
        }
    }


    private fun diffOf(a: IntArray?, b: IntArray?): Float {
        if (a == null || b == null || a.size != b.size) return 0f
        var s = 0L
        for (i in a.indices) s += abs(a[i] - b[i])
        return s.toFloat() / a.size / 255f
    }

    /** Ширина / высота с учётом поворота. */
    private fun videoAspect(context: Context, uri: Uri): Float {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: 0f
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: 0f
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (w <= 0f || h <= 0f) 16f / 9f else if (rot == 90 || rot == 270) h / w else w / h
        } catch (e: Exception) {
            16f / 9f
        } finally {
            r.release()
        }
    }

    /** Масштаб Transform, при котором исходник, вписанный в кадр 9:16, закрывает его целиком (16:9 → ≈ 3,16). */
    fun fillScale(aspect: Float): Float {
        val frame = 9f / 16f
        return max(aspect / frame, frame / aspect).coerceAtLeast(1f)
    }

    private fun grabThumb(context: Context, uri: Uri, ms: Long): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }
}
