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
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteOrder
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/**
 * Автосубтитры: распознавание речи на телефоне (Vosk), без серверов.
 * Интернет нужен только один раз — скачать языковую модель.
 */
object Subtitles {
    private const val MODEL_NAME = "vosk-model-small-ru-0.22"
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
    private const val RATE = 16_000

    // Правила разбиения слов на строки.
    private const val MAX_WORDS = 6
    private const val MAX_LINE_MS = 2500L
    private const val MAX_GAP_MS = 600L
    private const val MIN_LINE_MS = 500L

    data class SubLine(val startMs: Long, val endMs: Long, val text: String)

    private class Word(val startMs: Long, val endMs: Long, val text: String)

    private fun modelDir(context: Context) = File(context.filesDir, "vosk/$MODEL_NAME")

    /** Модель считается готовой, если распаковано главное содержимое. */
    fun isModelReady(context: Context): Boolean = File(modelDir(context), "am/final.mdl").isFile

    /** Скачивает и распаковывает модель. Ошибки — исключением с понятным текстом. */
    suspend fun downloadModel(context: Context, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "vosk").apply { mkdirs() }
        val part = File(root, "$MODEL_NAME.zip.part")
        val tmp = File(root, "$MODEL_NAME.tmp")
        try {
            try {
                val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = true
                if (conn.responseCode != 200) error("Сервер ответил кодом ${conn.responseCode}")
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            // Скачивание — 90% пути, остальное — распаковка.
                            if (total > 0) onProgress(0.9f * (done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            } catch (e: java.io.IOException) {
                throw IllegalStateException("Не удалось скачать модель. Проверьте интернет и повторите", e)
            }

            tmp.deleteRecursively()
            tmp.mkdirs()
            try {
                ZipInputStream(part.inputStream().buffered()).use { zip ->
                    val buf = ByteArray(64 * 1024)
                    var entry = zip.nextEntry
                    var n = 0
                    while (entry != null) {
                        coroutineContext.ensureActive()
                        val target = File(tmp, entry.name)
                        // Защита от выхода за пределы папки.
                        if (!target.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) {
                            error("Повреждённый архив модели")
                        }
                        if (entry.isDirectory) target.mkdirs() else {
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { out ->
                                while (true) {
                                    val r = zip.read(buf)
                                    if (r < 0) break
                                    out.write(buf, 0, r)
                                }
                            }
                        }
                        if (++n % 20 == 0) onProgress(0.9f + 0.1f * (n / 400f).coerceAtMost(1f))
                        entry = zip.nextEntry
                    }
                }
            } catch (e: java.io.IOException) {
                throw IllegalStateException("Не удалось распаковать модель. Повторите скачивание", e)
            }

            val unpacked = File(tmp, MODEL_NAME)
            if (!File(unpacked, "am/final.mdl").isFile) error("Архив модели неполный. Повторите скачивание")
            val dest = modelDir(context)
            dest.deleteRecursively()
            if (!unpacked.renameTo(dest)) error("Не удалось сохранить модель на телефон")
            onProgress(1f)
        } finally {
            part.delete()
            tmp.deleteRecursively()
        }
    }

    /**
     * Распознаёт речь клипов в порядке таймлайна и возвращает строки субтитров со временем проекта.
     * Звук клипа читается по исходному времени, в проектное оно переводится через outOffsetAt (кривая скорости).
     */
    suspend fun recognize(context: Context, clips: List<Clip>, onProgress: (Float) -> Unit): List<SubLine> =
        withContext(Dispatchers.IO) {
            if (!isModelReady(context)) error("Языковая модель не скачана")
            val starts = Track.starts(clips)
            val words = ArrayList<Word>()
            val model = try {
                Model(modelDir(context).absolutePath)
            } catch (e: Exception) {
                throw IllegalStateException("Не удалось загрузить языковую модель. Скачайте её заново", e)
            }
            try {
                clips.forEachIndexed { i, clip ->
                    coroutineContext.ensureActive()
                    val base = i.toFloat() / clips.size
                    val span = 1f / clips.size
                    recognizeClip(context, model, clip, starts[i], words) { p -> onProgress(base + span * p) }
                }
            } finally {
                model.close()
            }
            onProgress(1f)
            group(words)
        }

    /** Один клип: декодируем звук куска, приводим к 16 кГц моно и кормим Vosk. */
    private suspend fun recognizeClip(
        context: Context,
        model: Model,
        clip: Clip,
        clipStartMs: Long,
        out: MutableList<Word>,
        onProgress: (Float) -> Unit,
    ) {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, clip.uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return // у клипа нет звука — пропускаем
            ex.selectTrack(track)
            ex.seekTo(clip.startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val inFmt = ex.getTrackFormat(track)
            var sampleRate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            val codec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
            val rec = Recognizer(model, RATE.toFloat())
            try {
                rec.setWords(true)
                codec.configure(inFmt, null, null, 0)
                codec.start()

                val chunk = ShortArray(RATE / 5) // ~0.2 с
                var chunkN = 0
                // Поток начинается с ближайшего ключевого кадра до startMs: сдвиг потока относительно куска.
                var baseMs = 0L
                var baseSet = false
                // Состояние линейного ресемплера.
                var pos = 0.0
                var prev = 0f
                var step = sampleRate.toDouble() / RATE

                // Время в потоке Vosk (с) → смещение в исходнике → проектное время.
                fun add(json: String) {
                    val arr = JSONObject(json).optJSONArray("result") ?: return
                    for (k in 0 until arr.length()) {
                        val w = arr.getJSONObject(k)
                        val text = w.optString("word").trim()
                        if (text.isEmpty()) continue
                        val s = ((w.getDouble("start") * 1000).toLong() + baseMs).coerceAtLeast(0L)
                        val e = ((w.getDouble("end") * 1000).toLong() + baseMs).coerceAtLeast(0L)
                        // Слова за пределами обрезанного куска отбрасываем.
                        if (s >= clip.sourceLengthMs) continue
                        out.add(Word(clipStartMs + clip.outOffsetAt(s), clipStartMs + clip.outOffsetAt(e.coerceAtMost(clip.sourceLengthMs)), text))
                    }
                }

                fun flush(len: Int) {
                    if (len <= 0) return
                    if (rec.acceptWaveForm(chunk, len)) add(rec.result)
                }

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
                            val buf = codec.getInputBuffer(inIdx)!!
                            val n = ex.readSampleData(buf, 0)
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
                                baseSet = true
                            }
                            val ob = codec.getOutputBuffer(outIdx)!!
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            val pcm = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                            val frames = pcm.remaining() / channels
                            // Сводим каналы в моно.
                            val mono = FloatArray(frames)
                            for (f in 0 until frames) {
                                var s = 0
                                for (c in 0 until channels) s += pcm.get()
                                mono[f] = s.toFloat() / channels
                            }
                            // Линейная интерполяция до 16 кГц; pos — позиция в этом буфере, -1 — прошлый сэмпл.
                            while (pos < frames - 1) {
                                val idx = Math.floor(pos).toInt()
                                val a = if (idx < 0) prev else mono[idx]
                                val b = mono[idx + 1]
                                val v = a + (b - a) * (pos - idx).toFloat()
                                chunk[chunkN++] = v.toInt().coerceIn(-32768, 32767).toShort()
                                if (chunkN == chunk.size) {
                                    flush(chunkN); chunkN = 0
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
                flush(chunkN)
                add(rec.finalResult)
            } finally {
                rec.close()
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
            lines.add(SubLine(s, e, cur.joinToString(" ") { it.text }))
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

    /** Субтитры → текстовые слои внизу кадра. */
    fun toTextLayers(lines: List<SubLine>, nextId: () -> Long): List<TextLayer> =
        lines.filter { it.text.isNotBlank() }.map {
            TextLayer(id = nextId(), text = it.text, startMs = it.startMs, endMs = it.endMs, y = 0.32f, size = 0.9f)
        }
}
