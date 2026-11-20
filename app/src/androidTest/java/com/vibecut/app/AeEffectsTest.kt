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
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Fx
import com.vibecut.app.model.FxType
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Эффекты в духе AE: все шейдеры собираются на GPU, экспорт проходит, кадр меняется.
 * Каждый эффект — на своём куске по 0,5 с; кадр из середины куска сравнивается с исходником.
 */
@RunWith(AndroidJUnit4::class)
class AeEffectsTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fx(type: FxType, vararg v: Pair<String, Float>): ClipEffect {
        var e = ClipEffect(type = type)
        v.forEach { (k, x) -> e = Fx.setValue(e, k, 0, x) }
        return e
    }

    @Test
    fun aeEffectsExportAndChangeFrames() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val base = Clip.load(ctx, Uri.fromFile(src))!!
        // Эффекты, у которых кадр должен заметно отличаться от исходника в любой момент.
        val visible = listOf(
            fx(FxType.WAVE_WARP, "amount" to 100f),
            fx(FxType.TURBULENT, "amount" to 100f),
            fx(FxType.FISHEYE, "amount" to 100f),
            fx(FxType.KALEIDA, "segments" to 6f),
            fx(FxType.MIRROR, "axis" to 2f),
            fx(FxType.DEEP_GLOW, "amount" to 300f, "threshold" to 20f, "tint" to 100f),
            fx(FxType.LIGHT_RAYS, "amount" to 200f),
        )
        // Эффекты во времени: проверяем, что шейдер собрался и экспорт прошёл.
        val timed = listOf(
            fx(FxType.TWITCH, "amount" to 100f),
            fx(FxType.STROBE, "amount" to 100f),
            fx(FxType.ECHO, "amount" to 90f),
            fx(FxType.POSTERIZE_TIME, "fps" to 4f),
        )
        val all = visible + timed
        val clips = all.mapIndexed { i, e -> base.copy(id = i + 1L, startMs = i * 500L, endMs = i * 500L + 500, effects = listOf(e)) }

        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(clips, music = null, clipVolume = 1f, watermark = false) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        assertTrue("экспорт не закончился", latch.await(6, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)

        val uri = ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { c -> c.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }

        val fails = ArrayList<String>()
        visible.forEachIndexed { i, e ->
            val t = i * 500L + 250
            val d = diff(frame(Uri.fromFile(src), t), frame(uri, t))
            Log.i("AeEffectsTest", "${e.type.title}: разница $d")
            if (d < 6f) fails += "${e.type.title} не изменил кадр (разница $d)"
        }
        assertTrue(fails.joinToString("\n"), fails.isEmpty())
    }

    private fun frame(uri: Uri, ms: Long): Bitmap {
        val r = MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val f = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        r.release()
        return Bitmap.createScaledBitmap(f, 180, 320, true)
    }

    /** Средняя разница каналов, 0..255. */
    private fun diff(a: Bitmap, b: Bitmap): Float {
        var s = 0f
        var n = 0
        for (y in 0 until a.height step 3) for (x in 0 until a.width step 3) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            s += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
            n += 3
        }
        return s / n
    }
}
