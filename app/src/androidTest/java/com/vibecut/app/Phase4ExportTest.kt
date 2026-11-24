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
import com.vibecut.app.ai.PersonMasks
import com.vibecut.app.ai.TrackPoint
import com.vibecut.app.ai.Tracking
import com.vibecut.app.export.Exporter
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Fx
import com.vibecut.app.model.FxKey
import com.vibecut.app.model.FxParam
import com.vibecut.app.model.FxType
import com.vibecut.app.model.TextLayer
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Фаза 4 в экспорте. На эмуляторе MediaPipe не запускается, поэтому маски и трек лица — готовые, записанные
 * в кэш (тот же формат, что пишет нейросеть): «человек» — эллипс в центре кадра.
 */
@RunWith(AndroidJUnit4::class)
class Phase4ExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val tag = "Phase4ExportTest"

    private fun base(): Clip {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        return Clip.load(ctx, Uri.fromFile(src))!!.copy(id = 1, startMs = 0, endMs = 1500)
    }

    /** Эллипс-«человек»: центр (cx, 0.5), полуоси 0.2 × 0.3 доли кадра. */
    private fun ellipseMasks(clip: Clip, cxAt: (Int) -> Float = { 0.5f }) {
        val w = 90
        val h = 160
        PersonMasks.writeMasks(ctx, clip, w, h, 66) { i, x, y ->
            val dx = (x + 0.5f) / w - cxAt(i)
            val dy = (y + 0.5f) / h - 0.5f
            if ((dx / 0.2f) * (dx / 0.2f) + (dy / 0.3f) * (dy / 0.3f) <= 1f) 255 else 0
        }
    }

    private fun export(clips: List<Clip>, texts: List<TextLayer> = emptyList()): Uri {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(clips, music = null, clipVolume = 1f, watermark = false, texts = texts) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        assertTrue("экспорт не закончился", latch.await(5, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)
        return ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { c -> c.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
    }

    private fun frame(uri: Uri, ms: Long): Bitmap {
        val r = MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val f = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        r.release()
        return Bitmap.createScaledBitmap(f, 180, 320, true)
    }

    /** Средний цвет прямоугольника (доли кадра). */
    private fun avg(b: Bitmap, x0: Float, y0: Float, x1: Float, y1: Float): IntArray {
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        for (y in (y0 * b.height).toInt() until (y1 * b.height).toInt()) for (x in (x0 * b.width).toInt() until (x1 * b.width).toInt()) {
            val c = b.getPixel(x, y); r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++
        }
        return intArrayOf((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
    }

    private fun dist(a: IntArray, b: IntArray) = (abs(a[0] - b[0]) + abs(a[1] - b[1]) + abs(a[2] - b[2])) / 3f
    private fun sat(c: IntArray) = maxOf(c[0], c[1], c[2]) - minOf(c[0], c[1], c[2])

    // Центр «человека» и угол фона (доли кадра).
    private val center = floatArrayOf(0.44f, 0.44f, 0.56f, 0.56f)
    private val corner = floatArrayOf(0.02f, 0.02f, 0.15f, 0.12f)
    private fun avgAt(b: Bitmap, r: FloatArray) = avg(b, r[0], r[1], r[2], r[3])

    @Test
    fun backgroundBwAndReplace() {
        val clip = base()
        ellipseMasks(clip)
        val plain = frame(export(listOf(clip)), 700)
        val bw = frame(export(listOf(clip.copy(effects = listOf(ClipEffect(type = FxType.BG_BW))))), 700)
        Log.i(tag, "ч/б фон: центр ${dist(avgAt(bw, center), avgAt(plain, center))}, насыщенность угла ${sat(avgAt(plain, corner))} -> ${sat(avgAt(bw, corner))}")
        assertTrue("ч/б фон: человек изменился", dist(avgAt(bw, center), avgAt(plain, center)) < 8f)
        assertTrue("ч/б фон: угол цветной", sat(avgAt(bw, corner)) < 16)

        var red = Fx.setValue(ClipEffect(type = FxType.BG_REPLACE), "mode", 0, 0f)
        red = Fx.setValue(red, "hue", 0, 0f)
        val rep = frame(export(listOf(clip.copy(effects = listOf(red)))), 700)
        val c = avgAt(rep, corner)
        Log.i(tag, "замена фона: угол ${c.toList()}, центр ${dist(avgAt(rep, center), avgAt(plain, center))}")
        assertTrue("замена фона: угол не красный ${c.toList()}", c[0] > 180 && c[1] < 40 && c[2] < 40)
        assertTrue("замена фона: человек изменился", dist(avgAt(rep, center), avgAt(plain, center)) < 8f)
    }

    @Test
    fun trailLeavesClones() {
        val clip = base()
        // «Человек» едет слева направо; первые кадры залиты белым — клоны из них видны как белые.
        ellipseMasks(clip) { i -> 0.25f + 0.5f * (i / 22f).coerceAtMost(1f) }
        val flash = ClipEffect(type = FxType.FLASH).let { e ->
            e.copy(params = e.params + ("amount" to FxParam(100f, listOf(FxKey(0, 100f, Easing.HOLD), FxKey(700, 0f, Easing.HOLD)))))
        }
        var trail = ClipEffect(type = FxType.PERSON_TRAIL)
        for ((k, v) in listOf("copies" to 3f, "step" to 10f, "fade" to 0f)) trail = Fx.setValue(trail, k, 0, v)
        val plain = frame(export(listOf(clip.copy(effects = listOf(flash)))), 1400)
        val a = frame(export(listOf(clip.copy(effects = listOf(flash, trail)))), 1400)
        val b = frame(export(listOf(clip.copy(effects = listOf(flash.copy(id = Fx.nextId()), trail.copy(id = Fx.nextId()))))), 1400)
        // Видео 30 к/с: самая старая копия (30 кадров назад) — белый кадр 0,4 с, «человек» там на x 0,19–0,59.
        // Новые копии (0,73 и 1,07 с) начинаются правее 0,3, текущий человек — правее 0,53: полоса 0,20–0,28 — только старая.
        val left = floatArrayOf(0.2f, 0.45f, 0.28f, 0.55f)
        val l = avgAt(a, left)
        Log.i(tag, "шлейф: слева ${l.toList()} (без шлейфа ${avgAt(plain, left).toList()}), повтор ${dist(avgAt(a, left), avgAt(b, left))}")
        assertTrue("шлейф: слева нет белого клона ${l.toList()}", l.min() > 200)
        assertTrue("шлейф: без эффекта там тоже белое", avgAt(plain, left).min() < 200)
        assertTrue("шлейф: два экспорта разные", dist(avgAt(a, left), avgAt(b, left)) < 3f)
    }

    @Test
    fun faceZoomCentersFace() {
        val clip = base()
        Tracking.writeTrack(ctx, clip, (0..15).map { TrackPoint(it * 100L, 0.3f, 0.3f, 0.2f, 1f) })
        val plain = frame(export(listOf(clip)), 700)
        val zoom = frame(export(listOf(clip.copy(effects = listOf(Fx.setValue(Fx.setValue(ClipEffect(type = FxType.FACE_ZOOM), "amount", 0, 100f), "headroom", 0, 0f))))), 700)
        // Наезд 2.5×: центр кадра — точка лица (0.3, 0.3); рядом с центром — её окрестность.
        val z = avg(zoom, 0.48f, 0.48f, 0.52f, 0.52f)
        val p = avg(plain, 0.29f, 0.29f, 0.31f, 0.31f)
        val far = avg(plain, 0.48f, 0.48f, 0.52f, 0.52f)
        Log.i(tag, "зум за лицом: центр ${z.toList()}, лицо в исходном ${p.toList()}, центр исходного ${far.toList()}")
        assertTrue("зум за лицом: в центре не лицо", dist(z, p) < 30f)
        assertTrue("зум за лицом: кадр не изменился", dist(z, far) > 10f || dist(avg(zoom, 0f, 0f, 1f, 1f), avg(plain, 0f, 0f, 1f, 1f)) > 5f)
    }

    @Test
    fun textBehindPerson() {
        val clip = base()
        ellipseMasks(clip)
        // Белая плашка во всю ширину по центру кадра.
        val text = TextLayer(
            id = 7, text = "ТЕКСТ ЗА ЧЕЛОВЕКОМ ТЕКСТ", startMs = 0, endMs = 1500, size = 1.4f,
            colorArgb = Color.WHITE, boxEnabled = true, boxColor = Color.WHITE, boxOpacity = 1f, shadow = false,
        )
        val plain = frame(export(listOf(clip)), 700)
        val front = frame(export(listOf(clip), listOf(text)), 700)
        val behind = frame(export(listOf(clip), listOf(text.copy(behindPerson = true))), 700)
        val side = floatArrayOf(0.12f, 0.48f, 0.2f, 0.52f)
        val mid = floatArrayOf(0.47f, 0.48f, 0.53f, 0.52f)
        Log.i(tag, "текст за человеком: сбоку ${avgAt(behind, side).toList()}, центр ${avgAt(behind, mid).toList()} (исходный ${avgAt(plain, mid).toList()}, поверх ${avgAt(front, mid).toList()})")
        assertTrue("обычный текст не закрывает центр", avgAt(front, mid).min() > 220)
        assertTrue("за человеком: сбоку нет текста", avgAt(behind, side).min() > 220)
        assertTrue("за человеком: человек закрыт текстом", dist(avgAt(behind, mid), avgAt(plain, mid)) < 10f)
    }
}
