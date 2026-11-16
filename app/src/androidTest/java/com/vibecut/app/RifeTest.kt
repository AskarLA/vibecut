package com.vibecut.app

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.Rife
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** RIFE: белый квадрат на x=100 и x=140, кадр t=0.5 — центр квадрата около x=120. Без модели в assets тест пропускается. */
@RunWith(AndroidJUnit4::class)
class RifeTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun square(x: Int, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.BLACK)
        for (yy in 60 until 100) for (xx in x until x + 40) bmp.setPixel(xx, yy, Color.WHITE)
        return bmp
    }

    @Test
    fun squareMovesHalfway() {
        assumeTrue("нет модели RIFE в assets", Rife.isAvailable(ctx))
        val w = 320
        val h = 160
        val a = square(100, w, h)
        val b = square(140, w, h)

        // Первый вызов включает создание сессии — замеряем отдельно.
        val t0 = System.nanoTime()
        Rife.interpolate(ctx, a, b, 0.5f)
        Log.i("RifeTest", "первый вызов (с сессией): ${(System.nanoTime() - t0) / 1_000_000} мс")

        val t1 = System.nanoTime()
        val out = Rife.interpolate(ctx, a, b, 0.5f)
        Log.i("RifeTest", "${w}x$h: ${(System.nanoTime() - t1) / 1_000_000} мс")

        // Время на кадре 960x540 (типичный рабочий размер экспорта).
        val big = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.GRAY) }
        val t2 = System.nanoTime()
        Rife.interpolate(ctx, big, big, 0.5f)
        Log.i("RifeTest", "960x540: ${(System.nanoTime() - t2) / 1_000_000} мс")

        var sum = 0.0
        var n = 0
        for (y in 0 until h) for (x in 0 until w) {
            if (Color.red(out.getPixel(x, y)) > 128) { sum += x + 0.5; n++ }
        }
        assertEquals("квадрат пропал", true, n > 200)
        val cx = sum / n - 20.0 // центр квадрата минус полуширина: сравниваем левый край с 120
        Log.i("RifeTest", "левый край квадрата: $cx, пикселей: $n")
        assertEquals(120.0, cx, 6.0)
    }
}
