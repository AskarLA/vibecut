package com.vibecut.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.vibecut.app.model.Beat
import java.nio.ByteOrder
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Разбор трека на телефоне, без сети:
 *  - огибающая громкости для рисования волны;
 *  - темп (BPM) и сетка битов.
 *
 * Как ищем биты: режем звук на окна по ~11,6 мс, считаем, насколько резко выросла
 * громкость в каждом окне (это «удары»), затем автокорреляцией находим период
 * повторения ударов — это темп — и ставим сетку битов по самой сильной фазе.
 */
object BeatAnalyzer {

    class Result(
        val durationMs: Long,
        /** Громкость 0..1, по точке на каждые [ENVELOPE_STEP_MS]. */
        val envelope: FloatArray,
        val bpm: Float,
        /** Времена битов в миллисекундах от начала трека. */
        val beats: List<Beat>,
    ) {
        /** Только времена — для старых вызовов. */
        val beatsMs: List<Long> get() = beats.map { it.ms }
    }

    const val ENVELOPE_STEP_MS = 50L
    private const val HOP = 512

    fun analyze(context: Context, uri: Uri, onProgress: (Float) -> Unit = {}): Result {
        val ex = MediaExtractor()
        ex.setDataSource(context, uri, null)
        val track = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run { ex.release(); error("В файле нет звуковой дорожки") }
        ex.selectTrack(track)
        val inFmt = ex.getTrackFormat(track)
        val durationUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else 0L
        var sampleRate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

        val codec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(inFmt, null, null, 0)
        codec.start()

        // Энергия по окнам HOP сэмплов (моно).
        val energies = ArrayList<Float>(1 shl 16)
        var acc = 0.0
        var accN = 0
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        try {
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, n, ex.sampleTime, 0)
                            if (durationUs > 0) onProgress((ex.sampleTime.toFloat() / durationUs).coerceIn(0f, 1f))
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
                        val out = codec.getOutputBuffer(outIdx)!!
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        val pcm = out.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val frames = pcm.remaining() / channels
                        for (i in 0 until frames) {
                            var s = 0
                            for (c in 0 until channels) s += pcm.get()
                            val v = s.toDouble() / channels / 32768.0
                            acc += v * v
                            if (++accN == HOP) {
                                energies.add((acc / HOP).toFloat())
                                acc = 0.0
                                accN = 0
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            codec.stop()
            codec.release()
            ex.release()
        }

        val hopMs = HOP * 1000.0 / sampleRate
        val durationMs = if (durationUs > 0) durationUs / 1000 else (energies.size * hopMs).toLong()
        onProgress(1f)
        val (bpm, beats) = beats(energies, hopMs, durationMs)
        return Result(durationMs, envelope(energies, hopMs), bpm, beats)
    }

    private fun envelope(e: List<Float>, hopMs: Double): FloatArray {
        if (e.isEmpty()) return FloatArray(0)
        val per = max(1, (ENVELOPE_STEP_MS / hopMs).roundToInt())
        val n = (e.size + per - 1) / per
        val out = FloatArray(n) { i ->
            var m = 0f
            for (j in i * per until minOf(e.size, (i + 1) * per)) m = max(m, e[j])
            sqrt(m)
        }
        val peak = out.maxOrNull()?.takeIf { it > 0f } ?: 1f
        for (i in out.indices) out[i] = (out[i] / peak).coerceIn(0f, 1f)
        return out
    }

    private fun beats(e: List<Float>, hopMs: Double, durationMs: Long): Pair<Float, List<Beat>> {
        if (e.size < 64) return 0f to emptyList()
        // 1) Сила удара: рост логарифмической громкости.
        val logE = FloatArray(e.size) { ln(1f + 1000f * e[it]) }
        val flux = FloatArray(e.size) { i -> if (i == 0) 0f else max(0f, logE[i] - logE[i - 1]) }
        // Убираем медленный фон: вычитаем скользящее среднее.
        val w = 8
        val onset = FloatArray(flux.size) { i ->
            var s = 0f
            var n = 0
            for (j in maxOf(0, i - w)..minOf(flux.size - 1, i + w)) { s += flux[j]; n++ }
            max(0f, flux[i] - s / n)
        }
        // 2) Темп: автокорреляция в диапазоне 70–180 BPM.
        val minLag = (60_000.0 / 180 / hopMs).roundToInt()
        val maxLag = (60_000.0 / 70 / hopMs).roundToInt()
        var bestLag = minLag
        var bestScore = -1.0
        for (lag in minLag..maxLag) {
            var s = 0.0
            for (i in lag until onset.size) s += onset[i] * onset[i - lag]
            // Лёгкий приоритет темпам около 120, чтобы не путать с удвоенным/половинным.
            val bpm = 60_000.0 / (lag * hopMs)
            val weight = 1.0 - 0.15 * kotlin.math.abs(ln(bpm / 120.0))
            s *= weight
            if (s > bestScore) { bestScore = s; bestLag = lag }
        }
        // 3) Фаза: сдвиг сетки, при котором на биты попадает больше всего ударов.
        var bestPhase = 0
        var bestSum = -1f
        for (p in 0 until bestLag) {
            var s = 0f
            var i = p
            while (i < onset.size) { s += onset[i]; i += bestLag }
            if (s > bestSum) { bestSum = s; bestPhase = p }
        }
        val periodMs = bestLag * hopMs
        val times = ArrayList<Double>()
        var t = bestPhase * hopMs
        while (t < durationMs) { times.add(t); t += periodMs }
        // Сила бита: самый сильный удар в окне ±2 окон вокруг него, нормируем по самому сильному.
        val raw = FloatArray(times.size) { k ->
            val c = (times[k] / hopMs).roundToInt()
            var m = 0f
            for (j in maxOf(0, c - 2)..minOf(onset.size - 1, c + 2)) m = max(m, onset[j])
            m
        }
        val peak = raw.maxOrNull()?.takeIf { it > 0f } ?: 1f
        val strength = FloatArray(raw.size) { (raw[it] / peak).coerceIn(0f, 1f) }
        // Сильная доля такта из 4: фаза 0..3 с наибольшей суммой силы.
        var bestBar = 0
        var barSum = -1f
        for (ph in 0 until 4) {
            var s = 0f
            var k = ph
            while (k < strength.size) { s += strength[k]; k += 4 }
            if (s > barSum) { barSum = s; bestBar = ph }
        }
        val list = times.mapIndexed { k, ms -> Beat(ms.toLong(), strength[k], k % 4 == bestBar) }
        return (60_000.0 / periodMs).toFloat() to list
    }
}
