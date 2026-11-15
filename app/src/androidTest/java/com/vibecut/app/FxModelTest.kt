package com.vibecut.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Fx
import com.vibecut.app.model.FxKey
import com.vibecut.app.model.FxParam
import com.vibecut.app.model.FxType
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Модель эффектов: значения по ключам, правка, разрез и сохранение. */
@RunWith(AndroidJUnit4::class)
class FxModelTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun glow(amount: FxParam) =
        ClipEffect(type = FxType.GLOW).let { it.copy(params = it.params + ("amount" to amount)) }

    @Test
    fun evalWithEasing() {
        val lin = FxParam(0f, listOf(FxKey(0, 0f, Easing.LINEAR), FxKey(1000, 100f)))
        assertEquals(50f, Fx.eval(lin, 500), 0f)
        val easeIn = FxParam(0f, listOf(FxKey(0, 0f, Easing.EASE_IN), FxKey(1000, 100f)))
        assertTrue(Fx.eval(easeIn, 500) < 50f)
        // За краями — значения крайних ключей.
        assertEquals(100f, Fx.eval(lin, 5000), 0f)
    }

    @Test
    fun setValueAndToggleKey() {
        val e = glow(FxParam(80f))
        // Без ключей правка меняет постоянное значение.
        val e1 = Fx.setValue(e, "amount", 700, 20f)
        assertEquals(20f, e1.params.getValue("amount").value, 0f)
        assertTrue(e1.params.getValue("amount").keys.isEmpty())

        // Ключ ставится и снимается; значение после снятия последнего ключа не прыгает.
        val e2 = Fx.toggleKey(e1, "amount", 500)
        assertEquals(1, e2.params.getValue("amount").keys.size)
        val e3 = Fx.setValue(e2, "amount", 500, 30f)
        assertEquals(500L, e3.params.getValue("amount").keys.single().timeMs)
        assertEquals(30f, e3.valueAt("amount", 500), 0f)
        val e4 = Fx.toggleKey(e3, "amount", 500)
        assertTrue(e4.params.getValue("amount").keys.isEmpty())
        assertEquals(30f, e4.params.getValue("amount").value, 0f)

        // Со несколькими ключами правка пишет ключ в t.
        val animated = glow(FxParam(0f, listOf(FxKey(0, 0f), FxKey(1000, 100f))))
        val e5 = Fx.setValue(animated, "amount", 400, 77f)
        val keys = e5.params.getValue("amount").keys
        assertEquals(listOf(0L, 400L, 1000L), keys.map { it.timeMs })
        assertEquals(77f, keys[1].v, 0f)
    }

    @Test
    fun sliceKeepsContinuityAndShiftDropsKeys() {
        val p = FxParam(0f, listOf(FxKey(0, 0f), FxKey(1000, 100f), FxKey(2000, 20f)))
        val e = glow(p)
        val b = Fx.slice(listOf(e), 700, 2000).single()
        assertEquals(Fx.eval(p, 700), b.valueAt("amount", 0), 0.01f)
        assertEquals(20f, b.valueAt("amount", 1300), 0.01f)
        val a = Fx.slice(listOf(e), 0, 700).single()
        assertEquals(Fx.eval(p, 700), a.valueAt("amount", 700), 0.01f)

        // Сдвиг на -500: ключи -500, 500, 1500; в [0, 1200] остаётся один.
        val s = Fx.shift(listOf(e), -500, 1200).single()
        assertEquals(listOf(500L), s.params.getValue("amount").keys.map { it.timeMs })
    }

    @Test
    fun trackSplitKeepsValues() {
        val p = FxParam(0f, listOf(FxKey(0, 0f), FxKey(1000, 100f), FxKey(2000, 20f)))
        val clip = Clip(uri = Uri.parse("content://x/1"), sourceMs = 8000, effects = listOf(glow(p)))
        val parts = Track.split(listOf(clip), 1500)
        assertNotNull(parts)
        val (a, b) = parts!!
        val fa = a.effects.single()
        val fb = b.effects.single()
        // Значения совпадают на краях сегментов и в точке разреза.
        for (t in listOf(0L, 1000L, 1500L)) {
            assertEquals("первая половина, t=$t", Fx.eval(p, t), fa.valueAt("amount", t), 0.01f)
        }
        for (t in listOf(0L, 500L)) {
            assertEquals("вторая половина, t=$t", Fx.eval(p, 1500 + t), fb.valueAt("amount", t), 0.01f)
        }
    }

    @Test
    fun storeRoundTrip() {
        val store = ProjectStore(ctx)
        val custom = Easing(Easing.CUSTOM, .1f, .2f, .3f, 1.4f)
        val animated = ClipEffect(
            id = 111, type = FxType.GLOW,
            params = mapOf(
                "amount" to FxParam(80f, listOf(FxKey(0, 10f, custom), FxKey(800, 90f), FxKey(1600, 40f, Easing.BACK))),
                "radius" to FxParam(12f),
                "threshold" to FxParam(55f),
            ),
        )
        val plain = ClipEffect(id = 222, type = FxType.GRAIN, enabled = false)
        val clip = Clip(uri = Uri.parse("content://x/2"), sourceMs = 5000, effects = listOf(animated, plain))

        val created = store.create("Тест эффектов", listOf(clip))
        try {
            store.save(created)
            val loaded = store.load(created.id)
            assertNotNull(loaded)
            assertEquals(clip.effects, loaded!!.clips.single().effects)
        } finally {
            store.delete(created.id)
        }
    }
}
