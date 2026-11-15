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
import com.vibecut.app.model.Fx
import com.vibecut.app.model.FxType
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
 * Шейдерные эффекты в экспорте: каждый клип со своим эффектом, кадр из середины клипа
 * сравниваем с тем же кадром исходника. Заодно проверяем, что все шейдеры собираются на GPU.
 */
@RunWith(AndroidJUnit4::class)
class FxExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fx(type: FxType, vararg v: Pair<String, Float>): ClipEffect {
        var e = ClipEffect(type = type)
        v.forEach { (k, x) -> e = Fx.setValue(e, k, 0, x) }
        return e
    }

    @Test
    fun effectsChangeFrames() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val base = Clip.load(ctx, Uri.fromFile(src))!!
        val zoom = listOf(Keyframe(0, Transform(scale = 1f), Easing.LINEAR), Keyframe(1000, Transform(scale = 2.5f)))
        val clips = listOf(
            base.copy(id = 1, startMs = 0, endMs = 1000, effects = listOf(fx(FxType.FLASH, "amount" to 100f))),
            base.copy(id = 2, startMs = 1000, endMs = 2000, effects = listOf(fx(FxType.BLUR, "radius" to 100f))),
            base.copy(
                id = 3, startMs = 2000, endMs = 3000,
                effects = listOf(fx(FxType.GLOW, "amount" to 200f, "threshold" to 30f), fx(FxType.RGB_SPLIT, "amount" to 100f), fx(FxType.GRAIN, "amount" to 100f))
            ),
            base.copy(
                id = 4, startMs = 3000, endMs = 4000, keyframes = zoom,
                effects = listOf(fx(FxType.MOTION_BLUR, "amount" to 200f), fx(FxType.ZOOM_BLUR, "amount" to 60f))
            ),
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

        val o = (0..3).map { frame(Uri.fromFile(src), it * 1000L + 500) }
        val e = (0..3).map { frame(uri, it * 1000L + 500) }
        // Кадры для просмотра глазами, если тест упадёт.
        for (i in 0..3) {
            File(ctx.getExternalFilesDir(null), "fx_src_$i.png").outputStream().use { o[i].compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(ctx.getExternalFilesDir(null), "fx_out_$i.png").outputStream().use { e[i].compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        for (i in 0..3) Log.i("FxExportTest", "клип ${i + 1}: яркость ${luma(o[i])}→${luma(e[i])} резкость ${sharp(o[i])}→${sharp(e[i])} разница ${diff(o[i], e[i])}")

        assertTrue("вспышка не залила кадр белым", luma(e[0]) > 225)
        assertTrue("размытие не смягчило кадр", sharp(e[1]) < sharp(o[1]) * 0.6f)
        assertTrue("свечение/RGB/зерно не изменили кадр", diff(o[2], e[2]) > 8f)
        // Зум сам по себе делает кадр «крупнее» и мягче, поэтому порог строгий: смаз в движении сильно режет резкость.
        assertTrue("смаз движения не смазал кадр", sharp(e[3]) < sharp(o[3]) * 0.5f)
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
