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
import com.vibecut.app.ai.DepthMaps
import com.vibecut.app.model.FxType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Глубина и значения эффекта для одного кадра; timeMs — время клипа (для «качания» камеры). depth == null — кадр копируется. */
class DepthFrame(val depth: DepthMaps.Depth?, val values: Map<String, Float>, val timeMs: Long)

/**
 * Эффекты по карте глубины (DEPTH_3D, DEPTH_BLUR). resolve вызывается на каждый кадр с его presentationTimeUs;
 * null или нет глубины — кадр копируется. Глубина строится по тому же неповёрнутому кадру исходника, что и вход шейдера;
 * карта хранится сверху вниз, текстура кадра — снизу вверх, поэтому шейдер переворачивает v при выборке глубины.
 */
@UnstableApi
class DepthGlEffect(val type: FxType, val resolve: (presentationTimeUs: Long) -> DepthFrame?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            DepthProgram(type, resolve, useHdr)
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

// MODE 0 — 3D-наезд (параллакс), MODE 1 — портретное размытие.
private fun depthFragment(mode: Int): String = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
#define MODE $mode
uniform sampler2D uTexSampler;
uniform sampler2D uDepthA;
uniform sampler2D uDepthB;
uniform float uMix;
varying vec2 vUv;
#if MODE == 0
uniform vec2 uShift;   // размах смещения в uv (уже с синусом времени)
uniform float uZoom;   // масштаб кадра < 1: запас, чтобы края не показывались
#else
uniform vec2 uRadius;  // максимальный радиус в uv
uniform float uFocus;  // глубина фокуса 0..1
#endif

vec4 tap(vec2 p) { return texture2D(uTexSampler, clamp(p, 0.0, 1.0)); }
// Глубина с плавным переходом между двумя картами; v переворачиваем (карта сверху вниз).
float depthAt(vec2 p) {
  vec2 q = vec2(p.x, 1.0 - p.y);
  return mix(texture2D(uDepthA, q).r, texture2D(uDepthB, q).r, uMix);
}

void main() {
#if MODE == 0
  // Обратное отображение: ищем исходную точку y, для которой y + (d(y) - 0.5) * S = x. Итерации сходятся
  // к ближайшему к камере слою; если последние шаги расходятся (край объекта) — берём более дальний слой,
  // иначе на открывшемся месте тянется передний план.
  vec2 x = 0.5 + (vUv - 0.5) * uZoom;
  vec2 y = x;
  vec2 yPrev = x;
  for (int i = 0; i < 4; i++) {
    yPrev = y;
    y = x - (depthAt(y) - 0.5) * uShift;
  }
  float d1 = depthAt(y);
  float d0 = depthAt(yPrev);
  if (abs(d1 - d0) > 0.08 && d0 < d1) y = yPrev;
  vec4 c = tap(y);
#else
  vec4 c0 = tap(vUv);
  float d = depthAt(vUv);
  // Мёртвая зона у плоскости фокуса: небольшая глубина не должна размывать.
  float coc = max(abs(d - uFocus) - 0.08, 0.0) / 0.92;
  vec4 acc = c0;
  float wsum = 1.0;
  if (coc > 0.0) {
    vec2 rad = uRadius * coc;
    for (int i = 0; i < 32; i++) {
      float r = sqrt((float(i) + 0.5) / 32.0);
      float t = float(i) * 2.3999632;
      vec2 p = vUv + vec2(cos(t), sin(t)) * r * rad;
      // Резкие соседи не «затекают» в размытую область: вес по их собственному радиусу размытия.
      float tc = max(abs(depthAt(p) - uFocus) - 0.08, 0.0) / 0.92;
      float w = exp(-2.0 * r * r) * clamp(tc / max(coc * r, 0.02), 0.0, 1.0);
      acc += tap(p) * w;
      wsum += w;
    }
  }
  vec4 c = acc / wsum;
#endif
  gl_FragColor = c;
}
"""

@UnstableApi
private class DepthProgram(
    private val type: FxType,
    private val resolve: (Long) -> DepthFrame?,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val fx = GlProgram(VERTEX, depthFragment(if (type == FxType.DEPTH_3D) 0 else 1))
    private val copy = GlProgram(VERTEX, COPY_FRAGMENT)
    private var width = 1
    private var height = 1
    private val tex = IntArray(2)
    private val uploaded = arrayOfNulls<Any>(2)

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth.coerceAtLeast(1)
        height = inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val frame = resolve(presentationTimeUs)
            val depth = frame?.depth
            val active = frame != null && depth != null && setUniforms(frame, depth, inputTexId)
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

    /** Загружает карту в GL_LUMINANCE-текстуру номер slot, только если объект карты сменился. */
    private fun upload(slot: Int, w: Int, h: Int, bytes: java.nio.ByteBuffer) {
        if (tex[slot] == 0) {
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            tex[slot] = t[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[slot])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        if (uploaded[slot] === bytes) return
        val prev = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_TEXTURE_BINDING_2D, prev, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[slot])
        // Строки карты идут без выравнивания по 4 байта.
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        bytes.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, w, h, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, bytes)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prev[0])
        uploaded[slot] = bytes
    }

    /** Заполняет uniform; false — сила нулевая, кадр копируется. */
    private fun setUniforms(f: DepthFrame, d: DepthMaps.Depth, texId: Int): Boolean {
        fun v(id: String) = f.values[id] ?: 0f
        val aspect = width.toFloat() / height
        if (v("amount") <= 0f) return false
        upload(0, d.w, d.h, d.a)
        // Если соседняя карта та же (последний кадр), вторую текстуру не грузим повторно.
        upload(1, d.w, d.h, d.b)
        fx.use()
        when (type) {
            FxType.DEPTH_3D -> {
                // Размах до 4 % высоты кадра; медленное качание туда-обратно с периодом 3 с.
                val ang = Math.toRadians(v("angle").toDouble())
                val wave = sin(2.0 * PI * f.timeMs / 3000.0).toFloat()
                val s = v("amount") / 100f * 0.04f * wave
                val sx = cos(ang).toFloat() * s / aspect
                val sy = sin(ang).toFloat() * s
                fx.setFloatsUniform("uShift", floatArrayOf(sx, sy))
                // Максимум смещения по оси = 0.5·размах; запас по краям — на всю его величину и ещё чуть-чуть.
                val m = 0.04f * v("amount") / 100f
                fx.setFloatUniform("uZoom", (1f - maxOf(abs(m / aspect), abs(m)) * 0.55f * 2f).coerceIn(0.8f, 1f))
            }
            FxType.DEPTH_BLUR -> {
                fx.setFloatsUniform("uRadius", floatArrayOf(v("amount") / 100f * 0.03f / aspect, v("amount") / 100f * 0.03f))
                // Фокус 0..100 -> глубина 1..0 (0 % — самое близкое).
                fx.setFloatUniform("uFocus", 1f - (v("focus") / 100f).coerceIn(0f, 1f))
            }
            else -> return false
        }
        fx.setFloatUniform("uMix", d.mix.coerceIn(0f, 1f))
        fx.setSamplerTexIdUniform("uTexSampler", texId, 0)
        fx.setSamplerTexIdUniform("uDepthA", tex[0], 1)
        fx.setSamplerTexIdUniform("uDepthB", tex[1], 2)
        return true
    }

    override fun release() {
        super.release()
        try {
            fx.delete()
            copy.delete()
            for (i in 0..1) if (tex[i] != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(tex[i]), 0)
                tex[i] = 0
            }
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }
}
