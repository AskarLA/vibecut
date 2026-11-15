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
import com.vibecut.app.model.TrFrame

/** Шейдер переходов: resolve на каждый кадр; null или TrFrame.shaderIdle — кадр копируется без изменений. */
@UnstableApi
class TransitionGlEffect(val resolve: (presentationTimeUs: Long) -> TrFrame?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            TransitionProgram(resolve, useHdr)
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
}

private const val TR_VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val TR_COPY = """#version 100
precision mediump float;
uniform sampler2D uTexSampler;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTexSampler, vUv); }
"""

private const val TR_FRAGMENT = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
varying vec2 vUv;
uniform float uZoom;      // сила радиального смаза (0 — выкл.)
uniform vec2 uDir;        // вектор смаза в текстурных координатах
uniform vec2 uRadius;     // радиус размытия (0 — выкл.)
uniform vec2 uRgb;        // сдвиг каналов в текстурных координатах
uniform float uGlitch;    // 0..1
uniform float uSeed;      // 0..1
uniform float uFade;
uniform float uWhite;

// Сдвиги текущей полосы глитча: x — вся полоса, y — дополнительно канал R.
vec2 gShift;

vec4 tap(vec2 p) { return texture2D(uTexSampler, clamp(p, 0.0, 1.0)); }
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }

// Выборка с глитчем и разносом каналов; без них — одна обычная выборка.
vec4 src(vec2 p) {
  p.x += gShift.x;
  if (uRgb.x > 0.0 || uRgb.y > 0.0 || gShift.y != 0.0) {
    vec4 c = tap(p);
    c.r = tap(p + uRgb + vec2(gShift.y, 0.0)).r;
    c.b = tap(p - uRgb).b;
    return c;
  }
  return tap(p);
}

void main() {
  gShift = vec2(0.0);
  if (uGlitch > 0.0) {
    // Число и сдвиги полос зависят только от зерна кадра.
    float bands = 12.0 + floor(hash(vec2(uSeed, 1.7)) * 13.0);
    float band = floor(vUv.y * bands);
    float h = hash(vec2(band, uSeed * 91.0));
    if (h > 0.5) {
      float s = (hash(vec2(band + 7.0, uSeed * 53.0)) - 0.5) * 2.0 * 0.08 * uGlitch;
      gShift = vec2(s, s * 0.6 + (h - 0.75) * 0.04 * uGlitch);
    }
  }
  vec4 c = src(vUv);
  bool motion = uZoom > 0.0 || uDir.x != 0.0 || uDir.y != 0.0;
  if (motion) {
    // Радиальный смаз (как ZOOM_BLUR) и смаз по направлению в одном проходе, 24 точки.
    vec2 q = vUv - 0.5;
    vec4 acc = vec4(0.0);
    for (int i = 0; i < 24; i++) {
      float k = (float(i) + 0.5) / 24.0 - 0.5;
      acc += src(0.5 + q * (1.0 - uZoom * k) + uDir * k);
    }
    c = acc / 24.0;
  }
  if (uRadius.y > 0.0) {
    // Неподвижный диск золотого угла с гауссовыми весами (без случайного поворота — он давал зерно).
    vec4 acc = motion ? c : src(vUv);
    float wsum = 1.0;
    for (int i = 0; i < 48; i++) {
      float r = sqrt((float(i) + 0.5) / 48.0);
      float t = float(i) * 2.3999632;
      float w = exp(-2.0 * r * r);
      acc += src(vUv + vec2(cos(t), sin(t)) * r * uRadius) * w;
      wsum += w;
    }
    vec4 b = acc / wsum;
    c = motion ? mix(c, b, 0.5) : b;
  }
  if (uFade > 0.0) c.rgb = mix(c.rgb, vec3(uWhite), uFade);
  gl_FragColor = c;
}
"""

@UnstableApi
private class TransitionProgram(
    private val resolve: (Long) -> TrFrame?,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val fx = GlProgram(TR_VERTEX, TR_FRAGMENT)
    private val copy = GlProgram(TR_VERTEX, TR_COPY)
    private var width = 1
    private var height = 1

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth.coerceAtLeast(1)
        height = inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val frame = resolve(presentationTimeUs)
            val active = frame != null && !frame.shaderIdle
            val p = if (active) fx else copy
            if (active) setUniforms(frame!!, inputTexId) else {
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

    private fun setUniforms(f: TrFrame, texId: Int) {
        val aspect = width.toFloat() / height
        // Размеры — доли высоты кадра; по x делим на пропорции, чтобы шаг был круглым.
        fx.use()
        fx.setFloatUniform("uZoom", f.zoomBlur.coerceIn(0f, 1f) * 0.3f)
        // Текстура снизу вверх, экранное +y вниз — переворачиваем y.
        fx.setFloatsUniform("uDir", floatArrayOf(f.dirBlurX / aspect, -f.dirBlurY))
        val br = f.blur.coerceIn(0f, 1f) * 0.05f
        fx.setFloatsUniform("uRadius", floatArrayOf(br / aspect, br))
        val rg = f.rgb.coerceIn(0f, 1f) * 0.025f
        fx.setFloatsUniform("uRgb", floatArrayOf(rg / aspect, 0f))
        fx.setFloatUniform("uGlitch", f.glitch.coerceIn(0f, 1f))
        // Зерно ограничено, чтобы не терять точность float.
        fx.setFloatUniform("uSeed", (Math.floorMod(f.seed, 997)).toFloat() / 997f)
        fx.setFloatUniform("uFade", f.fade.coerceIn(0f, 1f))
        fx.setFloatUniform("uWhite", if (f.fadeWhite) 1f else 0f)
        fx.setSamplerTexIdUniform("uTexSampler", texId, 0)
    }

    override fun release() {
        super.release()
        try {
            fx.delete()
            copy.delete()
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }
}
