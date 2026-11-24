package com.vibecut.app

import android.content.ContentUris
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.EditAnalyzer
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Easing
import com.vibecut.app.model.FxKey
import com.vibecut.app.model.FxParam
import com.vibecut.app.model.FxType
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Music
import com.vibecut.app.model.RefEvent
import com.vibecut.app.model.Transform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Фаза 5, анализ настоящего видео. Синтетический референс собирает сам VibeCut: 4 шота по 1,5 с (склейки на
 * кадрах 45, 90, 135 при 30 к/с), во втором шоте наезд 1.0 → 1.3, в третьем — вспышка на 2 кадра (кадр 105),
 * музыка — щелчки ровно 120 BPM. Анализатор должен найти склейки и вспышку с точностью ±1 кадр, темп ±1 BPM,
 * наезд ±3 %. Плюс замер скорости на настоящем чужом ролике, если он лежит на устройстве.
 */
@RunWith(AndroidJUnit4::class)
class Phase5AnalyzerTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val tag = "Phase5AnalyzerTest"

    private fun report(msg: String) {
        Log.i(tag, msg)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", msg + "\n") })
    }

    /** Щелчки 120 BPM: WAV 44,1 кГц моно, короткий затухающий тон 2 кГц каждые 500 мс. */
    private fun clickTrack(file: File, ms: Long) {
        val rate = 44100
        val n = (rate * ms / 1000).toInt()
        val pcm = ShortArray(n)
        var t = 0L
        while (t < ms) {
            val s0 = (rate * t / 1000).toInt()
            for (k in 0 until rate / 50) {
                if (s0 + k >= n) break
                pcm[s0 + k] = (sin(2 * PI * 2000 * k / rate) * exp(-k / 200.0) * 30000).toInt().toShort()
            }
            t += 500
        }
        val data = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach { data.putShort(it) }
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + n * 2); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(n * 2)
        }
        file.outputStream().use { it.write(head.array()); it.write(data.array()) }
    }

    private fun export(clips: List<Clip>, music: Music): Uri {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(clips, music = music, clipVolume = 0f, watermark = false) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        assertTrue("экспорт не закончился", latch.await(8, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
        return ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { c -> c.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
    }

    @Test
    fun syntheticReference() {
        val bars = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        // Второе видео и настоящий референс лежат во внутренней памяти приложения (кладутся через adb run-as).
        val speech = File(ctx.filesDir, "vibecut_speech.mp4")
        assertTrue("нет тестового видео", bars.exists() && speech.exists())
        val a = Clip.load(ctx, Uri.fromFile(bars))!!
        val b = Clip.load(ctx, Uri.fromFile(speech))!!
        val zoom = listOf(Keyframe(0, Transform(scale = 1f), Easing.LINEAR), Keyframe(1500, Transform(scale = 1.3f), Easing.LINEAR))
        val flash = ClipEffect(type = FxType.FLASH).let { e ->
            e.copy(params = e.params + ("amount" to FxParam(0f, listOf(FxKey(0, 0f, Easing.HOLD), FxKey(500, 100f, Easing.HOLD), FxKey(567, 0f, Easing.HOLD)))))
        }
        // Во втором видео та же картинка полос, что и в первом (только звук другой), поэтому шоты делаем
        // разными сами: второй — негатив (и наезд), четвёртый — чёрно-белый.
        val clips = listOf(
            a.copy(id = 1, startMs = 0, endMs = 1500),
            // Полутон даёт неподвижную сетку точек — богатую текстуру, на которой наезд измеряется надёжно.
            b.copy(id = 2, startMs = 0, endMs = 1500, keyframes = zoom, effects = listOf(com.vibecut.app.model.Fx.setValue(ClipEffect(type = FxType.HALFTONE), "size", 0, 40f))),
            a.copy(id = 3, startMs = 3000, endMs = 4500, effects = listOf(flash)),
            b.copy(id = 4, startMs = 3000, endMs = 4500, effects = listOf(ClipEffect(type = FxType.BW))),
        )
        val wav = File(ctx.cacheDir, "click120.wav").apply { clickTrack(this, 7000) }
        val music = Music(Uri.fromFile(wav), "щелчки", 7000, 120f, (0L until 7000L step 500L).toList(), FloatArray(140) { 0.5f })
        val ref = export(clips, music)

        val t0 = System.currentTimeMillis()
        val t = runBlocking { EditAnalyzer.analyze(ctx, ref, "синтетика") { _, _ -> } }
        val ms = System.currentTimeMillis() - t0
        val cuts = t.slots.drop(1).map { it.startFrame }
        EditAnalyzer.debug?.let { d ->
            for (c in listOf(45, 90, 135)) report("кадры ${c - 3}..${c + 3}: оценка ${(c - 3..c + 3).map { "%.3f".format(d[0][it]) }}, без движения ${(c - 3..c + 3).map { "%.3f".format(d[1][it]) }}, гистограмма ${(c - 3..c + 3).map { "%.3f".format(d[2][it]) }}, блоки ${(c - 3..c + 3).map { "%.2f".format(d[3][it]) }}, яркость ${(c - 3..c + 3).map { "%.2f".format(d[4][it]) }}")
        }
        val flashes = t.events.filter { it.type == RefEvent.FLASH }.map { it.startFrame }
        val zoomSlot = t.slots.getOrNull(1)
        val zoomRatio = zoomSlot?.keyframes?.let { k -> if (k.size >= 2) k.last().t.scale / k.first().t.scale else 1f } ?: 0f
        report("синтетика: ${t.fps} к/с, склейки $cuts, вспышки $flashes, BPM ${t.bpm}, наезд $zoomRatio, ${t.summary()}; разбор $ms мс")
        // Кадр, ближайший к моменту ms (по настоящим временам кадров), и допуск ±1 кадр.
        val f = { ms: Long -> t.timesMs.indices.minByOrNull { abs(t.timesMs[it] - ms) }!! }
        val want = listOf(f(1500), f(3000), f(4500))
        report("ждали склейки $want, вспышку ${f(3500)}; время этапов ${EditAnalyzer.debugTimes?.toList()}")
        assertEquals("число склеек $cuts", 3, cuts.size)
        cuts.zip(want).forEach { (got, exp) -> assertTrue("склейка $got, ждали $exp ±1", abs(got - exp) <= 1) }
        assertTrue("вспышка $flashes, ждали ${f(3500)} ±1", flashes.any { abs(it - f(3500)) <= 1 })
        assertEquals("BPM", 120f, t.bpm, 1f)
        assertEquals("наезд", 1.3f, zoomRatio, 0.039f)
    }

    /** Настоящий чужой ролик (кладётся на устройство вручную как vibecut_ref.mp4): скорость разбора на 10 с видео. */
    @Test
    fun realReferenceSpeed() {
        val f = File(ctx.filesDir, "vibecut_ref.mp4")
        if (!f.exists()) { report("настоящего ролика нет — замер пропущен"); return }
        val t0 = System.currentTimeMillis()
        val t = runBlocking { EditAnalyzer.analyze(ctx, Uri.fromFile(f), "настоящий") { _, _ -> } }
        val ms = System.currentTimeMillis() - t0
        EditAnalyzer.debug?.let { d ->
            val top = d[0].indices.sortedByDescending { d[0][it] }.take(8)
            report("настоящий ролик: самые сильные перепады ${top.map { "$it:${"%.3f".format(d[0][it])}/${"%.3f".format(d[2][it])}" }}")
        }
        report("время этапов (чтение кадров, движение, всего): ${EditAnalyzer.debugTimes?.toList()}")
        report("настоящий ролик ${t.durationMs / 1000f} с, ${t.fps} к/с: разбор $ms мс = ${"%.1f".format(ms / (t.durationMs / 10000f) / 1000f)} с на 10 с видео; ${t.summary()}")
        assertTrue("нет шотов", t.slots.isNotEmpty())
    }
}
