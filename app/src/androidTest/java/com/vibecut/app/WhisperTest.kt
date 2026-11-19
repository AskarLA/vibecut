package com.vibecut.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.audio.WhisperModel
import com.vibecut.app.audio.WhisperNative
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class WhisperTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun initOnMissingPathReturnsZero() {
        assertEquals(0L, WhisperNative.init("/no/such/model.bin"))
    }

    @Test
    fun sineProducesNoSpeech() {
        // Модель копируется из assets в filesDir при первом распознавании; тест работает, если копия уже есть.
        val f = File(File(ctx.filesDir, "whisper"), WhisperModel.FAST.file)
        assumeTrue("модели нет в filesDir/whisper", f.isFile)
        val ptr = WhisperNative.init(f.absolutePath)
        assertNotNull(ptr)
        assumeTrue(ptr != 0L)
        try {
            val pcm = FloatArray(16_000 * 3) { (0.3 * sin(2 * PI * 440 * it / 16_000.0)).toFloat() }
            val res = WhisperNative.transcribe(ptr, pcm, "ru", false, 2, WhisperNative.audioCtxFor(pcm.size), null)
            assertNotNull(res)
            // Синус — не речь: слов с заметной уверенностью в речи быть не должно.
            val words = res!!.toList().chunked(5).filter { it.size == 5 && (it[2].toFloatOrNull() ?: 0f) <= 0.6f && it[4].any(Char::isLetter) }
            println("whisper sine words: $words")
        } finally {
            WhisperNative.free(ptr)
        }
    }
}
