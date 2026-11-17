package com.vibecut.app

import android.content.ContentUris
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.ExportQuality
import com.vibecut.app.export.ExportRes
import com.vibecut.app.export.ExportSettings
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.Clip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Параметры экспорта доходят до файла: размер кадра, частота кадров, исходная частота не теряет кадров. */
@RunWith(AndroidJUnit4::class)
class ExportSettingsTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun clip(): Clip {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео $src", src.exists())
        return Clip.load(ctx, Uri.fromFile(src))!!.let { it.copy(startMs = 0, endMs = minOf(3000L, it.sourceMs)) }
    }

    private class Info(val w: Int, val h: Int, val frames: Int, val ms: Long) {
        val fps get() = frames * 1000f / ms
        override fun toString() = "${w}x$h, $frames кадров за $ms мс (${"%.1f".format(fps)} к/с)"
    }

    private fun export(c: Clip, s: ExportSettings): Info {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(listOf(c), music = null, clipVolume = 1f, watermark = true, settings = s) { st ->
                if (st !is Exporter.State.Running) { result = st; latch.countDown() }
            }
        }
        assertTrue("таймаут", latch.await(4, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
        val uri = ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { cur -> cur.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cur.getLong(0)) }
        val m = MediaMetadataRetriever()
        m.setDataSource(ctx, uri)
        var w = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
        var h = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
        val rot = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
        val frames = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)!!.toInt()
        val ms = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        m.release()
        return Info(w, h, frames, ms)
    }

    private fun sourceFps(c: Clip): Float {
        val m = MediaMetadataRetriever()
        m.setDataSource(ctx, c.uri)
        val frames = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)!!.toInt()
        val ms = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        m.release()
        return frames * 1000f / ms
    }

    @Test
    fun p720at24() {
        val i = export(clip(), ExportSettings(res = ExportRes.P720, fps = 24, quality = ExportQuality.SMALL))
        android.util.Log.i("ExportSettingsTest", "720p 24: $i")
        assertEquals(720, i.w)
        assertEquals(1280, i.h)
        assertEquals("частота кадров: $i", 24f, i.fps, 2f)
    }

    @Test
    fun p1080at30KeepsAllFrames() {
        val c = clip()
        val src = sourceFps(c)
        val i = export(c, ExportSettings(res = ExportRes.P1080, fps = 30))
        android.util.Log.i("ExportSettingsTest", "1080p 30 (исходник ${"%.1f".format(src)} к/с): $i")
        assertEquals(1080, i.w)
        assertEquals(1920, i.h)
        // Исходник ≤ 30 к/с — прореживание не должно выкидывать кадры.
        assertEquals("частота кадров: $i", minOf(src, 30f), i.fps, 2f)
    }
}
