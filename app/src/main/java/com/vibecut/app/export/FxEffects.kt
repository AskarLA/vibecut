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
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.min
import kotlin.math.sin

/** Значения эффекта для одного кадра. motionFrom/motionTo — положение кадра (Transform клипа) мгновение назад и сейчас, только для MOTION_BLUR. */
class FxFrame(
    val values: Map<String, Float>, val motionFrom: Transform? = null, val motionTo: Transform? = null,
    /** Пропорция кадра проекта (ширина/высота): смаз движения переводит Transform в пиксели по ней. */
    val frameAspect: Float = 9f / 16f,
)

/**
 * FxFrame эффекта e клипа c в момент clipMs (выходное время от начала клипа).
 * Для смаза движения выдержка = amount% от одного кадра 30 fps: положение «мгновение назад» берём из тех же ключей и тряски.
 */
fun fxFrameAt(e: ClipEffect, c: Clip, clipMs: Long, clipStartMs: Long, beatsMs: List<Long>, frameAspect: Float = 9f / 16f): FxFrame? {
    if (!e.enabled) return null
    // «На бит» — по времени проекта, так же в превью и экспорте.
    val v = e.valuesAt(clipMs, clipStartMs + clipMs, beatsMs)
    if (e.type != FxType.MOTION_BLUR) return FxFrame(v)
    val shutterMs = (v["amount"] ?: 0f) / 100f * 33f
    val to = c.transformAt(clipMs.coerceAtLeast(0L), clipStartMs, beatsMs)
    val from = c.transformAt((clipMs - shutterMs.toLong()).coerceAtLeast(0L), clipStartMs, beatsMs)
    return FxFrame(v, from, to, frameAspect)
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
#elif MODE == 7
uniform float uAmp;
uniform float uFreq;
uniform float uPhase;
uniform vec2 uDir;
uniform float uAspect;
#elif MODE == 8
uniform float uAmount;
uniform float uScale;
uniform float uTime;
uniform float uAspect;
#elif MODE == 9
uniform float uK;
uniform float uAspect;
#elif MODE == 10
uniform float uSeg;
uniform float uRot;
uniform float uAspect;
#elif MODE == 11
uniform float uAxis;
#elif MODE == 12
uniform vec2 uOff;
uniform float uScale;
uniform vec2 uRgb;
#elif MODE == 13
uniform vec2 uRadius;
uniform float uAmount;
uniform float uThreshold;
uniform vec3 uTint;
#elif MODE == 14
uniform vec2 uCenter;
uniform float uLen;
uniform float uAmount;
#elif MODE == 17
uniform vec2 uOff;
uniform float uRot;
uniform float uScale;
uniform float uAspect;
#elif MODE == 18
uniform float uScale;
uniform float uBlur;
#elif MODE == 19
uniform float uAmount;
uniform float uSeed;
uniform float uBlocks;
uniform float uRgb;
uniform float uLines;
uniform float uAspect;
#elif MODE == 20
uniform vec3 uH0;
uniform vec3 uH1;
uniform vec3 uH2;
#elif MODE == 15
uniform sampler2D uH1;
uniform sampler2D uH2;
uniform sampler2D uH3;
uniform float uW1;
uniform float uW2;
uniform float uW3;
#endif

#if MODE == 0
${FlowEstimator.DECODE_GLSL}
#endif

// Выборка с зажимом к краю кадра.
vec4 tap(vec2 p) { return texture2D(uTexSampler, clamp(p, 0.0, 1.0)); }
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
#if MODE == 8
// Плавный шум по сетке (value noise), две октавы: «жидкое» смещение без резких скачков.
float vnoise1(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  float a = hash(i), b = hash(i + vec2(1.0, 0.0)), c2 = hash(i + vec2(0.0, 1.0)), d = hash(i + vec2(1.0, 1.0));
  return mix(mix(a, b, f.x), mix(c2, d, f.x), f.y);
}
float vnoise(vec2 p) { return 0.65 * vnoise1(p) + 0.35 * vnoise1(p * 2.3 + 7.1); }
#endif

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
#elif MODE == 7
  // Волна: смещение поперёк направления uDir, синус по положению вдоль него (единицы — высота кадра).
  float s = dot(vec2(vUv.x * uAspect, vUv.y), uDir);
  vec2 n = vec2(-uDir.y, uDir.x);
  c = tap(vUv + n * vec2(1.0 / uAspect, 1.0) * uAmp * sin(s * uFreq + uPhase));
#elif MODE == 8
  vec2 p = vec2(vUv.x * uAspect, vUv.y) / uScale;
  vec2 d = vec2(vnoise(p + vec2(uTime, 0.0)), vnoise(p + vec2(5.2, 1.3 - uTime))) - 0.5;
  c = tap(vUv + d * vec2(1.0 / uAspect, 1.0) * uAmount);
#elif MODE == 9
  // Рыбий глаз: центр увеличен (uK > 0) или сжат (uK < 0), края кадра на месте — без чёрных полей.
  vec2 p = (vUv - 0.5) * vec2(uAspect, 1.0);
  float r2 = clamp(dot(p, p) / (0.25 * (uAspect * uAspect + 1.0)), 0.0, 1.0);
  vec2 q = p * (1.0 - uK * 0.5 * (1.0 - r2));
  c = tap(q / vec2(uAspect, 1.0) + 0.5);
#elif MODE == 10
  // Калейдоскоп: угол складывается в сектор и отражается — получается узор из uSeg лучей.
  vec2 p = (vUv - 0.5) * vec2(uAspect, 1.0);
  float seg = 6.2831853 / uSeg;
  float a = mod(atan(p.y, p.x) + uRot, seg);
  a = min(a, seg - a);
  vec2 q = vec2(cos(a), sin(a)) * length(p);
  c = tap(q / vec2(uAspect, 1.0) + 0.5);
#elif MODE == 11
  vec2 q = vUv;
  if (uAxis < 0.5 || uAxis > 1.5) q.x = q.x > 0.5 ? 1.0 - q.x : q.x;
  if (uAxis > 0.5) q.y = q.y < 0.5 ? 1.0 - q.y : q.y;
  c = tap(q);
#elif MODE == 12
  // Дёрганье: сдвиг и зум кадра рывком плюс разъезд красного и синего.
  vec2 q = (vUv - 0.5) / uScale + 0.5 + uOff;
  c = tap(q);
  c.r = tap(q + uRgb).r;
  c.b = tap(q - uRgb).b;
#elif MODE == 13
  // Глубокое свечение: яркое размывается в двух масштабах (ближний ореол + дальний), с цветом, экранно.
  vec3 acc = vec3(0.0);
  float ws = 0.0;
  for (int i = 0; i < 24; i++) {
    float r = sqrt((float(i) + 0.5) / 24.0);
    float t = float(i) * 2.3999632;
    vec2 o = vec2(cos(t), sin(t)) * r;
    float w = exp(-2.0 * r * r);
    vec3 s1 = tap(vUv + o * uRadius * 0.3).rgb;
    vec3 s2 = tap(vUv + o * uRadius).rgb;
    float l1 = dot(s1, vec3(0.2126, 0.7152, 0.0722));
    float l2 = dot(s2, vec3(0.2126, 0.7152, 0.0722));
    acc += s1 * clamp((l1 - uThreshold) / max(1.0 - uThreshold, 0.001), 0.0, 1.0) * w;
    acc += s2 * clamp((l2 - uThreshold) / max(1.0 - uThreshold, 0.001), 0.0, 1.0) * w * 0.7;
    ws += w * 1.7;
  }
  vec3 g = clamp(acc / ws * uAmount * uTint, 0.0, 1.0);
  c.rgb = 1.0 - (1.0 - c.rgb) * (1.0 - g);
#elif MODE == 14
  // Лучи: точка собирает яркость всех точек между собой и центром — свет расходится от центра.
  vec2 dir = uCenter - vUv;
  vec3 acc = vec3(0.0);
  for (int i = 0; i < 32; i++) {
    float k = float(i) / 32.0;
    vec3 s = tap(vUv + dir * k * uLen).rgb;
    float l = dot(s, vec3(0.2126, 0.7152, 0.0722));
    acc += s * smoothstep(0.5, 1.0, l) * (1.0 - k);
  }
  c.rgb = clamp(c.rgb + acc / 16.0 * uAmount, 0.0, 1.0);
#elif MODE == 17
  // Тряска: кадр сдвигается и поворачивается вокруг центра, чуть увеличен, чтобы края не показывались.
  vec2 p = (vUv - 0.5) * vec2(uAspect, 1.0);
  float cs = cos(uRot), sn = sin(uRot);
  p = vec2(cs * p.x - sn * p.y, sn * p.x + cs * p.y) / uScale;
  c = tap(p / vec2(uAspect, 1.0) + 0.5 + uOff);
#elif MODE == 18
  // Зум-удар: наезд от центра и радиальный смаз в сторону наезда.
  vec2 q = vUv - 0.5;
  vec4 acc = vec4(0.0);
  for (int i = 0; i < 16; i++) {
    float k = (float(i) + 0.5) / 16.0;
    acc += tap(0.5 + q / (uScale * (1.0 + uBlur * k)));
  }
  c = acc / 16.0;
#elif MODE == 19
  // Глитч: блоки двух размеров съезжают, каналы разъезжаются по строкам, строки развёртки темнее.
  vec2 uv = vUv;
  uv.x += (hash(vec2(floor(gl_FragCoord.y / 2.0), uSeed * 41.0)) - 0.5) * 0.006 * uLines * uAmount;
  vec2 g1 = floor(vec2(uv.x * 5.0, uv.y * 16.0));
  if (hash(g1 + uSeed * 13.0) < uBlocks * 0.4) uv.x += (hash(g1 + uSeed * 7.0) - 0.5) * 0.3 * uAmount;
  vec2 g2 = floor(vec2(uv.x * 13.0, uv.y * 38.0));
  if (hash(g2 + uSeed * 29.0) < uBlocks * 0.22) uv += (vec2(hash(g2 + 3.1 + uSeed), hash(g2 + 5.7 + uSeed)) - 0.5) * vec2(0.14, 0.04) * uAmount;
  float sh = uRgb * 0.035 * uAmount * (0.4 + hash(vec2(floor(uv.y * 24.0), uSeed * 17.0)));
  c = tap(uv);
  c.r = tap(uv + vec2(sh / uAspect, 0.0)).r;
  c.b = tap(uv - vec2(sh / uAspect, 0.0)).b;
  float line = mod(gl_FragCoord.y, 3.0) < 1.0 ? 1.0 : 0.0;
  c.rgb *= 1.0 - uLines * 0.4 * line * uAmount;
#elif MODE == 20
  // 3D-наклон и 3D-тряска: обратная перспектива, за краями — зеркальные копии (без чёрного).
  vec3 f = vec3(vUv * 2.0 - 1.0, 1.0);
  float w = dot(uH2, f);
  vec2 g = vec2(dot(uH0, f), dot(uH1, f)) / max(w, 0.0001);
  vec2 t = g * 0.5 + 0.5;
  t = 1.0 - abs(1.0 - mod(t, 2.0));
  c = texture2D(uTexSampler, t);
#elif MODE == 15
  // Эхо: текущий кадр и до трёх прошлых с убывающими весами.
  c = (c + texture2D(uH1, vUv) * uW1 + texture2D(uH2, vUv) * uW2 + texture2D(uH3, vUv) * uW3) / (1.0 + uW1 + uW2 + uW3);
#endif
  gl_FragColor = c;
}
"""

private fun modeOf(t: FxType): Int = when (t) {
    FxType.MOTION_BLUR -> 0
    FxType.SHAKE -> 17
    FxType.ZOOM_PUNCH -> 18
    FxType.GLITCH -> 19
    FxType.SHAKE_3D, FxType.TILT_3D -> 20
    FxType.ZOOM_BLUR -> 1
    FxType.BLUR -> 2
    FxType.GLOW -> 3
    FxType.RGB_SPLIT -> 4
    FxType.FLASH -> 5
    FxType.GRAIN -> 6
    FxType.WAVE_WARP -> 7
    FxType.TURBULENT -> 8
    FxType.FISHEYE -> 9
    FxType.KALEIDA -> 10
    FxType.MIRROR -> 11
    FxType.TWITCH -> 12
    FxType.DEEP_GLOW -> 13
    FxType.LIGHT_RAYS -> 14
    FxType.STROBE -> 5 // та же заливка белым, что у вспышки, — включается по частоте
    FxType.ECHO -> 15
    FxType.POSTERIZE_TIME -> 16 // своей ветки нет: рисуется копией удержанного кадра
    // Эти виды рисуют свои программы (PersonEffect, DepthEffect, SmoothSlowMo), не FxEffects.
    FxType.SMOOTH_SLOWMO, FxType.MOTION_TILE, FxType.BG_BLUR, FxType.BG_REMOVE, FxType.PERSON_OUTLINE, FxType.DEPTH_3D, FxType.DEPTH_BLUR ->
        throw IllegalArgumentException("$t — не шейдер FxEffects")
}

/**
 * Обратная перспектива для 3D-наклона и 3D-тряски (9 чисел построчно, NDC исходника): кадр как лист
 * поворачивается вокруг центра на rz (в плоскости), rx (вперёд-назад), ry (влево-вправо), камера в 3 высотах,
 * потом увеличивается на zoom и сдвигается на (dx, dy) в NDC.
 */
internal fun tiltInverse(rxDeg: Float, ryDeg: Float, rzDeg: Float, dx: Float, dy: Float, zoom: Float, aspect: Float): FloatArray {
    val cam = 3.0
    val a = aspect.toDouble()
    val local = floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f)
    val dst = FloatArray(8)
    val rx = Math.toRadians(rxDeg.toDouble())
    val ry = Math.toRadians(ryDeg.toDouble())
    val rz = Math.toRadians(rzDeg.toDouble())
    for (k in 0 until 4) {
        var x = local[k * 2] * a
        var y = local[k * 2 + 1].toDouble()
        var z = 0.0
        val x1 = x * cos(rz) - y * sin(rz)
        y = x * sin(rz) + y * cos(rz)
        x = x1
        val y2 = y * cos(rx) - z * sin(rx)
        z = y * sin(rx) + z * cos(rx)
        y = y2
        val x3 = x * cos(ry) + z * sin(ry)
        z = -x * sin(ry) + z * cos(ry)
        x = x3
        val p = cam / (cam - z).coerceAtLeast(0.2)
        dst[k * 2] = (x * p * zoom / a + dx).toFloat()
        dst[k * 2 + 1] = (y * p * zoom + dy).toFloat()
    }
    val m = android.graphics.Matrix()
    val inv = android.graphics.Matrix()
    if (!m.setPolyToPoly(local, 0, dst, 0, 4) || !m.invert(inv)) return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    val out = FloatArray(9)
    inv.getValues(out)
    return out
}

// ---------- Матрицы для смаза движения (3x3 аффинные, построчно) ----------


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
private fun frameMatrix(t: Transform, fa: Double): DoubleArray {
    val phi = -t.rotation * PI / 180.0
    // R(phi) * S(scale, scale*sy): растяжение по высоте — до поворота, как в transformEffect.
    val sx = t.scale.toDouble()
    val sy = (t.scale * t.sy).toDouble()
    return doubleArrayOf(
        cos(phi) * sx, -sin(phi) * sy, 2.0 * t.x * fa,
        sin(phi) * sx, cos(phi) * sy, -2.0 * t.y,
        0.0, 0.0, 1.0,
    )
}

/**
 * A = C^-1 * Mto^-1 * Mfrom * C в текстурных координатах: куда точка q «была» мгновение назад.
 * C переводит текстуру в единицы кадра с учётом вписывания видео в 9:16.
 */
private fun blurMatrix(from: Transform, to: Transform, inputAspect: Double, fa: Double): DoubleArray {
    val sx = min(1.0, inputAspect / fa)
    val sy = min(1.0, fa / inputAspect)
    val c = doubleArrayOf(
        2.0 * sx * fa, 0.0, -sx * fa,
        0.0, 2.0 * sy, -sy,
        0.0, 0.0, 1.0,
    )
    return mul(invAffine(c), mul(invAffine(frameMatrix(to, fa)), mul(frameMatrix(from, fa), c)))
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

    // Эхо: до трёх прошлых входных кадров (новые — в начале списка); пары [текстура, FBO].
    private val history = ArrayList<IntArray>()
    private var historyCount = 0
    private var historyTimeUs = Long.MIN_VALUE
    // Дёрганость: удержанный кадр и номер «ступеньки» времени, к которой он относится.
    private var hold: IntArray? = null
    private var holdSlot = Long.MIN_VALUE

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
            if (type == FxType.POSTERIZE_TIME) { drawPosterize(frame, inputTexId, presentationTimeUs) { restoreTarget() }; return }
            // Эхо: после перемотки или паузы прошлые кадры уже не «прошлые» — начинаем шлейф заново.
            if (type == FxType.ECHO && (presentationTimeUs <= historyTimeUs || presentationTimeUs - historyTimeUs > 150_000L)) historyCount = 0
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
            if (type == FxType.ECHO && frame != null) {
                pushHistory(inputTexId, presentationTimeUs)
                restoreTarget()
            }
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e, presentationTimeUs)
        }
    }

    /** Своя текстура размера кадра с FBO: [текстура, FBO]. */
    private fun newTarget(): IntArray {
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
        return intArrayOf(t[0], f[0], width, height)
    }

    private fun deleteTarget(t: IntArray) {
        GLES20.glDeleteTextures(1, intArrayOf(t[0]), 0)
        GLES20.glDeleteFramebuffers(1, intArrayOf(t[1]), 0)
    }

    /** Рисует текстуру src в FBO цели целиком. */
    private fun copyInto(target: IntArray, src: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target[1])
        GLES20.glViewport(0, 0, width, height)
        copy.use()
        copy.setSamplerTexIdUniform("uTexSampler", src, 0)
        copy.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        copy.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    /** Эхо: текущий входной кадр становится первым в истории, самый старый вытесняется. */
    private fun pushHistory(inputTexId: Int, us: Long) {
        if (history.any { it[2] != width || it[3] != height }) { history.forEach { deleteTarget(it) }; history.clear(); historyCount = 0 }
        val slot = if (history.size < 3) newTarget().also { history.add(0, it) }
        else history.removeAt(history.size - 1).also { history.add(0, it) }
        copyInto(slot, inputTexId)
        historyCount = (historyCount + 1).coerceAtMost(history.size)
        historyTimeUs = us
    }

    /**
     * Дёрганость: кадр обновляется только на новой «ступеньке» времени (fps ступенек в секунду),
     * между ними показывается удержанный кадр — видео идёт рывками.
     */
    private fun drawPosterize(frame: FxFrame?, inputTexId: Int, us: Long, restoreTarget: () -> Unit) {
        val fps = frame?.values?.get("fps") ?: 0f
        var src = inputTexId
        if (frame != null && fps > 0f) {
            val h = hold?.takeIf { it[2] == width && it[3] == height } ?: newTarget().also { t -> hold?.let { deleteTarget(it) }; hold = t; holdSlot = Long.MIN_VALUE }
            val slot = floor(us / 1_000_000.0 * fps).toLong()
            if (slot != holdSlot) { copyInto(h, inputTexId); holdSlot = slot }
            src = h[0]
            restoreTarget()
        }
        copy.use()
        copy.setSamplerTexIdUniform("uTexSampler", src, 0)
        copy.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        copy.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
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
                    // Выдержка 360°: при силе 100 % смаз на весь межкадровый сдвиг — как в эдитах (180° смотрелось слабо).
                    flowAmt = v("flow") / 100f * v("amount") / 100f
                    useFlow = true
                }
                if (!analytic && !useFlow) return false
                val a = if (analytic) blurMatrix(from!!, to!!, width.toDouble() / height, f.frameAspect.toDouble())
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
            FxType.SHAKE -> {
                val a = v("amount") / 100f
                if (a <= 0f) return false
                // Плавный шум из трёх синусов с «нецелыми» частотами — без повторяющегося рисунка.
                val t = us / 1_000_000.0 * v("speed").coerceAtLeast(0.5f)
                fun n(seed: Double) = ((sin(t * 2.1 + seed) + sin(t * 3.7 + seed * 1.7) * 0.6 + sin(t * 6.3 + seed * 2.9) * 0.3) / 1.9).toFloat()
                // Направление: 0 — во все стороны, 1 — только вертикально, 2 — только горизонтально, 3 — только поворот.
                val axis = Math.round(v("axis")).coerceIn(0, 3)
                val ox = if (axis == 0 || axis == 2) n(1.3) * 0.05f * a else 0f
                val oy = if (axis == 0 || axis == 1) n(7.1) * 0.05f * a else 0f
                val rot = when (axis) {
                    0 -> n(4.4) * 0.12f * a * v("rotation") / 100f
                    3 -> n(4.4) * 0.2f * a * maxOf(v("rotation") / 100f, 0.5f)
                    else -> 0f
                }
                fx.use()
                fx.setFloatsUniform("uOff", floatArrayOf(ox, oy))
                fx.setFloatUniform("uRot", rot)
                fx.setFloatUniform("uScale", 1f + 0.12f * a * v("zoom") / 100f)
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.WAVE_WARP -> {
                if (v("amount") <= 0f) return false
                val ang = Math.toRadians(v("angle").toDouble())
                fx.use()
                fx.setFloatUniform("uAmp", v("amount") / 100f * 0.04f)
                // Длина волны 30 % = 0,15 высоты кадра.
                fx.setFloatUniform("uFreq", (2.0 * PI / (v("length") / 100f * 0.5f).coerceAtLeast(0.02f)).toFloat())
                fx.setFloatUniform("uPhase", ((us / 1_000_000.0) * v("speed") / 100.0 * 4.0 * PI % (2.0 * PI * 1000.0)).toFloat())
                fx.setFloatsUniform("uDir", floatArrayOf(cos(ang).toFloat(), sin(ang).toFloat()))
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.TURBULENT -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", v("amount") / 100f * 0.08f)
                fx.setFloatUniform("uScale", (v("size") / 100f * 0.5f).coerceAtLeast(0.02f))
                fx.setFloatUniform("uTime", ((us / 1_000_000.0) * v("speed") / 100.0 * 1.5 % 1000.0).toFloat())
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.FISHEYE -> {
                if (v("amount") == 0f) return false
                fx.use()
                fx.setFloatUniform("uK", (v("amount") / 100f).coerceIn(-1f, 1f))
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.KALEIDA -> {
                fx.use()
                fx.setFloatUniform("uSeg", Math.round(v("segments")).coerceIn(2, 16).toFloat())
                fx.setFloatUniform("uRot", Math.toRadians(v("rotation").toDouble()).toFloat())
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.MIRROR -> {
                fx.use()
                fx.setFloatUniform("uAxis", Math.round(v("axis")).coerceIn(0, 2).toFloat())
            }
            FxType.TWITCH -> {
                val a = v("amount") / 100f
                if (a <= 0f) return false
                // Ступенька времени: рывок держится 1/rate секунды; примерно треть ступенек — без рывка.
                val slot = floor(us / 1_000_000.0 * v("rate").coerceAtLeast(1f)).toLong()
                fun rnd(k: Int): Float { val x = sin((slot * 12.9898 + k * 78.233)) * 43758.5453; return (x - floor(x)).toFloat() }
                if (rnd(0) < 0.35f) return false
                fx.use()
                fx.setFloatsUniform("uOff", floatArrayOf((rnd(1) - 0.5f) * 0.08f * a, (rnd(2) - 0.5f) * 0.08f * a))
                fx.setFloatUniform("uScale", 1f + rnd(3) * 0.25f * a)
                fx.setFloatsUniform("uRgb", floatArrayOf((rnd(4) - 0.5f) * 0.04f * a * v("rgb") / 100f, 0f))
            }
            FxType.DEEP_GLOW -> {
                if (v("amount") <= 0f) return false
                val c = android.graphics.Color.HSVToColor(floatArrayOf(v("hue"), 1f, 1f))
                val t = (v("tint") / 100f).coerceIn(0f, 1f)
                fun ch(x: Int) = 1f - t + t * (x / 255f)
                fx.use()
                fx.setFloatsUniform("uRadius", toUv(v("radius") / 100f * 0.25f))
                fx.setFloatUniform("uAmount", v("amount") / 100f * 1.5f)
                fx.setFloatUniform("uThreshold", (v("threshold") / 100f).coerceIn(0f, 0.99f))
                fx.setFloatsUniform("uTint", floatArrayOf(ch(android.graphics.Color.red(c)), ch(android.graphics.Color.green(c)), ch(android.graphics.Color.blue(c))))
            }
            FxType.LIGHT_RAYS -> {
                if (v("amount") <= 0f) return false
                fx.use()
                // Y в ползунке — сверху вниз, в текстуре — снизу вверх.
                fx.setFloatsUniform("uCenter", floatArrayOf(v("x") / 100f, 1f - v("y") / 100f))
                fx.setFloatUniform("uLen", v("length") / 100f * 0.8f)
                fx.setFloatUniform("uAmount", v("amount") / 100f)
            }
            FxType.STROBE -> {
                val rate = v("rate").coerceAtLeast(0.1f)
                val phase = (us / 1_000_000.0 * rate) % 1.0
                if (v("amount") <= 0f || phase >= 0.35) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
            }
            FxType.ECHO -> {
                val d = (v("amount") / 100f).coerceIn(0f, 0.95f)
                val n = minOf(historyCount, Math.round(v("echoes")).coerceIn(1, 3))
                if (d <= 0f || n == 0) return false
                fx.use()
                for (k in 0 until 3) {
                    val has = k < n
                    fx.setSamplerTexIdUniform("uH${k + 1}", if (has) history[k][0] else texId, k + 1)
                    fx.setFloatUniform("uW${k + 1}", if (has) d.pow(k + 1) else 0f)
                }
            }
            FxType.ZOOM_PUNCH -> {
                val a = v("amount") / 100f
                val z = a * v("zoom") / 100f
                if (z <= 0.0005f) return false
                fx.use()
                fx.setFloatUniform("uScale", 1f + z)
                fx.setFloatUniform("uBlur", a * v("blur") / 100f * 0.12f)
            }
            FxType.GLITCH -> {
                val a = v("amount") / 100f
                if (a <= 0f) return false
                // Новый рисунок сбоя rate раз в секунду; зерно — только от номера ступеньки (детерминированно).
                val slot = floor(us / 1_000_000.0 * v("rate").coerceAtLeast(1f)).toLong()
                fx.use()
                fx.setFloatUniform("uAmount", a)
                fx.setFloatUniform("uSeed", (Math.floorMod(slot * 7919L + 13L, 997L)).toFloat() / 997f)
                fx.setFloatUniform("uBlocks", v("blocks") / 100f)
                fx.setFloatUniform("uRgb", v("rgb") / 100f)
                fx.setFloatUniform("uLines", v("lines") / 100f)
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.TILT_3D -> {
                val a = v("amount") / 100f
                val rx = v("rx") * a
                val ry = v("ry") * a
                if (kotlin.math.abs(rx) < 0.05f && kotlin.math.abs(ry) < 0.05f) return false
                // Небольшой наезд прячет зеркальные края у сильного наклона.
                val zoom = 1f + 0.35f * (kotlin.math.abs(sin(Math.toRadians(rx.toDouble()))) + kotlin.math.abs(sin(Math.toRadians(ry.toDouble())))).toFloat()
                setHomography(tiltInverse(rx, ry, 0f, 0f, 0f, zoom, aspect))
            }
            FxType.SHAKE_3D -> {
                val a = v("amount") / 100f
                if (a <= 0f) return false
                val t = us / 1_000_000.0 * v("speed").coerceAtLeast(0.5f)
                fun n(seed: Double) = ((sin(t * 2.1 + seed) + sin(t * 3.7 + seed * 1.7) * 0.6 + sin(t * 6.3 + seed * 2.9) * 0.3) / 1.9).toFloat()
                val tilt = v("tilt") / 100f
                setHomography(tiltInverse(
                    n(2.3) * 14f * tilt * a, n(5.9) * 14f * tilt * a, n(8.7) * 6f * a * v("rotation") / 100f,
                    n(1.1) * 0.08f * a, n(3.7) * 0.08f * a, 1f + 0.12f * a, aspect,
                ))
            }
            FxType.POSTERIZE_TIME -> return false
            FxType.SMOOTH_SLOWMO, FxType.MOTION_TILE, FxType.BG_BLUR, FxType.BG_REMOVE, FxType.PERSON_OUTLINE, FxType.DEPTH_3D, FxType.DEPTH_BLUR -> return false
        }
        fx.setSamplerTexIdUniform("uTexSampler", texId, 0)
        return true
    }

    /** Строки обратной перспективы для режима 20. */
    private fun setHomography(m: FloatArray) {
        fx.use()
        fx.setFloatsUniform("uH0", floatArrayOf(m[0], m[1], m[2]))
        fx.setFloatsUniform("uH1", floatArrayOf(m[3], m[4], m[5]))
        fx.setFloatsUniform("uH2", floatArrayOf(m[6], m[7], m[8]))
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
            history.forEach { deleteTarget(it) }
            history.clear()
            hold?.let { deleteTarget(it) }
            hold = null
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }
}
