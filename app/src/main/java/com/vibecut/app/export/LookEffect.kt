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
import com.vibecut.app.model.LookParams
import com.vibecut.app.model.Looks
import com.vibecut.app.model.LutLibrary

/**
 * Лук (цветовой стиль кадра) одним шейдером. resolve вызывается на КАЖДЫЙ кадр с его presentationTimeUs;
 * null или нейтральные параметры — кадр копируется без изменений.
 * Формула та же, что в Looks.applyCpu (миниатюры): менять только вместе.
 */
@UnstableApi
class LookEffect(val resolve: (presentationTimeUs: Long) -> LookParams?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            LookProgram(context.applicationContext, resolve, useHdr)
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }

    // Лук может меняться во времени (слои, сила), поэтому «пустым» эффект не объявляем.
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}

private const val LOOK_VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val LOOK_COPY = """#version 100
precision mediump float;
uniform sampler2D uTexSampler;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTexSampler, vUv); }
"""

private val LOOK_FRAGMENT = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
varying vec2 vUv;
uniform float uExposure;
uniform float uContrast;
uniform float uSat;
uniform float uTemp;
uniform float uTint;
uniform vec3 uShadow;
uniform vec3 uHigh;
uniform float uSplit;
uniform float uFade;
uniform float uBleach;
uniform float uDiff;
uniform float uHal;
uniform float uGrain;
uniform float uVig;
uniform float uChroma;
uniform vec2 uRadius;
uniform vec2 uRes;
uniform float uSeed;
uniform sampler2D uLut;
uniform float uLutSize;
uniform float uLutAmt;

const vec3 LW = vec3(0.2126, 0.7152, 0.0722);

vec3 tap(vec2 p) { return texture2D(uTexSampler, clamp(p, 0.0, 1.0)).rgb; }

// Таблица .cube: срезы по синему лежат рядом по горизонтали; красный и зелёный интерполирует
// текстура, синий — смешение двух соседних срезов (как CubeLut.apply на CPU).
vec3 lutApply(vec3 c) {
  float n = uLutSize;
  float b = c.b * (n - 1.0);
  float b0 = floor(b);
  float b1 = min(b0 + 1.0, n - 1.0);
  float x = (c.r * (n - 1.0) + 0.5) / (n * n);
  float y = (c.g * (n - 1.0) + 0.5) / n;
  vec3 s0 = texture2D(uLut, vec2(x + b0 / n, y)).rgb;
  vec3 s1 = texture2D(uLut, vec2(x + b1 / n, y)).rgb;
  return mix(s0, s1, b - b0);
}

void main() {
  vec3 c = tap(vUv);
  // Хроматическая аберрация: красный и синий разъезжаются от центра.
  if (uChroma > 0.0) {
    vec2 off = (vUv - 0.5) * 2.0 * uChroma * ${Looks.CHROMA_GAIN};
    c.r = tap(vUv + off).r;
    c.b = tap(vUv - off).b;
  }
  if (uLutAmt > 0.0) c = mix(c, lutApply(clamp(c, 0.0, 1.0)), uLutAmt);
  // Свечения считаем по исходному кадру одним проходом: диск золотого угла, веса гаусса.
  vec3 bF = vec3(0.0);
  vec3 bD = vec3(0.0);
  vec3 bH = vec3(0.0);
  if (uDiff > 0.0 || uHal > 0.0) {
    float ws = 0.0;
    for (int i = 0; i < 24; i++) {
      float r = sqrt((float(i) + 0.5) / 24.0);
      float t = float(i) * 2.3999632;
      float w = exp(-2.0 * r * r);
      vec3 s = tap(vUv + vec2(cos(t), sin(t)) * r * uRadius);
      float l = dot(s, LW);
      bF += s * w;
      bD += s * smoothstep(0.25, 1.0, l) * w;
      bH += s * clamp((l - 0.7) / 0.3, 0.0, 1.0) * w;
      ws += w;
    }
    bF /= ws; bD /= ws; bH /= ws;
  }
  // Экспозиция, температура, оттенок.
  c *= exp2(uExposure);
  c.r += ${Looks.TEMP_GAIN} * uTemp;
  c.b -= ${Looks.TEMP_GAIN} * uTemp;
  c.g -= ${Looks.TINT_G} * uTint;
  c.r += ${Looks.TINT_RB} * uTint;
  c.b += ${Looks.TINT_RB} * uTint;
  // Контраст с мягкой S-кривой для плюса.
  vec3 lin = (c - 0.5) * (1.0 + uContrast) + 0.5;
  c = mix(lin, smoothstep(0.0, 1.0, clamp(lin, 0.0, 1.0)), max(uContrast, 0.0) * 0.5);
  // Насыщенность.
  float l = dot(c, LW);
  c = vec3(l) + (c - vec3(l)) * (1.0 + uSat);
  c = clamp(c, 0.0, 1.0);
  // Сплит-тонинг: цветовой сдвиг теней и светов без смены яркости.
  l = dot(c, LW);
  c += (uShadow - dot(uShadow, LW)) * (1.0 - l) * (1.0 - l) * uSplit * 0.7;
  c += (uHigh - dot(uHigh, LW)) * l * l * uSplit * 0.7;
  // Матовость.
  c = c * (1.0 - 0.15 * uFade) + 0.12 * uFade;
  c = clamp(c, 0.0, 1.0);
  // Блич-байпас: overlay с яркостью и частичная десатурация.
  if (uBleach > 0.0) {
    l = dot(c, LW);
    vec3 ov = mix(2.0 * c * l, 1.0 - 2.0 * (1.0 - c) * (1.0 - l), step(0.5, c));
    c = mix(c, ov, uBleach * 0.8);
    l = dot(c, LW);
    c = vec3(l) + (c - vec3(l)) * (1.0 - 0.5 * uBleach);
    c = clamp(c, 0.0, 1.0);
  }
  // Дымка: подмешка размытия и экранное свечение светлого.
  if (uDiff > 0.0) {
    c = mix(c, bF, 0.35 * uDiff);
    vec3 g = clamp(bD * ${Looks.DIFF_GAIN}, 0.0, 1.0) * uDiff * 0.9;
    c = 1.0 - (1.0 - c) * (1.0 - g);
  }
  // Ореол: красно-оранжевое свечение от ярких мест.
  if (uHal > 0.0) {
    vec3 g = clamp(dot(bH, LW) * ${Looks.HAL_GAIN} * uHal * vec3(1.0, 0.35, 0.15), 0.0, 1.0);
    c = 1.0 - (1.0 - c) * (1.0 - g);
  }
  // Виньетка.
  if (uVig > 0.0) {
    c *= 1.0 - uVig * 0.6 * smoothstep(0.35, 0.95, length((vUv - 0.5) * 2.0));
  }
  // Зерно: шум от положения и времени.
  if (uGrain > 0.0) {
    float t = sin(dot(vUv * uRes, vec2(12.9898, 78.233)) + uSeed * 37.719) * 43758.5453;
    c += (fract(t) - 0.5) * ${Looks.GRAIN_GAIN} * uGrain;
  }
  gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""

@UnstableApi
private class LookProgram(
    private val context: android.content.Context,
    private val resolve: (Long) -> LookParams?,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val look = GlProgram(LOOK_VERTEX, LOOK_FRAGMENT)
    private val copy = GlProgram(LOOK_VERTEX, LOOK_COPY)
    private var width = 1
    private var height = 1
    // Текстура своей таблицы .cube и id, который в ней лежит.
    private var lutTex = -1
    private var lutId: String? = null
    private var lutSize = 0

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth.coerceAtLeast(1)
        height = inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val p = resolve(presentationTimeUs)
            val active = p != null && !p.isNeutral
            val prog = if (active) look else copy
            prog.use()
            if (active) setUniforms(p!!, presentationTimeUs, inputTexId)
            prog.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            prog.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
            prog.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e, presentationTimeUs)
        }
    }

    /** Загружает таблицу id в текстуру (один раз на смену id); false — таблицы нет. */
    private fun ensureLut(id: String): Boolean {
        if (id == lutId && lutTex != -1) return true
        val lut = LutLibrary.get(context, id) ?: return false
        if (lutTex == -1) lutTex = GlUtil.generateTexture()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTex)
        val w = lut.size * lut.size
        val buf = java.nio.ByteBuffer.allocateDirect(w * lut.size * 4).put(lut.toRgba())
        buf.position(0)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, lut.size, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        lutId = id
        lutSize = lut.size
        return true
    }

    private fun setUniforms(p: LookParams, us: Long, texId: Int) {
        val hasLut = p.lut != null && p.lutAmount > 0f && ensureLut(p.lut)
        look.setSamplerTexIdUniform("uLut", if (hasLut) lutTex else texId, 1)
        look.setFloatUniform("uLutSize", if (hasLut) lutSize.toFloat() else 2f)
        look.setFloatUniform("uLutAmt", if (hasLut) p.lutAmount.coerceIn(0f, 1f) else 0f)
        fun ch(c: Int, shift: Int) = ((c shr shift) and 0xFF) / 255f
        val aspect = width.toFloat() / height
        look.setFloatUniform("uExposure", p.exposure)
        look.setFloatUniform("uContrast", p.contrast)
        look.setFloatUniform("uSat", p.saturation)
        look.setFloatUniform("uTemp", p.temperature)
        look.setFloatUniform("uTint", p.tint)
        look.setFloatsUniform("uShadow", floatArrayOf(ch(p.shadowColor, 16), ch(p.shadowColor, 8), ch(p.shadowColor, 0)))
        look.setFloatsUniform("uHigh", floatArrayOf(ch(p.highlightColor, 16), ch(p.highlightColor, 8), ch(p.highlightColor, 0)))
        look.setFloatUniform("uSplit", p.split)
        look.setFloatUniform("uFade", p.fade)
        look.setFloatUniform("uBleach", p.bleach)
        look.setFloatUniform("uDiff", p.diffusion)
        look.setFloatUniform("uHal", p.halation)
        look.setFloatUniform("uGrain", p.grain)
        look.setFloatUniform("uVig", p.vignette)
        look.setFloatUniform("uChroma", p.chroma)
        // Радиус — доля высоты кадра; по x делим на пропорции, чтобы диск был круглым.
        look.setFloatsUniform("uRadius", floatArrayOf(Looks.BLUR_RADIUS / aspect, Looks.BLUR_RADIUS))
        look.setFloatsUniform("uRes", floatArrayOf(width.toFloat(), height.toFloat()))
        // Зерно меняется каждый кадр; seed ограничен, чтобы не терять точность float.
        look.setFloatUniform("uSeed", ((us / 1000L) % 997L).toFloat() / 997f)
    }

    override fun release() {
        super.release()
        try {
            look.delete()
            copy.delete()
            if (lutTex != -1) GlUtil.deleteTexture(lutTex)
            lutTex = -1
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }
}
