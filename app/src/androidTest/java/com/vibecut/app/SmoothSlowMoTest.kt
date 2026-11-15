package com.vibecut.app

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.SmoothSlowMoEffect
import com.vibecut.app.model.Clip
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Замедление 0.25× первых 2 с: с SmoothSlowMoEffect кадров должно быть сильно больше, длина та же (~8 с). */
@RunWith(AndroidJUnit4::class)
class SmoothSlowMoTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private class Result(val frames: Int, val durationMs: Long)

    private fun export(smooth: Boolean): Result {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео $src", src.exists())
        val clip = Clip.load(ctx, Uri.fromFile(src))!!.copy(startMs = 0, endMs = 2000)
        val out = File(ctx.cacheDir, "smooth_${smooth}_${System.currentTimeMillis()}.mp4")
        val speed = object : SpeedProvider {
            override fun getSpeed(timeUs: Long) = 0.25f
            override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
        }
        val effects = if (smooth) listOf(SmoothSlowMoEffect(30f) { 1f }) else emptyList()
        val item = EditedMediaItem.Builder(clip.toMediaItem())
            .setEffects(Effects(emptyList(), effects))
            .setSpeed(speed)
            .build()
        val composition = Composition.Builder(
            EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO)).addItem(item).build()
        ).build()

        val latch = CountDownLatch(1)
        var error: ExportException? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Transformer.Builder(ctx)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) = latch.countDown()
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        error = exportException
                        latch.countDown()
                    }
                })
                .build()
                .start(composition, out.absolutePath)
        }
        assertTrue("таймаут экспорта", latch.await(4, TimeUnit.MINUTES))
        assertTrue("ошибка экспорта: $error", error == null)

        val ex = MediaExtractor()
        ex.setDataSource(out.absolutePath)
        val track = (0 until ex.trackCount).first {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/")
        }
        val durUs = ex.getTrackFormat(track).getLong(MediaFormat.KEY_DURATION)
        ex.selectTrack(track)
        var n = 0
        while (ex.sampleTime >= 0) { n++; if (!ex.advance()) break }
        ex.release()
        out.delete()
        return Result(n, durUs / 1000)
    }

    @Test
    fun smoothHasMoreFrames() {
        val plain = export(false)
        val smooth = export(true)
        Log.i("SmoothSlowMoTest", "обычный: ${plain.frames} кадров, ${plain.durationMs} мс; плавный: ${smooth.frames} кадров, ${smooth.durationMs} мс")
        assertTrue("кадров: ${smooth.frames} против ${plain.frames}", smooth.frames >= plain.frames * 3)
        assertTrue("длина обычного ${plain.durationMs}", abs(plain.durationMs - 8000) < 600)
        assertTrue("длина плавного ${smooth.durationMs}", abs(smooth.durationMs - 8000) < 600)
    }
}
