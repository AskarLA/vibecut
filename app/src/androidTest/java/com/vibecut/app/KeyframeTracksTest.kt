package com.vibecut.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.model.Easing
import com.vibecut.app.model.KProp
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.Transform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Ключи по свойствам, кривые (Безье как CSS cubic-bezier, ступенька, по точкам), правка ключей. */
@RunWith(AndroidJUnit4::class)
class KeyframeTracksTest {

    /** Эталон — значения CSS cubic-bezier, посчитанные отдельно (бисекция до 1e-30). */
    @Test fun bezierMatchesCssCubicBezier() {
        val cases = listOf(
            Easing("ease-in-out", .42f, 0f, .58f, 1f) to listOf(.1f to .01972f, .25f to .12916f, .5f to .5f, .75f to .87084f, .9f to .98028f),
            Easing("ease", .25f, .1f, .25f, 1f) to listOf(.1f to .0948f, .25f to .40851f, .5f to .8024f, .75f to .96046f, .9f to .99432f),
            Easing("back", .34f, 1.56f, .64f, 1f) to listOf(.1f to .40393f, .25f to .81629f, .5f to 1.0874f, .75f to 1.05965f, .9f to 1.01262f),
        )
        for ((e, pts) in cases) for ((x, y) in pts) assertEquals("${e.name} @ $x", y, e.apply(x), 0.001f)
        assertEquals(0f, Easing.EASE_IN_OUT.apply(0f), 0f)
        assertEquals(1f, Easing.EASE_IN_OUT.apply(1f), 0f)
    }

    @Test fun holdAndSampledCurves() {
        assertEquals(0f, Easing.HOLD.apply(0.99f), 0f)
        assertEquals(1f, Easing.HOLD.apply(1f), 0f)
        for (e in Easing.PRESETS) {
            assertEquals("${e.name} в 0", 0f, e.apply(0f), 0.002f)
            assertEquals("${e.name} в 1", 1f, e.apply(1f), 0.002f)
        }
        // Expo и velocity монотонны.
        for (e in listOf(Easing.EXPO_IN, Easing.EXPO_OUT, Easing.EXPO_IN_OUT, Easing.VEL_HERO, Easing.VEL_BULLET)) {
            var prev = -1f
            for (i in 0..100) { val v = e.apply(i / 100f); assertTrue("${e.name} не монотонна", v >= prev - 1e-4f); prev = v }
        }
        // Резинка перелетает за 1, отскок — нет.
        assertTrue((0..100).any { Easing.ELASTIC.apply(it / 100f) > 1.05f })
        assertTrue((0..100).all { Easing.BOUNCE.apply(it / 100f) <= 1.0001f })
        // Hero: в середине почти стоит, по краям быстро.
        assertTrue(Easing.VEL_HERO.slope(0.5f) < 0.3f * Easing.VEL_HERO.slope(0.05f))
    }

    @Test fun easingJsonRoundTrip() {
        val custom = Easing.EASE_IN.withHandles(.2f, .7f, .4f, 1.3f)
        assertEquals(custom, Easing.fromJson(Easing.toJson(custom)))
        val own = Easing.BOUNCE.copy(name = "Мой отскок")
        assertEquals(own, Easing.fromJson(Easing.toJson(own)))
        assertEquals(Easing.HOLD, Easing.fromJson(Easing.toJson(Easing.HOLD)))
    }

    /** Раздельные измерения: ключи X не трогают Y и наоборот. */
    @Test fun separateDimensions() {
        val xm = KProp.maskOf(KProp.X)
        val ym = KProp.maskOf(KProp.Y)
        val keys = listOf(
            Keyframe(0, Transform(x = 0f), Easing.LINEAR, xm),
            Keyframe(0, Transform(y = 0f), Easing.LINEAR, ym).copy(timeMs = 100),
            Keyframe(600, Transform(y = 1f), Easing.LINEAR, ym),
            Keyframe(1000, Transform(x = 1f), Easing.LINEAR, xm),
        )
        val t = Keyframes.at(keys, 600)
        assertEquals(0.6f, t.x, 1e-4f)
        assertEquals(1f, t.y, 1e-4f)
        assertEquals(1f, t.scale, 0f)
        assertEquals(1f, t.opacity, 0f)
        assertEquals(2, Keyframes.keysOf(keys, KProp.X).size)
    }

    /** Ключи на все свойства (старые проекты) считаются так же, как раньше — быстрым путём. */
    @Test fun allMaskEqualsPerProperty() {
        val keys = listOf(
            Keyframe(0, Transform(0.1f, -0.2f, 1f, 0f, 1f, 1f), Easing.BACK),
            Keyframe(800, Transform(-0.3f, 0.2f, 1.6f, 30f, 0.8f, 0.2f), Easing.EXPO_OUT),
            Keyframe(1500, Transform(0f, 0f, 1f, 0f, 1f, 1f)),
        )
        for (ms in listOf(0L, 200L, 799L, 1100L, 1600L)) {
            val fast = Keyframes.at(keys, ms)
            for (p in KProp.entries) assertEquals("$p @ $ms", Keyframes.valueAt(keys, p, ms), p.read(fast), 1e-4f)
        }
    }

    @Test fun upsertAndRemoveByMask() {
        var keys = Keyframes.upsert(emptyList(), 500, Transform(x = 0.3f, opacity = 0.5f), mask = KProp.maskOf(KProp.X))
        keys = Keyframes.upsert(keys, 510, Transform(opacity = 0.2f), mask = KProp.maskOf(KProp.OPACITY))
        assertEquals(1, keys.size)
        assertTrue(keys[0].has(KProp.X) && keys[0].has(KProp.OPACITY) && !keys[0].has(KProp.Y))
        assertEquals(0.3f, keys[0].t.x, 0f)
        assertEquals(0.2f, keys[0].t.opacity, 0f)
        assertEquals(500L, keys[0].timeMs)
        keys = Keyframes.removeNear(keys, 500, mask = KProp.maskOf(KProp.X))
        assertFalse(keys[0].has(KProp.X))
        assertTrue(Keyframes.hasKeyNear(keys, 500, KProp.maskOf(KProp.OPACITY)))
        assertTrue(Keyframes.removeNear(keys, 500, mask = KProp.maskOf(KProp.OPACITY)).isEmpty())
    }

    @Test fun moveCopyPasteNeighborSnap() {
        val keys = listOf(Keyframe(100, Transform(x = .1f)), Keyframe(400, Transform(x = .4f)), Keyframe(900, Transform(x = .9f)))
        val moved = Keyframes.moveMany(keys, setOf(0, 1), 200, 1000)
        assertEquals(listOf(300L, 600L, 900L), moved.map { it.timeMs })
        // Наезд на невыделенный ключ — отказ.
        assertEquals(keys, Keyframes.moveMany(keys, setOf(1), 500, 1000))
        // Упор в край: сдвиг урезается.
        assertEquals(listOf(200L, 500L, 1000L), Keyframes.moveMany(keys, setOf(0, 1, 2), 500, 1000).map { it.timeMs })

        val clip = Keyframes.copy(keys, setOf(1, 2))
        assertEquals(listOf(0L, 500L), clip.map { it.timeMs })
        val pasted = Keyframes.paste(emptyList(), clip, 1000, 1300)
        assertEquals(listOf(1000L), pasted.map { it.timeMs }) // второй за концом клипа
        assertEquals(.4f, pasted[0].t.x, 0f)

        assertEquals(400L, Keyframes.neighbor(keys, 500, -1))
        assertEquals(900L, Keyframes.neighbor(keys, 500, 1))
        assertNull(Keyframes.neighbor(keys, 900, 1))
        assertEquals(1000L, Keyframes.snap(960, listOf(500, 1000), 50))
        assertEquals(960L, Keyframes.snap(960, listOf(500, 1100), 50))
    }

    @Test fun sliceKeepsOnlyUsedProperties() {
        val keys = listOf(
            Keyframe(0, Transform(x = 0f), Easing.LINEAR, KProp.maskOf(KProp.X)),
            Keyframe(1000, Transform(x = 1f), Easing.LINEAR, KProp.maskOf(KProp.X)),
        )
        val s = Keyframes.slice(keys, 250, 750)
        assertEquals(listOf(0L, 500L), s.map { it.timeMs })
        assertTrue(s.all { it.mask == KProp.maskOf(KProp.X) })
        assertEquals(0.5f, Keyframes.at(s, 250).x, 1e-4f)
    }
}
