package com.vibecut.app

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.FxFrame
import com.vibecut.app.export.FxGlEffect
import com.vibecut.app.export.composeVideo
import com.vibecut.app.export.layerSequences
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.FxType
import com.vibecut.app.model.OverlayClip
import com.vibecut.app.model.Transform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Слои в экспорте. Часть 1 — опыт: какой вход компоновщика рисуется сверху и работает ли альфа
 * у верхнего входа. Часть 2 — настоящие слои (layerSequences + composeVideo): положение, прозрачность,
 * прозрачные поля при вписывании, порядок рядов.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class LayerExportTest {
    private val tag = "LayerExportTest"
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val src get() = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")

    // ---------- помощники ----------

    /** Однотонный кадр: «Вспышка» даёт белый, RgbAdjustment оставляет нужные каналы; кадр во весь экран. */
    private fun solid(r: Float, g: Float, b: Float): List<Effect> = listOf(
        FxGlEffect(FxType.FLASH) { FxFrame(mapOf("amount" to 100f)) },
        RgbAdjustment.Builder().setRedScale(r).setGreenScale(g).setBlueScale(b).build(),
        Presentation.createForWidthAndHeight(1080, 1920, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP),
    )

    private fun item(startMs: Long, endMs: Long, fx: List<Effect>): EditedMediaItem =
        EditedMediaItem.Builder(
            MediaItem.Builder().setUri(Uri.fromFile(src))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build()
                ).build()
        ).setRemoveAudio(true).setEffects(Effects(emptyList(), fx)).build()

    private fun videoSeq(startMs: Long, endMs: Long, fx: List<Effect>): EditedMediaItemSequence =
        EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO)).addItem(item(startMs, endMs, fx)).build()

    private fun export(c: Composition): File {
        val out = File(ctx.cacheDir, "layer_test_${System.nanoTime()}.mp4")
        val latch = CountDownLatch(1)
        var error: ExportException? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val t = Transformer.Builder(ctx)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) = latch.countDown()
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        error = exportException; latch.countDown()
                    }
                }).build()
            t.start(c, out.absolutePath)
        }
        assertTrue("экспорт не закончился", latch.await(5, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $error", error == null)
        return out
    }

    private fun frame(f: File, ms: Long): Bitmap {
        val r = MediaMetadataRetriever()
        r.setDataSource(f.absolutePath)
        val b = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        r.release()
        return b
    }

    /** Средний цвет квадрата 7×7 вокруг точки (fx, fy) в долях кадра. */
    private fun px(b: Bitmap, fx: Float, fy: Float): IntArray {
        val cx = (b.width * fx).toInt(); val cy = (b.height * fy).toInt()
        var r = 0; var g = 0; var bl = 0; var n = 0
        for (y in (cy - 3).coerceAtLeast(0)..(cy + 3).coerceAtMost(b.height - 1))
            for (x in (cx - 3).coerceAtLeast(0)..(cx + 3).coerceAtMost(b.width - 1)) {
                val c = b.getPixel(x, y); r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++
            }
        return intArrayOf(r / n, g / n, bl / n)
    }

    private fun isRed(p: IntArray) = p[0] > 190 && p[1] < 80 && p[2] < 80
    private fun isGreen(p: IntArray) = p[1] > 150 && p[0] < 90 && p[2] < 90
    private fun isBlue(p: IntArray) = p[2] > 150 && p[0] < 90 && p[1] < 90
    private fun isWhite(p: IntArray) = p.all { it > 215 }

    private fun settings(alphaOfInput0: Float): VideoCompositorSettings = object : VideoCompositorSettings {
        override fun getOutputSize(inputSizes: List<Size>) = Size(1080, 1920)
        override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings =
            StaticOverlaySettings.Builder().apply { if (inputId == 0) setAlphaScale(alphaOfInput0) }.build()
    }

    // ---------- часть 1: порядок слоёв компоновщика ----------

    @Test
    fun compositorZOrderExperiment() {
        assertTrue("нет тестового видео", src.exists())
        fun three() = listOf(
            videoSeq(0, 1000, solid(1f, 0f, 0f)),   // вход 0 — красный
            videoSeq(0, 1000, solid(0f, 1f, 0f)),   // вход 1 — зелёный
            videoSeq(0, 1000, solid(0f, 0f, 1f)),   // вход 2 — синий
        )
        val f1 = export(Composition.Builder(three()).setVideoCompositorSettings(settings(1f)).build())
        val p1 = px(frame(f1, 500), .5f, .5f)
        Log.i(tag, "ПОРЯДОК: центр при стандартных настройках = ${p1.toList()} (красный = вход 0 сверху, синий = последний сверху)")
        assertTrue("сверху должен быть вход 0: ${p1.toList()}", isRed(p1))

        // Альфа у верхнего входа: красный 50% поверх зелёного.
        val f2 = export(Composition.Builder(three()).setVideoCompositorSettings(settings(0.5f)).build())
        val p2 = px(frame(f2, 500), .5f, .5f)
        Log.i(tag, "ПОРЯДОК: альфа 0.5 у входа 0 = ${p2.toList()} (ждём смесь красного и зелёного)")
        assertTrue("альфа верхнего входа не работает: ${p2.toList()}", p2[0] > 70 && p2[1] > 70 && p2[2] < 80)
    }

    // ---------- часть 2: настоящие слои ----------

    @Test
    fun layersPositionOpacityAndRows() {
        assertTrue("нет тестового видео", src.exists())
        val uri = Uri.fromFile(src)
        // Форма исходника: поля вписывания проверяем только у видео, заметно шире 9:16.
        val mr = MediaMetadataRetriever().apply { setDataSource(src.absolutePath) }
        var w = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toFloat()
        var h = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toFloat()
        val rot = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0
        mr.release()
        if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
        val aspect = w / h
        Log.i(tag, "исходник ${w.toInt()}x${h.toInt()} aspect=$aspect")

        fun clip(row: Int, at: Long, tr: Transform = Transform.IDENTITY, opacity: Float = 1f) =
            OverlayClip(uri = uri, sourceMs = 1000, startMs = 0, endMs = 1000, atMs = at, row = row, transform = tr, opacity = opacity)

        val layers = listOf(
            clip(row = 0, at = 0, opacity = 0.5f),                              // белый на всю рамку, 50%
            clip(row = 0, at = 1000, tr = Transform(scale = 0.5f)),             // белый вдвое меньше
            clip(row = 1, at = 1000, tr = Transform(scale = 0.25f)),            // зелёный ещё меньше, ряд выше
        )
        val seqs = layerSequences(
            layers, 2000, ColorGrade.NEUTRAL, volume = { emptyList() },
            preEffects = { c ->
                listOf(
                    FxGlEffect(FxType.FLASH) { FxFrame(mapOf("amount" to 100f)) },
                    // ряд 1 — зелёный, ряд 0 — белый
                    RgbAdjustment.Builder().setRedScale(if (c.row == 1) 0f else 1f).setBlueScale(if (c.row == 1) 0f else 1f).build(),
                )
            },
        )
        assertEquals("по дорожке на ряд", 2, seqs.size)
        val main = videoSeq(0, 2000, solid(1f, 0f, 0f)) // красный фон
        val (list, comp) = composeVideo(main, null, emptyList(), layers, seqs)
        val file = export(Composition.Builder(list).setVideoCompositorSettings(comp).build())

        // 0.5 с: белый слой 50% над красным: R≈255, G≈B≈128.
        val f1 = frame(file, 500)
        val mid = px(f1, .5f, .5f)
        Log.i(tag, "СЛОЙ: непрозрачность 0.5, центр = ${mid.toList()} (ждём ~255,128,128)")
        assertTrue("центр не смесь белого и красного: ${mid.toList()}", mid[0] > 200 && mid[1] in 85..175 && mid[2] in 85..175)
        if (aspect > 0.6f) {
            val bar = px(f1, .5f, .02f)
            Log.i(tag, "СЛОЙ: поле вписывания (аспект $aspect) = ${bar.toList()} (ждём красный фон основной)")
            assertTrue("поле вписывания не прозрачное: ${bar.toList()}", isRed(bar))
        }

        // 1.5 с: белый слой 0.5 масштаба, зелёный над ним в центре, снаружи красный.
        val f2 = frame(file, 1500)
        val centre = px(f2, .5f, .5f)
        val whiteSide = px(f2, .32f, .5f)
        val outside = px(f2, .1f, .5f)
        Log.i(tag, "СЛОЙ: 1.5с центр=${centre.toList()} бок=${whiteSide.toList()} снаружи=${outside.toList()}")
        assertTrue("центр должен быть зелёным слоем ряда 1: ${centre.toList()}", isGreen(centre))
        assertTrue("белый слой ряда 0 (масштаб 0.5) не виден сбоку: ${whiteSide.toList()}", isWhite(whiteSide))
        assertTrue("за слоем должна быть основная дорожка: ${outside.toList()}", isRed(outside))
    }
}
