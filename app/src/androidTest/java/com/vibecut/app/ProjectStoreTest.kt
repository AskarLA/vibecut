package com.vibecut.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.ColorWheel
import com.vibecut.app.model.GradeCurve
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Music
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.Shake
import com.vibecut.app.model.SpeedCurve
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.Transform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Проект со всеми видами правок должен сохраниться и загрузиться без потерь. */
@RunWith(AndroidJUnit4::class)
class ProjectStoreTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun roundTrip() {
        val store = ProjectStore(ctx)
        val uri = Uri.parse("content://media/external/video/media/42")
        val clip = Clip(
            uri = uri, sourceMs = 8000, startMs = 1000, endMs = 6000,
            speed = SpeedCurve.PRESETS.first { it.name == "Hero" },
            keyframes = listOf(Keyframe(0, Transform()), Keyframe(2500, Transform(0.1f, -0.2f, 1.5f, 12f))),
            shake = Shake.PRESETS.first(),
        )
        // Биты списком мс (как в старых проектах) → сила 0.5, сильная доля на каждом 4-м.
        val music = Music(
            Uri.parse("content://docs/beat.m4a"), "beat120", 20000, 120f,
            listOf(250L, 750L, 1250L), floatArrayOf(0f, .5f, 1f, .25f),
        ).copy(startMs = 300, volume = .8f)
        val text = TextLayer(id = 7, text = "Привет\nмир", startMs = 500, endMs = 3500, x = .1f, y = -.3f, size = 1.4f, outline = true)

        val created = store.create("Тест сохранения", listOf(clip))
        val grade = ColorGrade(
            exposure = 12f, contrast = -20f, temperature = 35f, saturation = 15f,
            lift = ColorWheel(-.4f, .2f, .1f), gain = ColorWheel(.3f, .1f, 0f),
            master = GradeCurve(listOf(0f, .2f, .5f, .8f, 1f)), look = "Teal & Orange", lookAmount = 60f, vignette = 40f,
        )
        val full = created.copy(music = music, clipVolume = .4f, texts = listOf(text), grade = grade)
        store.save(full, Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888))

        val loaded = store.load(created.id)
        assertNotNull("проект не загрузился", loaded)
        loaded!!
        assertEquals("Тест сохранения", loaded.name)
        assertEquals(.4f, loaded.clipVolume, 1e-4f)

        val c = loaded.clips.single()
        assertEquals(uri, c.uri)
        assertEquals(listOf(8000L, 1000L, 6000L), listOf(c.sourceMs, c.startMs, c.endMs))
        assertEquals(clip.speed, c.speed)
        assertEquals(clip.keyframes, c.keyframes)
        assertEquals(clip.shake, c.shake)
        assertEquals("длина с кривой скорости", clip.lengthMs, c.lengthMs)

        val m = loaded.music!!
        assertEquals(listOf(music.uri, music.name), listOf(m.uri, m.name))
        assertEquals(music.beatsMs, m.beatsMs)
        assertTrue("огибающая волны", music.envelope.contentEquals(m.envelope))
        assertEquals(listOf(300L, 20000L), listOf(m.startMs, m.durationMs))
        assertEquals(.8f, m.volume, 1e-4f)

        assertEquals("цветокор", grade, loaded.grade)

        val t = loaded.texts.single()
        assertEquals(text.copy(id = t.id), t)

        val summary = store.list().first { it.id == created.id }
        assertEquals(clip.lengthMs, summary.durationMs)
        assertEquals(1, summary.clipCount)
        assertNotNull("превью", summary.thumbPath)

        val copy = store.duplicate(created.id)!!
        assertEquals("Тест сохранения (копия)", copy.name)
        store.rename(copy.id, "Новое имя")
        assertEquals("Новое имя", store.load(copy.id)!!.name)

        store.delete(created.id)
        store.delete(copy.id)
        assertNull(store.load(created.id))
        assertTrue(store.list().none { it.id == created.id || it.id == copy.id })
    }
}
