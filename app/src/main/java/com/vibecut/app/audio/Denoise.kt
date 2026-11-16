package com.vibecut.app.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/** Мост к нативной библиотеке vcaudio (RNNoise). */
object DenoiseNative {
    val loaded: Boolean = try { System.loadLibrary("vcaudio"); true } catch (_: Throwable) { false }

    /** Состояние шумодава (по одному на канал); 0 — не удалось. */
    external fun create(): Long

    /** Подавляет шум на месте: [frames] кадров по 480 сэмплов подряд, 48 кГц, шкала −32768..32767. */
    external fun process(ptr: Long, buf: FloatArray, frames: Int)

    external fun free(ptr: Long)
}

object Denoise {
    /** Есть ли нативная библиотека шумоподавления на этом устройстве. */
    fun isAvailable(): Boolean = DenoiseNative.loaded
}

/** Растущий буфер float с чтением с головы. */
internal class FloatQueue {
    var data = FloatArray(4096)
    var head = 0
    var size = 0
    val count get() = size - head
    fun add(v: Float) {
        if (size == data.size) {
            if (head > data.size / 2) { // сдвигаем вместо роста
                System.arraycopy(data, head, data, 0, size - head); size -= head; head = 0
            } else data = data.copyOf(data.size * 2)
        }
        data[size++] = v
    }
    fun clear() { head = 0; size = 0 }
}

/** Потоковая линейная передискретизация одного канала (как в Subtitles.decodeClip). */
internal class LinearResampler(private val step: Double) {
    private var pos = 0.0
    private var prev = 0f
    /** Читает [n] сэмплов из [inp], результат дописывает в [out]. */
    fun process(inp: FloatArray, n: Int, out: FloatQueue) {
        if (n == 0) return
        // виртуальный массив x: x[0] = prev, x[1..n] = inp[0..n-1]
        while (pos < n) {
            val i = pos.toInt()
            val a = if (i == 0) prev else inp[i - 1]
            val b = inp[i]
            out.add(a + (b - a) * (pos - i).toFloat())
            pos += step
        }
        pos -= n
        prev = inp[n - 1]
    }
    fun reset() { pos = 0.0; prev = 0f }
}

/**
 * Шумоподавление голоса (RNNoise) для PCM16 любой частоты и числа каналов.
 * Каждый канал: вход → 48 кГц → RNNoise (кадры по 480) → обратно в исходную частоту.
 * Задержка около 10 мс; в конце потока хвост дорабатывается нулями, так что длина звука не меняется.
 */
class DenoiseAudioProcessor : BaseAudioProcessor() {
    private class Chan(val toNn: LinearResampler?, val fromNn: LinearResampler?) {
        var state = 0L
        val nn = FloatQueue()   // вход шумодава, 48 кГц
        val out = FloatQueue()  // результат в исходной частоте
    }

    private var chans: Array<Chan> = emptyArray()
    private var inFrames = 0L
    private var outFrames = 0L
    private var scratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || !Denoise.isAvailable()) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    private fun ensureChans() {
        if (chans.isNotEmpty()) return
        val rate = inputAudioFormat.sampleRate
        chans = Array(inputAudioFormat.channelCount) {
            val same = rate == NN_RATE
            Chan(
                if (same) null else LinearResampler(rate.toDouble() / NN_RATE),
                if (same) null else LinearResampler(NN_RATE.toDouble() / rate),
            ).also { c -> c.state = DenoiseNative.create() }
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        ensureChans()
        val ch = inputAudioFormat.channelCount
        val frames = inputBuffer.remaining() / (2 * ch)
        if (frames == 0) return
        if (scratch.size < frames) scratch = FloatArray(frames)
        val src = inputBuffer.asShortBuffer()
        for (c in 0 until ch) {
            for (f in 0 until frames) scratch[f] = src.get(f * ch + c).toFloat()
            val chan = chans[c]
            if (chan.toNn == null) for (f in 0 until frames) chan.nn.add(scratch[f])
            else chan.toNn.process(scratch, frames, chan.nn)
        }
        inputBuffer.position(inputBuffer.limit())
        inFrames += frames
        runNetwork()
        emit(Long.MAX_VALUE)
    }

    /** Прогоняет через RNNoise все накопленные целые кадры. */
    private fun runNetwork() {
        for (chan in chans) {
            val n = chan.nn.count / FRAME
            if (n == 0) continue
            val buf = FloatArray(n * FRAME)
            System.arraycopy(chan.nn.data, chan.nn.head, buf, 0, buf.size)
            chan.nn.head += buf.size
            if (chan.nn.head == chan.nn.size) chan.nn.clear()
            DenoiseNative.process(chan.state, buf, n)
            if (chan.fromNn == null) for (v in buf) chan.out.add(v)
            else chan.fromNn.process(buf, buf.size, chan.out)
        }
    }

    /** Отдаёт готовые кадры (не больше [limit]), одинаково для всех каналов. */
    private fun emit(limit: Long) {
        if (chans.isEmpty()) return
        val ch = chans.size
        var n = chans.minOf { it.out.count }.toLong()
        n = minOf(n, limit)
        if (n <= 0) return
        val buffer = replaceOutputBuffer((n * 2 * ch).toInt())
        val out = buffer.asShortBuffer()
        for (f in 0 until n.toInt()) {
            for (c in 0 until ch) {
                val q = chans[c].out
                val v = q.data[q.head + f]
                out.put(v.coerceIn(-32768f, 32767f).toInt().toShort())
            }
        }
        for (chan in chans) {
            chan.out.head += n.toInt()
            if (chan.out.head == chan.out.size) chan.out.clear()
        }
        outFrames += n
        buffer.limit((n * 2 * ch).toInt()) // asShortBuffer не двигает позицию байтового буфера
        buffer.position(0)
    }

    override fun onQueueEndOfStream() {
        if (chans.isEmpty()) return
        // Дорабатываем задержку нулями, пока на выходе не наберётся столько же кадров, сколько вошло.
        var guard = 0
        val zeros = FloatArray(FRAME * 4)
        while (chans.minOf { it.out.count } + outFrames < inFrames && guard++ < 1000) {
            for (chan in chans) {
                if (chan.toNn == null) for (i in zeros.indices) chan.nn.add(0f)
                else chan.toNn.process(zeros, zeros.size, chan.nn)
            }
            runNetwork()
        }
        emit(inFrames - outFrames)
    }

    override fun onFlush() {
        releaseStates()
        inFrames = 0; outFrames = 0
    }

    override fun onReset() {
        releaseStates()
        inFrames = 0; outFrames = 0
        scratch = FloatArray(0)
    }

    private fun releaseStates() {
        for (c in chans) if (c.state != 0L) DenoiseNative.free(c.state)
        chans = emptyArray()
    }

    private companion object {
        const val NN_RATE = 48_000
        const val FRAME = 480
    }
}
