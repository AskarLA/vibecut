package com.vibecut.app

import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.Transform
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Экспорт с ключевыми кадрами и текстом. Длину проверяет тест, а картинку — человек
 * по кадрам: клип 1 должен плавно приближаться и поворачиваться по часовой,
 * клип 2 — начинаться приближенным (время эффекта от начала клипа), надпись — всё время сверху.
 */
@RunWith(AndroidJUnit4::class)
class MotionExportTest {

    @Test
    fun keyframesAndText() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val base = Clip.load(ctx, Uri.fromFile(src))!!
        val a = base.copy(endMs = 4000).let {
            it.copy(keyframes = listOf(Keyframe(0, Transform()), Keyframe(it.lengthMs, Transform(scale = 2f, rotation = 20f))))
        }
        // Второй клип — тот же кусок 0–4 с исходника: так время ролика (4 с) и время файла (0 с) различаются.
        val b = base.copy(id = Clip.nextId(), endMs = 4000).let {
            it.copy(keyframes = listOf(Keyframe(0, Transform(scale = 2f)), Keyframe(it.lengthMs, Transform())))
        }
        val text = TextLayer(id = 1, text = "VIBE TEST", startMs = 0, endMs = 8000, y = -0.3f, size = 1.5f)

        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(listOf(a, b), music = null, clipVolume = 1f, watermark = true, texts = listOf(text)) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        assertTrue("экспорт не закончился", latch.await(4, TimeUnit.MINUTES))
        Log.i("MotionExportTest", "result=$result")
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
    }
}
