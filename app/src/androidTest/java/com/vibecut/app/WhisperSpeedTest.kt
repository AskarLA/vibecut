package com.vibecut.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.audio.Subtitles
import com.vibecut.app.audio.WhisperModel
import com.vibecut.app.audio.WhisperNative
import com.vibecut.app.model.Clip
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Замер Whisper на русской речи: какой вариант вычислений загружен, сколько занимает окно 30 с
 * и короткий кусок с урезанным окном кодировщика. Нужен files/speech30.f32 (моно float 16 кГц, 30 с).
 */
@RunWith(AndroidJUnit4::class)
class WhisperSpeedTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun report(s: String) {
        Log.i("WhisperSpeed", s)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("stream", s + "\n") })
    }

    @Test
    fun speech() = runBlocking {
        val f = File(ctx.getExternalFilesDir(null), "speech30.f32")
        assumeTrue("нет speech30.f32", f.isFile)
        val bb = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val pcm = FloatArray(bb.remaining()).also { bb.get(it) }

        InstrumentationRegistry.getArguments().getString("variant")?.let { WhisperNative.preferBackend(it) }
        // Модель готовит сам Subtitles (копия из assets): распознаём 1 с, чтобы она появилась в filesDir.
        val probe = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        if (probe.isFile) runCatching { Subtitles.recognize(ctx, listOf(Clip.load(ctx, android.net.Uri.fromFile(probe))!!.copy(startMs = 0, endMs = 1000)), {}) }
        val model = File(File(ctx.filesDir, "whisper"), WhisperModel.FAST.file)
        assumeTrue("модели нет", model.isFile)

        // -e variant libggml-cpu-x64.so — замер на базовом варианте (как было до выбора под процессор).
        val ptr = WhisperNative.init(model.absolutePath)
        assertTrue("модель не загрузилась", ptr != 0L)
        report("вариант вычислений: ${WhisperNative.backend()}")
        val threads = minOf(4, Runtime.getRuntime().availableProcessors())
        try {
            fun run(name: String, samples: FloatArray, audioCtx: Int) {
                val t0 = System.currentTimeMillis()
                val res = WhisperNative.transcribe(ptr, samples, "ru", false, threads, audioCtx, null)!!
                val ms = System.currentTimeMillis() - t0
                val text = res.toList().chunked(5).filter { it.size == 5 }.joinToString(" ") { it[4].trim() }
                report("$name: $ms мс — $text")
            }
            run("30 с, полное окно", pcm, 0)
            val short = pcm.copyOfRange(0, 16_000 * 19)
            run("19 с, полное окно", short, 0)
            run("19 с, окно ${WhisperNative.audioCtxFor(short.size)}", short, WhisperNative.audioCtxFor(short.size))
        } finally {
            WhisperNative.free(ptr)
        }
    }
}
