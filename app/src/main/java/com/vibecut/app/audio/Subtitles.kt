package com.vibecut.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.vibecut.app.model.Clip
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/** Мост к нативной библиотеке vcwhisper (whisper.cpp). */
object WhisperNative {
    fun interface Progress { fun onProgress(percent: Int) }

    init { System.loadLibrary("vcwhisper") }

    /** Загружает модель; 0 — не удалось. */
    external fun init(modelPath: String): Long

    /**
     * Плоский массив по 5 строк на слово: startMs, endMs, noSpeechProb, уверенность 0..1, text.
     * language — код языка («ru», «en»…) или «auto»; translate — перевести речь на английский.
     * null — ошибка распознавания.
     */
    external fun transcribe(
        ptr: Long, pcm: FloatArray, language: String, translate: Boolean, threads: Int, audioCtx: Int, cb: Progress?,
    ): Array<String>?

    /** Загруженный вариант вычислений под процессор (например libggml-cpu-android_armv8.2_2.so). */
    external fun backend(): String

    /** Только для замеров: принудительный вариант вычислений; вызывать до первого init. */
    external fun preferBackend(name: String)

    /**
     * Размер окна кодировщика для куска pcm: Whisper всегда считает 30 с (1500 позиций), даже если звука 10 с.
     * Для короткого куска берём долю с запасом — быстрее пропорционально длине. 0 — полное окно.
     */
    fun audioCtxFor(samples: Int, rate: Int = 16_000): Int {
        val sec = samples.toFloat() / rate
        if (sec >= 28f) return 0
        // +1 с запаса и кратно 64: на самом краю окна Whisper иначе теряет последние слова.
        val ctx = ((sec + 1f) / 30f * 1500f).toInt()
        return ((ctx + 63) / 64 * 64).coerceIn(256, 1500).let { if (it >= 1500) 0 else it }
    }

    external fun free(ptr: Long)
}

/** Модель Whisper, вшитая в приложение (assets/whisper/). */
enum class WhisperModel(val title: String, val file: String, val sizeMb: Int) {
    FAST("Быстрая", "ggml-base-q5_1.bin", 57),
    ACCURATE("Точная", "ggml-small-q5_1.bin", 181),
}

/**
 * Автосубтитры: распознавание речи на телефоне (Whisper через whisper.cpp), без серверов и интернета.
 */
object Subtitles {
    private const val RATE = 16_000
    private const val CHUNK_MS = 30_000L
    private const val OVERLAP_MS = 1_000L
    private const val NO_SPEECH_MAX = 0.6f

    // Правила разбиения слов на строки.
    private const val MAX_WORDS = 6
    private const val MAX_LINE_MS = 2500L
    private const val MAX_GAP_MS = 600L
    private const val MIN_LINE_MS = 500L

    /** Слово со временем проекта и уверенностью распознавания 0..1. */
    data class SubWord(val startMs: Long, val endMs: Long, val text: String, val p: Float = 1f)

    /** Строка субтитров; words — её слова по порядку (тексты через пробел дают text). Пусто — слова неизвестны. */
    data class SubLine(val startMs: Long, val endMs: Long, val text: String, val words: List<SubWord> = emptyList())

    private class Word(val startMs: Long, val endMs: Long, val text: String, val p: Float = 1f)

    /** Язык речи: Whisper знает ~100 языков; «Авто» — определяет сам. */
    enum class Lang(val code: String, val title: String) {
        AUTO("auto", "Авто"), RU("ru", "Русский"), EN("en", "English"), UK("uk", "Українська"),
        KK("kk", "Қазақша"), UZ("uz", "Oʻzbek"), DE("de", "Deutsch"), ES("es", "Español"), TR("tr", "Türkçe"),
    }

    private fun localFile(context: Context, model: WhisperModel) = File(File(context.filesDir, "whisper"), model.file)

    /** Модель вшита в APK: готова, если asset на месте. */
    fun isModelReady(context: Context, model: WhisperModel = WhisperModel.FAST): Boolean =
        try { context.assets.open("whisper/${model.file}").close(); true } catch (_: Exception) { false }

    /** Whisper нужен реальный путь: один раз копируем asset в filesDir. */
    private suspend fun prepareModel(context: Context, model: WhisperModel, onProgress: (Float) -> Unit): File {
        val dest = localFile(context, model)
        val total = try {
            context.assets.openFd("whisper/${model.file}").use { it.length }
        } catch (_: Exception) { -1L }
        if (dest.isFile && dest.length() > 0 && (total <= 0 || dest.length() == total)) return dest
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        try {
            context.assets.open("whisper/${model.file}").use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            dest.delete()
            if (!part.renameTo(dest)) error("Не удалось подготовить модель")
        } catch (e: java.io.IOException) {
            throw IllegalStateException("Не удалось подготовить модель: нет места на телефоне?", e)
        } finally {
            part.delete()
        }
        return dest
    }

    /**
     * Распознаёт речь клипов в порядке таймлайна и возвращает строки субтитров со временем проекта.
     * Звук клипа читается по исходному времени, в проектное оно переводится через outOffsetAt (кривая скорости).
     */
    suspend fun recognize(
        context: Context,
        clips: List<Clip>,
        onProgress: (Float) -> Unit,
        model: WhisperModel = WhisperModel.FAST,
        language: Lang = Lang.RU,
        /** Перевести речь на английский (Whisper умеет только в английский). */
        translate: Boolean = false,
    ): List<SubLine> = withContext(Dispatchers.IO) {
        if (!isModelReady(context, model)) error("Языковая модель не найдена в приложении")
        val file = prepareModel(context, model) { onProgress(0.05f * it) }
        val starts = Track.starts(clips)
        val words = ArrayList<Word>()
        val ptr = WhisperNative.init(file.absolutePath)
        if (ptr == 0L) {
            file.delete() // возможно, файл повреждён: в следующий раз скопируем заново
            throw IllegalStateException("Не удалось загрузить языковую модель")
        }
        try {
            val threads = minOf(4, Runtime.getRuntime().availableProcessors()).coerceAtLeast(1)
            clips.forEachIndexed { i, clip ->
                coroutineContext.ensureActive()
                val base = 0.05f + 0.95f * i / clips.size
                val span = 0.95f / clips.size
                val pcm = decodeClip(context, clip) { p -> onProgress(base + span * 0.15f * p) }
                    ?: return@forEachIndexed
                transcribeClip(ptr, pcm, threads, clip, starts[i], words, language.code, translate) { p ->
                    onProgress(base + span * (0.15f + 0.85f * p))
                }
            }
        } finally {
            WhisperNative.free(ptr)
        }
        onProgress(1f)
        group(cleanWords(words))
    }

    /** Окна по 30 с с перекрытием 1 с; слово берём из окна, которому принадлежит его начало (границы — середина перекрытия). */
    private suspend fun transcribeClip(
        ptr: Long, pcm: FloatArray, threads: Int, clip: Clip, clipStartMs: Long,
        out: MutableList<Word>, lang: String, translate: Boolean, onProgress: (Float) -> Unit,
    ) {
        val totalMs = pcm.size * 1000L / RATE
        val step = CHUNK_MS - OVERLAP_MS
        var chunkStart = 0L
        while (chunkStart < totalMs) {
            coroutineContext.ensureActive()
            val from = (chunkStart * RATE / 1000).toInt()
            val to = minOf(pcm.size, ((chunkStart + CHUNK_MS) * RATE / 1000).toInt())
            val last = chunkStart + CHUNK_MS >= totalMs
            // Слишком короткий хвост (< 1 с) Whisper не любит, он уже покрыт перекрытием.
            if (to - from >= RATE) {
                val ownFrom = if (chunkStart == 0L) 0L else chunkStart + OVERLAP_MS / 2
                val ownTo = if (last) Long.MAX_VALUE else chunkStart + step + OVERLAP_MS / 2
                val res = WhisperNative.transcribe(ptr, pcm.copyOfRange(from, to), lang, translate, threads, WhisperNative.audioCtxFor(to - from), null)
                    ?: throw IllegalStateException("Ошибка распознавания речи")
                var k = 0
                while (k + 4 < res.size) {
                    val s = res[k].toLong() + chunkStart
                    val e = res[k + 1].toLong() + chunkStart
                    val ns = res[k + 2].toFloatOrNull() ?: 0f
                    val conf = res[k + 3].toFloatOrNull() ?: 1f
                    val text = res[k + 4].trim()
                    k += 5
                    if (text.isEmpty() || ns > NO_SPEECH_MAX) continue
                    if (s < ownFrom || s >= ownTo) continue
                    // Слова за пределами обрезанного куска отбрасываем.
                    if (s < 0 || s >= clip.sourceLengthMs) continue
                    out.add(
                        Word(
                            clipStartMs + clip.outOffsetAt(s),
                            clipStartMs + clip.outOffsetAt(e.coerceIn(s, clip.sourceLengthMs)),
                            text, conf,
                        )
                    )
                }
            }
            if (last) break
            chunkStart += step
            onProgress((chunkStart.toFloat() / totalMs).coerceIn(0f, 1f))
        }
    }

    private val ARTEFACT_PHRASES = listOf(
        "субтитры сделал", "субтитры создавал", "субтитры подготов", "редактор субтитров",
        "продолжение следует", "спасибо за просмотр", "подписывайтесь на канал", "dimatorzok",
    )

    private fun key(w: Word) = w.text.lowercase().filter { it.isLetterOrDigit() }

    /** Убираем скобочные пометки ([музыка], (смех)), одинокую пунктуацию, зацикливания и известные галлюцинации. */
    private fun cleanWords(words: List<Word>): List<Word> {
        val res = ArrayList<Word>()
        var inBracket = false
        for (w in words.sortedBy { it.startMs }) {
            val t = w.text
            if (inBracket) {
                if (t.endsWith("]") || t.endsWith(")") || t.endsWith("*") || t.endsWith("♪")) inBracket = false
                continue
            }
            if (t.startsWith("[") || t.startsWith("(") || t.startsWith("*") || t.startsWith("♪")) {
                val closed = t.length > 1 && (t.endsWith("]") || t.endsWith(")") || t.endsWith("*") || t.endsWith("♪"))
                if (!closed) inBracket = true
                continue
            }
            if (t.none { it.isLetterOrDigit() }) {
                // Пунктуация приклеивается к предыдущему слову.
                res.lastOrNull()?.let { p -> res[res.size - 1] = Word(p.startMs, p.endMs, p.text + t, p.p) }
                continue
            }
            res.add(Word(w.startMs, w.endMs, t, w.p))
        }
        // Одно слово ≥ 3 раз подряд — зацикливание Whisper на тишине; короткий повтор («да да») оставляем.
        val out = ArrayList<Word>()
        var i = 0
        while (i < res.size) {
            var j = i
            val k = key(res[i])
            while (j < res.size && key(res[j]) == k) j++
            if (j - i < 3) for (x in i until j) out.add(res[x])
            i = j
        }
        // Известные фразы-галлюцинации: убираем до конца предложения.
        val dead = BooleanArray(out.size)
        for (x in out.indices) {
            val win = out.subList(x, minOf(out.size, x + 4)).joinToString(" ") { it.text.lowercase() }
            if (ARTEFACT_PHRASES.any { win.startsWith(it) }) {
                for (y in x until out.size) {
                    dead[y] = true
                    if (out[y].text.endsWith(".")) break
                }
            }
        }
        return out.filterIndexed { idx, _ -> !dead[idx] }
    }

    /** Один клип → моно float 16 кГц (кусок от startMs до endMs). Null — у клипа нет звука. */
    private suspend fun decodeClip(context: Context, clip: Clip, onProgress: (Float) -> Unit): FloatArray? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, clip.uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            ex.seekTo(clip.startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val inFmt = ex.getTrackFormat(track)
            var sampleRate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            val codec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(inFmt, null, null, 0)
                codec.start()

                var buf = FloatArray(RATE * 30)
                var count = 0
                // Время клипа = время потока + baseMs: поток начинается с ключевого кадра до startMs.
                // Сэмплы потока до startMs отбрасываем, чтобы индекс буфера = время клипа.
                var baseMs = 0L
                var baseSet = false
                var skip = 0L // сколько 16к-сэмплов в начале потока лежит до начала клипа
                var emitted = 0L
                // Состояние линейного ресемплера.
                var pos = 0.0
                var prev = 0f
                var step = sampleRate.toDouble() / RATE

                val info = MediaCodec.BufferInfo()
                val endUs = clip.endMs * 1000
                val lenUs = (clip.sourceLengthMs * 1000).coerceAtLeast(1L)
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    coroutineContext.ensureActive()
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val ib = codec.getInputBuffer(inIdx)!!
                            val n = ex.readSampleData(ib, 0)
                            val t = ex.sampleTime
                            if (n < 0 || t > endUs) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, n, t, 0)
                                onProgress(((t - clip.startMs * 1000).toFloat() / lenUs).coerceIn(0f, 1f))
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
                            step = sampleRate.toDouble() / RATE
                        }
                        outIdx >= 0 -> {
                            if (!baseSet && info.size > 0) {
                                baseMs = info.presentationTimeUs / 1000 - clip.startMs
                                skip = if (baseMs < 0) -baseMs * RATE / 1000 else 0L
                                baseSet = true
                            }
                            val ob = codec.getOutputBuffer(outIdx)!!
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            val pcm = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                            val frames = pcm.remaining() / channels
                            // Сводим каналы в моно, диапазон -1..1.
                            val mono = FloatArray(frames)
                            for (f in 0 until frames) {
                                var s = 0
                                for (c in 0 until channels) s += pcm.get()
                                mono[f] = s.toFloat() / channels / 32768f
                            }
                            // Линейная интерполяция до 16 кГц; pos — позиция в этом буфере, -1 — прошлый сэмпл.
                            while (pos < frames - 1) {
                                val idx = Math.floor(pos).toInt()
                                val a = if (idx < 0) prev else mono[idx]
                                val b = mono[idx + 1]
                                val v = a + (b - a) * (pos - idx).toFloat()
                                if (emitted++ >= skip) {
                                    if (count == buf.size) buf = buf.copyOf(buf.size * 2)
                                    buf[count++] = v
                                }
                                pos += step
                            }
                            if (frames > 0) {
                                pos -= frames
                                prev = mono[frames - 1]
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
                // Если поток начался позже startMs, заполняем начало тишиной, чтобы время не поехало.
                val lead = if (baseMs > 0) (baseMs * RATE / 1000).toInt() else 0
                return if (count == 0) null else FloatArray(lead + count).also { System.arraycopy(buf, 0, it, lead, count) }
            } finally {
                try { codec.stop() } catch (_: Exception) {}
                codec.release()
            }
        } finally {
            ex.release()
        }
    }

    /** Слова → строки: разрыв на паузе > 0,6 с, при 6 словах или строке длиннее ~2,5 с. */
    private fun group(words: List<Word>): List<SubLine> {
        val sorted = words.sortedBy { it.startMs }
        val lines = ArrayList<SubLine>()
        var cur = ArrayList<Word>()
        fun close() {
            if (cur.isEmpty()) return
            val s = cur.first().startMs
            val e = maxOf(cur.last().endMs, s + MIN_LINE_MS)
            lines.add(SubLine(s, e, cur.joinToString(" ") { it.text }, cur.map { SubWord(it.startMs, it.endMs, it.text, it.p) }))
            cur = ArrayList()
        }
        for (w in sorted) {
            if (cur.isNotEmpty()) {
                val gap = w.startMs - cur.last().endMs
                if (gap > MAX_GAP_MS || cur.size >= MAX_WORDS || w.endMs - cur.first().startMs > MAX_LINE_MS) close()
            }
            cur.add(w)
        }
        close()
        // Строка не должна заходить на следующую.
        return lines.mapIndexed { i, l ->
            val next = lines.getOrNull(i + 1)?.startMs
            if (next != null && l.endMs > next && next - l.startMs >= 300L) l.copy(endMs = next) else l
        }
    }

    /** Субтитры → текстовые слои в стиле шортсов (тот же вид, что у «Лучших моментов»), со временем каждого слова. */
    fun toTextLayers(lines: List<SubLine>, nextId: () -> Long): List<TextLayer> =
        lines.filter { it.text.isNotBlank() }.map { l ->
            val base = com.vibecut.app.model.TextLayers.subtitle(nextId(), l.text.trim(), l.startMs, l.endMs)
            if (l.words.isEmpty() || l.words.joinToString(" ") { it.text }.trim() != l.text.trim()) base
            else base.copy(
                wordTimes = l.words.map { it.startMs },
                unsure = l.words.indices.filter { l.words[it].p < UNSURE_P },
            )
        }

    /** Ниже этой уверенности слово показываем в редакторе как сомнительное (проверьте его). */
    const val UNSURE_P = 0.45f
}
