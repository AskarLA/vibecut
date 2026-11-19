package com.vibecut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.ai.Highlights
import com.vibecut.app.export.drawTextLayers
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.TextLayers
import com.vibecut.app.model.Transform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Субтитры в стиле шортсов: выделенное слово, правка текста, общий стиль, скачки кадра. */
@RunWith(AndroidJUnit4::class)
class SubtitleStyleTest {

    @Test
    fun accentWordIsDrawnInAccentColor() {
        val text = "это невероятно круто"
        val from = text.indexOf("невероятно")
        val l = TextLayers.subtitle(1, text, 0, 1000, from until from + "невероятно".length).copy(y = 0f, animIn = com.vibecut.app.model.TextAnim.NONE)
        val bmp = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.BLACK)
        drawTextLayers(Canvas(bmp), 720, 1280, listOf(l), 500)
        var lime = 0
        var white = 0
        for (y in 560 until 720) for (x in 0 until 720) {
            val c = bmp.getPixel(x, y)
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            if (g > 200 && r in 140..215 && b < 120) lime++
            if (r > 230 && g > 230 && b > 230) white++
        }
        assertTrue("нет лаймового слова: $lime", lime > 300)
        assertTrue("нет белого текста: $white", white > 300)
    }

    @Test
    fun editingKeepsAccentOnSameWord() {
        val l = TextLayers.subtitle(1, "очень важный момент", 0, 1000, 6 until 12) // «важный»
        val e = TextLayers.withText(l, "самый важный момент тут")
        assertEquals("важный", e.text.substring(e.accentFrom, e.accentTo))
        val gone = TextLayers.withText(l, "другой текст")
        assertEquals(-1, gone.accentFrom)
    }

    @Test
    fun styleAppliesToSubtitlesOnly() {
        val a = TextLayers.subtitle(1, "раз", 0, 500)
        val b = TextLayers.subtitle(2, "два", 500, 900)
        val plain = com.vibecut.app.model.TextLayer(3, "заголовок", 0, 900)
        val res = TextLayers.applySubtitleStyle(listOf(a, b, plain), a.copy(size = 1.1f, uppercase = true))
        assertEquals(listOf("раз", "два", "заголовок"), res.map { it.text })
        assertEquals(listOf(1.1f, 1.1f, plain.size), res.map { it.size })
        assertEquals(listOf(500L, 900L, 900L), res.map { it.endMs })
    }

    @Test
    fun jumpsSwitchFramingStepwise() {
        val base = listOf(Keyframe(0, Transform(0.1f, -0.05f, 1.5f), Easing.LINEAR), Keyframe(6000, Transform(0.1f, -0.05f, 1.5f), Easing.LINEAR))
        val k = Highlights.withJumps(base, 6000, listOf(2000, 4000), 0)
        assertEquals(1.5f, Keyframes.at(k, 1000).scale, 0.001f)
        assertTrue("после скачка — крупнее", Keyframes.at(k, 2500).scale > 1.7f)
        assertEquals("ступенька, а не плавный наезд", 1.5f, Keyframes.at(k, 1999).scale, 0.001f)
        assertEquals(1.5f, Keyframes.at(k, 5000).scale, 0.001f)
    }
}
