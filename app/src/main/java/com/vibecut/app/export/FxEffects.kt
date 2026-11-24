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
#elif MODE == 21
uniform float uAngle;
uniform float uRadius;
uniform float uAspect;
#elif MODE == 22
uniform vec2 uDir;
#elif MODE == 23
uniform vec2 uRadius;
uniform float uFocus;
uniform float uHalfW;
uniform float uSatB;
#elif MODE == 24
uniform float uGain;
#elif MODE == 25
uniform float uAmount;
#elif MODE == 26
uniform float uAmount;
uniform float uContrast;
#elif MODE == 27
uniform float uAmount;
uniform float uHue;
uniform float uRange;
#elif MODE == 28
uniform float uAmount;
uniform vec3 uShadowC;
uniform vec3 uLightC;
#elif MODE == 29
uniform float uAmount;
uniform float uAngle;
#elif MODE == 30
uniform float uAmount;
#elif MODE == 31
uniform float uAmount;
uniform float uLevels;
#elif MODE == 32
uniform vec2 uPixel;
#elif MODE == 33
uniform float uAmount;
uniform float uCell;
uniform float uAngle;
uniform float uColor;
uniform vec2 uRes;
#elif MODE == 34
uniform float uAmount;
uniform vec2 uStep;
#elif MODE == 35
uniform float uAmount;
uniform vec3 uNeon;
uniform float uGlow;
uniform float uKeep;
uniform vec2 uStep;
#elif MODE == 36
uniform vec2 uCellScale;
#elif MODE == 37
uniform sampler2D uGhost;
uniform float uAmount;
uniform float uZoom;
#elif MODE == 38
uniform float uAmount;
uniform float uNoise;
uniform float uBleed;
uniform float uTrack;
uniform float uSeed;
uniform float uTime;
#elif MODE == 39
uniform float uAmount;
uniform float uLines;
uniform float uCurve;
uniform float uMask;
#elif MODE == 40
uniform float uAmount;
uniform float uDust;
uniform float uScratch;
uniform float uFlicker;
uniform float uSeed;
uniform float uAspect;
#elif MODE == 41
uniform float uAmount;
uniform vec2 uLight;
uniform vec3 uTintC;
uniform float uAspect;
#elif MODE == 42
uniform float uAmount;
uniform float uTime;
uniform vec3 uTintC;
uniform float uAspect;
#elif MODE == 43
uniform float uAmount;
uniform float uSize;
uniform float uSoft;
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
#if MODE == 35
float lum(vec2 p) { return dot(texture2D(uTexSampler, clamp(p, 0.0, 1.0)).rgb, vec3(0.2126, 0.7152, 0.0722)); }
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
#elif MODE == 21
  // Твирл: поворот тем сильнее, чем ближе к центру.
  vec2 p = (vUv - 0.5) * vec2(uAspect, 1.0);
  float k = max(0.0, 1.0 - length(p) / uRadius);
  float a = uAngle * k * k;
  float cs = cos(a), sn = sin(a);
  p = vec2(cs * p.x - sn * p.y, sn * p.x + cs * p.y);
  c = tap(p / vec2(uAspect, 1.0) + 0.5);
#elif MODE == 22
  vec4 acc = vec4(0.0);
  for (int i = 0; i < 24; i++) {
    float k = (float(i) + 0.5) / 24.0 - 0.5;
    acc += tap(vUv + uDir * k);
  }
  c = acc / 24.0;
#elif MODE == 23
  // Тилт-шифт: резкая полоса, размытие растёт к верху и низу, плюс сочность — «игрушечный» вид.
  float d = clamp((abs(vUv.y - uFocus) - uHalfW) / 0.25, 0.0, 1.0);
  if (d > 0.0) {
    vec4 acc = c;
    float ws = 1.0;
    for (int i = 0; i < 32; i++) {
      float r = sqrt((float(i) + 0.5) / 32.0);
      float t = float(i) * 2.3999632;
      float w = exp(-2.0 * r * r);
      acc += tap(vUv + vec2(cos(t), sin(t)) * r * uRadius * d) * w;
      ws += w;
    }
    c = acc / ws;
  }
  float l = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));
  c.rgb = clamp(vec3(l) + (c.rgb - vec3(l)) * (1.0 + uSatB), 0.0, 1.0);
#elif MODE == 24
  c.rgb = clamp(c.rgb * uGain, 0.0, 1.0);
#elif MODE == 25
  c.rgb = clamp((c.rgb - 0.5) * (1.0 + uAmount * 1.5) + 0.5, 0.0, 1.0);
#elif MODE == 26
  float l = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));
  l = clamp((l - 0.5) * (1.0 + uContrast * 1.5) + 0.5, 0.0, 1.0);
  c.rgb = mix(c.rgb, vec3(l), uAmount);
#elif MODE == 27
  // Цветовой акцент: оттенок пикселя рядом с выбранным и цвет насыщенный — оставляем, иначе серое.
  vec3 q = c.rgb;
  float mx = max(q.r, max(q.g, q.b));
  float mn = min(q.r, min(q.g, q.b));
  float dl = mx - mn;
  float h = 0.0;
  if (dl > 0.0001) {
    if (mx == q.r) h = mod((q.g - q.b) / dl, 6.0);
    else if (mx == q.g) h = (q.b - q.r) / dl + 2.0;
    else h = (q.r - q.g) / dl + 4.0;
    h *= 60.0;
  }
  float sat = mx > 0.0 ? dl / mx : 0.0;
  float dh = abs(h - uHue);
  dh = min(dh, 360.0 - dh);
  float keep = (1.0 - smoothstep(uRange, uRange + 15.0, dh)) * smoothstep(0.12, 0.25, sat);
  float l = dot(q, vec3(0.2126, 0.7152, 0.0722));
  c.rgb = mix(q, mix(vec3(l), q, keep), uAmount);
#elif MODE == 28
  float l = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));
  c.rgb = mix(c.rgb, mix(uShadowC, uLightC, smoothstep(0.05, 0.95, l)), uAmount);
#elif MODE == 29
  // Поворот оттенка в YIQ: яркость не меняется.
  float Y = dot(c.rgb, vec3(0.299, 0.587, 0.114));
  float I = dot(c.rgb, vec3(0.596, -0.274, -0.322));
  float Q = dot(c.rgb, vec3(0.211, -0.523, 0.312));
  float cs = cos(uAngle), sn = sin(uAngle);
  float I2 = I * cs - Q * sn;
  float Q2 = I * sn + Q * cs;
  vec3 r = vec3(Y + 0.956 * I2 + 0.621 * Q2, Y - 0.272 * I2 - 0.647 * Q2, Y - 1.106 * I2 + 1.703 * Q2);
  c.rgb = mix(c.rgb, clamp(r, 0.0, 1.0), uAmount);
#elif MODE == 30
  c.rgb = mix(c.rgb, 1.0 - c.rgb, uAmount);
#elif MODE == 31
  vec3 p = floor(c.rgb * (uLevels - 1.0) + 0.5) / (uLevels - 1.0);
  c.rgb = mix(c.rgb, p, uAmount);
#elif MODE == 32
  c = tap((floor(vUv / uPixel) + 0.5) * uPixel);
#elif MODE == 33
  // Полутон: повёрнутая сетка, в каждой клетке точка тем больше, чем темнее клетка.
  vec2 px = gl_FragCoord.xy;
  float cs = cos(uAngle), sn = sin(uAngle);
  vec2 rp = vec2(cs * px.x + sn * px.y, -sn * px.x + cs * px.y);
  vec2 ctr = (floor(rp / uCell) + 0.5) * uCell;
  vec2 sp = vec2(cs * ctr.x - sn * ctr.y, sn * ctr.x + cs * ctr.y);
  vec4 s = tap(sp / uRes);
  float l = dot(s.rgb, vec3(0.2126, 0.7152, 0.0722));
  float rad = uCell * 0.5 * sqrt(1.0 - l) * 1.3;
  float ink = 1.0 - smoothstep(rad - 1.0, rad + 1.0, length(rp - ctr));
  vec3 ht = uColor > 0.5 ? mix(vec3(1.0), s.rgb, ink) : mix(vec3(1.0), vec3(0.05), ink);
  c.rgb = mix(c.rgb, ht, uAmount);
#elif MODE == 34
  vec4 b = (tap(vUv + vec2(uStep.x, 0.0)) + tap(vUv - vec2(uStep.x, 0.0)) + tap(vUv + vec2(0.0, uStep.y)) + tap(vUv - vec2(0.0, uStep.y))) * 0.25;
  c.rgb = clamp(c.rgb + (c.rgb - b.rgb) * uAmount, 0.0, 1.0);
#elif MODE == 35
  // Неоновые контуры: оператор Собеля по яркости на двух масштабах, контур светится цветом.
  float e = 0.0;
  for (int s = 1; s <= 2; s++) {
    vec2 st = uStep * float(s * s);
    float tl = lum(vUv + vec2(-st.x, st.y)), tc = lum(vUv + vec2(0.0, st.y)), tr = lum(vUv + st);
    float ml = lum(vUv - vec2(st.x, 0.0)), mr = lum(vUv + vec2(st.x, 0.0));
    float bl = lum(vUv - st), bc = lum(vUv - vec2(0.0, st.y)), br = lum(vUv + vec2(st.x, -st.y));
    float gx = -tl - 2.0 * ml - bl + tr + 2.0 * mr + br;
    float gy = tl + 2.0 * tc + tr - bl - 2.0 * bc - br;
    e += length(vec2(gx, gy)) * (s == 1 ? 1.0 : uGlow);
  }
  e = clamp(e * 1.6, 0.0, 1.0);
  c.rgb = mix(c.rgb, clamp(c.rgb * uKeep + uNeon * e * 1.4, 0.0, 1.0), uAmount);
#elif MODE == 36
  // Клетка сплит-скрина: кадр целиком с обрезкой под пропорцию клетки.
  c = texture2D(uTexSampler, (vUv - 0.5) * uCellScale + 0.5);
#elif MODE == 37
  vec4 g = texture2D(uGhost, (vUv - 0.5) / uZoom + 0.5);
  c.rgb = 1.0 - (1.0 - c.rgb) * (1.0 - g.rgb * uAmount);
#elif MODE == 38
  // VHS: дрожь строк, полоса трекинга, растекание красного и синего, шум.
  vec2 uv = vUv;
  float line = floor(gl_FragCoord.y / 2.0);
  uv.x += (hash(vec2(line, uSeed * 13.0)) - 0.5) * 0.003 * uAmount;
  float y0 = fract(uTime * 0.12);
  float band = 1.0 - smoothstep(0.0, 0.04, abs(vUv.y - y0));
  uv.x += band * (hash(vec2(line, uSeed)) - 0.5) * 0.06 * uTrack * uAmount;
  vec3 col = tap(uv).rgb;
  float bl = uBleed * 0.012 * uAmount;
  col.r = (tap(uv + vec2(bl, 0.0)).r + tap(uv + vec2(bl * 2.0, 0.0)).r + col.r) / 3.0;
  col.b = (tap(uv - vec2(bl, 0.0)).b + tap(uv - vec2(bl * 2.0, 0.0)).b + col.b) / 3.0;
  float l = dot(col, vec3(0.299, 0.587, 0.114));
  col = mix(col, vec3(l), 0.25 * uAmount);
  col += (hash(gl_FragCoord.xy + uSeed * 91.0) - 0.5) * 0.18 * uNoise * uAmount;
  col += band * uTrack * uAmount * 0.25 * hash(gl_FragCoord.xy * 0.5 + uSeed);
  c.rgb = clamp(col, 0.0, 1.0);
#elif MODE == 39
  // Кинескоп: выпуклый экран (углы чёрные), строки, RGB-маска, затемнение к краям.
  vec2 p = vUv * 2.0 - 1.0;
  p *= 1.0 + uCurve * 0.12 * dot(p, p) * uAmount;
  vec2 uv = p * 0.5 + 0.5;
  if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
    c = vec4(0.0, 0.0, 0.0, 1.0);
  } else {
    vec3 col = tap(uv).rgb;
    float sl = 0.5 + 0.5 * sin(gl_FragCoord.y * 2.0944);
    col *= 1.0 - uLines * 0.45 * uAmount * (1.0 - sl);
    float m = mod(gl_FragCoord.x, 3.0);
    vec3 mask = m < 1.0 ? vec3(1.0, 0.6, 0.6) : (m < 2.0 ? vec3(0.6, 1.0, 0.6) : vec3(0.6, 0.6, 1.0));
    col *= mix(vec3(1.0), mask * 1.25, uMask * uAmount);
    col *= 1.0 - 0.35 * uAmount * smoothstep(0.6, 1.4, length(p));
    c.rgb = clamp(col, 0.0, 1.0);
  }
#elif MODE == 40
  // Пыль и царапины: рисунок меняется 24 раза в секунду, зерно — только от времени (одинаково везде).
  vec3 col = c.rgb * (1.0 + (hash(vec2(uSeed, 3.3)) - 0.5) * 0.16 * uFlicker * uAmount);
  vec2 gsz = vec2(28.0, 50.0);
  vec2 cell = floor(vUv * gsz);
  if (hash(cell + uSeed * 17.0) < uDust * 0.12 * uAmount) {
    vec2 ctr = (cell + vec2(hash(cell + uSeed + 1.3), hash(cell + uSeed + 2.7))) / gsz;
    float r = 0.0015 + 0.004 * hash(cell + 5.1 + uSeed);
    float m = 1.0 - smoothstep(r * 0.5, r, length((vUv - ctr) * vec2(uAspect, 1.0)));
    col = mix(col, hash(cell + 9.7) > 0.7 ? vec3(0.95) : vec3(0.08), m * 0.85);
  }
  for (int i = 0; i < 3; i++) {
    if (hash(vec2(float(i), uSeed * 7.0)) < uScratch * 0.6 * uAmount) {
      float x = hash(vec2(float(i) + 4.0, uSeed));
      float w = 0.0008 + 0.0012 * hash(vec2(float(i), 11.0 + uSeed));
      float dx = abs(vUv.x - x - 0.01 * sin(vUv.y * 9.0 + float(i)));
      col = mix(col, vec3(0.9), (1.0 - smoothstep(w * 0.5, w, dx)) * 0.6);
    }
  }
  c.rgb = clamp(col, 0.0, 1.0);
#elif MODE == 41
  // Блик: ядро, ореол, горизонтальный луч, призраки на линии через центр и кольцо.
  vec2 p = (vUv - 0.5) * vec2(uAspect, 1.0);
  vec2 L = (uLight - 0.5) * vec2(uAspect, 1.0);
  vec2 d = p - L;
  vec3 f = uTintC * exp(-dot(d, d) * 60.0) * 1.2 + uTintC * exp(-dot(d, d) * 6.0) * 0.25;
  f += vec3(1.0, 0.9, 0.8) * exp(-d.y * d.y * 2500.0) * exp(-abs(d.x) * 3.0) * 0.6;
  for (int i = 0; i < 4; i++) {
    float t = 0.4 + float(i) * 0.35;
    vec2 gp = L * (1.0 - 2.0 * t);
    float r = 0.03 + 0.03 * float(i);
    vec3 gc = mix(uTintC, vec3(0.4, 0.7, 1.0), float(i) / 3.0);
    f += gc * (1.0 - smoothstep(r * 0.7, r, length(p - gp))) * 0.18;
  }
  f += uTintC * (1.0 - smoothstep(0.0, 0.02, abs(length(d) - 0.35))) * 0.15;
  c.rgb = 1.0 - (1.0 - c.rgb) * (1.0 - clamp(f * uAmount, 0.0, 1.0));
#elif MODE == 42
  vec2 p = (vUv - 0.5) * vec2(uAspect, 1.0);
  vec2 a = vec2(sin(uTime * 0.7) * 0.6, cos(uTime * 0.5) * 0.4 + 0.2);
  vec2 b = vec2(cos(uTime * 0.43 + 1.7) * 0.7, sin(uTime * 0.61 + 0.4) * 0.5 - 0.2);
  vec3 lc = uTintC * exp(-dot(p - a, p - a) * 4.0) + mix(uTintC, vec3(1.0, 0.3, 0.4), 0.5) * exp(-dot(p - b, p - b) * 6.0);
  c.rgb = 1.0 - (1.0 - c.rgb) * (1.0 - clamp(lc * uAmount * 1.4, 0.0, 1.0));
#elif MODE == 43
  float d = length((vUv - 0.5) * 2.0);
  float inner = mix(1.2, 0.2, uSize);
  float outer = inner + mix(0.15, 1.2, uSoft);
  c.rgb *= 1.0 - uAmount * smoothstep(inner, outer, d);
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
    FxType.TWIRL -> 21
    FxType.DIR_BLUR -> 22
    FxType.TILT_SHIFT -> 23
    FxType.EXPOSURE -> 24
    FxType.CONTRAST -> 25
    FxType.BW -> 26
    FxType.COLOR_POP -> 27
    FxType.DUOTONE -> 28
    FxType.HUE_CYCLE -> 29
    FxType.INVERT -> 30
    FxType.POSTERIZE -> 31
    FxType.PIXELATE -> 32
    FxType.HALFTONE -> 33
    FxType.SHARPEN -> 34
    FxType.NEON_EDGES -> 35
    FxType.SPLIT_SCREEN -> 36
    FxType.DOUBLE_EXPOSURE -> 37
    FxType.VHS -> 38
    FxType.CRT -> 39
    FxType.FILM_DUST -> 40
    FxType.LENS_FLARE -> 41
    FxType.LIGHT_LEAKS -> 42
    FxType.VIGNETTE -> 43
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
    FxType.SMOOTH_SLOWMO, FxType.MOTION_TILE, FxType.BG_BLUR, FxType.BG_REMOVE, FxType.PERSON_OUTLINE, FxType.DEPTH_3D, FxType.DEPTH_BLUR,
    FxType.BG_BW, FxType.BG_REPLACE, FxType.PERSON_TRAIL, FxType.FACE_ZOOM ->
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

/** Сколько прошлых кадров держит кольцо: сплит-скрин — до 8 клеток × 3 кадра, двойная экспозиция — до 12. */
private const val SPLIT_RING = 25
private const val DOUBLE_RING = 13

/** Цвет по оттенку (градусы), насыщенности и яркости — для дуотона, неона, блика. */
private fun hueRgb(hue: Float, s: Float, v: Float): FloatArray {
    val c = android.graphics.Color.HSVToColor(floatArrayOf(((hue % 360f) + 360f) % 360f, s, v))
    return floatArrayOf(android.graphics.Color.red(c) / 255f, android.graphics.Color.green(c) / 255f, android.graphics.Color.blue(c) / 255f)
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
            // Сплит-скрин и двойная экспозиция берут прошлые кадры: после перемотки история начинается заново.
            if (type == FxType.SPLIT_SCREEN || type == FxType.DOUBLE_EXPOSURE) {
                if (presentationTimeUs <= ringTimeUs || presentationTimeUs - ringTimeUs > 150_000L) ringCount = 0
            }
            if (type == FxType.SPLIT_SCREEN) {
                drawSplit(frame, inputTexId, savedFbo[0], savedVp)
                if (frame != null) { pushRing(inputTexId, presentationTimeUs, SPLIT_RING); restoreTarget() }
                return
            }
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
            if (type == FxType.DOUBLE_EXPOSURE && frame != null) {
                pushRing(inputTexId, presentationTimeUs, DOUBLE_RING)
                restoreTarget()
            }
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e, presentationTimeUs)
        }
    }

    // ---- Кольцо прошлых кадров (сплит-скрин, двойная экспозиция) — уменьшенные копии, длинная сторона до 960 ----
    private val ring = ArrayList<IntArray>()
    private var ringHead = -1
    private var ringCount = 0
    private var ringTimeUs = Long.MIN_VALUE

    private fun ringSize(): Pair<Int, Int> {
        val k = minOf(1f, 960f / maxOf(width, height))
        return Pair((width * k).toInt().coerceAtLeast(2), (height * k).toInt().coerceAtLeast(2))
    }

    /** Текущий входной кадр — в кольцо (самый новый). */
    private fun pushRing(inputTexId: Int, us: Long, capacity: Int) {
        val (rw, rh) = ringSize()
        if (ring.any { it[2] != rw || it[3] != rh }) { ring.forEach { deleteTarget(it) }; ring.clear(); ringCount = 0; ringHead = -1 }
        if (ring.size < capacity) {
            val t = IntArray(1); val f = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, rw, rh, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glGenFramebuffers(1, f, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f[0])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, t[0], 0)
            ring.add(intArrayOf(t[0], f[0], rw, rh))
        }
        ringHead = (ringHead + 1) % ring.size
        val slot = ring[ringHead]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, slot[1])
        GLES20.glViewport(0, 0, rw, rh)
        copy.use()
        copy.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        copy.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        copy.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
        ringCount = (ringCount + 1).coerceAtMost(ring.size)
        ringTimeUs = us
    }

    /** Текстура кадра k кадров назад (0 — текущий вход); нет столько истории — самый старый из имеющихся. */
    private fun frameAgo(k: Int, inputTexId: Int): Int {
        if (k <= 0 || ringCount == 0) return inputTexId
        val back = minOf(k - 1, ringCount - 1)
        return ring[Math.floorMod(ringHead - back, ring.size)][0]
    }

    /**
     * Сплит-скрин: каждая клетка — отдельный проход в свой прямоугольник выхода (кадр с обрезкой под клетку),
     * клетка i показывает кадр i·delay кадров назад. Между клетками — чёрная рамка.
     */
    private fun drawSplit(frame: FxFrame?, inputTexId: Int, fbo: Int, vp: IntArray) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        if (frame == null) {
            GLES20.glViewport(vp[0], vp[1], vp[2], vp[3])
            copy.use()
            copy.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            copy.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
            copy.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
            return
        }
        val n = intArrayOf(2, 3, 4, 9)[Math.round(frame.values["cells"] ?: 2f).coerceIn(0, 3)]
        val cols = if (n == 4) 2 else if (n == 9) 3 else 1
        val rows = n / cols
        val delay = Math.round(frame.values["delay"] ?: 1f).coerceIn(0, 3)
        val gap = ((frame.values["gap"] ?: 4f) / 1080f * vp[3]).toInt()
        GLES20.glViewport(vp[0], vp[1], vp[2], vp[3])
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val fa = vp[2].toFloat() / vp[3]
        for (i in 0 until n) {
            val col = i % cols
            val row = i / cols
            val x0 = vp[0] + vp[2] * col / cols + gap / 2
            val x1 = vp[0] + vp[2] * (col + 1) / cols - gap / 2
            // Клетка 0 — сверху: в GL ось y снизу вверх.
            val y1 = vp[1] + vp[3] - vp[3] * row / rows - gap / 2
            val y0 = vp[1] + vp[3] - vp[3] * (row + 1) / rows + gap / 2
            val cw = (x1 - x0).coerceAtLeast(1)
            val ch = (y1 - y0).coerceAtLeast(1)
            GLES20.glViewport(x0, y0, cw, ch)
            val ca = cw.toFloat() / ch
            fx.use()
            fx.setSamplerTexIdUniform("uTexSampler", frameAgo(i * delay, inputTexId), 0)
            fx.setFloatsUniform("uCellScale", if (ca < fa) floatArrayOf(ca / fa, 1f) else floatArrayOf(1f, fa / ca))
            fx.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
            fx.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        }
        GLES20.glViewport(vp[0], vp[1], vp[2], vp[3])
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
            FxType.TWIRL -> {
                if (v("amount") == 0f) return false
                fx.use()
                fx.setFloatUniform("uAngle", Math.toRadians(v("amount").toDouble()).toFloat())
                fx.setFloatUniform("uRadius", (v("radius") / 100f * 0.5f * kotlin.math.hypot(aspect, 1f)).coerceAtLeast(0.01f))
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.DIR_BLUR -> {
                if (v("amount") <= 0f) return false
                val ang = Math.toRadians(v("angle").toDouble())
                val r = v("amount") / 100f * 0.12f
                fx.use()
                fx.setFloatsUniform("uDir", floatArrayOf(cos(ang).toFloat() * r / aspect, sin(ang).toFloat() * r))
            }
            FxType.TILT_SHIFT -> {
                if (v("amount") <= 0f && v("saturation") <= 0f) return false
                fx.use()
                fx.setFloatsUniform("uRadius", toUv(v("amount") / 100f * 0.04f))
                fx.setFloatUniform("uFocus", 1f - v("focus") / 100f)
                fx.setFloatUniform("uHalfW", v("width") / 200f)
                fx.setFloatUniform("uSatB", v("saturation") / 100f * 0.8f)
            }
            FxType.EXPOSURE -> {
                if (v("amount") == 0f) return false
                fx.use()
                fx.setFloatUniform("uGain", 2f.pow(v("amount")))
            }
            FxType.CONTRAST, FxType.INVERT -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
            }
            FxType.BW -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uContrast", v("contrast") / 100f)
            }
            FxType.COLOR_POP -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uHue", v("hue"))
                fx.setFloatUniform("uRange", v("range"))
            }
            FxType.DUOTONE -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatsUniform("uShadowC", hueRgb(v("shadow"), 0.85f, 0.35f))
                fx.setFloatsUniform("uLightC", hueRgb(v("light"), 0.45f, 1f))
            }
            FxType.HUE_CYCLE -> {
                if (v("amount") <= 0f) return false
                val turns = us / 1_000_000.0 * v("speed") / 100.0 * 0.5
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uAngle", ((turns * 2 * PI + Math.toRadians(v("shift").toDouble())) % (2 * PI)).toFloat())
            }
            FxType.POSTERIZE -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uLevels", Math.round(v("levels")).coerceIn(2, 16).toFloat())
            }
            FxType.PIXELATE -> {
                // Размер пикселя: 100 % — десятая часть высоты кадра; сила уменьшает размер.
                val px = v("size") / 100f * v("amount") / 100f * 0.1f
                if (px * height < 1.5f) return false
                fx.use()
                fx.setFloatsUniform("uPixel", floatArrayOf(px / aspect, px))
            }
            FxType.HALFTONE -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uCell", (v("size") * height / 1080f).coerceAtLeast(2f))
                fx.setFloatUniform("uAngle", Math.toRadians(v("angle").toDouble()).toFloat())
                fx.setFloatUniform("uColor", if (v("color") >= 0.5f) 1f else 0f)
                fx.setFloatsUniform("uRes", floatArrayOf(width.toFloat(), height.toFloat()))
            }
            FxType.SHARPEN -> {
                if (v("amount") <= 0f) return false
                val px = v("radius") * height / 1080f
                fx.use()
                fx.setFloatUniform("uAmount", v("amount") / 100f * 1.5f)
                fx.setFloatsUniform("uStep", floatArrayOf(px / width, px / height))
            }
            FxType.NEON_EDGES -> {
                if (v("amount") <= 0f) return false
                val px = 1.5f * height / 1080f
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatsUniform("uNeon", hueRgb(v("hue"), 0.9f, 1f))
                fx.setFloatUniform("uGlow", v("glow") / 100f)
                fx.setFloatUniform("uKeep", v("keep") / 100f)
                fx.setFloatsUniform("uStep", floatArrayOf(px / width, px / height))
            }
            FxType.SPLIT_SCREEN -> return false // рисует drawSplit
            FxType.DOUBLE_EXPOSURE -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setSamplerTexIdUniform("uGhost", frameAgo(Math.round(v("delay")).coerceIn(1, DOUBLE_RING - 1), texId), 1)
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uZoom", (v("zoom") / 100f).coerceAtLeast(1f))
            }
            FxType.VHS -> {
                if (v("amount") <= 0f) return false
                val t = us / 1_000_000.0
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uNoise", v("noise") / 100f)
                fx.setFloatUniform("uBleed", v("bleed") / 100f)
                fx.setFloatUniform("uTrack", v("tracking") / 100f)
                fx.setFloatUniform("uSeed", (Math.floorMod((t * 30).toLong(), 997L)).toFloat() / 997f)
                fx.setFloatUniform("uTime", (t % 1000.0).toFloat())
            }
            FxType.CRT -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uLines", v("lines") / 100f)
                fx.setFloatUniform("uCurve", v("curve") / 100f)
                fx.setFloatUniform("uMask", v("mask") / 100f)
            }
            FxType.FILM_DUST -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uDust", v("dust") / 100f)
                fx.setFloatUniform("uScratch", v("scratches") / 100f)
                fx.setFloatUniform("uFlicker", v("flicker") / 100f)
                fx.setFloatUniform("uSeed", (Math.floorMod(floor(us / 1_000_000.0 * 24).toLong(), 997L)).toFloat() / 997f)
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.LENS_FLARE -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatsUniform("uLight", floatArrayOf(v("x") / 100f, 1f - v("y") / 100f))
                fx.setFloatsUniform("uTintC", hueRgb(v("hue"), 0.55f, 1f))
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.LIGHT_LEAKS -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uTime", (us / 1_000_000.0 * (0.2 + v("speed") / 100.0 * 2.0) % 1000.0).toFloat())
                fx.setFloatsUniform("uTintC", hueRgb(v("hue"), 0.75f, 1f))
                fx.setFloatUniform("uAspect", aspect)
            }
            FxType.VIGNETTE -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uSize", v("size") / 100f)
                fx.setFloatUniform("uSoft", v("softness") / 100f)
            }
            FxType.POSTERIZE_TIME -> return false
            FxType.SMOOTH_SLOWMO, FxType.MOTION_TILE, FxType.BG_BLUR, FxType.BG_REMOVE, FxType.PERSON_OUTLINE, FxType.DEPTH_3D, FxType.DEPTH_BLUR,
    FxType.BG_BW, FxType.BG_REPLACE, FxType.PERSON_TRAIL, FxType.FACE_ZOOM -> return false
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
            ring.forEach { deleteTarget(it) }
            ring.clear()
            hold?.let { deleteTarget(it) }
            hold = null
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }
}
