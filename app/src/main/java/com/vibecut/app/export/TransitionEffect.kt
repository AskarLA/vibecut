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
import com.vibecut.app.model.Transitions

/**
 * Шейдер переходов: resolve на каждый кадр; null или TrFrame.shaderIdle — кадр копируется без изменений.
 * Работает на исходном кадре (до вписывания); frameAspect — пропорция кадра проекта, по ней 3D-грани
 * строятся в координатах готового кадра, как в превью.
 */
@UnstableApi
class TransitionGlEffect(
    val frameAspect: Float = 9f / 16f,
    val resolve: (presentationTimeUs: Long) -> TrFrame?,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            TransitionProgram(resolve, frameAspect, useHdr)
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

/** Общие функции шума для переходов и наложения (прожиг плёнки, засветка). */
internal const val TR_NOISE_GLSL = """
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
float vnoise1(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  float a = hash(i), b = hash(i + vec2(1.0, 0.0)), c2 = hash(i + vec2(0.0, 1.0)), d = hash(i + vec2(1.0, 1.0));
  return mix(mix(a, b, f.x), mix(c2, d, f.x), f.y);
}
float vnoise(vec2 p) { return 0.6 * vnoise1(p) + 0.3 * vnoise1(p * 2.1 + 3.7) + 0.1 * vnoise1(p * 4.3 + 9.1); }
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
uniform vec3 uColor;      // цвет заливки
uniform vec2 uPixel;      // размер «пикселя» в текстурных координатах (0 — выкл.)
uniform float uLeak;      // засветка 0..1
uniform float uBurn;      // прожиг 0..1
uniform float uFace;      // 1 — 3D-грань, -1 — грань ребром (пусто), 0 — нет
uniform vec3 uH0;
uniform vec3 uH1;
uniform vec3 uH2;
uniform vec2 uFit;        // доля кадра, которую занимает видео после вписывания
uniform float uAspect;    // пропорция исходника

// Сдвиги текущей полосы глитча: x — вся полоса, y — дополнительно канал R.
vec2 gShift;
${TR_NOISE_GLSL}

vec4 tap(vec2 p) { return texture2D(uTexSampler, clamp(p, 0.0, 1.0)); }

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
  vec2 uv = vUv;
  if (uFace != 0.0) {
    // 3D-грань: точка готового кадра -> точка на грани (обратная перспектива) -> текстура исходника.
    if (uFace < 0.0) { gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); return; }
    vec3 f = vec3((vUv * 2.0 - 1.0) * uFit, 1.0);
    float w = dot(uH2, f);
    vec2 g = vec2(dot(uH0, f), dot(uH1, f)) / w;
    vec2 s = g / uFit;
    if (w <= 0.0 || abs(s.x) > 1.0 || abs(s.y) > 1.0) { gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); return; }
    uv = s * 0.5 + 0.5;
  }
  if (uPixel.y > 0.0) uv = (floor(uv / uPixel) + 0.5) * uPixel;
  gShift = vec2(0.0);
  if (uGlitch > 0.0) {
    // Число и сдвиги полос зависят только от зерна кадра.
    float bands = 12.0 + floor(hash(vec2(uSeed, 1.7)) * 13.0);
    float band = floor(uv.y * bands);
    float h = hash(vec2(band, uSeed * 91.0));
    if (h > 0.5) {
      float s = (hash(vec2(band + 7.0, uSeed * 53.0)) - 0.5) * 2.0 * 0.08 * uGlitch;
      gShift = vec2(s, s * 0.6 + (h - 0.75) * 0.04 * uGlitch);
    }
  }
  vec4 c = src(uv);
  bool motion = uZoom > 0.0 || uDir.x != 0.0 || uDir.y != 0.0;
  if (motion) {
    // Радиальный смаз (как ZOOM_BLUR) и смаз по направлению в одном проходе, 24 точки.
    vec2 q = uv - 0.5;
    vec4 acc = vec4(0.0);
    for (int i = 0; i < 24; i++) {
      float k = (float(i) + 0.5) / 24.0 - 0.5;
      acc += src(0.5 + q * (1.0 - uZoom * k) + uDir * k);
    }
    c = acc / 24.0;
  }
  if (uRadius.y > 0.0) {
    // Неподвижный диск золотого угла с гауссовыми весами (без случайного поворота — он давал зерно).
    vec4 acc = motion ? c : src(uv);
    float wsum = 1.0;
    for (int i = 0; i < 48; i++) {
      float r = sqrt((float(i) + 0.5) / 48.0);
      float t = float(i) * 2.3999632;
      float w = exp(-2.0 * r * r);
      acc += src(uv + vec2(cos(t), sin(t)) * r * uRadius) * w;
      wsum += w;
    }
    vec4 b = acc / wsum;
    c = motion ? mix(c, b, 0.5) : b;
  }
  vec2 q = (vUv - 0.5) * vec2(uAspect, 1.0);
  if (uLeak > 0.0) {
    // Засветка: два тёплых пятна плывут через кадр и экранно складываются с ним; к стыку — почти белое.
    vec2 a = vec2(-0.9 + 1.4 * uLeak, 0.25);
    vec2 b = vec2(0.8 - 1.2 * uLeak, -0.3);
    float l1 = exp(-dot(q - a, q - a) * 3.0);
    float l2 = exp(-dot(q - b, q - b) * 5.0);
    vec3 lc = vec3(1.0, 0.55, 0.18) * l1 + vec3(1.0, 0.28, 0.38) * l2;
    vec3 g = clamp(lc * uLeak * 1.8, 0.0, 1.0);
    c.rgb = 1.0 - (1.0 - c.rgb) * (1.0 - g);
    c.rgb = mix(c.rgb, vec3(1.0, 0.9, 0.78), uLeak * uLeak * 0.75);
  }
  if (uBurn > 0.0) {
    // Прожиг: неподвижный шум, порог растёт — пятна выгорают с оранжевым краем и белой серединой.
    float n = vnoise(q * 3.0 + vec2(4.1, 2.7)) * 0.75 + (1.0 - length(q)) * 0.25;
    float t = 1.0 - uBurn * 1.25;
    float m = smoothstep(t, t + 0.08, n);
    vec3 fire = mix(vec3(0.95, 0.25, 0.02), vec3(1.0, 0.97, 0.85), smoothstep(t + 0.06, t + 0.3, n));
    c.rgb = mix(c.rgb, fire, m);
  }
  if (uFade > 0.0) c.rgb = mix(c.rgb, uColor, uFade);
  gl_FragColor = c;
}
"""

@UnstableApi
private class TransitionProgram(
    private val resolve: (Long) -> TrFrame?,
    private val frameAspect: Float,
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
        val col = when {
            f.fadeColor != 0 -> f.fadeColor
            f.fadeWhite -> android.graphics.Color.WHITE
            else -> android.graphics.Color.BLACK
        }
        fx.setFloatsUniform("uColor", floatArrayOf(android.graphics.Color.red(col) / 255f, android.graphics.Color.green(col) / 255f, android.graphics.Color.blue(col) / 255f))
        // Пиксель до 1/10 высоты кадра; квадратный за счёт деления на пропорции.
        val px = f.pixel.coerceIn(0f, 1f).let { it * it } * 0.1f
        fx.setFloatsUniform("uPixel", if (px > 0.002f) floatArrayOf(px / aspect, px) else floatArrayOf(0f, 0f))
        fx.setFloatUniform("uLeak", f.leak.coerceIn(0f, 1f))
        fx.setFloatUniform("uBurn", f.burn.coerceIn(0f, 1f))
        fx.setFloatUniform("uAspect", aspect)
        val sx = minOf(1f, aspect / frameAspect)
        val sy = minOf(1f, frameAspect / aspect)
        fx.setFloatsUniform("uFit", floatArrayOf(sx, sy))
        val h = if (f.face != 0) Transitions.faceInverse(f.face, f.faceDeg, frameAspect) else null
        fx.setFloatUniform("uFace", if (f.face == 0) 0f else if (h == null) -1f else 1f)
        val m = h ?: floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        fx.setFloatsUniform("uH0", floatArrayOf(m[0], m[1], m[2]))
        fx.setFloatsUniform("uH1", floatArrayOf(m[3], m[4], m[5]))
        fx.setFloatsUniform("uH2", floatArrayOf(m[6], m[7], m[8]))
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
