package com.vibecut.app.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Комплексное БПФ по основанию 2, на месте. Размер — степень двойки. */
internal class Fft(val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private val rev = IntArray(n).also { r ->
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun forward(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) {
            val j = rev[i]
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            val tstep = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val wr = cosT[k * tstep]
                    val wi = -sinT[k * tstep]
                    val u = i + k
                    val v = u + half
                    val tr = re[v] * wr - im[v] * wi
                    val ti = re[v] * wi + im[v] * wr
                    re[v] = re[u] - tr; im[v] = im[u] - ti
                    re[u] += tr; im[u] += ti
                }
                i += len
            }
            len *= 2
        }
    }

    /** Обратное БПФ через сопряжение; результат (действительная часть) — в [re], с делением на n. */
    fun inverse(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) im[i] = -im[i]
        forward(re, im)
        val s = 1f / n
        for (i in 0 until n) re[i] *= s
    }
}

/**
 * Разделение трека на голос и музыку: Spleeter 2stems (Deezer, MIT) в ONNX, на телефоне.
 * Модель видит амплитуды STFT (окно 4096, шаг 1024, 1024 нижних частот, примерно до 11 кГц) кусками по 512 кадров.
 * Маска «голос» = v² / (v² + a²); музыка = исходный звук минус голос, поэтому выше 11 кГц она остаётся целой.
 */
object Stems {
    private const val RATE = 44_100
    private const val NFFT = 4096
    private const val HOP = 1024
    private const val BINS = 1024          // сколько частот понимает модель
    private const val FRAMES = 512         // кадров в одном куске модели
    private const val CHUNK = (FRAMES - 1) * HOP        // сэмплов на кусок (523264)
    private const val CONTEXT = 64 * HOP                // отбрасываемый край: артефакты на стыках не слышны
    private const val CORE = CHUNK - 2 * CONTEXT        // полезная середина куска
    private const val WIN_GAIN = 1.5f                   // сумма квадратов окна Ханна при шаге N/4

    const val VOCALS_ASSET = "stems/vocals.fp16.onnx"
    const val ACCOMP_ASSET = "stems/accompaniment.fp16.onnx"

    /** Модели вшиты в APK (assets/stems/). */
    fun isModelReady(context: Context): Boolean = try {
        context.assets.open(VOCALS_ASSET).close(); context.assets.open(ACCOMP_ASSET).close(); true
    } catch (_: Exception) { false }

    private fun dir(context: Context, uri: Uri): File {
        val size = try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
        } catch (_: Exception) { 0L }
        return File(context.cacheDir, "analysis/stems/${Integer.toHexString(uri.toString().hashCode())}_$size")
    }

    /** Готовые файлы (голос, музыка) из кэша или null. */
    fun cached(context: Context, uri: Uri): Pair<File, File>? {
        val d = dir(context, uri)
        val v = File(d, "vocals.wav")
        val a = File(d, "accompaniment.wav")
        return if (v.length() > 44 && a.length() > 44) v to a else null
    }

    /**
     * Разделяет звук [uri]. Возвращает WAV 44,1 кГц стерео: (голос, музыка).
     * Память ограничена: звук режется на куски по ~12 с, остальное лежит на диске.
     */
    suspend fun separate(context: Context, uri: Uri, onProgress: (Float) -> Unit): Pair<File, File> =
        withContext(Dispatchers.Default) {
            cached(context, uri)?.let { onProgress(1f); return@withContext it }
            if (!isModelReady(context)) error("Модель разделения звука не найдена в приложении")
            val d = dir(context, uri).apply { mkdirs() }
            val raw = File(d, "raw.pcm.part")
            val vPart = File(d, "vocals.wav.part")
            val aPart = File(d, "accompaniment.wav.part")
            try {
                val total = decodeToRaw(context, uri, raw) { onProgress(0.1f * it) }
                if (total <= 0L) error("В файле нет звука")
                runModels(context, raw, total, vPart, aPart) { onProgress(0.1f + 0.9f * it) }
                val v = File(d, "vocals.wav")
                val a = File(d, "accompaniment.wav")
                v.delete(); a.delete()
                if (!vPart.renameTo(v) || !aPart.renameTo(a)) error("Не удалось сохранить результат")
                onProgress(1f)
                v to a
            } catch (e: Throwable) {
                vPart.delete(); aPart.delete()
                throw e
            } finally {
                raw.delete()
            }
        }

    /** Декодирует звук в сырой PCM16 стерео 44,1 кГц (L,R,L,R…). Возвращает число кадров. */
    private suspend fun decodeToRaw(context: Context, uri: Uri, dest: File, onProgress: (Float) -> Unit): Long {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return 0L
            ex.selectTrack(track)
            val inFmt = ex.getTrackFormat(track)
            var sampleRate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val codec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
            var frames = 0L
            try {
                codec.configure(inFmt, null, null, 0)
                codec.start()
                var rl = LinearResampler(sampleRate.toDouble() / RATE)
                var rr = LinearResampler(sampleRate.toDouble() / RATE)
                val ql = FloatQueue()
                val qr = FloatQueue()
                BufferedOutputStream(FileOutputStream(dest), 1 shl 16).use { out ->
                    val bytes = ByteArray(1 shl 16)
                    fun drain() {
                        val n = minOf(ql.count, qr.count)
                        var i = 0
                        while (i < n) {
                            val k = minOf(n - i, bytes.size / 4)
                            for (j in 0 until k) {
                                val l = ql.data[ql.head + i + j].coerceIn(-32768f, 32767f).toInt()
                                val r = qr.data[qr.head + i + j].coerceIn(-32768f, 32767f).toInt()
                                bytes[4 * j] = l.toByte(); bytes[4 * j + 1] = (l shr 8).toByte()
                                bytes[4 * j + 2] = r.toByte(); bytes[4 * j + 3] = (r shr 8).toByte()
                            }
                            out.write(bytes, 0, 4 * k)
                            i += k
                        }
                        frames += n
                        ql.head += n; qr.head += n
                        if (ql.head == ql.size) ql.clear()
                        if (qr.head == qr.size) qr.clear()
                    }

                    val info = MediaCodec.BufferInfo()
                    var inputDone = false
                    var outputDone = false
                    while (!outputDone) {
                        coroutineContext.ensureActive()
                        if (!inputDone) {
                            val inIdx = codec.dequeueInputBuffer(10_000)
                            if (inIdx >= 0) {
                                val ib = codec.getInputBuffer(inIdx)!!
                                val n = ex.readSampleData(ib, 0)
                                if (n < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    val t = ex.sampleTime
                                    codec.queueInputBuffer(inIdx, 0, n, t, 0)
                                    if (durUs > 0) onProgress((t.toFloat() / durUs).coerceIn(0f, 1f))
                                    ex.advance()
                                }
                            }
                        }
                        val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val f = codec.outputFormat
                                val sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                if (sr != sampleRate) {
                                    sampleRate = sr
                                    rl = LinearResampler(sr.toDouble() / RATE)
                                    rr = LinearResampler(sr.toDouble() / RATE)
                                }
                            }
                            outIdx >= 0 -> {
                                val ob = codec.getOutputBuffer(outIdx)!!
                                ob.position(info.offset); ob.limit(info.offset + info.size)
                                val pcm = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                                val n = pcm.remaining() / channels
                                if (n > 0) {
                                    val l = FloatArray(n)
                                    val r = FloatArray(n)
                                    for (f in 0 until n) {
                                        val a = pcm.get().toFloat()
                                        var b = a // моно: оба канала одинаковы
                                        for (c in 1 until channels) { val s = pcm.get().toFloat(); if (c == 1) b = s }
                                        l[f] = a; r[f] = b
                                    }
                                    rl.process(l, n, ql); rr.process(r, n, qr)
                                    drain()
                                }
                                codec.releaseOutputBuffer(outIdx, false)
                                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                            }
                        }
                    }
                }
            } finally {
                try { codec.stop() } catch (_: Exception) {}
                codec.release()
            }
            return frames
        } finally {
            ex.release()
        }
    }

    private fun readAsset(context: Context, path: String) = context.assets.open(path).use { it.readBytes() }

    private suspend fun runModels(
        context: Context, raw: File, total: Long, vOut: File, aOut: File, onProgress: (Float) -> Unit,
    ) {
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(minOf(4, Runtime.getRuntime().availableProcessors()).coerceAtLeast(1))
        }
        val vs = env.createSession(readAsset(context, VOCALS_ASSET), opts)
        val asess = try {
            env.createSession(readAsset(context, ACCOMP_ASSET), opts)
        } catch (e: Throwable) { vs.close(); throw e }
        try {
            separateChunks(env, vs, asess, raw, total, vOut, aOut, onProgress)
        } finally {
            vs.close(); asess.close(); opts.close()
        }
    }

    private suspend fun separateChunks(
        env: OrtEnvironment, vs: OrtSession, asess: OrtSession,
        raw: File, total: Long, vOut: File, aOut: File, onProgress: (Float) -> Unit,
    ) {
        val fft = Fft(NFFT)
        val window = FloatArray(NFFT) { (0.5 - 0.5 * cos(2 * PI * it / NFFT)).toFloat() } // периодическое окно Ханна
        val re = FloatArray(NFFT)
        val im = FloatArray(NFFT)
        val bins = NFFT / 2 + 1
        // Спектр куска: [канал][кадр * bins + частота]
        val xr = Array(2) { FloatArray(FRAMES * bins) }
        val xi = Array(2) { FloatArray(FRAMES * bins) }
        val x = Array(2) { FloatArray(CHUNK) }
        val voc = Array(2) { FloatArray(CHUNK) }
        val magBuf = ByteBuffer.allocateDirect(2 * FRAMES * BINS * 4).order(ByteOrder.nativeOrder())
        val shape = longArrayOf(2, 1, FRAMES.toLong(), BINS.toLong())
        val bytes = ByteArray(CHUNK * 4)

        val chunks = ((total + CORE - 1) / CORE).toInt()
        RandomAccessFile(raw, "r").use { src ->
            WavWriter(vOut).use { vw ->
                WavWriter(aOut).use { aw ->
                    for (k in 0 until chunks) {
                        coroutineContext.ensureActive()
                        // 1. Читаем кусок [k*CORE - CONTEXT, +CHUNK); вне трека — тишина.
                        val from = k.toLong() * CORE - CONTEXT
                        java.util.Arrays.fill(x[0], 0f); java.util.Arrays.fill(x[1], 0f)
                        val a0 = maxOf(from, 0L)
                        val a1 = minOf(from + CHUNK, total)
                        if (a1 > a0) {
                            src.seek(a0 * 4)
                            val n = (a1 - a0).toInt()
                            src.readFully(bytes, 0, n * 4)
                            val off = (a0 - from).toInt()
                            for (i in 0 until n) {
                                x[0][off + i] = ((bytes[4 * i + 1].toInt() shl 8) or (bytes[4 * i].toInt() and 255)).toShort().toFloat() / 32768f
                                x[1][off + i] = ((bytes[4 * i + 3].toInt() shl 8) or (bytes[4 * i + 2].toInt() and 255)).toShort().toFloat() / 32768f
                            }
                        }
                        // 2. STFT и амплитуды для модели.
                        val mag = magBuf.asFloatBuffer()
                        for (c in 0 until 2) for (f in 0 until FRAMES) {
                            val s0 = f * HOP - NFFT / 2
                            for (i in 0 until NFFT) {
                                val p = s0 + i
                                re[i] = if (p in 0 until CHUNK) x[c][p] * window[i] else 0f
                                im[i] = 0f
                            }
                            fft.forward(re, im)
                            val o = f * bins
                            System.arraycopy(re, 0, xr[c], o, bins)
                            System.arraycopy(im, 0, xi[c], o, bins)
                            val m = (c * FRAMES + f) * BINS
                            for (b in 0 until BINS) mag.put(m + b, sqrt(re[b] * re[b] + im[b] * im[b]))
                        }
                        // 3. Обе модели.
                        val vMag = runModel(env, vs, magBuf, shape)
                        val aMag = runModel(env, asess, magBuf, shape)
                        // 4. Маска и обратное STFT голоса.
                        for (c in 0 until 2) java.util.Arrays.fill(voc[c], 0f)
                        for (c in 0 until 2) for (f in 0 until FRAMES) {
                            java.util.Arrays.fill(re, 0f); java.util.Arrays.fill(im, 0f)
                            val m0 = (c * FRAMES + f) * BINS
                            val o = f * bins
                            for (b in 0 until BINS) {
                                val v = vMag[m0 + b]
                                val a = aMag[m0 + b]
                                val v2 = v * v
                                val mask = v2 / (v2 + a * a + 1e-10f)
                                re[b] = xr[c][o + b] * mask
                                im[b] = xi[c][o + b] * mask
                            }
                            for (b in 1 until BINS) { re[NFFT - b] = re[b]; im[NFFT - b] = -im[b] } // эрмитова симметрия
                            fft.inverse(re, im)
                            val s0 = f * HOP - NFFT / 2
                            for (i in 0 until NFFT) {
                                val p = s0 + i
                                if (p in 0 until CHUNK) voc[c][p] += re[i] * window[i] / WIN_GAIN
                            }
                        }
                        // 5. Пишем середину куска. Музыка = исходник минус голос.
                        val n = minOf(CORE.toLong(), total - k.toLong() * CORE).toInt()
                        vw.write(voc[0], voc[1], CONTEXT, n)
                        aw.writeDiff(x[0], voc[0], x[1], voc[1], CONTEXT, n)
                        onProgress((k + 1f) / chunks)
                    }
                }
            }
        }
    }

    /** Один прогон модели: вход «x» [2,1,512,1024], выход «y» той же формы. */
    private fun runModel(env: OrtEnvironment, s: OrtSession, input: ByteBuffer, shape: LongArray): FloatArray {
        input.position(0)
        OnnxTensor.createTensor(env, input.asFloatBuffer(), shape).use { t ->
            s.run(mapOf("x" to t)).use { r ->
                val fb = (r.get(0) as OnnxTensor).floatBuffer
                return FloatArray(fb.remaining()).also { fb.get(it) }
            }
        }
    }

    /** WAV PCM16 стерео 44,1 кГц с потоковой записью; заголовок дописывается при закрытии. */
    private class WavWriter(val file: File) : AutoCloseable {
        private val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
        private var frames = 0L
        private val buf = ByteArray(1 shl 16)

        init { out.write(ByteArray(44)) }

        private fun put(l: Float, r: Float, pos: Int) {
            val a = (l * 32768f).coerceIn(-32768f, 32767f).toInt()
            val b = (r * 32768f).coerceIn(-32768f, 32767f).toInt()
            buf[pos] = a.toByte(); buf[pos + 1] = (a shr 8).toByte()
            buf[pos + 2] = b.toByte(); buf[pos + 3] = (b shr 8).toByte()
        }

        fun write(l: FloatArray, r: FloatArray, off: Int, n: Int) {
            var i = 0
            while (i < n) {
                val k = minOf(n - i, buf.size / 4)
                for (j in 0 until k) put(l[off + i + j], r[off + i + j], 4 * j)
                out.write(buf, 0, 4 * k)
                i += k
            }
            frames += n
        }

        /** Пишет (x - y) для обоих каналов. */
        fun writeDiff(xl: FloatArray, yl: FloatArray, xr: FloatArray, yr: FloatArray, off: Int, n: Int) {
            var i = 0
            while (i < n) {
                val k = minOf(n - i, buf.size / 4)
                for (j in 0 until k) {
                    val p = off + i + j
                    put(xl[p] - yl[p], xr[p] - yr[p], 4 * j)
                }
                out.write(buf, 0, 4 * k)
                i += k
            }
            frames += n
        }

        override fun close() {
            out.close()
            val dataLen = frames * 4
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt((36 + dataLen).toInt()).put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(RATE).putInt(RATE * 4)
                .putShort(4).putShort(16)
            h.put("data".toByteArray()).putInt(dataLen.toInt())
            RandomAccessFile(file, "rw").use { it.write(h.array()) }
        }
    }
}
