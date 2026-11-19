package com.vibecut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.ai.CleanCut
import com.vibecut.app.ai.Highlights
import com.vibecut.app.audio.Subtitles.SubLine
import com.vibecut.app.export.drawTextLayers
import com.vibecut.app.model.AutoEmoji
import com.vibecut.app.model.KaraokeMode
import com.vibecut.app.model.TextAnim
import com.vibecut.app.model.TextLayers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Караоке, плашка на слове, автоэмодзи, «Чистый монтаж» и поиск момента по запросу. */
@RunWith(AndroidJUnit4::class)
class SubtitleProTest {

    @Test
    fun activeWordFollowsWordTimes() {
        val l = TextLayers.subtitle(1, "раз два три", 1000, 4000).copy(wordTimes = listOf(1000, 2000, 3000))
        assertEquals(0, TextLayers.activeWord(l, 1500))
        assertEquals(1, TextLayers.activeWord(l, 2100))
        assertEquals(2, TextLayers.activeWord(l, 3900))
        // Текст поправили и слов стало больше — время делится поровну, без падения.
        val e = l.copy(text = "раз два три четыре")
        assertEquals(3, TextLayers.activeWord(e, 3990))
    }

    private fun limePixels(bmp: Bitmap, x0: Int, x1: Int): Int {
        var n = 0
        for (y in 560 until 720) for (x in x0 until x1) {
            val c = bmp.getPixel(x, y)
            if (Color.green(c) > 200 && Color.red(c) in 140..215 && Color.blue(c) < 120) n++
        }
        return n
    }

    @Test
    fun karaokeHighlightsSpokenWordOnly() {
        val l = TextLayers.subtitle(1, "левое правое", 0, 2000).copy(
            y = 0f, animIn = TextAnim.NONE, karaoke = KaraokeMode.COLOR, wordTimes = listOf(0, 1000),
        )
        fun draw(t: Long) = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(Color.BLACK); drawTextLayers(Canvas(it), 720, 1280, listOf(l), t)
        }
        val a = draw(500)
        val b = draw(1500)
        // В первой половине горит левое слово, во второй — правое.
        assertTrue(limePixels(a, 0, 360) > limePixels(a, 360, 720) * 3)
        assertTrue(limePixels(b, 360, 720) > limePixels(b, 0, 360) * 3)
    }

    @Test
    fun boxModeDrawsPlateUnderWord() {
        val l = TextLayers.subtitle(1, "слово", 0, 2000).copy(y = 0f, animIn = TextAnim.NONE, karaoke = KaraokeMode.BOX, outline = false)
        val bmp = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(Color.BLACK); drawTextLayers(Canvas(it), 720, 1280, listOf(l), 500)
        }
        assertTrue("нет лаймовой плашки", limePixels(bmp, 0, 720) > 2000)
    }

    @Test
    fun autoEmojiPicksAndSpaces() {
        assertEquals("💰", AutoEmoji.pick("как заработать деньги"))
        assertNull(AutoEmoji.pick("часть первая"))
        val subs = listOf(
            TextLayers.subtitle(1, "это огонь", 0, 1000),
            TextLayers.subtitle(2, "реально огонь", 1000, 2000), // слишком близко к первой
            TextLayers.subtitle(3, "миллион долларов", 5000, 6000),
        )
        val res = AutoEmoji.apply(subs, true)
        assertEquals(listOf("🔥", "", "💰"), res.map { it.emoji })
        assertTrue(AutoEmoji.apply(res, false).all { it.emoji.isEmpty() })
    }

    @Test
    fun cleanCutKeepsAndMapsTime() {
        val keep = CleanCut.keepAfterCuts(0, 10_000, listOf(2000L until 3000L, 2900L until 3500L, 9800L until 10_000L))
        assertEquals(listOf(0L until 2000L, 3500L until 9800L), keep)
        val removed = listOf(2000L until 3500L, 9800L until 10_000L)
        assertEquals(1000L, CleanCut.mapTime(1000, removed))
        assertNull(CleanCut.mapTime(2500, removed))
        assertEquals(2500L, CleanCut.mapTime(4000, removed))
        // Текст, начинавшийся в вырезанной паузе, начинается сразу после неё.
        assertEquals(2000L until 3000L, CleanCut.mapRange(2500, 4500, removed))
        assertTrue(CleanCut.isFiller("Э-э,"))
        assertTrue(!CleanCut.isFiller("это"))
    }

    @Test
    fun brollKeywordsSkipServiceWords() {
        val k = com.vibecut.app.ai.Broll.keywords("Я просто постоянно сидел в телефоне, понимаешь?")
        assertTrue("нет «телефоне»: $k", "телефоне" in k)
        assertTrue("служебное слово попало в поиск: $k", "просто" !in k)
        assertTrue(k.size <= 2)
    }

    @Test
    fun queryWinsOverLiveliness() {
        val step = 50L
        val env = FloatArray(120_000 / 50) { 0.3f }
        val lines = ArrayList<SubLine>()
        var t = 0L
        while (t < 120_000) {
            // Живые фразы с вопросами — в начале; про «бизнес» — спокойно, ближе к концу.
            val text = if (t in 80_000 until 110_000) "мой первый бизнес начался с ошибки." else "Что? Это невероятно! Правда?"
            lines.add(SubLine(t, t + 4_000, text))
            t += 5_000
        }
        val plain = Highlights.rankPodcast(env, step, lines, 30_000L, 1)
        val asked = Highlights.rankPodcast(env, step, lines, 30_000L, 1, "бизнес")
        assertTrue("без запроса — живое начало", plain.first().startMs < 80_000)
        assertTrue("с запросом — про бизнес: ${asked.first().startMs}", asked.first().startMs >= 60_000)
    }
}
