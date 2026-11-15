package com.vibecut.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.GradeLut
import com.vibecut.app.model.effective
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Мгновенный показ цветокора: кадр под плейхедом, раскрашенный формулой GradeLut на CPU.
 * Пока открыта панель цветокора и видео на паузе, редактор кладёт его поверх превью —
 * правка видна сразу, без перезапуска плеера.
 */
@Composable
fun GradedFrame(frame: Bitmap?, grade: ColorGrade, modifier: Modifier = Modifier) {
    // Пока считается новый результат, остаётся прежний (produceState хранит последнее значение)
    val result by produceState<ImageBitmap?>(null, frame, grade) {
        if (frame == null) {
            value = null
            return@produceState
        }
        delay(40) // debounce: новый ключ отменяет этот запуск
        value = withContext(Dispatchers.Default) { gradeBitmap(frame, grade).asImageBitmap() }
    }
    result?.let {
        Image(bitmap = it, contentDescription = null, modifier = modifier, contentScale = ContentScale.Fit)
    }
}

private fun gradeBitmap(src: Bitmap, grade: ColorGrade): Bitmap {
    val w = src.width
    val h = src.height
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val lut = GradeLut(grade)
    val rgb = FloatArray(3)
    for (i in px.indices) {
        val c = px[i]
        rgb[0] = ((c shr 16) and 0xFF) / 255f
        rgb[1] = ((c shr 8) and 0xFF) / 255f
        rgb[2] = (c and 0xFF) / 255f
        lut.apply(rgb)
        px[i] = (0xFF shl 24) or
            ((rgb[0] * 255f + 0.5f).toInt() shl 16) or
            ((rgb[1] * 255f + 0.5f).toInt() shl 8) or
            (rgb[2] * 255f + 0.5f).toInt()
    }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    out.setPixels(px, 0, w, 0, 0, w, h)

    // Виньетка — как в export/GradeEffects.kt: прозрачно до 45 % радиуса, к углам чёрный
    val vignette = grade.effective().vignette.coerceIn(0f, 100f)
    if (vignette > 0f) {
        val edge = ((vignette / 100f * 0.85f).coerceIn(0f, 1f) * 255f).toInt() shl 24
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w / 2f, h / 2f, Math.hypot(w / 2.0, h / 2.0).toFloat(),
                intArrayOf(0x00000000, 0x00000000, edge),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        Canvas(out).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    }
    return out
}
