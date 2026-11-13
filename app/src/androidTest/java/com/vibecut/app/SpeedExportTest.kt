package com.vibecut.app

import android.content.ContentUris
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.Clip
import com.vibecut.app.model.SpeedCurve
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Экспорт клипов с кривой скорости: длина результата должна совпасть с тем, что показывает таймлайн.
 * Тестовое видео (8 с, 720×1280) кладётся заранее в files/ приложения.
 */
@RunWith(AndroidJUnit4::class)
class SpeedExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun base(): Clip {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео $src", src.exists())
        return Clip.load(ctx, Uri.fromFile(src))!!
    }

    /** Экспортирует и возвращает длину файла в мс или текст ошибки. */
    private fun export(clip: Clip): Pair<Long?, String> {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        val exporter = Exporter(ctx)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            exporter.start(listOf(clip), music = null, clipVolume = 1f, watermark = false) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        if (!latch.await(3, TimeUnit.MINUTES)) return null to "таймаут"
        val r = result
        if (r !is Exporter.State.Done) return null to r.toString()
        val uri = ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { c -> c.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
        val m = MediaMetadataRetriever()
        m.setDataSource(ctx, uri)
        val d = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        m.release()
        return d to "ok"
    }

    @Test
    fun speedVariants() {
        val b = base()
        val flash = SpeedCurve.PRESETS.first { it.name == "Flash in" }
        val cases = listOf(
            "2x без обрезки" to b.copy(speed = SpeedCurve.constant(2f)),
            "Flash in без обрезки" to b.copy(speed = flash),
            "2x обрезка 2–6 с" to b.copy(startMs = 2000, endMs = 6000, speed = SpeedCurve.constant(2f)),
            "Flash in обрезка 2–6 с" to b.copy(startMs = 2000, endMs = 6000, speed = flash),
        )
        val fails = mutableListOf<String>()
        for ((name, clip) in cases) {
            val (actual, msg) = export(clip)
            Log.i("SpeedExportTest", "$name: ожидали ${clip.lengthMs}, получили $actual ($msg)")
            if (actual == null || abs(actual - clip.lengthMs) > 250) fails += "$name: ожидали ${clip.lengthMs}, получили $actual ($msg)"
        }
        assertTrue(fails.joinToString("\n"), fails.isEmpty())
    }
}
