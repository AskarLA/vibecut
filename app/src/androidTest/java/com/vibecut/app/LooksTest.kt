package com.vibecut.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.model.LookParams
import com.vibecut.app.model.Looks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Луки: каждый пресет заметно меняет картинку, нулевая сила и нейтральный лук ничего не трогают. */
@RunWith(AndroidJUnit4::class)
class LooksTest {

    /** Цветной градиент 64x64: по x растёт красный, по y зелёный, синий — по диагонали. */
    private fun gradient(): Bitmap {
        val n = 64
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        for (y in 0 until n) for (x in 0 until n) {
            val r = x * 255 / (n - 1)
            val g = y * 255 / (n - 1)
            val b = (x + y) * 255 / (2 * (n - 1))
            bmp.setPixel(x, y, (0xFF shl 24) or (r shl 16) or (g shl 8) or b)
        }
        return bmp
    }

    /** Средняя разница каналов (0..255) между двумя растрами. */
    private fun meanDiff(a: Bitmap, b: Bitmap): Double {
        var sum = 0L
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            sum += abs(((p shr 16) and 0xFF) - ((q shr 16) and 0xFF))
            sum += abs(((p shr 8) and 0xFF) - ((q shr 8) and 0xFF))
            sum += abs((p and 0xFF) - (q and 0xFF))
        }
        return sum / (a.width * a.height * 3.0)
    }

    @Test
    fun everyPresetChangesImage() {
        val src = gradient()
        for (preset in Looks.PRESETS) {
            if (preset.id == "none") continue
            val d = meanDiff(src, Looks.applyCpu(src, preset.params))
            assertTrue("Пресет ${preset.id} почти не виден: разница $d", d > 8.0)
        }
    }

    @Test
    fun mixZeroIsNeutral() {
        for (preset in Looks.PRESETS) {
            assertEquals(preset.id, LookParams.NEUTRAL, Looks.mix(preset.params, 0f))
        }
    }

    @Test
    fun neutralKeepsPixels() {
        val src = gradient()
        val d = meanDiff(src, Looks.applyCpu(src, LookParams.NEUTRAL))
        assertTrue("Нейтральный лук изменил картинку: $d", d < 1.0)
    }
}
