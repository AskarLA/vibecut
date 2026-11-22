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
import com.vibecut.app.model.OverlapFrame
import com.vibecut.app.model.Transitions

/**
 * Продолжение старого клипа в переходе с наложением (сдвиг, куб, шторки, «по яркости»): сдвигает,
 * поворачивает гранью куба или вырезает маской — там, где старого клипа нет, кадр прозрачный, и снизу виден новый.
 * Работает на исходном кадре, как и в превью (второй плеер), геометрия — в координатах готового кадра.
 *
 * premultiplied: превью (TextureView) ждёт цвет, умноженный на альфу; компоновщик экспорта
 * смешивает как SRC_ALPHA / ONE_MINUS_SRC_ALPHA (проверено по байткоду DefaultVideoCompositor) — без умножения.
 */
@UnstableApi
class OverlapGlEffect(
    private val frameAspect: Float,
    private val premultiplied: Boolean,
    private val resolve: (presentationTimeUs: Long) -> OverlapFrame?,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            OverlapProgram(frameAspect, premultiplied, resolve, useHdr)
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
}

private const val OV_VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val OV_FRAGMENT = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
varying vec2 vUv;
uniform float uMode;    // 0 — только сдвиг/грань, 1 круг, 2 линия, 3 звезда, 4 сердце, 5 по яркости
uniform float uE;       // ход перехода 0..1
uniform vec2 uShift;    // сдвиг в NDC кадра (y вверх)
uniform float uFace;    // 1 — грань куба, -1 — грань ребром, 0 — нет
uniform vec3 uH0;
uniform vec3 uH1;
uniform vec3 uH2;
uniform vec2 uFit;      // доля кадра под видео
uniform float uFA;      // пропорция кадра проекта
uniform float uPremul;

float dot2(vec2 v) { return dot(v, v); }

// Расстояния до фигур со знаком (минус — внутри), формулы Иниго Квилеса.
float sdStar5(vec2 p, float r, float rf) {
  vec2 k1 = vec2(0.809016994375, -0.587785252292);
  vec2 k2 = vec2(-k1.x, k1.y);
  p.x = abs(p.x);
  p -= 2.0 * max(dot(k1, p), 0.0) * k1;
  p -= 2.0 * max(dot(k2, p), 0.0) * k2;
  p.x = abs(p.x);
  p.y -= r;
  vec2 ba = rf * vec2(-k1.y, k1.x) - vec2(0.0, 1.0);
  float h = clamp(dot(p, ba) / dot(ba, ba), 0.0, r);
  return length(p - ba * h) * sign(p.y * ba.x - p.x * ba.y);
}
float sdHeart(vec2 p) {
  p.x = abs(p.x);
  if (p.y + p.x > 1.0) return sqrt(dot2(p - vec2(0.25, 0.75))) - 0.35355339;
  return sqrt(min(dot2(p - vec2(0.0, 1.0)), dot2(p - 0.5 * max(p.x + p.y, 0.0)))) * sign(p.x - p.y);
}

void main() {
  vec2 f = (vUv * 2.0 - 1.0) * uFit;   // эта точка в NDC готового кадра
  vec2 g = f - uShift;
  if (uFace != 0.0) {
    if (uFace < 0.0) { gl_FragColor = vec4(0.0); return; }
    vec3 h = vec3(g, 1.0);
    float w = dot(uH2, h);
    if (w <= 0.0) { gl_FragColor = vec4(0.0); return; }
    g = vec2(dot(uH0, h), dot(uH1, h)) / w;
  }
  vec2 s = g / uFit;
  if (abs(s.x) > 1.0 || abs(s.y) > 1.0) { gl_FragColor = vec4(0.0); return; }
  vec4 c = texture2D(uTexSampler, s * 0.5 + 0.5);
  float a = 1.0;
  // Маска — по точке кадра в высотах (x умножен на пропорцию), фигура растёт из центра.
  vec2 p = f * vec2(uFA, 1.0);
  float R = length(vec2(uFA, 1.0));
  float k = pow(uE, 1.3);
  if (uMode > 0.5 && uMode < 1.5) {
    a = smoothstep(-0.012, 0.012, length(p) - uE * R * 1.03);
  } else if (uMode < 2.5 && uMode > 1.5) {
    vec2 d = normalize(vec2(1.0, 0.35));
    float L = abs(uFA * d.x) + abs(d.y) + 0.03;
    a = smoothstep(-0.012, 0.012, dot(p, d) - (-L + 2.0 * L * uE));
  } else if (uMode < 3.5 && uMode > 2.5) {
    a = uE >= 1.0 ? 0.0 : smoothstep(-0.012, 0.012, sdStar5(p, k * R * 2.9, 0.45));
  } else if (uMode < 4.5 && uMode > 3.5) {
    float sc = max(k * R * 2.6, 0.0001);
    a = uE >= 1.0 ? 0.0 : smoothstep(-0.012, 0.012, sdHeart(p / sc + vec2(0.0, 0.5)) * sc);
  } else if (uMode > 4.5) {
    // По яркости: порог растёт, тёмные места уходят первыми.
    float l = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));
    float t = uE * 1.2 - 0.1;
    a = smoothstep(t - 0.1, t + 0.1, l);
  }
  a *= c.a;
  gl_FragColor = uPremul > 0.5 ? vec4(c.rgb * a, a) : vec4(c.rgb, a);
}
"""

@UnstableApi
private class OverlapProgram(
    private val frameAspect: Float,
    private val premultiplied: Boolean,
    private val resolve: (Long) -> OverlapFrame?,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(OV_VERTEX, OV_FRAGMENT)
    private var aspect = 1f

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        aspect = inputWidth.toFloat() / inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val f = resolve(presentationTimeUs) ?: OverlapFrame(0f)
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatUniform("uMode", f.mask.toFloat())
            program.setFloatUniform("uE", f.e.coerceIn(0f, 1f))
            // Сдвиг Transform: x в ширинах кадра (вправо), y в высотах (вниз) -> NDC с y вверх.
            program.setFloatsUniform("uShift", floatArrayOf(2f * f.shiftX, -2f * f.shiftY))
            val h = if (f.face != 0) Transitions.faceInverse(f.face, f.faceDeg, frameAspect) else null
            program.setFloatUniform("uFace", if (f.face == 0) 0f else if (h == null) -1f else 1f)
            val m = h ?: floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
            program.setFloatsUniform("uH0", floatArrayOf(m[0], m[1], m[2]))
            program.setFloatsUniform("uH1", floatArrayOf(m[3], m[4], m[5]))
            program.setFloatsUniform("uH2", floatArrayOf(m[6], m[7], m[8]))
            program.setFloatsUniform("uFit", floatArrayOf(minOf(1f, aspect / frameAspect), minOf(1f, frameAspect / aspect)))
            program.setFloatUniform("uFA", frameAspect)
            program.setFloatUniform("uPremul", if (premultiplied) 1f else 0f)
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
