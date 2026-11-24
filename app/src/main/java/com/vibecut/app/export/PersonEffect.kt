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
uniform vec3 uColor2;
uniform float uDark;
uniform float uBgMode;
#if MODE == 5
uniform sampler2D uH1;
uniform sampler2D uH2;
uniform sampler2D uH3;
uniform sampler2D uH4;
uniform sampler2D uH5;
uniform float uA1;
uniform float uA2;
uniform float uA3;
uniform float uA4;
uniform float uA5;
#endif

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
#elif MODE == 3
  // Ч/б фон: маску чуть смягчаем по кольцу, фон обесцвечиваем и затемняем.
  float ms = m0;
  for (int i = 0; i < 8; i++) {
    float t = float(i) * 0.7853982;
    ms += mk(vUv + vec2(cos(t), sin(t)) * uRadius);
  }
  float p = smoothstep(0.35, 0.65, ms / 9.0);
  float l = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));
  vec3 g = vec3(l) * (1.0 - uDark);
  c.rgb = mix(c.rgb, mix(g, c.rgb, p), uAmount);
#elif MODE == 4
  // Замена фона: цвет, вертикальный градиент или размытая увеличенная копия кадра; человек поверх с мягким краем.
  float ms = m0;
  float n = 1.0;
  for (int i = 0; i < 12; i++) {
    float t = float(i) * 0.5235988;
    ms += mk(vUv + vec2(cos(t), sin(t)) * uRadius);
    n += 1.0;
  }
  float a = smoothstep(0.35, 0.65, ms / n);
  vec3 bg = uColor;
  if (uBgMode > 0.5 && uBgMode < 1.5) {
    bg = mix(uColor2, uColor, vUv.y);
  } else if (uBgMode >= 1.5) {
    vec2 q = (vUv - 0.5) / 1.3 + 0.5;
    vec3 acc = vec3(0.0);
    float ws = 0.0;
    for (int i = 0; i < 32; i++) {
      float r = sqrt((float(i) + 0.5) / 32.0);
      float t = float(i) * 2.3999632;
      float w = exp(-2.0 * r * r);
      acc += tap(q + vec2(cos(t), sin(t)) * r * vec2(0.06 * uGlow, 0.06)).rgb * w;
      ws += w;
    }
    bg = acc / ws * 0.85;
  }
  c.rgb = mix(bg, c.rgb, a);
#elif MODE == 5
  // Шлейф: копии человека из прошлых кадров (rgb — кадр, a — маска), от старых к новым; текущий человек сверху.
  vec3 col = c.rgb;
  vec4 h = texture2D(uH5, vUv); col = mix(col, h.rgb, h.a * uA5);
  h = texture2D(uH4, vUv); col = mix(col, h.rgb, h.a * uA4);
  h = texture2D(uH3, vUv); col = mix(col, h.rgb, h.a * uA3);
  h = texture2D(uH2, vUv); col = mix(col, h.rgb, h.a * uA2);
  h = texture2D(uH1, vUv); col = mix(col, h.rgb, h.a * uA1);
  col = mix(col, c.rgb, smoothstep(0.35, 0.65, m0));
  c.rgb = mix(c.rgb, col, uAmount);
#elif MODE == 6
  // Упаковка для истории шлейфа: цвет кадра и маска человека в альфе.
  c = vec4(c.rgb, smoothstep(0.35, 0.65, m0));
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
    FxType.BG_BW -> 3
    FxType.BG_REPLACE -> 4
    FxType.PERSON_TRAIL -> 5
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
    // Шлейф: упаковка кадра с маской и кольцо прошлых упакованных кадров (длинная сторона до 640).
    private val pack = if (type == FxType.PERSON_TRAIL) GlProgram(VERTEX, personFragment(6)) else null
    private val ring = ArrayList<IntArray>()
    private var ringHead = -1
    private var ringCount = 0
    private var ringTimeUs = Long.MIN_VALUE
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
            val savedFbo = IntArray(1)
            val savedVp = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, savedFbo, 0)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, savedVp, 0)
            // После перемотки или паузы прошлые кадры уже не «прошлые» — шлейф начинается заново.
            if (pack != null && (presentationTimeUs <= ringTimeUs || presentationTimeUs - ringTimeUs > 150_000L)) ringCount = 0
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
            if (pack != null && frame != null && mask != null) {
                pushRing(inputTexId, mask, presentationTimeUs, (frame.values["copies"] ?: 3f).toInt().coerceIn(1, 5) * (frame.values["step"] ?: 3f).toInt().coerceIn(1, 10))
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, savedFbo[0])
                GLES20.glViewport(savedVp[0], savedVp[1], savedVp[2], savedVp[3])
            }
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e, presentationTimeUs)
        }
    }

    /** Текущий кадр с маской — в кольцо истории шлейфа (самый новый). */
    private fun pushRing(inputTexId: Int, m: PersonMasks.Mask, us: Long, need: Int) {
        val k = minOf(1f, 640f / maxOf(width, height))
        val rw = (width * k).toInt().coerceAtLeast(2)
        val rh = (height * k).toInt().coerceAtLeast(2)
        if (ring.any { it[2] != rw || it[3] != rh }) { ring.forEach { deleteTarget(it) }; ring.clear(); ringCount = 0; ringHead = -1 }
        if (ring.size < need.coerceIn(1, 50)) {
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
        uploadMask(m)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, slot[1])
        GLES20.glViewport(0, 0, rw, rh)
        val p = pack!!
        p.use()
        p.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        p.setSamplerTexIdUniform("uMask", maskTex, 1)
        p.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        p.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
        ringCount = (ringCount + 1).coerceAtMost(ring.size)
        ringTimeUs = us
    }

    private fun deleteTarget(t: IntArray) {
        GLES20.glDeleteTextures(1, intArrayOf(t[0]), 0)
        GLES20.glDeleteFramebuffers(1, intArrayOf(t[1]), 0)
    }

    /** Упакованный кадр k кадров назад; null — столько истории ещё нет. */
    private fun ringAgo(k: Int): Int? {
        if (k <= 0 || ringCount < k) return null
        return ring[Math.floorMod(ringHead - (k - 1), ring.size)][0]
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
            FxType.BG_BW -> {
                if (v("amount") <= 0f) return false
                fx.use()
                fx.setFloatsUniform("uRadius", toUv(0.004f))
                fx.setFloatUniform("uAmount", (v("amount") / 100f).coerceAtMost(1f))
                fx.setFloatUniform("uDark", v("darken") / 100f * 0.8f)
            }
            FxType.BG_REPLACE -> {
                fx.use()
                fx.setFloatsUniform("uRadius", toUv(v("feather") / 100f * 0.015f))
                fx.setFloatUniform("uBgMode", Math.round(v("mode")).coerceIn(0, 2).toFloat())
                // Цвета приглушены по яркости, чтобы фон не спорил с человеком.
                fx.setFloatsUniform("uColor", hueRgb(v("hue")).map { it * 0.85f }.toFloatArray())
                fx.setFloatsUniform("uColor2", hueRgb(v("hue2")).map { it * 0.85f }.toFloatArray())
                // Для размытой копии — поправка на пропорции (радиус по x).
                fx.setFloatUniform("uGlow", 1f / aspect)
            }
            FxType.PERSON_TRAIL -> {
                val amount = (v("amount") / 100f).coerceAtMost(1f)
                if (amount <= 0f) return false
                val copies = Math.round(v("copies")).coerceIn(1, 5)
                val step = Math.round(v("step")).coerceIn(1, 10)
                val fade = v("fade") / 100f
                fx.use()
                fx.setFloatUniform("uAmount", amount)
                for (k in 1..5) {
                    val tex = if (k <= copies) ringAgo(k * step) else null
                    // Дальние копии бледнее; без затухания — клоны в полную силу.
                    val a = if (tex == null) 0f else (1f - fade * k / (copies + 1f)).coerceIn(0f, 1f)
                    fx.setSamplerTexIdUniform("uH$k", tex ?: texId, 1 + k)
                    fx.setFloatUniform("uA$k", a)
                }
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
            pack?.delete()
            ring.forEach { deleteTarget(it) }
            ring.clear()
            if (maskTex != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(maskTex), 0)
                maskTex = 0
            }
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }
}
