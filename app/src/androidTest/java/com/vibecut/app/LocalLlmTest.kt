package com.vibecut.app

import android.os.Bundle
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.Highlight
import com.vibecut.app.ai.Highlights
import com.vibecut.app.ai.LocalLlm
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * «Умный выбор» ИИ-нарезки: токенизатор совпадает с эталонной библиотекой tokenizers (номера токенов сняты
 * с того же tokenizer.json), модель отличает законченную интересную мысль от «воды», объединение оценок.
 * Файлы модели кладутся на устройство заранее (как после скачивания в приложении).
 */
@RunWith(AndroidJUnit4::class)
class LocalLlmTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun report(msg: String) {
        Log.i("LocalLlmTest", msg)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", msg + "\n") })
    }

    @Test
    fun tokenizerMatchesReference() {
        val f = File(LocalLlm.dir(ctx), "tokenizer.json")
        assumeTrue("нет tokenizer.json", f.exists())
        val t0 = System.currentTimeMillis()
        val tok = LocalLlm.Tokenizer(f)
        report("токенизатор загружен за ${System.currentTimeMillis() - t0} мс")
        val ref = mapOf(
            "Привет, мир! Это тест VibeCut." to intArrayOf(53645, 26991, 8178, 11, 137144, 0, 128868, 137901, 647, 23549, 37666, 13),
            "Hello world 2026: it's 9:16" to intArrayOf(9707, 1879, 220, 17, 15, 17, 21, 25, 432, 594, 220, 24, 25, 16, 21),
            "<|im_start|>user\nНасколько хорош?<|im_end|>\n" to intArrayOf(151644, 872, 198, 20195, 17953, 4793, 53470, 126825, 30, 151645, 198),
            "  двойные  пробелы\n\nи переносы" to intArrayOf(220, 73154, 16339, 42965, 220, 126963, 12121, 4552, 271, 1802, 27016, 5259, 22787, 4552),
            "Ёжик 🙂 ёлка" to intArrayOf(144323, 16964, 37722, 27484, 8839, 239, 3038, 13132),
        )
        for ((s, ids) in ref) {
            assertArrayEquals("«$s»", ids, tok.encode(s))
            assertEquals("обратно «$s»", s, tok.decode(ids))
        }
        for (d in 1..9) assertEquals(15 + d, tok.id("$d"))
    }

    @Test
    fun rerankMixesScores() {
        fun h(score: Float, start: Long) = Highlight(start, start + 1000, score, "t$start", listOf("Громко"), emptyList())
        val cands = listOf(h(0.9f, 0), h(0.85f, 2000), h(0.1f, 4000))
        // По правилам первый лучший, но нейросеть ставит ему 1 из 9, а второму 7 — второй выходит вперёд.
        val res = Highlights.rerank(cands, listOf(1f, 7f, 9f), 2)
        assertEquals(2, res.size)
        assertEquals(2000L, res[0].startMs)
        assertTrue(res[0].reasons.first().startsWith("Нейросеть: 7"))
        // Без оценок нейросети — порядок по правилам.
        assertEquals(listOf(0L, 2000L), Highlights.rerank(cands, listOf(null, null, null), 2).map { it.startMs })
    }

    @Test
    fun modelPrefersCompleteThought() {
        assumeTrue("модель не скачана", LocalLlm.isReady(ctx))
        val t0 = System.currentTimeMillis()
        LocalLlm.Model(ctx).use { m ->
            report("модель загружена за ${System.currentTimeMillis() - t0} мс")
            val good = "Я потерял все деньги в двадцать лет, и это лучшее, что со мной случилось. Потому что тогда я понял " +
                "три вещи о бизнесе, о которых никто не говорит новичкам. Первая: не начинайте с кредита. Вторая: " +
                "продайте первый товар до того, как его сделать. И третья, самая важная: считайте каждый день."
            val bad = "ну и вот, короче, значит это, как бы, да, ну там это самое, вот так вот, ну, это, в общем, да, ага, ну и"
            val t1 = System.currentTimeMillis()
            val g = m.rateMoment(good)
            val t2 = System.currentTimeMillis()
            val b = m.rateMoment(bad)
            val t3 = System.currentTimeMillis()
            report("оценка: мысль $g (${t2 - t1} мс, ${m.tok.encode(good).size} токенов), вода $b (${t3 - t2} мс)")
            assertTrue("законченная мысль ($g) не выше «воды» ($b)", g > b + 1f)
        }
    }
}
