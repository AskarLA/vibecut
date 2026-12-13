package com.vibecut.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.CloudAi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Облачный ИИ оценивает куски расшифровки. Нужны GEMINI_KEY в local.properties и интернет. */
@RunWith(AndroidJUnit4::class)
class CloudAiTest {
    @Test
    fun ratesMoments() = runBlocking {
        assumeTrue("нет ключа облачного ИИ", CloudAi.hasKey)
        val texts = listOf(
            // Сильный кусок: законченная история с выводом.
            "Я потерял первый бизнес за три месяца. Знаете почему? Я ни разу не спросил клиентов, нужен ли им мой продукт. " +
                "Потратил все деньги на рекламу, а покупать было некому. С тех пор я сначала продаю, а потом делаю.",
            // Слабый: обрывок без смысла.
            "ну и вот, да, это самое, короче, как я говорил, ну, в общем, ладно, давай дальше, там посмотрим",
            // Средний: польза, но без крючка.
            "Есть правило пятьдесят тридцать двадцать: половина дохода на нужное, тридцать процентов на желания, двадцать в накопления.",
        )
        val t0 = System.currentTimeMillis()
        val r = CloudAi.rateMoments(texts, query = "", english = false)
        val msg = "за ${System.currentTimeMillis() - t0} мс: " + r.mapIndexed { i, x -> "[$i] ${x?.score} «${x?.title}»" }.joinToString("; ")
        Log.i("CloudAiTest", msg)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("stream", msg + "\n") })
        assertEquals(3, r.size)
        r.forEach { assertNotNull("кусок без оценки", it); assertTrue("пустое название", it!!.title.isNotBlank()) }
        assertTrue("сильный кусок оценён ниже обрывка", r[0]!!.score > r[1]!!.score)
    }
}
