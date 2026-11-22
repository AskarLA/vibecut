package com.vibecut.app.export

import android.graphics.Matrix
import androidx.media3.common.Effect
import androidx.media3.common.util.Size
import androidx.media3.effect.MatrixTransformation
import com.vibecut.app.model.Transform

/**
 * Эффект положения/масштаба/поворота, зависящий от времени кадра.
 *
 * Математика. Вершины в NDC: x,y из [-1,1], y ВВЕРХ; в NDC кадр квадратный, поэтому поворот
 * «как есть» исказил бы кадр с пропорцией a = w/h не равной 1. Цепочка для точки p:
 *   1) равномерный масштаб s;
 *   2) (x*a, y): переход в единицы, пропорциональные пикселям;
 *   3) поворот на -rotation (по часовой на экране = по часовой при y вверх = отрицательный угол);
 *   4) (x/a, y): обратно в NDC;
 *   5) сдвиг (2*x, -2*y): ширина NDC равна 2, а у экранного +y направлен вниз.
 */
fun transformEffect(provider: (presentationTimeUs: Long) -> Transform): Effect =
    object : MatrixTransformation {
        private var aspect = 1f

        // Размер на выходе не меняем, только запоминаем пропорции входа.
        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            aspect = if (inputHeight > 0) inputWidth.toFloat() / inputHeight else 1f
            return Size(inputWidth, inputHeight)
        }

        override fun getMatrix(presentationTimeUs: Long): Matrix {
            val t = provider(presentationTimeUs)
            return Matrix().apply {
                // Растяжение по высоте (sy) — до поворота, как в превью (graphicsLayer: масштаб, потом поворот).
                postScale(t.scale, t.scale * t.sy)
                postScale(aspect, 1f)
                postRotate(-t.rotation)
                postScale(1f / aspect, 1f)
                postTranslate(2f * t.x, -2f * t.y)
            }
        }
    }

/**
 * Прозрачность клипа главной дорожки по ключам: под ним ничего нет, поэтому прозрачность = уход в чёрный
 * (цвет умножается на opacity) — так же выглядит превью, где плеер становится прозрачным над чёрным фоном.
 */
fun opacityEffect(provider: (presentationTimeUs: Long) -> Float): Effect =
    object : androidx.media3.effect.RgbMatrix {
        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
            val o = provider(presentationTimeUs).coerceIn(0f, 1f)
            // Матрица 4×4 по столбцам: RGB × o, альфа без изменений.
            return floatArrayOf(
                o, 0f, 0f, 0f,
                0f, o, 0f, 0f,
                0f, 0f, o, 0f,
                0f, 0f, 0f, 1f,
            )
        }
    }
