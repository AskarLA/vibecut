package com.vibecut.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.model.BeatSync
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Easing
import com.vibecut.app.model.EffectPresets
import com.vibecut.app.model.Fx
import com.vibecut.app.model.FxType
import com.vibecut.app.model.KProp
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.Shake
import com.vibecut.app.model.Transform
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import com.vibecut.app.model.Transitions
import com.vibecut.app.ui.fxMatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Фаза 2 без видео: «на бит», ключи на биты, пресеты, переходы с наложением, 3D-грани, сохранение, поиск. */
@RunWith(AndroidJUnit4::class)
class Phase2ModelTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val uri = Uri.parse("content://media/external/video/media/1")

    @Test
    fun beatEnvelope() {
        val beats = listOf(1000L, 2000L, 3000L, 4000L)
        val b = BeatSync(attackFrames = 3, decayFrames = 9)
        assertEquals(1f, b.envelope(1000, beats), 1e-4f)
        // Спад: 9 кадров = 300 мс, квадратично.
        assertEquals(0.25f, b.envelope(1150, beats), 0.01f)
        assertEquals(0f, b.envelope(1500, beats), 1e-4f)
        // Нарастание: 3 кадра = 100 мс до бита.
        assertEquals(0.5f, b.envelope(1950, beats), 0.02f)
        // Каждый 2-й бит: на 2000 (индекс 1) не срабатывает, на 3000 (индекс 2) — да.
        val every2 = b.copy(every = 2, attackFrames = 0)
        assertEquals(0f, every2.envelope(2000, beats), 1e-4f)
        assertEquals(1f, every2.envelope(3000, beats), 1e-4f)
        // Остаток между битами.
        assertEquals(0.3f, b.copy(floor = 0.3f).envelope(1500, beats), 1e-4f)
        // Без битов — только остаток.
        assertEquals(0f, b.envelope(1500, emptyList()), 1e-4f)
        // Детерминированно: одинаковый ответ в одинаковый момент.
        for (t in 0L..5000L step 37) assertEquals(b.envelope(t, beats), b.envelope(t, beats), 0f)
    }

    @Test
    fun beatScalesOnlyIntensity() {
        val e = ClipEffect(type = FxType.ZOOM_PUNCH, beat = BeatSync(0, 6))
        val beats = listOf(500L)
        val at = e.valuesAt(0, 500, beats)
        val off = e.valuesAt(0, 900, beats)
        assertEquals(100f, at["amount"]!!, 1e-3f)
        assertEquals(0f, off["amount"]!!, 1e-3f)
        // Остальные параметры «на бит» не трогает.
        assertEquals(at["zoom"], off["zoom"])
        // У эффекта без «силы» нет главного параметра — значения как есть.
        val m = ClipEffect(type = FxType.MIRROR, beat = BeatSync())
        assertEquals(m.valuesAt(0), m.valuesAt(0, 123, beats))
    }

    @Test
    fun keysOnBeats() {
        val e = Fx.setValue(ClipEffect(type = FxType.FLASH, beat = BeatSync(attackFrames = 0, decayFrames = 6)), "amount", 0, 80f)
        val k = Fx.keysOnBeats(e, listOf(200L, 1000L, 1800L), 2000L)
        assertNull("после «Ключи на биты» синхронизация выключена", k.beat)
        val keys = k.params["amount"]!!.keys
        for (b in listOf(200L, 1000L, 1800L)) {
            assertEquals("пик на бите $b", 80f, k.valueAt("amount", b), 0.01f)
            assertEquals("спад после бита $b", 0f, k.valueAt("amount", b + 300), 0.01f)
        }
        assertTrue("ключи по порядку", keys.zipWithNext().all { (a, b) -> a.timeMs < b.timeMs })
    }

    @Test
    fun pushIsSeamless() {
        // Правый край старого клипа совпадает с левым краем нового на всём ходе перехода.
        for (p in listOf(0f, .2f, .5f, .8f, 1f)) {
            val old = Transitions.overlap(TransitionType.PUSH_LEFT, p)!!
            val new = Transitions.half(TransitionType.PUSH_LEFT, false, p, 0).move
            assertEquals("p=$p", old.shiftX + 1f, new.x, 1e-4f)
            val up = Transitions.overlap(TransitionType.PUSH_UP, p)!!
            assertEquals("p=$p вверх", up.shiftY + 1f, Transitions.half(TransitionType.PUSH_UP, false, p, 0).move.y, 1e-4f)
        }
    }

    @Test
    fun overlayAlpha() {
        assertEquals(1f, Transitions.overlayAlpha(TransitionType.CUBE, 100, 600), 0f)
        assertEquals(0f, Transitions.overlayAlpha(TransitionType.CUBE, 600, 600), 0f)
        assertEquals(Transitions.dissolveAlpha(300, 600), Transitions.overlayAlpha(TransitionType.DISSOLVE, 300, 600), 0f)
        assertTrue(TransitionType.CUBE.isDissolve && !TransitionType.CUBE.fadesOverlay)
        assertTrue(!TransitionType.FLIP.isDissolve)
    }

    /** Точка грани (u, v) -> экран через обратную матрицу (решаем перебором — проверяем саму обратную). */
    private fun apply(m: FloatArray, x: Float, y: Float): Pair<Float, Float> {
        val w = m[6] * x + m[7] * y + m[8]
        return (m[0] * x + m[1] * y + m[2]) / w to (m[3] * x + m[4] * y + m[5]) / w
    }

    @Test
    fun cubeFaces() {
        val a = 9f / 16f
        // В начале передняя грань — весь кадр, в конце — новая грань весь кадр.
        val start = Transitions.faceInverse(Transitions.FACE_CUBE_OLD, 0f, a)!!
        val end = Transitions.faceInverse(Transitions.FACE_CUBE_NEW, 90f, a)!!
        for ((x, y) in listOf(-1f to -1f, 1f to 1f, .3f to -.6f)) {
            val (sx, sy) = apply(start, x, y); assertEquals(x, sx, 1e-3f); assertEquals(y, sy, 1e-3f)
            val (ex, ey) = apply(end, x, y); assertEquals(x, ex, 1e-3f); assertEquals(y, ey, 1e-3f)
        }
        // На середине общее ребро: правый край старой грани и левый край новой — в одной точке экрана (по центру).
        val oldInv = Transitions.faceInverse(Transitions.FACE_CUBE_OLD, 45f, a)!!
        val newInv = Transitions.faceInverse(Transitions.FACE_CUBE_NEW, 45f, a)!!
        val (ou, _) = apply(oldInv, 0f, 0f)
        val (nu, _) = apply(newInv, 0f, 0f)
        assertEquals("центр экрана — правый край старой грани", 1f, ou, 0.02f)
        assertEquals("центр экрана — левый край новой грани", -1f, nu, 0.02f)
        // Переворот ребром — рисовать нечего.
        assertNull(Transitions.faceInverse(Transitions.FACE_FLIP, 90f, a))
        assertNotNull(Transitions.faceInverse(Transitions.FACE_FLIP, 30f, a))
    }

    @Test
    fun presetsApply() {
        val clip = Clip(uri = uri, sourceMs = 600, effects = listOf(ClipEffect(type = FxType.GLOW), ClipEffect(type = FxType.MOTION_BLUR)))
        val pull = EffectPresets.BUILT_IN.first { it.id == "pull_tile" }
        val out = EffectPresets.apply(pull, clip, beatsInClipMs = listOf(520L))
        // Свечение осталось, смаз заменён на смаз пресета, плитка добавлена.
        assertEquals(1, out.effects.count { it.type == FxType.GLOW })
        assertEquals(1, out.effects.count { it.type == FxType.MOTION_BLUR })
        assertEquals(1, out.effects.count { it.type == FxType.MOTION_TILE })
        // Ключи 0..900 сжаты в клип 600 мс, последний прилип к биту 520.
        assertEquals(0L, out.keyframes.first().timeMs)
        assertEquals(520L, out.keyframes.last().timeMs)
        assertTrue(out.keyframes.all { it.mask == KProp.maskOf(KProp.SCALE) })
        // Скорость пресета Velocity.
        val vel = EffectPresets.apply(EffectPresets.BUILT_IN.first { it.id == "velocity_slow" }, clip)
        assertEquals("Hero", vel.speed?.name)
        assertTrue(EffectPresets.BUILT_IN.first { it.id == "zoom_punch_beat" }.onBeats)
    }

    @Test
    fun saveAndLoad() {
        val store = ProjectStore(ctx)
        val e = Fx.setValue(ClipEffect(type = FxType.GLITCH, beat = BeatSync(2, 11, 2, 0.25f)), "amount", 0, 70f)
        val back = store.effectFromJson(store.effectToJson(e))!!
        assertEquals(e.beat, back.beat)
        assertEquals(70f, back.valueAt("amount", 0), 1e-4f)
        // Свои пресеты сохраняются и читаются обратно.
        val clip = Clip(
            uri = uri, sourceMs = 2000, effects = listOf(e),
            keyframes = listOf(Keyframe(0, Transform(x = .2f), Easing.HOLD, KProp.maskOf(KProp.X))),
            shake = Shake("Тест", .5f, .5f, .5f, 0f, false, cover = false),
        )
        val p = EffectPresets.fromClip("Мой тест", clip)
        val before = EffectPresets.loadUser(ctx)
        EffectPresets.saveUser(ctx, before + p)
        val loaded = EffectPresets.loadUser(ctx).first { it.id == p.id }
        assertEquals("Мой тест", loaded.name)
        assertEquals(e.beat, loaded.effects.single().beat)
        assertEquals(Easing.HOLD, loaded.keyframes.single().easing)
        assertEquals(false, loaded.shake?.cover)
        EffectPresets.saveUser(ctx, before)
        // Цвет «Через цвет» в проекте.
        val t = Transition(TransitionType.DIP_COLOR, 500, 0xFF2AA8FF.toInt())
        val created = store.create("Тест цвета", listOf(Clip(uri = uri, sourceMs = 2000, transitionOut = t), Clip(uri = uri, sourceMs = 2000)))
        try {
            assertEquals(t, store.load(created.id)!!.clips.first().transitionOut)
        } finally {
            store.delete(created.id)
        }
    }

    @Test
    fun search() {
        assertTrue(fxMatches(FxType.GLOW, "свеч"))
        assertTrue(fxMatches(FxType.SHAKE, "Тряск"))
        assertTrue(fxMatches(FxType.SHAKE_3D, "тряска 3d"))
        assertTrue(!fxMatches(FxType.GLOW, "тряска"))
        assertTrue(fxMatches(FxType.GLITCH, ""))
    }

    @Test
    fun newSingleClipTransitionsReachCut() {
        // Новые виды без наложения — на стыке в полную силу, на дальнем конце половины ничего.
        for (type in listOf(TransitionType.DIP_COLOR, TransitionType.STRETCH, TransitionType.SHAKE, TransitionType.PIXELATE,
            TransitionType.LIGHT_LEAK, TransitionType.FILM_BURN, TransitionType.FLIP)) {
            val cut = Transitions.half(type, true, 1f, 0)
            assertTrue("$type на стыке", !cut.shaderIdle || !cut.move.isIdentity)
            assertTrue("$type далеко от стыка", Transitions.half(type, true, 0f, 0).let { it.shaderIdle && it.move.isIdentity })
        }
        // Цвет берётся из перехода.
        val clips = listOf(
            Clip(uri = uri, sourceMs = 2000, transitionOut = Transition(TransitionType.DIP_COLOR, 400, 0xFF00FF00.toInt())),
            Clip(uri = uri, sourceMs = 2000),
        )
        assertEquals(0xFF00FF00.toInt(), Transitions.frame(clips, 0, 1990).fadeColor)
        Transitions.frame(clips, 1, 10).let { assertTrue(it.fade > 0.5f && it.fadeColor == 0xFF00FF00.toInt()) }
    }
}
