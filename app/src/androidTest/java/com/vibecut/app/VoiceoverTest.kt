package com.vibecut.app

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.audio.Voiceover
import com.vibecut.app.audio.Voiceovers
import com.vibecut.app.export.voiceoverSequences
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceoverTest {
    @Test
    fun synthesizeProducesWav() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val r = try {
            Voiceovers.synthesize(ctx, "Привет, это проверка", null, 1f, 1f)
        } catch (e: Exception) {
            assumeTrue("Нет движка озвучки: ${e.message}", false)
            return@runBlocking
        }
        assertTrue(r.first.exists())
        assertTrue("длительность ${r.second} мс", r.second in 500..5000)
    }

    @Test
    fun overlappingGoToSeparateSequences() {
        fun v(id: Long, at: Long) = Voiceover(id, "t", at, "/nonexistent/$id.wav", 2000)
        assertEquals(2, voiceoverSequences(listOf(v(1, 0), v(2, 1000)), 10_000).size)
        assertEquals(1, voiceoverSequences(listOf(v(1, 0), v(2, 3000)), 10_000).size)
    }
}
