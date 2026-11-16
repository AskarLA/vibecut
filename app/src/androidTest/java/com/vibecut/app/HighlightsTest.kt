package com.vibecut.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.Highlight
import com.vibecut.app.ai.HighlightMode
import com.vibecut.app.ai.Highlights
import com.vibecut.app.audio.Subtitles.SubLine
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class HighlightsTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val step = Highlights.ENV_STEP_MS

    /** 120 с речи: ровная громкость, а на 60–90 с — живая, с вопросом и сильными словами. */
    private fun synthetic(): Pair<FloatArray, List<SubLine>> {
        val env = FloatArray((120_000 / step).toInt()) { i ->
            val t = i * step
            if (t in 60_000 until 90_000) 0.12f + 0.08f * sin(i * 0.7f).let { it * it }
            else 0.1f
        }
        val lines = ArrayList<SubLine>()
        var t = 0L
        while (t < 120_000) {
            val inBlock = t in 60_000 until 90_000
            val text = when {
                t == 60_000L -> "Вы знаете, правда ли это?"
                inBlock && (t / 6000) % 2 == 0L -> "Невероятно! Никогда такого не видел!"
                else -> "Это обычное предложение без особых эмоций."
            }
            lines.add(SubLine(t, t + 5_000, text))
            t += 6_000
        }
        return env to lines
    }

    @Test
    fun questionBlockRanksFirst() {
        val (env, lines) = synthetic()
        val res = Highlights.rankPodcast(env, step, lines, 30_000L, 3)
        assertTrue("нет результатов", res.isNotEmpty())
        val top = res.first()
        val overlap = minOf(top.endMs, 90_000L) - maxOf(top.startMs, 60_000L)
        assertTrue("лучшее окно ${top.startMs}..${top.endMs} должно лежать в блоке 60–90 с", overlap >= 15_000)
        assertTrue("у окна есть причины", top.reasons.isNotEmpty())
        assertTrue("название ≤ 60 символов", top.title.length <= 61)
    }

    @Test
    fun windowsDoNotOverlap() {
        val (env, lines) = synthetic()
        val res = Highlights.rankPodcast(env, step, lines, 30_000L, 3)
        for (i in res.indices) for (j in i + 1 until res.size) {
            assertTrue("окна $i и $j пересекаются", res[i].endMs <= res[j].startMs || res[j].endMs <= res[i].startMs)
        }
    }

    @Test
    fun keepRangesSkipLongSilence() {
        // 0–3 с речь, 3–5 с тишина (2 с), 5–8 с речь.
        val env = FloatArray((8_000 / step).toInt()) { i -> if (i * step in 3_000 until 5_000) 0f else 0.1f }
        val keeps = Highlights.keepRanges(env, step, 0L, 8_000L)
        assertEquals(2, keeps.size)
        assertTrue("тишина не должна попасть в куски", keeps.none { it.first < 4_800 && it.last > 3_200 })
        val kept = keeps.sumOf { it.last + 1 - it.first }
        assertTrue("после вырезания короче: $kept", kept < 8_000 - 1_500)
    }

    @Test
    fun shortPauseIsKept() {
        // Пауза 0,5 с — не режем.
        val env = FloatArray((6_000 / step).toInt()) { i -> if (i * step in 3_000 until 3_500) 0f else 0.1f }
        val keeps = Highlights.keepRanges(env, step, 0L, 6_000L)
        assertEquals(1, keeps.size)
    }

    @Test
    fun buildProjectLengthMatchesKeepRanges() {
        val f = File("/sdcard/Android/data/com.vibecut.app/files/vibecut_test.mp4")
        assumeTrue("нет тестового видео", f.isFile)
        val uri = Uri.fromFile(f)
        val src = Clip.load(ctx, uri)
        assumeTrue(src != null && src.sourceMs >= 7_000)
        val keeps = listOf(0L until 3_000L, 4_000L until 7_000L)
        val h = Highlight(0L, 7_000L, 0.9f, "Тест", emptyList(), keeps)
        val store = ProjectStore(ctx)
        // FILM: без Whisper, быстро.
        val p = runBlocking { Highlights.buildProject(ctx, uri, h, HighlightMode.FILM, store) }
        try {
            val total = Track.total(p.clips)
            assertTrue("длина $total ≈ 6000", abs(total - 6_000L) <= 150)
            assertTrue("у кусков есть ключи кадрирования", p.clips.all { it.keyframes.isNotEmpty() })
            assertTrue("проект сохранён", store.load(p.id) != null)
        } finally {
            store.delete(p.id)
        }
    }
}
