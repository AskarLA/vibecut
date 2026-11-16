package com.vibecut.app

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.audio.Denoise
import com.vibecut.app.audio.DenoiseAudioProcessor
import com.vibecut.app.audio.Stems
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class AudioAiTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Гоняет сигнал через процессор целиком (кусками по 4800 кадров) и возвращает выход. */
    private fun run(input: ShortArray, rate: Int): ShortArray {
        val p = DenoiseAudioProcessor()
        p.configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
        p.flush()
        val out = ArrayList<Short>()
        fun take() {
            val b = p.output
            val s = b.order(ByteOrder.nativeOrder()).asShortBuffer()
            while (s.hasRemaining()) out.add(s.get())
            b.position(b.limit())
        }
        var i = 0
        while (i < input.size) {
            val n = minOf(4800, input.size - i)
            val bb = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            for (j in 0 until n) bb.putShort(input[i + j])
            bb.flip()
            p.queueInput(bb)
            take()
            i += n
        }
        p.queueEndOfStream()
        take()
        assertTrue(p.isEnded)
        p.reset()
        return out.toShortArray()
    }

    private fun rms(a: ShortArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += a[i].toDouble() * a[i]
        return sqrt(s / (to - from))
    }

    @Test
    fun denoiseCutsWhiteNoise() {
        assumeTrue(Denoise.isAvailable())
        val rate = 48_000
        val r = Random(1)
        val noise = ShortArray(rate * 3) { ((r.nextDouble() * 2 - 1) * 5000).toInt().toShort() }
        val out = run(noise, rate)
        assertEquals("длина звука не должна меняться", noise.size, out.size)
        val db = 20 * log10(rms(out, rate, noise.size) / rms(noise, rate, noise.size))
        println("denoise noise: $db dB")
        assertTrue("шум упал только на $db дБ", db < -6)
    }

    @Test
    fun denoiseKeepsVoicedTone() {
        assumeTrue(Denoise.isAvailable())
        val rate = 44_100 // проверяем и ресемплирование
        // Тон 300 Гц с гармониками и «слоговой» огибающей, как у голоса.
        val tone = ShortArray(rate * 3) { i ->
            val t = i.toDouble() / rate
            val env = if ((t % 0.4) < 0.28) 1.0 else 0.0
            var v = 0.0
            for (h in 1..5) v += sin(2 * PI * 300 * h * t) * 4000 / h
            (v * env).toInt().toShort()
        }
        val out = run(tone, rate)
        assertEquals(tone.size, out.size)
        val from = rate
        val ratio = rms(out, from, tone.size) / rms(tone, from, tone.size)
        println("denoise tone ratio: $ratio")
        assertTrue("тон потерян: $ratio", ratio > 0.25)
    }

    @Test
    fun stemsOnSyntheticMix() {
        assumeTrue("модели разделения нет в assets", Stems.isModelReady(ctx))
        val rate = 44_100
        val seconds = 20
        val f = File(ctx.cacheDir, "stems_test_mix.wav")
        val n = rate * seconds
        val bb = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()).putInt(36 + n * 4).put("WAVE".toByteArray()).put("fmt ".toByteArray())
            .putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
            .put("data".toByteArray()).putInt(n * 4)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val v = (0.3 * sin(2 * PI * 220 * t) + 0.2 * sin(2 * PI * 440 * t) + 0.2 * sin(2 * PI * 110 * t)) * 32767
            val s = v.toInt().toShort()
            bb.putShort(s).putShort(s)
        }
        f.writeBytes(bb.array())
        val uri = Uri.fromFile(f)
        File(ctx.cacheDir, "analysis/stems").deleteRecursively()
        val (vocals, accomp) = runBlocking { Stems.separate(ctx, uri) { } }
        assertEquals(44L + n * 4L, vocals.length())
        assertEquals(44L + n * 4L, accomp.length())
        assertTrue(Stems.cached(ctx, uri) != null)
        f.delete()
    }
}
