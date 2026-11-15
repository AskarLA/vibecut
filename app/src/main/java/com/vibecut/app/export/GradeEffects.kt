package com.vibecut.app.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.media3.common.Effect
import androidx.media3.common.util.Size
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.SingleColorLut
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.GradeLut
import com.vibecut.app.model.effective
import com.vibecut.app.model.toCube

/**
 * Эффекты цветокора для ExoPlayer.setVideoEffects и Transformer: 3D-LUT (33³) и виньетка.
 * Пустой список, если цветокор нейтрален.
 *
 * Построение куба — около 36 тысяч вызовов GradeLut.apply, поэтому НЕ вызывать на каждый кадр:
 * вызывающий код должен делать debounce при движении ползунков.
 */
fun gradeEffects(grade: ColorGrade): List<Effect> {
    val eff = grade.effective()
    val out = ArrayList<Effect>(2)
    // Для проверки цвета виньетку и lookAmount (при look = null он ни на что не влияет) сбрасываем
    if (!eff.copy(vignette = 0f, lookAmount = ColorGrade.NEUTRAL.lookAmount).isNeutral) {
        out += SingleColorLut.createFromCube(GradeLut(grade).toCube())
    }
    if (eff.vignette > 0f) {
        out += OverlayEffect(listOf(VignetteOverlay(eff.vignette.coerceAtMost(100f))))
    }
    return out
}

/**
 * Виньетка: маленький bitmap, растянутый на весь кадр.
 * Покрытие кадра: OverlayMatrixProvider считает размер оверлея как textureSize / размер_кадра,
 * поэтому getTextureSize возвращает размер кадра (его присылает configure(Size)).
 * Тогда оверлей при масштабе 1 и якоре по центру совпадает с кадром при любом размере видео
 * (в плеере — исходный размер клипа, в Transformer — 1080×1920). Bitmap растягивает GPU.
 */
private class VignetteOverlay(strength: Float) : BitmapOverlay() {
    private val bitmap: Bitmap = makeVignetteBitmap(strength)
    private var frame: Size? = null

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        frame = videoSize
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap = bitmap

    override fun getTextureSize(presentationTimeUs: Long): Size =
        frame ?: Size(bitmap.width, bitmap.height)
}

private fun makeVignetteBitmap(strength: Float, side: Int = 256): Bitmap {
    val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val half = side / 2f
    val edgeAlpha = (strength / 100f * 0.85f).coerceIn(0f, 1f)
    val edge = (edgeAlpha * 255f).toInt() shl 24 // чёрный с альфой
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // Радиус до угла: у краёв затемнение полное, центр прозрачный
        shader = RadialGradient(
            half, half, half * 1.4142f,
            intArrayOf(0x00000000, 0x00000000, edge),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    Canvas(bmp).drawRect(0f, 0f, side.toFloat(), side.toFloat(), paint)
    return bmp
}

/**
 * Эффекты для превью в ExoPlayer. В отличие от [gradeEffects] никогда не пустые:
 * без цветокора — крошечная нейтральная таблица 2×2×2, которая ничего не меняет.
 * ExoPlayer применяет эффекты, только когда включает видеодорожку, поэтому после замены
 * списка редактор перезапускает плеер с той же позиции (см. EditorScreen).
 */
fun previewGradeEffects(grade: ColorGrade): List<Effect> =
    gradeEffects(grade).ifEmpty { listOf(SingleColorLut.createFromCube(GradeLut(ColorGrade.NEUTRAL).toCube(2))) }
