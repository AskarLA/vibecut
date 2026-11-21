package com.vibecut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.ai.MotionPrompt
import com.vibecut.app.export.drawMotionDoc
import com.vibecut.app.model.Motion
import com.vibecut.app.model.MotionTemplates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MotionTest {
    private val w = 270
    private val h = 480

    private fun render(id: String, len: Long, t: Long, texts: Map<String, String> = emptyMap()): Bitmap {
        val l = Motion.newLayer(id, 0, 60_000, len).copy(texts = texts)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawMotionDoc(Canvas(bmp), w, h, Motion.docOf(l), t, l.x, l.y, l.scale)
        return bmp
    }

    private fun opaqueShare(b: Bitmap): Float {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return px.count { Color.alpha(it) > 200 }.toFloat() / px.size
    }

    /** Аналог seek(t): кадр зависит только от t, порядок вызовов не важен. */
    @Test fun everyTemplateIsDeterministicAndVisible() {
        for (t in MotionTemplates.all) {
            val len = t.defaultMs
            val mid = len / 2
            val a = render(t.id, len, mid)
            render(t.id, len, len - 10)
            render(t.id, len, 37)
            val b = render(t.id, len, mid)
            assertTrue("${t.id}: кадр в середине отличается при повторе", a.sameAs(b))
            assertTrue("${t.id}: в середине ничего не видно", opaqueShare(a) > 0.001f)
        }
    }

    @Test fun transitionsCoverFrameInTheMiddleAndNothingAtEnds() {
        for (id in listOf("tr_wipe", "tr_circle", "tr_bars")) {
            assertTrue("$id не закрыл кадр", opaqueShare(render(id, 1000, 520)) > 0.97f)
            assertTrue("$id виден в начале", opaqueShare(render(id, 1000, 0)) < 0.03f)
            assertTrue("$id виден в конце", opaqueShare(render(id, 1000, 999)) < 0.03f)
        }
    }

    @Test fun plateFollowsTextLength() {
        val short = opaqueShare(render("title_box", 3000, 1500, mapOf("title" to "Да")))
        val long = opaqueShare(render("title_box", 3000, 1500, mapOf("title" to "Очень длинный заголовок")))
        assertTrue("плашка не выросла под длинный текст: $short vs $long", long > short * 2)
    }

    @Test fun counterText() {
        assertEquals("0", Motion.counterText("10000", 0f))
        assertEquals("5 000", Motion.counterText("10 000", 0.5f))
        assertEquals("500 000 ₽", Motion.counterText("1 000 000 ₽", 0.5f))
        assertEquals("+2,3K", Motion.counterText("+4,6K", 0.5f))
        assertEquals("10 000", Motion.counterText("10 000", 1f))
        assertEquals("без чисел", Motion.counterText("без чисел", 0.3f))
    }

    @Test fun promptPicksTemplateTextColorsAndLength() {
        val a = MotionPrompt.parse("неоновый заголовок «Ночной вайб» сверху 5 секунд", 0, 60_000).layer
        assertEquals("title_neon", a.templateId)
        assertEquals("Ночной вайб", a.texts["title"])
        assertEquals(5000L, a.lengthMs)
        assertTrue(a.y < 0f)

        val b = MotionPrompt.parse("счётчик подписчиков до 10к, красное кольцо", 0, 60_000).layer
        assertEquals("counter_subs", b.templateId)
        assertEquals("10 000", b.texts["count"])
        assertEquals(0xFFFF3B30.toInt(), b.colors["primary"])

        val c = MotionPrompt.parse("плашка с именем \"Олег Иванов\" \"тренер\" на чёрном фоне, жёлтая", 0, 60_000).layer
        assertEquals("lower_bar", c.templateId)
        assertEquals("Олег Иванов", c.texts["name"])
        assertEquals("тренер", c.texts["role"])
        assertEquals(0xFF0B0C08.toInt(), c.colors["bg"])
        assertEquals(0xFFFFD60A.toInt(), c.colors["primary"])

        assertEquals("tr_circle", MotionPrompt.parse("переход кругом", 0, 60_000).layer.templateId)
        assertEquals("subscribe", MotionPrompt.parse("кнопка подписаться", 0, 60_000).layer.templateId)
        val list = MotionPrompt.parse("список: спорт, сон, вода", 0, 60_000).layer
        assertEquals("list3", list.templateId)
        assertEquals("вода", list.texts["item3"])
    }

    @Test fun jsonRoundTripAndTemplateSwitch() {
        val l = Motion.newLayer("lower_bar", 1000, 20_000).copy(
            texts = mapOf("name" to "Имя", "role" to "Роль"), colors = mapOf("primary" to 0xFF22C7C7.toInt()), glow = true, x = 0.1f,
        )
        val back = Motion.fromJson(Motion.toJson(l))!!
        assertEquals(l.copy(id = back.id), back)
        val sw = Motion.switchTemplate(l, "lower_line")
        assertEquals("Имя", sw.texts["name"])
        assertEquals(0xFF22C7C7.toInt(), sw.colors["primary"])
        assertTrue("bg" !in Motion.docOf(sw).colors)
    }

    @Test fun clampKeepsLayerInsideProject() {
        val l = Motion.newLayer("title_pop", 9_500, 10_000)
        assertEquals(10_000L, l.endMs)
        assertEquals(3000L, l.lengthMs)
        // Слой целиком за концом укороченного проекта уходит, как корректирующие слои.
        assertTrue(Motion.clampAll(listOf(l), 5_000).isEmpty())
        val m = Motion.newLayer("title_pop", 3_000, 10_000)
        val c = Motion.clampAll(listOf(m), 5_000).single()
        assertEquals(5_000L, c.endMs)
        assertEquals(3_000L, c.lengthMs)
    }
}
