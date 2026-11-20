package com.vibecut.app

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.ExportRes
import com.vibecut.app.export.ExportSettings
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.AdjustLayer
import com.vibecut.app.model.Clip
import com.vibecut.app.model.FrameFormat
import com.vibecut.app.model.LookState
import com.vibecut.app.model.Looks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Формат кадра, лук и корректирующий слой доходят до файла: 16:9 даёт 1280×720 при 720p,
 * корректирующий слой («Нуар») меняет цвет только на своём отрезке.
 */
@RunWith(AndroidJUnit4::class)
class LookExportTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun formatAndAdjustLayer() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue(src.exists())
        val clip = Clip.load(ctx, Uri.fromFile(src))!!.let { it.copy(startMs = 0, endMs = minOf(2000L, it.sourceMs)) }
        val noir = Looks.PRESETS.first { it.id == "noir" }
        val layer = AdjustLayer(atMs = 1000, endMs = 2000, look = LookState(noir.id, noir.params, 1f))
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(
                listOf(clip), null, 1f, watermark = false, settings = ExportSettings(res = ExportRes.P720),
                format = FrameFormat.HORIZONTAL, adjustLayers = listOf(layer),
            ) { s -> if (s !is Exporter.State.Running) { result = s; latch.countDown() } }
        }
        assertTrue("таймаут", latch.await(4, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
        val uri = ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { c -> c.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
        val r = MediaMetadataRetriever().apply { setDataSource(ctx, uri) }
        var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
        var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
        assertEquals(1280, w)
        assertEquals(720, h)
        // До слоя кадр цветной, на слое «Нуар» — почти серый.
        val before = sat(r.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST)!!)
        val during = sat(r.getFrameAtTime(1500_000, MediaMetadataRetriever.OPTION_CLOSEST)!!)
        r.release()
        assertTrue("корректирующий слой не перекрасил кадр: $before → $during", during < before * 0.5f)
    }

    /** Средняя насыщенность (разброс каналов) — у ч/б кадра близка к нулю. */
    private fun sat(b: Bitmap): Float {
        val s = Bitmap.createScaledBitmap(b, 160, 90, true)
        var sum = 0f
        for (y in 0 until s.height step 2) for (x in 0 until s.width step 2) {
            val c = s.getPixel(x, y)
            val mx = maxOf(Color.red(c), Color.green(c), Color.blue(c)); val mn = minOf(Color.red(c), Color.green(c), Color.blue(c))
            sum += abs(mx - mn)
        }
        return sum / (s.width * s.height / 4)
    }
}
