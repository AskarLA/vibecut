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
import com.vibecut.app.model.BeatSync
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Fx
import com.vibecut.app.model.FxType
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Фаза 2 в экспорте: новые эффекты детерминированы и меняют кадр, «на бит» срабатывает на бите,
 * 3D-наклон без чёрных краёв; переходы с наложением (сдвиг, куб, шторка, «по яркости») показывают
 * оба клипа сразу. Клип B залит белым «Вспышкой» — где виден B, там белое.
 */
@RunWith(AndroidJUnit4::class)
class Phase2ExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val tag = "Phase2ExportTest"

    private fun base(): Clip {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        return Clip.load(ctx, Uri.fromFile(src))!!
    }

    private fun export(clips: List<Clip>, beats: List<Long> = emptyList()): Uri {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(clips, music = null, clipVolume = 1f, watermark = false, beatsMs = beats) { s ->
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

    private fun luma(c: Int) = .2126f * Color.red(c) + .7152f * Color.green(c) + .0722f * Color.blue(c)

    private fun meanLuma(b: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Float {
        var s = 0f
        var n = 0
        for (y in y0 until y1 step 2) for (x in x0 until x1 step 2) { s += luma(b.getPixel(x, y)); n++ }
        return s / n
    }

    /** Средняя разница каналов 0..255. */
    private fun diff(a: Bitmap, b: Bitmap): Float {
        var s = 0f
        var n = 0
        for (y in 0 until a.height step 2) for (x in 0 until a.width step 2) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            s += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
            n += 3
        }
        return s / n
    }

    private fun blackEdges(b: Bitmap, band: Int = 6): Float {
        var n = 0
        var black = 0
        for (y in 0 until b.height) for (x in 0 until b.width) {
            if (x >= band && x < b.width - band && y >= band && y < b.height - band) continue
            n++
            if (luma(b.getPixel(x, y)) < 8f) black++
        }
        return black.toFloat() / n
    }

    @Test
    fun newEffectsAreDeterministicAndVisible() {
        val clip = base().copy(id = 1, startMs = 0, endMs = 2500)
        val plain = export(listOf(clip))
        val cases = listOf(
            ClipEffect(type = FxType.GLITCH),
            ClipEffect(type = FxType.TILT_3D),
            ClipEffect(type = FxType.SHAKE_3D),
            ClipEffect(type = FxType.ZOOM_PUNCH),
            Fx.setValue(ClipEffect(type = FxType.SHAKE), "axis", 0, 1f),
        )
        for (e in cases) {
            val a = export(listOf(clip.copy(effects = listOf(e))))
            val b = export(listOf(clip.copy(effects = listOf(e.copy(id = Fx.nextId())))))
            val fa = frame(a, 1200)
            val same = diff(fa, frame(b, 1200))
            val changed = diff(fa, frame(plain, 1200))
            Log.i(tag, "${e.type}: повтор=$same, отличие от исходного=$changed, чёрные края=${blackEdges(fa)}")
            assertTrue("${e.type}: два экспорта разные ($same)", same < 2f)
            assertTrue("${e.type}: эффект не виден ($changed)", changed > 3f)
            if (e.type == FxType.TILT_3D || e.type == FxType.SHAKE_3D) assertTrue("${e.type}: чёрные края", blackEdges(fa) < 0.02f)
        }
    }

    @Test
    fun zoomPunchFiresOnBeat() {
        val clip = base().copy(id = 1, startMs = 0, endMs = 2500)
        val beats = listOf(1000L, 2000L)
        val plain = export(listOf(clip), beats)
        val punch = export(listOf(clip.copy(effects = listOf(ClipEffect(type = FxType.ZOOM_PUNCH, beat = BeatSync(0, 7))))), beats)
        val onBeat = diff(frame(punch, 1033), frame(plain, 1033))
        val between = diff(frame(punch, 1500), frame(plain, 1500))
        Log.i(tag, "зум-удар: на бите=$onBeat, между битами=$between")
        assertTrue("на бите удара нет ($onBeat)", onBeat > 6f)
        assertTrue("между битами кадр изменён ($between)", between < 2f)
    }

    /** A — тестовое видео, B — залит белым. Переход после A длиной 800 мс (наложение — 750 мс, половина B). */
    private fun twoClips(type: TransitionType, color: Int = Transition.DEFAULT_COLOR): List<Clip> {
        val b = base()
        return listOf(
            b.copy(id = 1, startMs = 0, endMs = 1500, transitionOut = Transition(type, 800, color)),
            b.copy(id = 2, startMs = 3000, endMs = 4500, effects = listOf(Fx.setValue(ClipEffect(type = FxType.FLASH), "amount", 0, 100f))),
        )
    }

    @Test
    fun overlapTransitionsShowBothClips() {
        val mid = 1500L + 375L
        // Сдвиг влево: на середине старый клип слева, белый новый — справа.
        frame(export(twoClips(TransitionType.PUSH_LEFT)), mid).let { f ->
            val l = meanLuma(f, 10, 60, 70, 260)
            val r = meanLuma(f, 110, 60, 170, 260)
            Log.i(tag, "сдвиг: слева=$l справа=$r")
            assertTrue("сдвиг: справа не белый ($r)", r > 240f)
            assertTrue("сдвиг: слева нет старого клипа ($l)", l < 225f)
        }
        // Шторка-круг: в центре новый (белый), в углах — старый.
        frame(export(twoClips(TransitionType.WIPE_CIRCLE)), mid).let { f ->
            val c = meanLuma(f, 75, 145, 105, 175)
            val corner = meanLuma(f, 0, 0, 20, 30)
            Log.i(tag, "круг: центр=$c угол=$corner")
            assertTrue("круг: центр не белый ($c)", c > 240f)
            assertTrue("круг: в углу нет старого клипа ($corner)", corner < 225f)
        }
        // Куб: на середине обе грани — справа белая грань нового клипа, слева старый.
        frame(export(twoClips(TransitionType.CUBE)), mid).let { f ->
            val l = meanLuma(f, 20, 120, 70, 200)
            val r = meanLuma(f, 110, 120, 160, 200)
            Log.i(tag, "куб: слева=$l справа=$r")
            assertTrue("куб: справа нет белой грани ($r)", r > 200f)
            assertTrue("куб: слева нет старой грани ($l)", l < 225f)
        }
        // По яркости: к концу окна почти весь кадр — новый; в середине — смесь.
        val luma = export(twoClips(TransitionType.LUMA))
        val lm = meanLuma(frame(luma, mid), 0, 0, 180, 320)
        val le = meanLuma(frame(luma, 1500 + 740), 0, 0, 180, 320)
        val la = meanLuma(frame(luma, 1400), 0, 0, 180, 320)
        Log.i(tag, "по яркости: до=$la середина=$lm конец=$le")
        assertTrue("по яркости: середина не между ($la, $lm, $le)", lm > la + 10f && lm < 250f)
        assertTrue("по яркости: в конце не новый клип ($le)", le > 240f)
    }

    @Test
    fun singleClipTransitions() {
        // Через цвет: на стыке кадр — выбранный цвет.
        val blue = 0xFF2AA8FF.toInt()
        val c = frame(export(twoClips(TransitionType.DIP_COLOR, blue)), 1490).getPixel(90, 160)
        Log.i(tag, "через цвет: ${Integer.toHexString(c)}")
        assertTrue("через цвет: не синий", abs(Color.red(c) - 0x2A) < 30 && abs(Color.green(c) - 0xA8) < 30 && abs(Color.blue(c) - 0xFF) < 30)
        // Переворот: у самого стыка кадр почти ребром — посередине узкая полоса, по бокам чёрное.
        val flip = frame(export(twoClips(TransitionType.FLIP)), 1470)
        val side = meanLuma(flip, 0, 60, 40, 260)
        Log.i(tag, "переворот: сбоку=$side")
        assertTrue("переворот: по бокам не чёрное ($side)", side < 20f)
    }
}
