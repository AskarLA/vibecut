package com.vibecut.app.export

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.GradeLut
import com.vibecut.app.model.effective
import com.vibecut.app.model.toCube

/** Снимок цветокора для превью. version растёт при каждой правке — программа перезагружает таблицу, только когда он изменился. */
class LiveGrade(val version: Long, val cube: Array<Array<IntArray>>?, val vignette: Float)

/** Цветокор, который меняется на лету: current() читается на каждом кадре. cube == null — цвет без изменений. */
class LiveGradeEffect(val current: () -> LiveGrade) : GlEffect {
    @Throws(VideoFrameProcessingException::class)
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        LiveGradeProgram(useHdr, current)

    // Цвет читается каждый кадр, поэтому «пустым» эффект не считаем
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}

/** Удобная сборка снимка из ColorGrade (таблица 33³ считается здесь — вызывать НЕ на главном потоке). */
fun liveGradeOf(grade: ColorGrade, version: Long): LiveGrade {
    val eff = grade.effective()
    val neutralColor = eff.copy(vignette = 0f, lookAmount = ColorGrade.NEUTRAL.lookAmount).isNeutral
    val cube = if (neutralColor) null else GradeLut(grade).toCube()
    return LiveGrade(version, cube, eff.vignette.coerceIn(0f, 100f))
}

private const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val FRAGMENT = """
precision highp float;
varying vec2 vUv;
uniform sampler2D uTex;
uniform sampler2D uLut;
uniform float uSize;      // сторона куба
uniform float uUseLut;    // 1 — применять таблицу
uniform float uEdgeAlpha; // 0 — без виньетки

// Срез по синему: x = b*size + r, y = g; в пределах среза берём центры текселей
vec3 slice(vec3 p, float b) {
  float x = (b * uSize + 0.5 + p.r) / (uSize * uSize);
  float y = (0.5 + p.g) / uSize;
  return texture2D(uLut, vec2(x, y)).rgb;
}

void main() {
  vec4 c = texture2D(uTex, vUv);
  vec3 rgb = c.rgb;
  if (uUseLut > 0.5) {
    vec3 p = clamp(rgb, 0.0, 1.0) * (uSize - 1.0);
    float b0 = floor(p.b);
    float b1 = min(b0 + 1.0, uSize - 1.0);
    rgb = mix(slice(p, b0), slice(p, b1), p.b - b0);
  }
  if (uEdgeAlpha > 0.0) {
    // Как в VignetteOverlay: радиальный градиент до угла, прозрачный до 0.45
    float d = min(length(vUv - 0.5) * 1.4142, 1.0);
    float a = uEdgeAlpha * clamp((d - 0.45) / 0.55, 0.0, 1.0);
    rgb *= (1.0 - a);
  }
  gl_FragColor = vec4(rgb, c.a);
}
"""

private class LiveGradeProgram(
    useHdr: Boolean,
    private val current: () -> LiveGrade,
) : BaseGlShaderProgram(useHdr, 1) {
    private val program: GlProgram
    private var lutTex = -1
    private var loadedVersion = Long.MIN_VALUE
    private var lutSize = 0

    init {
        try {
            program = GlProgram(VERTEX, FRAGMENT)
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val g = current()
            if (g.version != loadedVersion) {
                upload(g.cube)
                loadedVersion = g.version
            }
            val useLut = g.cube != null && lutSize > 0
            program.use()
            program.setSamplerTexIdUniform("uTex", inputTexId, 0)
            // Сэмплер должен указывать на текстуру всегда: без таблицы Media3 падал на bind
            // («No call to setSamplerTexId»), и превью отключало ВСЕ эффекты — цветокор и эффекты «не работали».
            program.setSamplerTexIdUniform("uLut", if (useLut) lutTex else inputTexId, 1)
            program.setFloatUniform("uSize", lutSize.toFloat())
            program.setFloatUniform("uUseLut", if (useLut) 1f else 0f)
            val edge = (g.vignette.coerceIn(0f, 100f) / 100f * 0.85f).coerceIn(0f, 1f)
            program.setFloatUniform("uEdgeAlpha", edge)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    /** Грузит куб в 2D-текстуру size² × size (вызывается на GL-потоке). */
    private fun upload(cube: Array<Array<IntArray>>?) {
        if (cube == null) {
            lutSize = 0
            return
        }
        val size = cube.size
        val w = size * size
        val px = IntArray(w * size)
        for (r in 0 until size) for (gI in 0 until size) for (b in 0 until size) {
            px[gI * w + b * size + r] = cube[r][gI][b]
        }
        val bmp = Bitmap.createBitmap(w, size, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, w, 0, 0, w, size)
        if (lutTex == -1) lutTex = GlUtil.generateTexture()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
        lutSize = size
    }

    override fun release() {
        super.release()
        try {
            program.delete()
            if (lutTex != -1) GlUtil.deleteTexture(lutTex)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }
}
