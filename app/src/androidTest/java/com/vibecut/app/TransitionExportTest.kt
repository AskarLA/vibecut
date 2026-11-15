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
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Переходы в экспорте: у стыка кадр меняется, в середине клипа — нет. Заодно шейдер собирается на GPU. */
@RunWith(AndroidJUnit4::class)
class TransitionExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun transitionsChangeFramesNearCuts() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val base = Clip.load(ctx, Uri.fromFile(src))!!
        val clips = listOf(
            base.copy(id = 1, startMs = 0, endMs = 1000, transitionOut = Transition(TransitionType.FLASH, 600)),
            base.copy(id = 2, startMs = 1000, endMs = 2000, transitionOut = Transition(TransitionType.WHIP_LEFT, 600)),
            base.copy(id = 3, startMs = 2000, endMs = 3000, transitionOut = Transition(TransitionType.GLITCH, 600)),
            base.copy(id = 4, startMs = 3000, endMs = 4000),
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

        // Кадр почти на стыке, кадр из середины клипа (там перехода быть не должно).
        val atFlash = frame(uri, 980); val srcFlash = frame(Uri.fromFile(src), 980)
        val atWhip = frame(uri, 1960); val srcWhip = frame(Uri.fromFile(src), 1960)
        val atGlitch = frame(uri, 2960); val srcGlitch = frame(Uri.fromFile(src), 2960)
        val mid = frame(uri, 500); val srcMid = frame(Uri.fromFile(src), 500)
        Log.i("TransitionExportTest", "вспышка ${luma(atFlash)}, хлыст ${diff(srcWhip, atWhip)} резкость ${sharp(srcWhip)}→${sharp(atWhip)}, глитч ${diff(srcGlitch, atGlitch)}, середина ${diff(srcMid, mid)}")
        assertTrue("вспышка не осветлила стык", luma(atFlash) > luma(srcFlash) + 60)
        assertTrue("хлыст не сдвинул и не смазал кадр", diff(srcWhip, atWhip) > 15f)
        assertTrue("глитч не изменил кадр", diff(srcGlitch, atGlitch) > 8f)
        assertTrue("в середине клипа кадр изменился", diff(srcMid, mid) < 12f)
    }

    private fun frame(uri: Uri, ms: Long): Bitmap {
        val r = MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val f = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        r.release()
        return Bitmap.createScaledBitmap(f, 180, 320, true)
    }

    private fun l(c: Int) = .2126f * Color.red(c) + .7152f * Color.green(c) + .0722f * Color.blue(c)
    private fun luma(b: Bitmap): Float {
        var s = 0f
        for (y in 0 until b.height step 4) for (x in 0 until b.width step 4) s += l(b.getPixel(x, y))
        return s / ((b.height / 4) * (b.width / 4))
    }

    /**
     * «Энергия» резких краёв: средний КВАДРАТ перепада яркости соседних пикселей. Простая сумма перепадов
     * при размытии ровных полос почти не меняется (край просто растягивается), а квадрат падает.
     */
    private fun sharp(b: Bitmap): Float {
        var s = 0f
        var n = 0
        for (y in 20 until b.height - 20 step 2) for (x in 20 until b.width - 21 step 2) {
            val d = l(b.getPixel(x, y)) - l(b.getPixel(x + 1, y)); s += d * d; n++
        }
        return s / n
    }

    private fun diff(a: Bitmap, b: Bitmap): Float {
        var s = 0f
        var n = 0
        for (y in 0 until a.height step 4) for (x in 0 until a.width step 4) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            s += (abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))) / 3f; n++
        }
        return s / n
    }
}
