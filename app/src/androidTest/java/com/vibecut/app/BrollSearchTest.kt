package com.vibecut.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.Broll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Поиск вставок в стоке по-русски и скачивание первого ролика. Нужны ключ в local.properties и интернет. */
@RunWith(AndroidJUnit4::class)
class BrollSearchTest {
    @Test
    fun searchAndDownload() = runBlocking {
        assumeTrue("нет ключа стоков", Broll.hasKey)
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val res = Broll.search("телефон")
        val msg = "${Broll.sourceName}: найдено ${res.size}, первый ${res.firstOrNull()?.let { "${it.width}x${it.height}, ${it.durationSec} с" }}"
        Log.i("BrollSearchTest", msg)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("stream", msg + "\n") })
        assertTrue("ничего не нашлось", res.isNotEmpty())
        assertTrue("нет превью", Broll.thumb(res.first().thumbUrl) != null)
        val f = Broll.download(ctx, res.first()) {}
        assertTrue("файл не скачался", f.length() > 100_000)
    }
}
