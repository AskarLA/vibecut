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
import com.vibecut.app.model.Fx
import com.vibecut.app.model.FxType
import com.vibecut.app.model.LookParams
import com.vibecut.app.model.LookState
import com.vibecut.app.model.LutLibrary
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Фаза 3 в экспорте: каждый новый эффект стиля и цвета детерминирован (два экспорта совпадают)
 * и виден (кадр отличается от исходного); своя таблица .cube в луке меняет кадр так, как задумано.
 */
@RunWith(AndroidJUnit4::class)
class Phase3ExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val tag = "Phase3ExportTest"

    private fun base(): Clip {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        return Clip.load(ctx, Uri.fromFile(src))!!.copy(id = 1, startMs = 0, endMs = 1200)
    }

    private fun export(clips: List<Clip>, look: LookState = LookState()): Uri {
        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(clips, music = null, clipVolume = 1f, watermark = false, look = look) { s ->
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

    private fun luma(b: Bitmap): Float {
        var s = 0f
        var n = 0
        for (y in 0 until b.height step 2) for (x in 0 until b.width step 2) {
            val c = b.getPixel(x, y); s += .2126f * Color.red(c) + .7152f * Color.green(c) + .0722f * Color.blue(c); n++
        }
        return s / n
    }

    @Test
    fun styleAndColorEffects() {
        val clip = base()
        val plain = frame(export(listOf(clip)), 800)
        // Пыль и царапины — на полную, иначе пылинок слишком мало для заметной разницы.
        val cases = listOf(
            FxType.TWIRL, FxType.DIR_BLUR, FxType.TILT_SHIFT, FxType.EXPOSURE, FxType.CONTRAST, FxType.BW, FxType.COLOR_POP,
            FxType.DUOTONE, FxType.HUE_CYCLE, FxType.INVERT, FxType.POSTERIZE, FxType.PIXELATE, FxType.HALFTONE, FxType.SHARPEN,
            FxType.NEON_EDGES, FxType.SPLIT_SCREEN, FxType.DOUBLE_EXPOSURE, FxType.VHS, FxType.CRT, FxType.FILM_DUST,
            FxType.LENS_FLARE, FxType.LIGHT_LEAKS, FxType.VIGNETTE,
        ).map { t ->
            var e = ClipEffect(type = t)
            if (t == FxType.FILM_DUST) for (k in listOf("amount", "dust", "scratches")) e = Fx.setValue(e, k, 0, 100f)
            if (t == FxType.HUE_CYCLE) e = Fx.setValue(e, "shift", 0, 120f)
            e
        }
        val failed = ArrayList<String>()
        for (e in cases) {
            val a = frame(export(listOf(clip.copy(effects = listOf(e)))), 800)
            val b = frame(export(listOf(clip.copy(effects = listOf(e.copy(id = Fx.nextId()))))), 800)
            val same = diff(a, b)
            val changed = diff(a, plain)
            Log.i(tag, "${e.type}: повтор=$same, отличие=$changed")
            if (same >= 2f) failed += "${e.type}: два экспорта разные ($same)"
            // Тоновые эффекты на чистых полосах законно почти не видны — их проверяет toneEffectsOnHalftones.
            if (changed <= 2f && e.type !in TONE) failed += "${e.type}: эффект не виден ($changed)"
        }
        assertTrue(failed.joinToString("; "), failed.isEmpty())
    }

    /** Резкость кадра: средний перепад яркости между соседними пикселями. */
    private fun sharpness(b: Bitmap): Float {
        var s = 0f
        var n = 0
        fun l(x: Int, y: Int) = b.getPixel(x, y).let { .2126f * Color.red(it) + .7152f * Color.green(it) + .0722f * Color.blue(it) }
        for (y in 0 until b.height - 1) for (x in 0 until b.width - 1) {
            s += abs(l(x + 1, y) - l(x, y)) + abs(l(x, y + 1) - l(x, y)); n++
        }
        return s / n
    }

    /** Резкость — по самой резкости: лёгкое размытие даёт мягкие края, резкость должна их заметно поднять. */
    @Test
    fun sharpenRestoresEdges() {
        val clip = base()
        val soft = Fx.setValue(ClipEffect(type = FxType.BLUR), "radius", 0, 8f)
        val a = sharpness(frame(export(listOf(clip.copy(effects = listOf(soft)))), 800))
        val sharp = Fx.setValue(Fx.setValue(ClipEffect(type = FxType.SHARPEN), "amount", 0, 200f), "radius", 0, 3f)
        val b = sharpness(frame(export(listOf(clip.copy(effects = listOf(soft.copy(id = Fx.nextId()), sharp)))), 800))
        Log.i(tag, "резкость: мягкий кадр=$a, после «Резкости»=$b")
        assertTrue("резкость не выросла: $a -> $b", b > a * 1.1f)
    }

    private val TONE = setOf(FxType.CONTRAST, FxType.POSTERIZE, FxType.SHARPEN, FxType.EXPOSURE)

    /**
     * Тестовое видео — цветные полосы, почти все каналы ровно 0 или 255: на них контраст, постеризация
     * и резкость законно ничего не меняют, а экспозиция вверх лишь упирается в 255. Поэтому сначала
     * размытие (оно идёт раньше по порядку эффектов и даёт полутона на краях полос), и сравнение — с одним размытием;
     * экспозиция — вниз на стоп.
     */
    @Test
    fun toneEffectsOnHalftones() {
        val clip = base()
        val blur = ClipEffect(type = FxType.BLUR)
        val blurOnly = frame(export(listOf(clip.copy(effects = listOf(blur)))), 800)
        val failed = ArrayList<String>()
        for (e in listOf(
            ClipEffect(type = FxType.CONTRAST), ClipEffect(type = FxType.POSTERIZE),
            Fx.setValue(ClipEffect(type = FxType.EXPOSURE), "amount", 0, -1f),
        )) {
            val a = frame(export(listOf(clip.copy(effects = listOf(blur.copy(id = Fx.nextId()), e)))), 800)
            val changed = diff(a, blurOnly)
            Log.i(tag, "${e.type} поверх размытия: отличие=$changed")
            if (changed <= 2f) failed += "${e.type}: эффект не виден ($changed)"
        }
        assertTrue(failed.joinToString("; "), failed.isEmpty())
    }

    @Test
    fun cubeLutInLook() {
        // Таблица-негатив: яркость кадра становится 255 − яркость.
        val n = 9
        val text = buildString {
            append("LUT_3D_SIZE $n\n")
            for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) append("${1 - r / (n - 1f)} ${1 - g / (n - 1f)} ${1 - b / (n - 1f)}\n")
        }
        val f = File(ctx.cacheDir, "test_invert.cube").apply { writeText(text) }
        val entry = LutLibrary.import(ctx, Uri.fromFile(f), "test_invert.cube")
        try {
            val clip = base()
            val plain = frame(export(listOf(clip)), 800)
            val inv = frame(export(listOf(clip), LookState("lut:${entry.id}", LookParams(lut = entry.id))), 800)
            val lp = luma(plain)
            val li = luma(inv)
            Log.i(tag, "LUT-негатив: $lp -> $li")
            assertTrue("таблица не применилась: $lp -> $li", abs(li - (255f - lp)) < 12f)
        } finally {
            LutLibrary.delete(ctx, entry.id)
        }
    }
}
