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
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.GradeLut
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Цветокор в экспорте должен совпадать с формулой GradeLut (её же видят превью и scopes),
 * а виньетка — затемнять углы и не трогать центр.
 */
@RunWith(AndroidJUnit4::class)
class GradeExportTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun neutralLutChangesNothing() {
        val lut = GradeLut(ColorGrade.NEUTRAL)
        for (v in listOf(0f, .1f, .37f, .5f, .8f, 1f)) {
            val rgb = floatArrayOf(v, 1f - v, v * .5f)
            val before = rgb.copyOf()
            lut.apply(rgb)
            for (i in 0..2) assertTrue("нейтральный цветокор изменил $v", abs(rgb[i] - before[i]) < .01f)
        }
    }

    @Test
    fun exportMatchesGradeMath() {
        val src = File(ctx.getExternalFilesDir(null), "vibecut_test.mp4")
        assertTrue("нет тестового видео", src.exists())
        val clip = Clip.load(ctx, Uri.fromFile(src))!!.copy(endMs = 2000)
        // Тёплый тон и контраст: если в таблице перепутаны R и B, тест это поймает.
        val grade = ColorGrade(temperature = 70f, tint = 25f, contrast = 25f, saturation = 20f, vignette = 70f)

        val latch = CountDownLatch(1)
        var result: Exporter.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(ctx).start(listOf(clip), music = null, clipVolume = 1f, watermark = false, grade = grade) { s ->
                if (s !is Exporter.State.Running) { result = s; latch.countDown() }
            }
        }
        assertTrue("экспорт не закончился", latch.await(4, TimeUnit.MINUTES))
        assertTrue("экспорт упал: $result", result is Exporter.State.Done)

        val uri = ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )!!.use { c -> c.moveToFirst(); ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }

        // Кадр исходника и кадр экспорта в одно время, оба приводим к 90×160 (видео 9:16 в обоих случаях).
        val original = frame(Uri.fromFile(src), 1000)
        val exported = frame(uri, 1000)
        val lut = GradeLut(grade)

        // Центральная полоса: виньетка там прозрачна, цвет должен совпасть с формулой.
        var worst = 0
        var checked = 0
        for (y in listOf(50, 70, 80, 90, 110)) for (x in listOf(20, 32, 45, 58, 70)) {
            val o = original.getPixel(x, y)
            val rgb = floatArrayOf(Color.red(o) / 255f, Color.green(o) / 255f, Color.blue(o) / 255f)
            lut.apply(rgb)
            val e = exported.getPixel(x, y)
            val d = maxOf(abs(Color.red(e) - rgb[0] * 255).toInt(), abs(Color.green(e) - rgb[1] * 255).toInt(), abs(Color.blue(e) - rgb[2] * 255).toInt())
            worst = maxOf(worst, d)
            checked++
            Log.i("GradeExportTest", "($x,$y) исходник=${hex(o)} ждали=${hex(rgb)} получили=${hex(e)} разница=$d")
        }
        Log.i("GradeExportTest", "точек=$checked худшая разница=$worst")
        // Запас на сжатие видео и округление таблицы 33³.
        assertTrue("цвет экспорта расходится с формулой на $worst из 255", worst <= 40)

        // Виньетка: угол экспорта заметно темнее угла исходника.
        fun luma(c: Int) = .2126f * Color.red(c) + .7152f * Color.green(c) + .0722f * Color.blue(c)
        val cornerOrig = luma(original.getPixel(3, 3))
        val cornerExp = luma(exported.getPixel(3, 3))
        Log.i("GradeExportTest", "угол: исходник=$cornerOrig экспорт=$cornerExp")
        assertTrue("виньетка не затемнила угол ($cornerOrig → $cornerExp)", cornerExp < cornerOrig * 0.75f)
    }

    private fun frame(uri: Uri, ms: Long): Bitmap {
        val r = MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val f = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        r.release()
        return Bitmap.createScaledBitmap(f, 90, 160, true)
    }

    private fun hex(c: Int) = "%02x%02x%02x".format(Color.red(c), Color.green(c), Color.blue(c))
    private fun hex(f: FloatArray) = "%02x%02x%02x".format((f[0] * 255).toInt(), (f[1] * 255).toInt(), (f[2] * 255).toInt())
}
