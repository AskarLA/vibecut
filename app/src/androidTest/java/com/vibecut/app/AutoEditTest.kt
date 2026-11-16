package com.vibecut.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.model.AutoEdit
import com.vibecut.app.model.Beat
import com.vibecut.app.model.BeatMode
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Music
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.Track
import com.vibecut.app.model.TransitionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoEditTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** 120 BPM: бит каждые 500 мс, сильная доля каждый 4-й; сила 0.9 у чётных, 0.3 у нечётных. */
    private fun music(startMs: Long = 0L) = Music(
        uri = Uri.parse("content://docs/m.m4a"), name = "m", durationMs = 20_000, bpm = 120f,
        beats = List(40) { Beat(it * 500L, if (it % 2 == 0) 0.9f else 0.3f, it % 4 == 0) },
        envelope = floatArrayOf(0f, 1f), startMs = startMs,
    )

    private fun sources() = List(3) { i -> Clip(uri = Uri.parse("content://media/v/$i"), sourceMs = 30_000) }
    private fun profiles() = List(3) { s -> FloatArray(120) { j -> ((j * 7 + s * 3) % 10) / 10f } }

    @Test
    fun buildOnBeats() {
        val m = music(startMs = 500)
        val tr = listOf(TransitionType.FLASH, TransitionType.IMPACT)
        for (pace in AutoEdit.Pace.entries) {
            val clips = AutoEdit.build(sources(), profiles(), m, pace, true, tr)
            assertEquals("длина = музыка", m.lengthIn(Long.MAX_VALUE), Track.total(clips))
            val beats = m.beatsInProject(Long.MAX_VALUE).toSet()
            val starts = Track.starts(clips)
            clips.forEachIndexed { i, c ->
                assertTrue("кусок ≥ MIN_MS", c.lengthMs >= Clip.MIN_MS)
                if (i < clips.lastIndex) assertTrue("разрез на бите ${starts[i + 1]}", starts[i + 1] in beats)
                c.transitionOut?.let {
                    val abs = starts[i + 1] + m.startMs
                    assertTrue("переход на сильной доле", m.beats.first { b -> b.ms == abs }.downbeat)
                }
            }
            assertTrue("переходы есть", clips.any { it.transitionOut != null })
        }
        val noTr = AutoEdit.build(sources(), profiles(), m, AutoEdit.Pace.FAST, false, tr)
        assertTrue(noTr.all { it.transitionOut == null })
    }

    @Test
    fun modesAndToggle() {
        val m = music()
        assertEquals(40, m.beatsMs.size)
        assertEquals(20, m.withMode(BeatMode.STRONG).beatsMs.size)
        assertTrue(m.withMode(BeatMode.OFF).beatsMs.isEmpty())

        val added = m.toggleBeatAt(1_240)
        assertEquals(41, added.beats.size)
        assertTrue(added.beats.any { it.manual && it.ms == 1_240L })
        assertEquals(40, added.toggleBeatAt(1_250).beats.size)
        assertTrue(m.toggleBeatAt(1_000).beats.none { it.ms == 1_000L })
    }

    @Test
    fun beatsRoundTrip() {
        val store = ProjectStore(ctx)
        val m = music().withMode(BeatMode.STRONG).toggleBeatAt(1_240)
        val created = store.create("Автобит", listOf(Clip(uri = Uri.parse("content://media/v/1"), sourceMs = 5000)))
        store.save(created.copy(music = m))
        val back = store.load(created.id)!!.music!!
        assertEquals(m.beats, back.beats)
        assertEquals(BeatMode.STRONG, back.beatMode)
        // Тестовый проект не должен оставаться в «Моих проектах».
        store.delete(created.id)
    }
}
