package com.vibecut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.drawTextLayers
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.TextAlignment
import com.vibecut.app.model.TextAnim
import com.vibecut.app.model.TextGradient
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.Transform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Стили текста: рисуем слой в Bitmap той же функцией, что и превью с экспортом, и смотрим на пиксели. */
@RunWith(AndroidJUnit4::class)
class TextStyleTest {
    private val w = 540
    private val h = 960

    private fun base() = TextLayer(
        id = 1, text = "Привет мир", startMs = 0, endMs = 3000, size = 1.5f,
        colorArgb = Color.WHITE, shadow = false, outline = false,
    )

    private fun render(l: TextLayer, t: Long? = null): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawTextLayers(Canvas(bmp), w, h, listOf(l), t)
        return bmp
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    private fun ink(b: Bitmap) = pixels(b).count { Color.alpha(it) > 0 }

    /** Сколько пикселей близки к цвету c (по RGB, с запасом) и достаточно непрозрачны. */
    private fun near(b: Bitmap, c: Int, tol: Int = 40) = pixels(b).count {
        Color.alpha(it) > 200 &&
            kotlin.math.abs(Color.red(it) - Color.red(c)) < tol &&
            kotlin.math.abs(Color.green(it) - Color.green(c)) < tol &&
            kotlin.math.abs(Color.blue(it) - Color.blue(c)) < tol
    }

    @Test
    fun plainTextDrawsInk() {
        assertTrue("текст должен что-то нарисовать", ink(render(base())) > 500)
    }

    @Test
    fun backgroundBoxHasItsColor() {
        val plain = render(base())
        val boxed = render(base().copy(boxEnabled = true, boxColor = Color.RED, boxOpacity = 1f))
        assertEquals(0, near(plain, Color.RED))
        assertTrue("красная плашка должна быть большой", near(boxed, Color.RED) > 3000)
    }

    @Test
    fun outlineColorAppearsAtEdges() {
        val l = base().copy(outline = true, outlineColor = Color.GREEN, outlineWidth = 0.2f)
        assertEquals(0, near(render(base()), Color.GREEN))
        assertTrue(near(render(l), Color.GREEN) > 300)
        assertTrue("заливка осталась белой", near(render(l), Color.WHITE) > 100)
    }

    @Test
    fun opacityHalvesAlpha() {
        val full = pixels(render(base())).maxOf { Color.alpha(it) }
        val half = pixels(render(base().copy(opacity = 0.5f))).maxOf { Color.alpha(it) }
        assertEquals(255, full)
        assertTrue("alpha=$half", half in 120..136)
    }

    @Test
    fun shadowAndGlowAddInk() {
        val plain = ink(render(base()))
        assertTrue(ink(render(base().copy(shadow = true, shadowBlur = 0.3f, shadowDy = 0.2f))) > plain)
        val glow = render(base().copy(glow = true, glowColor = Color.MAGENTA, glowRadius = 0.5f))
        assertTrue(ink(glow) > plain)
    }

    @Test
    fun typewriterShowsFewerCharsAtHalf() {
        val l = base().copy(animIn = TextAnim.TYPEWRITER, animInMs = 1000)
        val half = ink(render(l, 500))
        val full = ink(render(l, 1500))
        assertTrue("половина: $half, целиком: $full", half in 1 until full)
        assertEquals(0, ink(render(l, 0)))
    }

    @Test
    fun everyAnimationChangesTheFrame() {
        for (a in TextAnim.entries.filter { it != TextAnim.NONE }) {
            val l = base().copy(animIn = a, animInMs = 800, animOut = a, animOutMs = 800)
            val start = render(l, 100)
            val middle = render(l, 1500)
            val end = render(l, 2900)
            assertFalse("$a: начало совпало с серединой", start.sameAs(middle))
            assertFalse("$a: конец совпал с серединой", end.sameAs(middle))
        }
        // Без анимации кадр не зависит от времени.
        assertTrue(render(base(), 100).sameAs(render(base(), 1500)))
    }

    @Test
    fun gradientChangesColourTopToBottom() {
        val l = base().copy(size = 2.5f, gradient = TextGradient(Color.RED, Color.BLUE, 90f))
        val p = pixels(render(l))
        val rows = (0 until h).filter { y -> (0 until w).any { x -> Color.alpha(p[y * w + x]) > 250 } }
        val top = rows.first() + 2
        val bottom = rows.last() - 2
        fun avgRedBlue(y: Int): Pair<Int, Int> {
            val px = (0 until w).map { p[y * w + it] }.filter { Color.alpha(it) > 250 }
            return px.map { Color.red(it) }.average().toInt() to px.map { Color.blue(it) }.average().toInt()
        }
        val (rt, bt) = avgRedBlue(top)
        val (rb, bb) = avgRedBlue(bottom)
        assertTrue("верх краснее: $rt/$bt", rt > bt)
        assertTrue("низ синее: $rb/$bb", bb > rb)
    }

    @Test
    fun keyframesMoveTheText() {
        val l = base().copy(
            endMs = 2000, size = 0.8f,
            keyframes = listOf(
                Keyframe(0, Transform(x = -0.15f), Easing.LINEAR),
                Keyframe(1000, Transform(x = 0.15f), Easing.LINEAR),
            ),
        )
        fun centroidX(b: Bitmap): Float {
            val p = pixels(b)
            var sum = 0L
            var n = 0
            for (i in p.indices) if (Color.alpha(p[i]) > 128) { sum += i % w; n++ }
            return sum.toFloat() / n
        }
        val a = centroidX(render(l, 0))
        val b = centroidX(render(l, 1000))
        assertTrue("сдвиг $a -> $b", b - a > w * 0.2f)
    }

    @Test
    fun uppercaseAndAlignChangeFrame() {
        val l = base().copy(text = "привет\nмир")
        assertFalse(render(l).sameAs(render(l.copy(uppercase = true))))
        assertFalse(render(l).sameAs(render(l.copy(align = TextAlignment.LEFT))))
        assertFalse(render(l).sameAs(render(l.copy(letterSpacing = 0.3f))))
        assertFalse(render(l).sameAs(render(l.copy(lineHeight = 2f))))
        assertFalse(render(l).sameAs(render(l.copy(rotation = 20f))))
    }

    @Test
    fun fullyStyledLayerSurvivesProjectStore() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ProjectStore(ctx)
        val text = TextLayer(
            id = 3, text = "Стиль\nвсего", startMs = 200, endMs = 2800, x = .1f, y = -.2f, size = 1.3f,
            colorArgb = Color.YELLOW, bold = false, outline = true, shadow = true,
            fontId = "montserrat", italic = true, uppercase = true, letterSpacing = .2f, lineHeight = 1.4f,
            align = TextAlignment.RIGHT, opacity = .7f, rotation = -12f,
            outlineColor = Color.CYAN, outlineWidth = .2f,
            shadowColor = 0x80112233.toInt(), shadowBlur = .3f, shadowDx = .05f, shadowDy = -.04f,
            glow = true, glowColor = Color.MAGENTA, glowRadius = .6f,
            boxEnabled = true, boxColor = Color.DKGRAY, boxOpacity = .5f, boxPadding = .4f, boxRadius = .3f,
            gradient = TextGradient(Color.RED, Color.BLUE, 45f),
            animIn = TextAnim.BOUNCE, animInMs = 700, animOut = TextAnim.BLUR_IN, animOutMs = 300,
            keyframes = listOf(
                Keyframe(0, Transform()),
                Keyframe(1500, Transform(0.1f, -0.1f, 1.5f, 30f), Easing.BACK),
            ),
        )
        val clip = Clip(uri = Uri.parse("content://media/external/video/media/1"), sourceMs = 4000)
        val created = store.create("Тест текста", listOf(clip))
        try {
            store.save(created.copy(texts = listOf(text)), Bitmap.createBitmap(72, 128, Bitmap.Config.ARGB_8888))
            val loaded = store.load(created.id)
            assertNotNull(loaded)
            val t = loaded!!.texts.single()
            assertEquals(text.copy(id = t.id), t)
        } finally {
            store.delete(created.id)
        }
    }
}
