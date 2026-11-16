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
import com.vibecut.app.ai.PersonMasks
import com.vibecut.app.model.FxType

/** Маска человека и значения эффекта для одного кадра. mask == null — кадр копируется без изменений. */
class PersonFrame(val mask: PersonMasks.Mask?, val values: Map<String, Float>)

/**
 * Эффекты по маске человека (BG_BLUR, BG_REMOVE, PERSON_OUTLINE). resolve вызывается на каждый кадр
 * с его presentationTimeUs; null или нет маски — кадр копируется.
 * Маска строится по тому же неповёрнутому кадру исходника, что и вход шейдера, поэтому координаты совпадают
 * (отличается только направление строк: маска хранится сверху вниз, текстура кадра — снизу вверх; шейдер переворачивает v).
 */
@UnstableApi
class PersonGlEffect(val type: FxType, val resolve: (presentationTimeUs: Long) -> PersonFrame?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            PersonProgram(type, resolve, useHdr)
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
}

private const val VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val COPY_FRAGMENT = """#version 100
precision mediump float;
uniform sampler2D uTexSampler;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTexSampler, vUv); }
"""

private fun personFragment(mode: Int): String = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
#define MODE $mode
uniform sampler2D uTexSampler;
uniform sampler2D uMask;
varying vec2 vUv;
uniform vec2 uRadius;   // радиус эффекта в uv (по x с поправкой на пропорции)
uniform float uAmount;
uniform float uGlow;
uniform vec3 uColor;

vec4 tap(vec2 p) { return texture2D(uTexSampler, clamp(p, 0.0, 1.0)); }
// Маска хранится сверху вниз, v кадра — снизу вверх.
float mk(vec2 p) {
  p = clamp(p, 0.0, 1.0);
  return texture2D(uMask, vec2(p.x, 1.0 - p.y)).r;
}

void main() {
  vec4 c = tap(vUv);
  float m0 = mk(vUv);
#if MODE == 0
  // Размытие фона: диск золотого угла (как BLUR в FxEffects), человек остаётся резким.
  vec4 acc = c;
  float wsum = 1.0;
  for (int i = 0; i < 48; i++) {
    float r = sqrt((float(i) + 0.5) / 48.0);
    float t = float(i) * 2.3999632;
    float w = exp(-2.0 * r * r);
    acc += tap(vUv + vec2(cos(t), sin(t)) * r * uRadius) * w;
    wsum += w;
  }
  vec4 blurred = acc / wsum;
  // Край смягчаем: усредняем маску по малому кольцу.
  float ms = m0;
  for (int i = 0; i < 8; i++) {
    float t = float(i) * 0.7853982;
    ms += mk(vUv + vec2(cos(t), sin(t)) * uRadius * 0.15);
  }
  ms /= 9.0;
  float p = smoothstep(0.3, 0.7, ms);
  c = mix(blurred, c, p);
#elif MODE == 1
  // Убрать фон: альфа = маска с мягким краем; цвет премультиплицирован.
  float ms = m0;
  float n = 1.0;
  for (int i = 0; i < 12; i++) {
    float t = float(i) * 0.5235988;
    ms += mk(vUv + vec2(cos(t), sin(t)) * uRadius);
    n += 1.0;
  }
  ms /= n;
  float a = smoothstep(0.35, 0.65, ms);
  c = vec4(c.rgb * a, a);
#else
  // Обводка: расширяем маску на uRadius (максимум по двум кольцам), берём только полосу вне человека.
  float dil = m0;
  for (int i = 0; i < 16; i++) {
    float t = float(i) * 0.3926991;
    vec2 d = vec2(cos(t), sin(t));
    dil = max(dil, mk(vUv + d * uRadius));
    dil = max(dil, mk(vUv + d * uRadius * 0.5));
  }
  float person = smoothstep(0.4, 0.7, m0);
  float ring = smoothstep(0.3, 0.6, dil) * (1.0 - person);
  // Свечение: размытая маска на большем радиусе, только вне человека.
  float g = 0.0;
  float gw = 0.0;
  for (int i = 0; i < 24; i++) {
    float r = sqrt((float(i) + 0.5) / 24.0);
    float t = float(i) * 2.3999632;
    float w = exp(-2.0 * r * r);
    g += mk(vUv + vec2(cos(t), sin(t)) * r * uRadius * 3.0) * w;
    gw += w;
  }
  g = g / gw * (1.0 - person) * (1.0 - ring);
  vec3 rgb = mix(c.rgb, uColor, ring);
  vec3 glow = uColor * clamp(g * 2.0 * uGlow, 0.0, 1.0);
  rgb = 1.0 - (1.0 - rgb) * (1.0 - glow);
  c = vec4(rgb, c.a);
#endif
  gl_FragColor = c;
}
"""

private fun personMode(t: FxType): Int = when (t) {
    FxType.BG_BLUR -> 0
    FxType.BG_REMOVE -> 1
    FxType.PERSON_OUTLINE -> 2
    else -> throw IllegalArgumentException("$t не эффект маски человека")
}

/** HSV (s = 1, v = 1) → RGB; hue в градусах. */
private fun hueRgb(hue: Float): FloatArray {
    val h = ((hue % 360f) + 360f) % 360f / 60f
    val x = 1f - kotlin.math.abs(h % 2f - 1f)
    return when (h.toInt()) {
        0 -> floatArrayOf(1f, x, 0f)
        1 -> floatArrayOf(x, 1f, 0f)
        2 -> floatArrayOf(0f, 1f, x)
        3 -> floatArrayOf(0f, x, 1f)
        4 -> floatArrayOf(x, 0f, 1f)
        else -> floatArrayOf(1f, 0f, x)
    }
}

@UnstableApi
private class PersonProgram(
    private val type: FxType,
    private val resolve: (Long) -> PersonFrame?,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val fx = GlProgram(VERTEX, personFragment(personMode(type)))
    private val copy = GlProgram(VERTEX, COPY_FRAGMENT)
    private var width = 1
    private var height = 1
    private var maskTex = 0
    private var uploaded: PersonMasks.Mask? = null

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth.coerceAtLeast(1)
        height = inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val frame = resolve(presentationTimeUs)
            val mask = frame?.mask
            val active = frame != null && mask != null && setUniforms(frame, mask, inputTexId)
            val p = if (active) fx else copy
            if (!active) {
                copy.use()
                copy.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            }
            p.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
            p.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e, presentationTimeUs)
        }
    }

    /** Загружает маску в GL_LUMINANCE-текстуру, только если объект маски сменился. */
    private fun uploadMask(m: PersonMasks.Mask) {
        if (maskTex == 0) {
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            maskTex = t[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        if (uploaded === m) return
        // Строки маски идут без выравнивания по 4 байта.
        val prev = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_TEXTURE_BINDING_2D, prev, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        m.bytes.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, m.w, m.h, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, m.bytes)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prev[0])
        uploaded = m
    }

    /** Заполняет uniform; false — сила нулевая, кадр копируется. */
    private fun setUniforms(f: PersonFrame, m: PersonMasks.Mask, texId: Int): Boolean {
        fun v(id: String) = f.values[id] ?: 0f
        val aspect = width.toFloat() / height
        // Размеры — доли высоты кадра; по x делим на пропорции, чтобы радиус был круглым.
        fun toUv(heightFrac: Float) = floatArrayOf(heightFrac / aspect, heightFrac)
        when (type) {
            FxType.BG_BLUR -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatsUniform("uRadius", toUv(v("amount") / 100f * 0.04f))
            }
            FxType.BG_REMOVE -> {
                fx.use()
                // Мягкость края: до 1.5 % высоты кадра.
                fx.setFloatsUniform("uRadius", toUv(v("feather") / 100f * 0.015f))
            }
            FxType.PERSON_OUTLINE -> {
                if (v("width") <= 0f) return false
                fx.use()
                // Толщина — в пикселях кадра высотой 1080, чтобы вид не зависел от разрешения.
                fx.setFloatsUniform("uRadius", toUv(v("width") / 1080f))
                fx.setFloatUniform("uGlow", v("glow") / 100f)
                fx.setFloatsUniform("uColor", hueRgb(v("hue")))
            }
            else -> return false
        }
        uploadMask(m)
        fx.setSamplerTexIdUniform("uTexSampler", texId, 0)
        fx.setSamplerTexIdUniform("uMask", maskTex, 1)
        return true
    }

    override fun release() {
        super.release()
        try {
            fx.delete()
            copy.delete()
            if (maskTex != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(maskTex), 0)
                maskTex = 0
            }
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }
}
