package com.vibecut.app

import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.ExportRes
import com.vibecut.app.export.ExportSettings
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.BeatSync
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.FxType
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Замер из промпта (1.6): ролик 30 с в 1080p — без эффектов и с пятью тяжёлыми эффектами на каждом клипе
 * (глубокое свечение, смаз движения с оптическим потоком, глитч, зум-удар на бит, 3D-тряска).
 * Ролик собран из кусков тестового видео. Не проверка, а цифры в журнал и в вывод instrument.
 */
@RunWith(AndroidJUnit4::class)
class ExportBenchmarkTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun export(clips: List<Clip>, beats: List<Long>): Long {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        val t0 = System.currentTimeMillis()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(clips, null, 1f, watermark = false, beatsMs = beats, settings = ExportSettings(res = ExportRes.P1080)) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        assertTrue("таймаут", latch.await(40, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
        return System.currentTimeMillis() - t0
    }

    private fun report(msg: String) {
        Log.i("ExportBenchmarkTest", msg)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", msg + "\n") })
    }

    @Test
    fun thirtySeconds1080pWithFiveHeavyEffects() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val base = Clip.load(ctx, Uri.fromFile(src))!!
        // Куски по ≤ 6 с подряд, пока не наберётся 30 с.
        val piece = minOf(6000L, base.sourceMs)
        val clips = ArrayList<Clip>()
        var total = 0L
        var id = 1L
        while (total < 30_000L) {
            val len = minOf(piece, 30_000L - total)
            clips += base.copy(id = id++, startMs = 0, endMs = len)
            total += len
        }
        val beats = (0L until total step 500L).toList() // 120 BPM
        val heavy = listOf(
            ClipEffect(type = FxType.DEEP_GLOW),
            ClipEffect(type = FxType.MOTION_BLUR),
            ClipEffect(type = FxType.GLITCH),
            ClipEffect(type = FxType.ZOOM_PUNCH, beat = BeatSync()),
            ClipEffect(type = FxType.SHAKE_3D),
        )
        val plainMs = export(clips, beats)
        val heavyMs = export(clips.map { it.copy(effects = heavy.map { e -> e.copy(id = com.vibecut.app.model.Fx.nextId()) }) }, beats)
        report("Экспорт ${total / 1000} с 1080p: без эффектов ${plainMs / 1000} с, с пятью тяжёлыми ${heavyMs / 1000} с (x%.1f к реальному времени)".format(heavyMs / total.toFloat()))
    }
}
