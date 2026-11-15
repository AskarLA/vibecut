package com.vibecut.app

import com.vibecut.app.model.Transitions
import com.vibecut.app.model.FxType
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Fx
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
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Настоящее растворение в экспорте: в середине наложения кадр — смесь конца A и начала B. */
@RunWith(AndroidJUnit4::class)
class DissolveExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun dissolveBlendsOutgoingAndIncoming() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val srcUri = Uri.fromFile(src)
        val base = Clip.load(ctx, srcUri)!!
        val clips = listOf(
            base.copy(id = 1, startMs = 0, endMs = 1500, transitionOut = Transition(TransitionType.DISSOLVE, 600)),
            // B залит белым эффектом «Вспышка»: тогда смесь видна по яркости однозначно,
            // даже если кадры тестового видео похожи друг на друга.
            base.copy(id = 2, startMs = 3000, endMs = 4500, effects = listOf(Fx.setValue(ClipEffect(type = FxType.FLASH), "amount", 0, 100f))),
        )
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(clips, music = null, clipVolume = 1f, watermark = false) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        assertTrue("экспорт не закончился", latch.await(5, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
        val uri = ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { c -> c.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }

        val r = MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        r.release()
        assertEquals("длительность", 3000.0, durMs.toDouble(), 100.0)

        // Яркость кадра в растворении = alpha·A + (1−alpha)·белый, alpha — та же формула, что в превью.
        fun lumaAt(b: Bitmap): Float {
            var sum = 0f
            for (y in 0 until b.height step 4) for (x in 0 until b.width step 4) {
                val c = b.getPixel(x, y); sum += .2126f * Color.red(c) + .7152f * Color.green(c) + .0722f * Color.blue(c)
            }
            return sum / ((b.height / 4) * (b.width / 4))
        }
        for (t in listOf(150L, 300L, 450L)) {
            val alpha = Transitions.dissolveAlpha(t, 600)
            val a = lumaAt(frame(srcUri, 1500 + t))
            val got = lumaAt(frame(uri, 1500 + t))
            val want = alpha * a + (1 - alpha) * 255f
            Log.i("DissolveExportTest", "t=$t alpha=$alpha A=$a ждали=$want получили=$got")
            assertEquals("смесь через $t мс после стыка", want.toDouble(), got.toDouble(), 18.0)
        }
        // До стыка — чистый A, после растворения — чистый белый B.
        val before = lumaAt(frame(uri, 1200)); val srcBefore = lumaAt(frame(srcUri, 1200))
        val after = lumaAt(frame(uri, 2300))
        Log.i("DissolveExportTest", "до стыка $before (исходник $srcBefore), после $after")
        assertEquals("до стыка", srcBefore.toDouble(), before.toDouble(), 8.0)
        assertTrue("после растворения не белый B: $after", after > 245f)
    }

    private fun frame(uri: Uri, ms: Long): Bitmap {
        val r = MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val f = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        r.release()
        return Bitmap.createScaledBitmap(f, 180, 320, true)
    }

    private fun average(a: Bitmap, b: Bitmap): Bitmap {
        val o = Bitmap.createBitmap(a.width, a.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            o.setPixel(
                x, y,
                Color.rgb(
                    (Color.red(p) + Color.red(q)) / 2,
                    (Color.green(p) + Color.green(q)) / 2,
                    (Color.blue(p) + Color.blue(q)) / 2,
                )
            )
        }
        return o
    }

    private fun diff(a: Bitmap, b: Bitmap): Float {
        var s = 0f
        var n = 0
        for (y in 0 until a.height step 4) for (x in 0 until a.width step 4) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            s += (abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))) / 3f
            n++
        }
        return s / n
    }
}
