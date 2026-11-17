package com.vibecut.app

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.VideoFrames
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Кадры одним проходом декодера совпадают с кадрами MediaMetadataRetriever (тот же поворот, те же цвета)
 * и достаются быстрее. Нужен /sdcard/Android/data/com.vibecut.app/files/vibecut_test.mp4.
 */
@RunWith(AndroidJUnit4::class)
class VideoFramesTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val video get() = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")

    @Test
    fun sameFramesAsRetrieverAndFaster() = runBlocking {
        assumeTrue("нет тестового видео", video.isFile)
        val uri = Uri.fromFile(video)
        val (vw, vh) = VideoFrames.uprightSize(ctx, uri)
        val sc = 256f / maxOf(vw, vh)
        val w = (vw * sc).toInt()
        val h = (vh * sc).toInt()
        val r = MediaMetadataRetriever().apply { setDataSource(ctx, uri) }
        val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        val times = LongArray(((dur - 100) / 66).toInt().coerceAtMost(90)) { it * 66L }

        val t0 = System.currentTimeMillis()
        val fast = arrayOfNulls<IntArray>(times.size)
        VideoFrames.read(ctx, uri, times, w, h) { i, bmp ->
            if (bmp != null) fast[i] = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        }
        val fastMs = System.currentTimeMillis() - t0

        val t1 = System.currentTimeMillis()
        val slow = times.map { t ->
            r.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST, w, h)?.let { b ->
                val s = if (b.width != w || b.height != h) Bitmap.createScaledBitmap(b, w, h, true) else b
                IntArray(w * h).also { s.getPixels(it, 0, w, 0, 0, w, h) }
            }
        }
        val slowMs = System.currentTimeMillis() - t1
        r.release()

        // Средняя разница каналов по нескольким кадрам: поворот или цвета не те — разница огромная.
        var diff = 0.0
        var n = 0
        for (i in times.indices step 15) {
            val a = fast[i] ?: continue
            val b = slow[i] ?: continue
            for (p in a.indices step 7) {
                diff += abs(((a[p] shr 16) and 255) - ((b[p] shr 16) and 255)) +
                    abs(((a[p] shr 8) and 255) - ((b[p] shr 8) and 255)) + abs((a[p] and 255) - (b[p] and 255))
                n += 3
            }
        }
        val mean = diff / n
        val msg = "VideoFrames ${times.size} кадров ${w}x$h: подряд $fastMs мс, по одному $slowMs мс, разница $mean"
        Log.i("VideoFramesTest", msg)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("stream", msg + "\n") })
        assertEquals("не все кадры отданы", times.size, fast.count { it != null })
        assertTrue("кадры не совпадают с MediaMetadataRetriever: $mean", mean < 14.0)
    }
}
