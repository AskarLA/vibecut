package com.vibecut.app

import android.content.ContentUris
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.EnhanceCpu
import com.vibecut.app.export.EnhanceWeights
import com.vibecut.app.export.ExportQuality
import com.vibecut.app.export.ExportRes
import com.vibecut.app.export.ExportSettings
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Transform
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * ИИ-улучшение доходит до файла: кадр с сетью резче, а GPU-шейдер считает то же, что CPU-версия
 * (если перепутать ориентацию ядер или порядок mat4, расхождение будет большим).
 */
@RunWith(AndroidJUnit4::class)
class EnhanceTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Сеть учили чинить растянутый кадр: после неё он ближе к оригиналу и резче (CPU, без кодека). */
    @Test
    fun cpuRestoresUpscaledFrame() {
        assumeTrue("веса не обучены", EnhanceWeights.TRAINED)
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        val r = MediaMetadataRetriever().apply { setDataSource(src.path) }
        val orig = r.getFrameAtTime(700_000, MediaMetadataRetriever.OPTION_CLOSEST)!!.copy(Bitmap.Config.ARGB_8888, false)
        r.release()
        val small = Bitmap.createScaledBitmap(orig, orig.width / 3, orig.height / 3, true)
        val blurry = Bitmap.createScaledBitmap(small, orig.width, orig.height, true)
        val fixed = EnhanceCpu.apply(blurry, 1f)
        val e0 = diff(blurry, orig); val e1 = diff(fixed, orig)
        android.util.Log.i("EnhanceTest", "CPU: ошибка $e0 → $e1, резкость ${sharp(blurry)} → ${sharp(fixed)}")
        assertTrue("сеть не приблизила кадр к оригиналу: $e0 → $e1", e1 < e0 * 0.97f)
        assertTrue("резкость не выросла", sharp(fixed) > sharp(blurry) * 1.05f)
    }

    /**
     * Экспорт с приближением ×3 (мыло, как в шортсах из горизонтального видео): сеть делает кадр резче,
     * и шейдер считает то же, что CPU-версия (перепутанные ядра или mat4 дали бы большое расхождение).
     */
    @Test
    fun enhancedExportIsSharperAndMatchesCpu() {
        assumeTrue("веса не обучены", EnhanceWeights.TRAINED)
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue(src.exists())
        val zoom = listOf(Keyframe(0, Transform(0f, 0f, 3f, 0f), Easing.LINEAR))
        val clip = Clip.load(ctx, Uri.fromFile(src))!!.let { it.copy(startMs = 0, endMs = minOf(1500L, it.sourceMs), keyframes = zoom) }
        val plain = frame(export(clip, 0f))
        val enh = frame(export(clip, 1f))
        val cpu = EnhanceCpu.apply(plain, 1f)
        val sp = sharp(plain); val se = sharp(enh); val sc = sharp(cpu)
        val dCpu = diff(cpu, enh); val dPlain = diff(plain, enh)
        android.util.Log.i("EnhanceTest", "экспорт: резкость $sp → GPU $se, CPU $sc; GPU−CPU $dCpu, GPU−исходник $dPlain")
        assertTrue("резкость не выросла: $sp → GPU $se (CPU $sc)", se > sp * 1.05f)
        assertTrue("GPU и CPU расходятся: до CPU $dCpu, до исходника $dPlain", dCpu < dPlain * 0.7f)
    }

    private fun export(clip: Clip, enhance: Float): Uri {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(
                listOf(clip), null, 1f, watermark = false,
                settings = ExportSettings(res = ExportRes.P720, quality = ExportQuality.MAX), enhance = enhance,
            ) { s -> if (s !is Exporter.State.Running) { result = s; latch.countDown() } }
        }
        assertTrue("таймаут", latch.await(4, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
        return ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { c -> c.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
    }

    private fun frame(uri: Uri): Bitmap {
        val r = MediaMetadataRetriever().apply { setDataSource(ctx, uri) }
        val b = r.getFrameAtTime(700_000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        r.release()
        return b.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun luma(b: Bitmap): FloatArray {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return FloatArray(px.size) { val c = px[it]; (c shr 16 and 255) * 0.299f + (c shr 8 and 255) * 0.587f + (c and 255) * 0.114f }
    }

    /** Средний модуль лапласиана — чем резче кадр, тем больше. */
    private fun sharp(b: Bitmap): Float {
        val y = luma(b); val w = b.width; val h = b.height
        var s = 0.0
        for (j in 1 until h - 1) for (i in 1 until w - 1) {
            val k = j * w + i
            s += abs(4 * y[k] - y[k - 1] - y[k + 1] - y[k - w] - y[k + w])
        }
        return (s / ((w - 2) * (h - 2))).toFloat()
    }

    private fun diff(a: Bitmap, b: Bitmap): Float {
        val ya = luma(a); val yb = luma(b)
        var s = 0.0
        for (i in ya.indices) s += abs(ya[i] - yb[i])
        return (s / ya.size).toFloat()
    }
}
