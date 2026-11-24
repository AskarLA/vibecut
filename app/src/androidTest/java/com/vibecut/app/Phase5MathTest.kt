package com.vibecut.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.EditMath
import com.vibecut.app.ai.Sim
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.RefEvent
import com.vibecut.app.model.RefMotion
import com.vibecut.app.model.RefSlot
import com.vibecut.app.model.RefTemplate
import com.vibecut.app.model.RefTemplates
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Фаза 5, измерения без видео: движение по блокам, склейки, вспышки, ключи и тряска, шаблон в JSON. */
@RunWith(AndroidJUnit4::class)
class Phase5MathTest {

    private val w = 90
    private val h = 160

    /** Гладкая «текстура» с деталями (сумма синусов), значение 0..255 в точке (x, y) — плавающей. */
    private fun tex(x: Float, y: Float): Float =
        (128 + 50 * sin(x * 0.31f) * cos(y * 0.23f) + 40 * sin(x * 0.11f + y * 0.17f) + 30 * cos(x * 0.47f - y * 0.29f)).coerceIn(0f, 255f)

    /** Кадр, в котором содержимое сдвинуто подобием m относительно исходного. */
    private fun frame(m: Sim): ByteArray {
        val inv = m.inverse()
        return ByteArray(w * h) { i ->
            val cx = i % w - w / 2f
            val cy = i / w - h / 2f
            val sx = inv.a * cx - inv.b * cy + inv.tx
            val sy = inv.b * cx + inv.a * cy + inv.ty
            tex(sx, sy).toInt().toByte()
        }
    }

    @Test
    fun motionEstimate() {
        val base = frame(Sim.IDENT)
        for (truth in listOf(
            Sim(1f, 0f, 3f, -2f),
            Sim(1.05f, 0f, 0f, 0f),
            Sim(1.03f * cos(Math.toRadians(2.0)).toFloat(), 1.03f * sin(Math.toRadians(2.0)).toFloat(), 1.5f, 1f),
        )) {
            val m = EditMath.estimateMotion(base, frame(truth), w, h)
            assertTrue("мало согласных блоков: $m", m.inliers > 0.5f)
            assertEquals("масштаб", truth.scale, m.scale, 0.006f)
            assertEquals("поворот", truth.rotDeg, m.rotDeg, 0.5f)
            assertEquals("сдвиг x", truth.tx, m.tx, 0.6f)
            assertEquals("сдвиг y", truth.ty, m.ty, 0.6f)
            // После компенсации движения разница маленькая.
            assertTrue(EditMath.warpDiff(base, frame(truth), w, h, m) < 0.03f)
        }
    }

    @Test
    fun cutsAndFlashes() {
        val score = FloatArray(200) { i -> 0.02f + 0.01f * ((i * 7919) % 5) / 5f }
        for (c in listOf(40, 41, 97, 150)) score[c] = if (c == 41) 0.2f else 0.5f
        // Две склейки подряд (40 и 41) — одна, самая сильная.
        assertEquals(listOf(40, 97, 150), EditMath.detectCuts(score))
        val luma = FloatArray(120) { 0.4f }
        luma[60] = 1f; luma[61] = 0.98f
        luma[90] = 0.02f; luma[91] = 0.01f; luma[92] = 0.02f
        assertEquals(listOf(60..61), EditMath.flashes(luma))
        assertEquals(listOf(90..92), EditMath.blackouts(luma))
    }

    @Test
    fun keyframesAndShake() {
        val fps = 30f
        // Плавный наезд 1.0 → 1.3 за 45 кадров + тряска синусом ±1 % кадра с частотой 6 Гц.
        val sims = (1 until 45).map { i ->
            val s0 = 1f + 0.3f * (i - 1) / 44f
            val s1 = 1f + 0.3f * i / 44f
            val sh0 = 0.01f * sin(2 * Math.PI * 6 * (i - 1) / fps).toFloat() * w
            val sh1 = 0.01f * sin(2 * Math.PI * 6 * i / fps).toFloat() * w
            Sim(s1 / s0, 0f, sh1 - sh0 * (s1 / s0), 0f)
        }
        val raw = EditMath.path(sims, w, h)
        val sm = EditMath.Path(EditMath.smooth(raw.logS, 9), EditMath.smooth(raw.x, 9), EditMath.smooth(raw.y, 9), EditMath.smooth(raw.rot, 9))
        val keys = EditMath.keyframes(sm, fps)
        assertTrue("нет ключей", keys.size >= 2)
        assertEquals("наезд", 1.3f, keys.last().t.scale / keys.first().t.scale, 0.03f)
        val shake = EditMath.shakeOf(raw, sm, fps)
        assertNotNull("тряска не найдена", shake)
        assertTrue("частота тряски ${shake!!.frequency}", shake.frequency in 0.25f..0.55f)
        // Без тряски и движения — ни ключей, ни тряски.
        val still = EditMath.path(List(30) { Sim.IDENT }, w, h)
        assertTrue(EditMath.keyframes(still, fps).isEmpty())
        assertNull(EditMath.shakeOf(still, still, fps))
        assertEquals(RefMotion.STATIC, EditMath.motionLevel(still))
    }

    @Test
    fun templateJsonAndSummary() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val t = RefTemplate(
            id = "ref_test", name = "Тест", source = "file:///x.mp4", fps = 30f, width = 1080, height = 1920,
            durationMs = 4000, bpm = 120f, beatsMs = listOf(0, 500, 1000, 1500),
            slots = listOf(
                RefSlot(0, 30, transitionOut = Transition(TransitionType.FLASH, 300)),
                RefSlot(30, 45, cutOnBeat = true, motion = RefMotion.HIGH),
                RefSlot(45, 120, cutOnBeat = true),
            ),
            events = listOf(RefEvent(RefEvent.ZOOM_PUNCH, 45, 48, 1f)),
        )
        val store = ProjectStore(ctx)
        val back = RefTemplates.fromJson(store, RefTemplates.toJson(store, t))
        assertEquals(t, back)
        val s = t.summary()
        assertTrue(s, s.startsWith("3 шота, 120 BPM, все склейки в бит"))
        assertTrue(s, "зумы на биты" in s && "1 вспышка" in s)
        assertEquals("шотов", RefTemplate.plural(11, "шот", "шота", "шотов"))
        assertEquals("шот", RefTemplate.plural(21, "шот", "шота", "шотов"))
        @Suppress("UNUSED_VARIABLE") val unused = floor(1.0) + abs(0)
    }
}
