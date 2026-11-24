package com.vibecut.app.export

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.vibecut.app.ai.TrackPoint

/**
 * «Зум за лицом» для одного кадра: точка лица в долях кадра исходника (y вниз) и значения эффекта.
 * face == null — трека нет, кадр копируется.
 */
class FaceFrame(val face: TrackPoint?, val values: Map<String, Float>)

/**
 * Масштаб и центр зума: лицо стремится в центр кадра (чуть выше — headroom), но центр зажат так,
 * чтобы увеличенный кадр не открывал края. Одна функция для шейдера и тестов.
 * Возвращает (scale, cx, cy) в долях кадра исходника, y вниз.
 */
fun faceZoom(face: TrackPoint, amount: Float, headroom: Float): Triple<Float, Float, Float> {
    val s = 1f + amount.coerceIn(0f, 1f) * 1.5f
    val half = 0.5f / s
    val cx = face.cx.coerceIn(half, 1f - half)
    // Лицо выше центра: центр зума ниже лица на headroom от видимой высоты.
    val cy = (face.cy + headroom * (1f / s)).coerceIn(half, 1f - half)
    return Triple(s, cx, cy)
}

@UnstableApi
class FaceGlEffect(val resolve: (presentationTimeUs: Long) -> FaceFrame?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            FaceProgram(resolve, useHdr)
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
}

private const val FACE_VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val FACE_FRAGMENT = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
varying vec2 vUv;
uniform vec2 uCenter;   // центр зума в текстурных координатах (y вверх)
uniform float uScale;
void main() {
  gl_FragColor = texture2D(uTexSampler, clamp((vUv - 0.5) / uScale + uCenter, 0.0, 1.0));
}
"""

@UnstableApi
private class FaceProgram(private val resolve: (Long) -> FaceFrame?, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(FACE_VERTEX, FACE_FRAGMENT)

    override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val f = resolve(presentationTimeUs)
            val face = f?.face
            val (s, cx, cy) = if (face == null) Triple(1f, 0.5f, 0.5f)
            else faceZoom(face, (f.values["amount"] ?: 0f) / 100f, (f.values["headroom"] ?: 0f) / 100f)
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            // Трек — y вниз, текстура — y вверх.
            program.setFloatsUniform("uCenter", floatArrayOf(cx, 1f - cy))
            program.setFloatUniform("uScale", s)
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try { program.delete() } catch (_: Exception) {}
    }
}
