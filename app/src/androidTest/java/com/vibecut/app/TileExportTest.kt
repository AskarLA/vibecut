package com.vibecut.app

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Easing
import com.vibecut.app.model.FxType
import com.vibecut.app.model.KProp
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Transform
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * «Плитка» и новые свойства ключей в экспорте:
 *  - отъезд с поворотом без плитки открывает чёрные края, с плиткой — нет;
 *  - центр кадра с плиткой совпадает с обычным путём (Presentation + transformEffect);
 *  - прозрачность по ключам гасит главную дорожку в чёрный.
 */
@RunWith(AndroidJUnit4::class)
class TileExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun export(clips: List<Clip>): Uri {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(clips, music = null, clipVolume = 1f, watermark = false) { s ->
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
        return Bitmap.createScaledBitmap(f, 180, 320, true)
    }

    private fun luma(c: Int) = .2126f * Color.red(c) + .7152f * Color.green(c) + .0722f * Color.blue(c)

    /** Доля почти чёрных пикселей в полосе шириной band по краю кадра. */
    private fun blackEdges(b: Bitmap, band: Int = 6): Float {
        var n = 0
        var black = 0
        for (y in 0 until b.height) for (x in 0 until b.width) {
            if (x >= band && x < b.width - band && y >= band && y < b.height - band) continue
            n++
            if (luma(b.getPixel(x, y)) < 8f) black++
        }
        return black.toFloat() / n
    }

    private fun meanLuma(b: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Float {
        var s = 0f
        var n = 0
        for (y in y0 until y1 step 2) for (x in x0 until x1 step 2) { s += luma(b.getPixel(x, y)); n++ }
        return s / n
    }

    private fun centerDiff(a: Bitmap, b: Bitmap): Float {
        var s = 0f
        var n = 0
        for (y in 120 until 200 step 2) for (x in 60 until 120 step 2) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            s += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
            n += 3
        }
        return s / n
    }

    @Test
    fun tileHidesEdgesAndKeepsPosition() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val base = Clip.load(ctx, Uri.fromFile(src))!!.copy(id = 1, startMs = 0, endMs = 3000)
        // Отъезд до 50% с поворотом на 20°: обычный путь открывает поля со всех сторон.
        val keys = listOf(
            Keyframe(0, Transform(scale = 1f), Easing.LINEAR),
            Keyframe(3000, Transform(scale = 0.5f, rotation = 20f), Easing.LINEAR),
        )
        val plain = export(listOf(base.copy(keyframes = keys)))
        val tiled = export(listOf(base.copy(keyframes = keys, effects = listOf(ClipEffect(type = FxType.MOTION_TILE)))))

        for (t in listOf(1500L, 2500L)) {
            val p = frame(plain, t)
            val q = frame(tiled, t)
            val be = blackEdges(p)
            val bt = blackEdges(q)
            val cd = centerDiff(p, q)
            Log.i("TileExportTest", "t=$t чёрные края: без плитки=$be, с плиткой=$bt; разница в центре=$cd")
            assertTrue("t=$t: без плитки края должны быть чёрными ($be)", be > 0.5f)
            assertTrue("t=$t: с плиткой края чёрные ($bt)", bt < 0.02f)
            assertTrue("t=$t: центр с плиткой сдвинут относительно обычного пути ($cd)", cd < 6f)
        }
    }

    @Test
    fun opacityKeysFadeMainTrackToBlack() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val base = Clip.load(ctx, Uri.fromFile(src))!!.copy(id = 1, startMs = 0, endMs = 3000)
        val op = KProp.maskOf(KProp.OPACITY)
        val keys = listOf(Keyframe(0, Transform(opacity = 0.5f), Easing.HOLD, op), Keyframe(2900, Transform(opacity = 0.5f), Easing.HOLD, op))
        val plain = export(listOf(base))
        val faded = export(listOf(base.copy(keyframes = keys)))
        val a = frame(plain, 1500)
        val b = frame(faded, 1500)
        val la = meanLuma(a, 0, 0, a.width, a.height)
        val lb = meanLuma(b, 0, 0, b.width, b.height)
        Log.i("TileExportTest", "прозрачность 50%: яркость $la -> $lb")
        assertTrue("кадр не потемнел вдвое: $la -> $lb", abs(lb - la * 0.5f) < la * 0.12f + 4f)
    }
}
