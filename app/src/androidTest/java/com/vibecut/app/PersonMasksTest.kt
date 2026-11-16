package com.vibecut.app

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.PersonMasks
import com.vibecut.app.export.PersonFrame
import com.vibecut.app.export.PersonGlEffect
import com.vibecut.app.model.Clip
import com.vibecut.app.model.FxType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Маски человека: анализ 1 с, чтение маски и сборка шейдеров BG_BLUR / BG_REMOVE / PERSON_OUTLINE в реальном экспорте. */
@RunWith(AndroidJUnit4::class)
class PersonMasksTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun clip(): Clip {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assumeTrue("нет тестового видео $src", src.exists())
        return Clip.load(ctx, Uri.fromFile(src))!!.let { it.copy(startMs = 0, endMs = minOf(1000L, it.sourceMs)) }
    }

    @Test
    fun analyzeAndRead() {
        val c = clip()
        File(ctx.cacheDir, "analysis/person").deleteRecursively()
        assertTrue(!PersonMasks.isReady(ctx, c))
        var last = 0f
        runBlocking { PersonMasks.analyze(ctx, c) { last = it } }
        assertTrue("прогресс не дошёл до 1", last >= 0.99f)
        assertTrue(PersonMasks.isReady(ctx, c))
        val m = PersonMasks.maskAt(ctx, c, 500)
        assertNotNull(m)
        assertTrue("размер маски ${m!!.w}x${m.h}", m.w in 2..256 && m.h in 2..256 && maxOf(m.w, m.h) >= 200)
        assertTrue(m.bytes.remaining() == m.w * m.h)
        assertTrue("один и тот же кадр — тот же объект", PersonMasks.maskAt(ctx, c, 505) === m)
    }

    @Test
    fun shadersCompileAndExport() {
        val c = clip().copy(endMs = 500)
        if (!PersonMasks.isReady(ctx, c)) runBlocking { PersonMasks.analyze(ctx, c) {} }
        for (type in listOf(FxType.BG_BLUR, FxType.BG_REMOVE, FxType.PERSON_OUTLINE)) {
            val values = type.specs.associate { it.id to it.default }
            val fx = PersonGlEffect(type) { us -> PersonFrame(PersonMasks.maskAt(ctx, c, us / 1000), values) }
            val item = EditedMediaItem.Builder(c.toMediaItem()).setEffects(Effects(emptyList(), listOf(fx))).build()
            val composition = Composition.Builder(
                EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO)).addItem(item).build()
            ).build()
            val out = File(ctx.cacheDir, "person_${type.name}.mp4")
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
            assertTrue("таймаут экспорта $type", latch.await(4, TimeUnit.MINUTES))
            assertTrue("ошибка экспорта $type: $error", error == null)
            assertTrue("пустой файл $type", out.length() > 1000)
            out.delete()
        }
    }
}
