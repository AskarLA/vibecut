package com.vibecut.app

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import com.vibecut.app.ai.DepthMaps
import com.vibecut.app.export.DepthFrame
import com.vibecut.app.export.DepthGlEffect
import com.vibecut.app.model.Clip
import com.vibecut.app.model.FxType
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Карта глубины (Depth Anything V2 Small, ONNX) и шейдеры DEPTH_3D / DEPTH_BLUR. */
@RunWith(AndroidJUnit4::class)
class DepthTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val video get() = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")

    private fun span(a: ByteArray): Int {
        var lo = 255; var hi = 0
        for (b in a) { val v = b.toInt() and 0xFF; if (v < lo) lo = v; if (v > hi) hi = v }
        return hi - lo
    }

    @Test
    fun syntheticGradient() {
        assumeTrue("модели глубины нет в assets", DepthMaps.hasModel(ctx))
        // Диагональный градиент с «коробкой» в центре — глубина должна быть неоднородной.
        val w = 308; val h = 308
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val g = ((x + y) * 255 / (w + h)).coerceIn(0, 255)
            if (x in 100..200 && y in 100..200) 0xFF000000.toInt() or (200 shl 16) or (60 shl 8) else (0xFF shl 24) or (g shl 16) or (g shl 8) or g
        }
        val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        DepthMaps.estimate(ctx, bmp, 128, 128) // прогрев: создание сессии
        val t0 = System.currentTimeMillis()
        val d = DepthMaps.estimate(ctx, bmp, 128, 128)
        val ms = System.currentTimeMillis() - t0
        Log.i("DepthTest", "синтетика: карта 128x128 за $ms мс, размах ${span(d)}")
        assertTrue("размах глубины ${span(d)} <= 50", span(d) > 50)
    }

    @Test
    fun testVideoDepth() {
        assumeTrue("модели глубины нет в assets", DepthMaps.hasModel(ctx))
        assumeTrue("нет тестового видео", video.exists())
        val base = Clip.load(ctx, Uri.fromFile(video))!!
        val r = MediaMetadataRetriever()
        r.setDataSource(video.absolutePath)
        val f = r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        r.release()
        DepthMaps.estimate(ctx, f, 144, 256)
        val t0 = System.currentTimeMillis()
        val d = DepthMaps.estimate(ctx, f, 144, 256)
        Log.i("DepthTest", "видео: кадр ${f.width}x${f.height} -> карта 144x256 за ${System.currentTimeMillis() - t0} мс, размах ${span(d)}")
        assertTrue("размах глубины ${span(d)} <= 50", span(d) > 50)

        // Полный анализ секунды видео с кэшем и чтением карт по времени.
        val clip = base.copy(startMs = 0, endMs = minOf(1000L, base.sourceMs))
        val t1 = System.currentTimeMillis()
        runBlocking { DepthMaps.analyze(ctx, clip) { } }
        Log.i("DepthTest", "analyze 1 с: ${System.currentTimeMillis() - t1} мс")
        assertTrue(DepthMaps.isReady(ctx, clip))
        val dm = DepthMaps.depthAt(ctx, clip, 300)
        assertNotNull(dm)
        assertTrue("доля смешивания ${dm!!.mix}", dm.mix in 0f..1f)
    }

    private fun fakeDepth(): DepthMaps.Depth {
        val w = 64; val h = 64
        fun map(shift: Int): ByteBuffer {
            val b = ByteBuffer.allocateDirect(w * h)
            for (y in 0 until h) for (x in 0 until w) b.put(((x * 255 / (w - 1) + shift) % 256).toByte())
            b.rewind()
            return b
        }
        return DepthMaps.Depth(w, h, map(0), map(20), 0.5f)
    }

    private fun exportWith(type: FxType, values: Map<String, Float>) {
        assumeTrue("нет тестового видео", video.exists())
        val clip = Clip.load(ctx, Uri.fromFile(video))!!.let { it.copy(startMs = 0, endMs = minOf(500L, it.sourceMs)) }
        val depth = fakeDepth()
        val fx = DepthGlEffect(type) { us -> DepthFrame(depth, values, us / 1000) }
        val item = EditedMediaItem.Builder(clip.toMediaItem()).setRemoveAudio(true).setEffects(Effects(emptyList(), listOf(fx))).build()
        val out = File(ctx.cacheDir, "depth_${type.name}.mp4").also { it.delete() }
        val latch = CountDownLatch(1)
        var error: ExportException? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Transformer.Builder(ctx).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) { latch.countDown() }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    error = exportException; latch.countDown()
                }
            }).build().start(item, out.absolutePath)
        }
        assertTrue("экспорт не закончился", latch.await(3, TimeUnit.MINUTES))
        assertTrue("экспорт упал: ${error?.errorCodeName} ${error?.message}", error == null)
        assertTrue("пустой файл", out.length() > 1000)
        out.delete()
    }

    @Test
    fun export3d() = exportWith(FxType.DEPTH_3D, mapOf("amount" to 80f, "angle" to 90f))

    @Test
    fun exportBlur() = exportWith(FxType.DEPTH_BLUR, mapOf("amount" to 80f, "focus" to 20f))
}
