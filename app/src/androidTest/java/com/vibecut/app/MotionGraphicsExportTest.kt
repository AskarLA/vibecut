package com.vibecut.app

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.Exporter
import com.vibecut.app.export.drawMotionLayers
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Motion
import com.vibecut.app.model.MotionLayer
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Анимации в экспорте совпадают с превью: кадр ролика с анимацией = кадр того же ролика без неё
 * + та же функция drawMotionLayers, которой рисует превью.
 */
@RunWith(AndroidJUnit4::class)
class MotionGraphicsExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun export(clips: List<Clip>, motion: List<MotionLayer>): Uri {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(clips, music = null, clipVolume = 1f, watermark = false, motion = motion) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        assertTrue("экспорт не закончился", latch.await(5, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
        return ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { c -> c.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
    }

    private fun frame(uri: Uri, ms: Long): Bitmap {
        val r = MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val f = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        r.release()
        return f.copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun small(b: Bitmap) = Bitmap.createScaledBitmap(b, 180, 320, true)

    /** Средняя разница по каналам 0..255. */
    private fun diff(a: Bitmap, b: Bitmap): Float {
        var s = 0f
        var n = 0
        for (y in 0 until a.height step 2) for (x in 0 until a.width step 2) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            s += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
            n += 3
        }
        return s / n
    }

    @Test
    fun exportedAnimationMatchesPreview() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val base = Clip.load(ctx, Uri.fromFile(src))!!
        val clips = listOf(base.copy(id = 1, startMs = 0, endMs = 4000))
        val motion = listOf(
            // Шторка чёрным: в середине закрывает весь кадр.
            Motion.newLayer("tr_wipe", 500, 4000),
            // Плашка с текстом и подпись — текст, плашки, раскрытие.
            Motion.newLayer("title_box", 1600, 4000, 2400).copy(texts = mapOf("title" to "Экспорт работает")),
            Motion.newLayer("counter_big", 1600, 4000, 2400).copy(y = 0.3f),
        )
        val plain = export(clips, emptyList())
        val withMotion = export(clips, motion)

        for (t in listOf(700L, 1020L, 1900L, 2500L, 3500L)) {
            val p = frame(plain, t)
            // Эталон: кадр без анимаций + рисунок превью поверх, в размере ролика.
            drawMotionLayers(Canvas(p), p.width, p.height, motion, t)
            val got = small(frame(withMotion, t))
            val want = small(p)
            val d = diff(got, want)
            val base0 = diff(got, small(frame(plain, t)))
            Log.i("MotionGraphicsExportTest", "t=$t разница с превью=$d, с роликом без анимации=$base0")
            assertTrue("t=$t: экспорт отличается от превью на $d", d < 10f)
            if (t != 3500L) assertTrue("t=$t: анимации в экспорте не видно ($base0)", base0 > 3f)
        }
        // В середине шторки кадр почти чёрный.
        val mid = small(frame(withMotion, 1020))
        var dark = 0
        for (y in 0 until mid.height step 4) for (x in 0 until mid.width step 4) if (Color.red(mid.getPixel(x, y)) < 30) dark++
        assertTrue("шторка не закрыла кадр", dark > (mid.height / 4) * (mid.width / 4) * 0.95f)
    }
}
