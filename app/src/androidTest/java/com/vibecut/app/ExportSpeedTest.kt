package com.vibecut.app

import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.ExportRes
import com.vibecut.app.export.ExportSettings
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.Clip
import com.vibecut.app.model.KaraokeMode
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Замер экспорта: тот же клип без текста и с субтитрами-караоке (текст меняется каждый кадр). */
@RunWith(AndroidJUnit4::class)
class ExportSpeedTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun export(clip: Clip, texts: List<TextLayer>): Long {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        val t0 = System.currentTimeMillis()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(listOf(clip), null, 1f, watermark = false, texts = texts, settings = ExportSettings(res = ExportRes.P720)) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        assertTrue("таймаут", latch.await(6, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
        return System.currentTimeMillis() - t0
    }

    @Test
    fun karaokeSubtitlesCost() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        val clip = Clip.load(ctx, Uri.fromFile(src))!!
        val subs = (0 until (clip.lengthMs / 1000).toInt()).map { i ->
            TextLayers.subtitle(i + 1L, "слово номер $i тут", i * 1000L, i * 1000L + 1000).copy(
                karaoke = KaraokeMode.BOX, wordTimes = listOf(i * 1000L, i * 1000L + 250, i * 1000L + 500, i * 1000L + 750),
            )
        }
        val plain = export(clip, emptyList())
        val withSubs = export(clip, subs)
        val msg = "Экспорт ${clip.lengthMs} мс: без текста $plain мс, с караоке $withSubs мс"
        Log.i("ExportSpeedTest", msg)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("stream", msg + "\n") })
    }
}
