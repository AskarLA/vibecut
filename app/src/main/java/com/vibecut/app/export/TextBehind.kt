@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.vibecut.app.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.vibecut.app.ai.PersonMasks
import com.vibecut.app.model.TextLayer
import com.vibecut.app.model.TextLayers
import com.vibecut.app.model.Transform

/**
 * Текст за человеком для одного кадра клипа: маска человека этого кадра, слои текста «за человеком»,
 * время проекта и движение клипа (ключи, тряска, переход) — чтобы текст стоял в кадре, а не ехал с клипом.
 */
class TextBehindFrame(val mask: PersonMasks.Mask?, val texts: List<TextLayer>, val projectMs: Long, val motion: Transform)

/**
 * Рисует слои «за человеком» прямо в кадр клипа (на исходном кадре, до вписывания и движения),
 * а человека по маске — поверх. Текст строится в координатах готового кадра: для точки исходника
 * считаем, куда она попадёт после вписывания и движения (та же матрица, что в transformEffect), и берём
 * текст там. Поэтому после вписывания и движения текст оказывается ровно на своём месте — и в превью
 * (движение даёт Compose), и в экспорте (Presentation + transformEffect).
 * Ограничение: текст виден только там, где есть видео клипа (на полях вписывания его нет).
 */
class TextBehindGlEffect(
    private val frameAspect: Float,
    private val resolve: (presentationTimeUs: Long) -> TextBehindFrame?,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            TextBehindProgram(frameAspect, resolve, useHdr)
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
}

private const val TB_VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val TB_FRAGMENT = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
uniform sampler2D uText;
uniform sampler2D uMask;
uniform float uHasMask;
uniform vec3 uF0;
uniform vec3 uF1;
varying vec2 vUv;
void main() {
  vec4 c = texture2D(uTexSampler, vUv);
  // Точка исходника -> NDC готового кадра -> координаты картинки текста (строки сверху вниз).
  vec3 p = vec3(vUv * 2.0 - 1.0, 1.0);
  vec2 f = vec2(dot(uF0, p), dot(uF1, p));
  vec2 tuv = vec2(f.x * 0.5 + 0.5, 0.5 - f.y * 0.5);
  vec4 t = vec4(0.0);
  if (tuv.x >= 0.0 && tuv.x <= 1.0 && tuv.y >= 0.0 && tuv.y <= 1.0) t = texture2D(uText, tuv);
  // Текст премультиплицирован (как Bitmap): «поверх» = t + c·(1 − a).
  vec3 over = t.rgb + c.rgb * (1.0 - t.a);
  float m = uHasMask > 0.5 ? smoothstep(0.35, 0.65, texture2D(uMask, vec2(vUv.x, 1.0 - vUv.y)).r) : 0.0;
  gl_FragColor = vec4(mix(over, c.rgb, m), c.a);
}
"""

private class TextBehindProgram(
    private val frameAspect: Float,
    private val resolve: (Long) -> TextBehindFrame?,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(TB_VERTEX, TB_FRAGMENT)
    private val copy = GlProgram(TB_VERTEX, "#version 100\nprecision mediump float;\nuniform sampler2D uTexSampler;\nvarying vec2 vUv;\nvoid main() { gl_FragColor = texture2D(uTexSampler, vUv); }\n")
    private var inAspect = 1f
    private var textTex = 0
    private var maskTex = 0
    private var uploadedMask: PersonMasks.Mask? = null
    private var textKey: String? = null
    // Картинка текста в пропорции кадра; ширина 720 — достаточно для подписей и не дорого перерисовывать.
    private val tw = 720
    private val th = (720 / frameAspect).toInt().coerceAtLeast(2)
    private val bmp: Bitmap = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        inAspect = inputWidth.toFloat() / inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    private fun tex(): Int {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return t[0]
    }

    /** Перерисовывает текст, только если изменился набор слоёв или идёт анимация (как TextFrameOverlay). */
    private fun updateText(layers: List<TextLayer>, ms: Long): Boolean {
        val visible = TextLayers.visibleAt(layers, ms)
        if (visible.isEmpty()) return false
        val dynamic = visible.any { !textLayerIsStaticAt(it, ms) }
        val key = visible.joinToString(",") { "${it.id}:${it.hashCode()}" } + if (dynamic) "@${ms / 33}" else ""
        if (textTex == 0) textTex = tex()
        if (key != textKey) {
            bmp.eraseColor(android.graphics.Color.TRANSPARENT)
            drawTextLayers(Canvas(bmp), tw, th, visible, ms)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textTex)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            textKey = key
        }
        return true
    }

    private fun uploadMask(m: PersonMasks.Mask) {
        if (maskTex == 0) maskTex = tex()
        if (uploadedMask === m) return
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        m.bytes.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, m.w, m.h, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, m.bytes)
        uploadedMask = m
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val f = resolve(presentationTimeUs)
            val active = f != null && updateText(f.texts, f.projectMs)
            if (!active) {
                copy.use()
                copy.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                copy.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
                copy.bindAttributesAndUniforms()
            } else {
                val fr = f!!
                fr.mask?.let { uploadMask(it) }
                // Вписывание исходника в кадр (доли NDC кадра), затем движение клипа.
                val m = Matrix().apply {
                    setScale(minOf(1f, inAspect / frameAspect), minOf(1f, frameAspect / inAspect))
                    postConcat(motionMatrix(fr.motion, frameAspect))
                }
                val v = FloatArray(9)
                m.getValues(v)
                program.use()
                program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                program.setSamplerTexIdUniform("uText", textTex, 1)
                program.setSamplerTexIdUniform("uMask", if (fr.mask != null) maskTex else textTex, 2)
                program.setFloatUniform("uHasMask", if (fr.mask != null) 1f else 0f)
                program.setFloatsUniform("uF0", floatArrayOf(v[0], v[1], v[2]))
                program.setFloatsUniform("uF1", floatArrayOf(v[3], v[4], v[5]))
                program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
                program.bindAttributesAndUniforms()
            }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            program.delete()
            copy.delete()
            if (textTex != 0) GLES20.glDeleteTextures(1, intArrayOf(textTex), 0)
            if (maskTex != 0) GLES20.glDeleteTextures(1, intArrayOf(maskTex), 0)
            bmp.recycle()
        } catch (_: Exception) {}
    }
}
