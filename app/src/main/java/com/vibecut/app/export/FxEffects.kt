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
uniform sampler2D uFlowSampler;
uniform float uFlowAmt;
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

#if MODE == 0
${FlowEstimator.DECODE_GLSL}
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
  // Движение внутри кадра: поток от прошлого кадра к текущему, умноженный на выдержку.
  if (uFlowAmt > 0.0) d += uFlowAmt * vcFlow(uFlowSampler, q);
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
    // Эти виды рисуют свои программы (PersonEffect, DepthEffect, SmoothSlowMo), не FxEffects.
    FxType.SMOOTH_SLOWMO, FxType.BG_BLUR, FxType.BG_REMOVE, FxType.PERSON_OUTLINE, FxType.DEPTH_3D, FxType.DEPTH_BLUR ->
        throw IllegalArgumentException("$t — не шейдер FxEffects")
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

    // Оптический поток (только смаз движения): копия прошлого входного кадра и его время.
    private var flowEstimator: FlowEstimator? = null
    private var prevTex = 0
    private var prevFbo = 0
    private var prevW = 0
    private var prevH = 0
    private var prevTimeUs = Long.MIN_VALUE
    private var flowTex = 0
    private var flowAmt = 0f

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth.coerceAtLeast(1)
        height = inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            // estimate() и копия кадра переключают FBO/viewport — запоминаем и возвращаем то, что поставил Media3.
            val savedFbo = IntArray(1)
            val savedVp = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, savedFbo, 0)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, savedVp, 0)
            fun restoreTarget() {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, savedFbo[0])
                GLES20.glViewport(savedVp[0], savedVp[1], savedVp[2], savedVp[3])
            }
            val frame = resolve(presentationTimeUs)
            flowAmt = 0f
            val active = frame != null && setUniforms(frame, presentationTimeUs, inputTexId)
            restoreTarget()
            val p = if (active) fx else copy
            if (!active) {
                copy.use()
                copy.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            }
            p.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
            p.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
            if (type == FxType.MOTION_BLUR && frame != null && (frame.values["flow"] ?: 0f) > 0f &&
                (frame.values["amount"] ?: 0f) > 0f
            ) {
                savePrev(inputTexId, presentationTimeUs)
                restoreTarget()
            }
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e, presentationTimeUs)
        }
    }

    /** Копирует входной кадр в собственную текстуру для следующего кадра. */
    private fun savePrev(inputTexId: Int, us: Long) {
        if (prevTex == 0 || prevW != width || prevH != height) {
            if (prevTex != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(prevTex), 0)
                GLES20.glDeleteFramebuffers(1, intArrayOf(prevFbo), 0)
            }
            val t = IntArray(1)
            val f = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glGenFramebuffers(1, f, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f[0])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, t[0], 0)
            prevTex = t[0]
            prevFbo = f[0]
            prevW = width
            prevH = height
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo)
        GLES20.glViewport(0, 0, width, height)
        copy.use()
        copy.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        copy.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        copy.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
        prevTimeUs = us
    }

    /** Заполняет uniform эффекта; false — сила нулевая, кадр просто копируется. */
    private fun setUniforms(f: FxFrame, us: Long, texId: Int): Boolean {
        fun v(id: String) = f.values[id] ?: 0f
        val aspect = width.toFloat() / height
        // Все размеры — доли высоты кадра; по x делим на пропорции, чтобы шаг был круглым.
        fun toUv(heightFrac: Float) = floatArrayOf(heightFrac / aspect, heightFrac)
        when (type) {
            FxType.MOTION_BLUR -> {
                if (v("amount") <= 0f) return false
                val from = f.motionFrom
                val to = f.motionTo
                val analytic = from != null && to != null && from != to
                // Поток считаем только для обычного следующего кадра: не после перемотки и не на стыке клипов.
                val gap = us - prevTimeUs
                var useFlow = false
                if (v("flow") > 0f && prevTex != 0 && prevW == width && prevH == height &&
                    prevTimeUs != Long.MIN_VALUE && gap > 0 && gap <= 100_000L
                ) {
                    val est = flowEstimator ?: FlowEstimator().also { flowEstimator = it }
                    flowTex = est.estimate(prevTex, texId, width, height)
                    // Выдержка 180 %: половина межкадрового сдвига при amount = 100.
                    flowAmt = v("flow") / 100f * v("amount") / 100f * 0.5f
                    useFlow = true
                }
                if (!analytic && !useFlow) return false
                val a = if (analytic) blurMatrix(from!!, to!!, width.toDouble() / height)
                else doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
                fx.use()
                fx.setFloatUniform("uFlowAmt", if (useFlow) flowAmt else 0f)
                // Без потока сэмплер всё равно должен указывать на валидную текстуру.
                fx.setSamplerTexIdUniform("uFlowSampler", if (useFlow) flowTex else texId, 1)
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
            FxType.SMOOTH_SLOWMO, FxType.BG_BLUR, FxType.BG_REMOVE, FxType.PERSON_OUTLINE, FxType.DEPTH_3D, FxType.DEPTH_BLUR -> return false
        }
        fx.setSamplerTexIdUniform("uTexSampler", texId, 0)
        return true
    }

    override fun release() {
        super.release()
        try {
            fx.delete()
            copy.delete()
            flowEstimator?.release()
            flowEstimator = null
            if (prevTex != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(prevTex), 0)
                GLES20.glDeleteFramebuffers(1, intArrayOf(prevFbo), 0)
                prevTex = 0
            }
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }
}
