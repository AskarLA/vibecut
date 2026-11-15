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
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.FxType
import com.vibecut.app.model.Transform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Значения эффекта для одного кадра. motionFrom/motionTo — положение кадра (Transform клипа) мгновение назад и сейчас, только для MOTION_BLUR. */
class FxFrame(val values: Map<String, Float>, val motionFrom: Transform? = null, val motionTo: Transform? = null)

/**
 * FxFrame эффекта e клипа c в момент clipMs (выходное время от начала клипа).
 * Для смаза движения выдержка = amount% от одного кадра 30 fps: положение «мгновение назад» берём из тех же ключей и тряски.
 */
fun fxFrameAt(e: ClipEffect, c: Clip, clipMs: Long, clipStartMs: Long, beatsMs: List<Long>): FxFrame? {
    if (!e.enabled) return null
    val v = e.valuesAt(clipMs)
    if (e.type != FxType.MOTION_BLUR) return FxFrame(v)
    val shutterMs = (v["amount"] ?: 0f) / 100f * 33f
    val to = c.transformAt(clipMs.coerceAtLeast(0L), clipStartMs, beatsMs)
    val from = c.transformAt((clipMs - shutterMs.toLong()).coerceAtLeast(0L), clipStartMs, beatsMs)
    return FxFrame(v, from, to)
}

/**
 * Шейдерный эффект одного типа. resolve вызывается на КАЖДЫЙ кадр с его presentationTimeUs;
 * null или нулевая сила — кадр копируется без изменений.
 */
@UnstableApi
class FxGlEffect(val type: FxType, val resolve: (presentationTimeUs: Long) -> FxFrame?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            FxProgram(type, resolve, useHdr)
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
}

// ---------- GLSL ----------

private const val VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

// Копирование без изменений — для неактивного эффекта (дешёвый путь).
private const val COPY_FRAGMENT = """#version 100
precision mediump float;
uniform sampler2D uTexSampler;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTexSampler, vUv); }
"""

// Один исходник на все режимы: MODE выбирает ветку препроцессором, лишние uniform не объявляются.
private fun fragmentFor(mode: Int): String = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
#define MODE $mode
uniform sampler2D uTexSampler;
varying vec2 vUv;
#if MODE == 0
uniform vec3 uA0;
uniform vec3 uA1;
uniform float uTaps;
#elif MODE == 1
uniform float uAmount;
#elif MODE == 2
uniform vec2 uRadius;
#elif MODE == 3
uniform vec2 uRadius;
uniform float uAmount;
uniform float uThreshold;
#elif MODE == 4
uniform vec2 uOff;
#elif MODE == 5
uniform float uAmount;
#elif MODE == 6
uniform float uAmount;
uniform float uCell;
uniform float uSeed;
#endif

// Выборка с зажимом к краю кадра.
vec4 tap(vec2 p) { return texture2D(uTexSampler, clamp(p, 0.0, 1.0)); }
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }

void main() {
  vec4 c = tap(vUv);
#if MODE == 0
  // Смаз движения: точка q и её положение A*q «мгновение назад» (A посчитана на CPU).
  vec2 q = vUv;
  vec2 a = vec2(dot(uA0, vec3(q, 1.0)), dot(uA1, vec3(q, 1.0)));
  vec2 d = q - a;
  vec4 acc = vec4(0.0);
  float n = 0.0;
  for (int i = 0; i < 32; i++) {
    if (float(i) >= uTaps) break;
    float k = (float(i) + 0.5) / uTaps - 0.5;
    acc += tap(q - k * d);
    n += 1.0;
  }
  c = acc / max(n, 1.0);
#elif MODE == 1
  // Радиальный смаз: масштаб вокруг центра кадра от 1+s до 1-s.
  vec2 q = vUv - 0.5;
  vec4 acc = vec4(0.0);
  for (int i = 0; i < 16; i++) {
    float k = (float(i) + 0.5) / 16.0 - 0.5;
    acc += tap(0.5 + q * (1.0 - uAmount * k));
  }
  c = acc / 16.0;
#elif MODE == 2
  // Неподвижный диск золотого угла из 48 точек с гауссовыми весами. Поворот диска по пикселю
  // давал зерно вместо мягкости (тест FxExportTest: резкость росла), а веса убирают «копии» по краю.
  vec4 acc = c;
  float wsum = 1.0;
  for (int i = 0; i < 48; i++) {
    float r = sqrt((float(i) + 0.5) / 48.0);
    float t = float(i) * 2.3999632;
    float w = exp(-2.0 * r * r);
    acc += tap(vUv + vec2(cos(t), sin(t)) * r * uRadius) * w;
    wsum += w;
  }
  c = acc / wsum;
#elif MODE == 3
  // Яркая часть кадра -> размытие -> экранное сложение с оригиналом.
  vec3 acc = vec3(0.0);
  float wsum = 0.0;
  for (int i = 0; i < 48; i++) {
    float r = sqrt((float(i) + 0.5) / 48.0);
    float t = float(i) * 2.3999632;
    float w = exp(-2.0 * r * r);
    vec3 s = tap(vUv + vec2(cos(t), sin(t)) * r * uRadius).rgb;
    float l = dot(s, vec3(0.2126, 0.7152, 0.0722));
    acc += s * clamp((l - uThreshold) / max(1.0 - uThreshold, 0.001), 0.0, 1.0) * w;
    wsum += w;
  }
  vec3 g = clamp(acc / wsum * uAmount, 0.0, 1.0);
  c.rgb = 1.0 - (1.0 - c.rgb) * (1.0 - g);
#elif MODE == 4
  c.r = tap(vUv + uOff).r;
  c.b = tap(vUv - uOff).b;
#elif MODE == 5
  c.rgb = mix(c.rgb, vec3(1.0), uAmount);
#elif MODE == 6
  vec2 cell = floor(gl_FragCoord.xy / uCell);
  float n = hash(cell + vec2(uSeed * 17.0, uSeed * 31.0)) - 0.5;
  c.rgb = clamp(c.rgb + n * uAmount, 0.0, 1.0);
#endif
  gl_FragColor = c;
}
"""

private fun modeOf(t: FxType): Int = when (t) {
    FxType.MOTION_BLUR -> 0
    FxType.ZOOM_BLUR -> 1
    FxType.BLUR -> 2
    FxType.GLOW -> 3
    FxType.RGB_SPLIT -> 4
    FxType.FLASH -> 5
    FxType.GRAIN -> 6
    FxType.SMOOTH_SLOWMO -> throw IllegalArgumentException("SMOOTH_SLOWMO не шейдер")
}

// ---------- Матрицы для смаза движения (3x3 аффинные, построчно) ----------

private const val FRAME_ASPECT = 9.0 / 16.0

private fun mul(a: DoubleArray, b: DoubleArray): DoubleArray {
    val r = DoubleArray(9)
    for (i in 0..2) for (j in 0..2) for (k in 0..2) r[i * 3 + j] += a[i * 3 + k] * b[k * 3 + j]
    return r
}

/** Обратная к аффинной матрице (нижняя строка 0 0 1). */
private fun invAffine(m: DoubleArray): DoubleArray {
    val det = m[0] * m[4] - m[1] * m[3]
    val d = if (kotlin.math.abs(det) < 1e-9) 1e-9 else det
    val a = m[4] / d
    val b = -m[1] / d
    val c = -m[3] / d
    val e = m[0] / d
    return doubleArrayOf(
        a, b, -(a * m[2] + b * m[5]),
        c, e, -(c * m[2] + e * m[5]),
        0.0, 0.0, 1.0,
    )
}

/**
 * Матрица кадра Transform в единицах, пропорциональных пикселям кадра 9:16 (x*aspect, y; y вверх).
 * Те же знаки, что в transformEffect: масштаб, поворот на -rotation, сдвиг (2x*aspect, -2y).
 */
private fun frameMatrix(t: Transform): DoubleArray {
    val phi = -t.rotation * PI / 180.0
    val cs = cos(phi) * t.scale
    val sn = sin(phi) * t.scale
    return doubleArrayOf(
        cs, -sn, 2.0 * t.x * FRAME_ASPECT,
        sn, cs, -2.0 * t.y,
        0.0, 0.0, 1.0,
    )
}

/**
 * A = C^-1 * Mto^-1 * Mfrom * C в текстурных координатах: куда точка q «была» мгновение назад.
 * C переводит текстуру в единицы кадра с учётом вписывания видео в 9:16.
 */
private fun blurMatrix(from: Transform, to: Transform, inputAspect: Double): DoubleArray {
    val sx = min(1.0, inputAspect / FRAME_ASPECT)
    val sy = min(1.0, FRAME_ASPECT / inputAspect)
    val c = doubleArrayOf(
        2.0 * sx * FRAME_ASPECT, 0.0, -sx * FRAME_ASPECT,
        0.0, 2.0 * sy, -sy,
        0.0, 0.0, 1.0,
    )
    return mul(invAffine(c), mul(invAffine(frameMatrix(to)), mul(frameMatrix(from), c)))
}

// ---------- Программа ----------

@UnstableApi
private class FxProgram(
    private val type: FxType,
    private val resolve: (Long) -> FxFrame?,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val fx = GlProgram(VERTEX, fragmentFor(modeOf(type)))
    private val copy = GlProgram(VERTEX, COPY_FRAGMENT)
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
            val active = frame != null && setUniforms(frame, presentationTimeUs, inputTexId)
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

    /** Заполняет uniform эффекта; false — сила нулевая, кадр просто копируется. */
    private fun setUniforms(f: FxFrame, us: Long, texId: Int): Boolean {
        fun v(id: String) = f.values[id] ?: 0f
        val aspect = width.toFloat() / height
        // Все размеры — доли высоты кадра; по x делим на пропорции, чтобы шаг был круглым.
        fun toUv(heightFrac: Float) = floatArrayOf(heightFrac / aspect, heightFrac)
        when (type) {
            FxType.MOTION_BLUR -> {
                val from = f.motionFrom ?: return false
                val to = f.motionTo ?: return false
                if (from == to || v("amount") <= 0f) return false
                val a = blurMatrix(from, to, width.toDouble() / height)
                fx.use()
                fx.setFloatsUniform("uA0", floatArrayOf(a[0].toFloat(), a[1].toFloat(), a[2].toFloat()))
                fx.setFloatsUniform("uA1", floatArrayOf(a[3].toFloat(), a[4].toFloat(), a[5].toFloat()))
                fx.setFloatUniform("uTaps", v("quality").coerceIn(2f, 32f))
            }
            FxType.ZOOM_BLUR -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", v("amount") / 100f * 0.3f)
            }
            FxType.BLUR -> {
                if (v("radius") <= 0f) return false
                fx.use()
                fx.setFloatsUniform("uRadius", toUv(v("radius") / 100f * 0.05f))
            }
            FxType.GLOW -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatsUniform("uRadius", toUv(v("radius") / 100f * 0.1f))
                fx.setFloatUniform("uAmount", v("amount") / 100f)
                fx.setFloatUniform("uThreshold", (v("threshold") / 100f).coerceIn(0f, 0.99f))
            }
            FxType.RGB_SPLIT -> {
                if (v("amount") <= 0f) return false
                val r = v("amount") / 100f * 0.03f
                val ang = Math.toRadians(v("angle").toDouble())
                fx.use()
                fx.setFloatsUniform("uOff", floatArrayOf(cos(ang).toFloat() * r / aspect, sin(ang).toFloat() * r))
            }
            FxType.FLASH -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
            }
            FxType.GRAIN -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", v("amount") / 100f * 0.5f)
                // Клетка зерна в пикселях при высоте 1080.
                fx.setFloatUniform("uCell", (v("size") * height / 1080f).coerceAtLeast(1f))
                // Шум меняется каждый кадр; seed ограничен, чтобы не терять точность float.
                fx.setFloatUniform("uSeed", ((us / 1000L) % 997L).toFloat() / 997f)
            }
            FxType.SMOOTH_SLOWMO -> return false
        }
        fx.setSamplerTexIdUniform("uTexSampler", texId, 0)
        return true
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
