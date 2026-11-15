package com.vibecut.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.MOTION_PRESETS
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.Track
import com.vibecut.app.model.Transform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Плавность ключей, готовые анимации, обрезка в обе стороны и сохранение плавности. */
@RunWith(AndroidJUnit4::class)
class MotionKeysTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun easingShapes() {
        // Концы всегда 0 и 1, линейная — прямая.
        Easing.PRESETS.forEach {
            assertEquals(it.name, 0f, it.apply(0f), 0.01f)
            assertEquals(it.name, 1f, it.apply(1f), 0.01f)
        }
        assertEquals(0.3f, Easing.LINEAR.apply(0.3f), 0.001f)
        // Разгон отстаёт от прямой, торможение обгоняет.
        assertTrue(Easing.EASE_IN.apply(0.3f) < 0.3f)
        assertTrue(Easing.EASE_OUT.apply(0.3f) > 0.3f)
        // Пружина перелетает за 1, замах уходит ниже 0.
        assertTrue((1..99).maxOf { Easing.BACK.apply(it / 100f) } > 1.02f)
        assertTrue((1..99).minOf { Easing.ANTICIPATE.apply(it / 100f) } < -0.02f)
    }

    @Test
    fun keysUseEasingOfLeftKey() {
        val a = Transform(scale = 1f)
        val b = Transform(scale = 2f)
        val lin = listOf(Keyframe(0, a, Easing.LINEAR), Keyframe(1000, b))
        assertEquals(1.25f, Keyframes.at(lin, 250).scale, 0.01f)
        val easeIn = Keyframes.setEasing(lin, 0, Easing.EASE_IN)
        assertTrue(Keyframes.at(easeIn, 250).scale < 1.2f)
        // Новый ключ между ними наследует плавность участка.
        val mid = Keyframes.upsert(easeIn, 500, Transform(scale = 1.5f))
        assertEquals(Easing.EASE_IN, mid[1].easing)
    }

    @Test
    fun presetsCoverClip() {
        MOTION_PRESETS.forEach { p ->
            val keys = p.build(4000)
            assertTrue(p.name, keys.size >= 2)
            assertEquals(p.name, 0L, keys.first().timeMs)
            assertTrue(p.name, keys.last().timeMs <= 4000)
        }
    }

    @Test
    fun trimBothWays() {
        val uri = Uri.parse("content://media/external/video/media/7")
        val c = Clip(
            uri = uri, sourceMs = 10_000, startMs = 2000, endMs = 6000,
            keyframes = listOf(Keyframe(1000, Transform(scale = 1.5f))),
        )
        // Удлиняем обратно в обе стороны — до краёв исходника.
        val longer = Track.trim(listOf(c), 0, 0, 10_000)[0]
        assertEquals(10_000L, longer.lengthMs)
        // Ключ остался на том же кадре видео: начало сдвинулось на 2 с раньше — ключ на 2 с позже.
        assertEquals(3000L, longer.keyframes.single().timeMs)
        // Укорачиваем: начало на 3000 — ключ на кадре 3000 исходника оказывается в нуле.
        val shorter = Track.trim(listOf(c), 0, 3000, 5000)[0]
        assertEquals(2000L, shorter.lengthMs)
        assertEquals(0L, shorter.keyframes.single().timeMs)
        // Дальше края исходника не тянется.
        val clamped = Track.trim(listOf(c), 0, -500, 12_000)[0]
        assertEquals(0L, clamped.startMs)
        assertEquals(10_000L, clamped.endMs)
    }

    @Test
    fun easingSurvivesSave() {
        val store = ProjectStore(ctx)
        val custom = Easing.LINEAR.withHandles(0.2f, 1.4f, 0.7f, -0.1f)
        val clip = Clip(
            uri = Uri.parse("content://media/external/video/media/8"), sourceMs = 5000,
            keyframes = listOf(
                Keyframe(0, Transform(), Easing.BACK),
                Keyframe(1000, Transform(scale = 1.3f), custom),
                Keyframe(2000, Transform()),
            ),
        )
        val p = store.create("Тест плавности", listOf(clip))
        store.save(p, Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888))
        val keys = store.load(p.id)!!.clips.single().keyframes
        assertEquals(Easing.BACK, keys[0].easing)
        assertEquals(custom, keys[1].easing)
        assertEquals(Easing.DEFAULT, keys[2].easing)
        store.delete(p.id)
    }
}
