package com.vibecut.app.export

import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Оптический поток на GPU: куда сдвинулся каждый пиксель от кадра prev к кадру cur.
 * Создавать и вызывать только на GL-потоке (там, где текущий контекст Media3).
 *
 * Конвейер (всё RGBA8, GLSL ES 1.0):
 *  1) яркость обоих кадров в разрешении потока (ящичный фильтр 4×4 из полного кадра);
 *  2) пирамида яркости: ещё 3 уровня вдвое меньше;
 *  3) самый грубый уровень: перебор ±4 px, SAD по патчу 5×5 + параболическое уточнение;
 *  4) каждый уровень точнее: поток грубого (билинейно) как начало, уточнение ±2 px;
 *  5) финальное краевое сглаживание 5×5 (вес по схожести яркости и «текстурности» соседа).
 * Поток хранится в долях кадра (не пикселях), поэтому между уровнями ничего пересчитывать не нужно.
 */
class FlowEstimator {

    /** Размер текстуры потока (известен после первого estimate). */
    var flowWidth: Int = 0
        private set
    var flowHeight: Int = 0
        private set

    private class Level(val w: Int, val h: Int) {
        // Яркость prev/cur, поток уровня.
        val lumaPrev = newTex(w, h)
        val lumaCur = newTex(w, h)
        val flow = newTex(w, h)
        fun release() = listOf(lumaPrev, lumaCur, flow).forEach { it.release() }
    }

    private class Tex(val id: Int, val fbo: Int, val w: Int, val h: Int) {
        fun release() {
            try {
                GlUtil.deleteFbo(fbo)
                GlUtil.deleteTexture(id)
            } catch (_: Exception) {
            }
        }
    }

    private var levels: List<Level> = emptyList()
    private var smoothed: Tex? = null
    private var inW = 0
    private var inH = 0

    private var lumaProg: GlProgram? = null
    private var downProg: GlProgram? = null
    private var matchCoarse: GlProgram? = null
    private var matchFine: GlProgram? = null
    private var smoothProg: GlProgram? = null

    /**
     * Считает поток. prevTex/curTex — GL_TEXTURE_2D размером w×h (любые, обычно кадр видео).
     * Возвращает id текстуры потока (её размер — flowWidth × flowHeight, около 1/4 от кадра по короткой стороне ≥ 135 px),
     * GL_LINEAR, CLAMP_TO_EDGE. После вызова привязан framebuffer 0 не гарантируется — вызывающий сам ставит свой.
     */
    fun estimate(prevTex: Int, curTex: Int, w: Int, h: Int): Int {
        ensure(w, h)
        // Чужое состояние смешивания испортило бы кодировку байтов.
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)

        // 1) яркость в разрешении потока
        val l0 = levels[0]
        lumaPass(prevTex, l0.lumaPrev)
        lumaPass(curTex, l0.lumaCur)
        // 2) пирамида
        for (k in 1 until levels.size) {
            downPass(levels[k - 1].lumaPrev, levels[k].lumaPrev)
            downPass(levels[k - 1].lumaCur, levels[k].lumaCur)
        }
        // 3–4) от грубого к точному
        for (k in levels.indices.reversed()) {
            val lv = levels[k]
            val coarse = if (k == levels.size - 1) null else levels[k + 1].flow
            matchPass(lv, coarse)
        }
        // 5) сглаживание
        val out = smoothed!!
        pass(smoothProg!!, out) {
            setSamplerTexIdUniform("uFlow", l0.flow.id, 0)
            setSamplerTexIdUniform("uLuma", l0.lumaCur.id, 1)
            setFloatsUniform("uSize", floatArrayOf(out.w.toFloat(), out.h.toFloat()))
        }
        return out.id
    }

    fun release() {
        levels.forEach { it.release() }
        levels = emptyList()
        smoothed?.release()
        smoothed = null
        listOf(lumaProg, downProg, matchCoarse, matchFine, smoothProg).forEach {
            try {
                it?.delete()
            } catch (_: Exception) {
            }
        }
        lumaProg = null; downProg = null; matchCoarse = null; matchFine = null; smoothProg = null
        inW = 0; inH = 0; flowWidth = 0; flowHeight = 0
    }

    // ---------------------------------------------------------------- ресурсы

    private fun ensure(w: Int, h: Int) {
        if (lumaProg == null) {
            lumaProg = GlProgram(VERTEX, LUMA_FRAGMENT)
            downProg = GlProgram(VERTEX, DOWN_FRAGMENT)
            matchCoarse = GlProgram(VERTEX, matchSource(4))
            matchFine = GlProgram(VERTEX, matchSource(2))
            smoothProg = GlProgram(VERTEX, SMOOTH_FRAGMENT)
        }
        if (levels.isNotEmpty() && w == inW && h == inH) return
        levels.forEach { it.release() }
        smoothed?.release()
        inW = w; inH = h
        // Короткая сторона потока ≈ 1/4 кадра, но не меньше 135 (и не больше самого кадра).
        val short = min(w, h)
        val target = min(max(short / 4, 135), short).toFloat()
        val scale = target / short
        flowWidth = max(16, (w * scale).roundToInt())
        flowHeight = max(16, (h * scale).roundToInt())
        val list = ArrayList<Level>()
        var lw = flowWidth
        var lh = flowHeight
        repeat(LEVELS) {
            list += Level(lw, lh)
            lw = max(8, (lw + 1) / 2)
            lh = max(8, (lh + 1) / 2)
        }
        levels = list
        smoothed = newTex(flowWidth, flowHeight)
    }

    // ---------------------------------------------------------------- проходы

    /** Один полноэкранный проход в текстуру dst. */
    private fun pass(program: GlProgram, dst: Tex, setup: GlProgram.() -> Unit) {
        GlUtil.focusFramebufferUsingCurrentContext(dst.fbo, dst.w, dst.h)
        program.use()
        program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        program.setup()
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun lumaPass(src: Int, dst: Tex) = pass(lumaProg!!, dst) {
        setSamplerTexIdUniform("uSrc", src, 0)
        setFloatsUniform("uCell", floatArrayOf(1f / dst.w, 1f / dst.h))
    }

    private fun downPass(src: Tex, dst: Tex) = pass(downProg!!, dst) {
        setSamplerTexIdUniform("uSrc", src.id, 0)
        setFloatsUniform("uTexel", floatArrayOf(1f / src.w, 1f / src.h))
    }

    private fun matchPass(lv: Level, coarse: Tex?) {
        val prog = if (coarse == null) matchCoarse!! else matchFine!!
        pass(prog, lv.flow) {
            setSamplerTexIdUniform("uPrev", lv.lumaPrev.id, 0)
            setSamplerTexIdUniform("uCur", lv.lumaCur.id, 1)
            // На самом грубом уровне вместо потока подставляем любую текстуру, она не читается.
            setSamplerTexIdUniform("uCoarse", coarse?.id ?: lv.lumaCur.id, 2)
            setFloatsUniform("uSize", floatArrayOf(lv.w.toFloat(), lv.h.toFloat()))
            setFloatUniform("uHasCoarse", if (coarse == null) 0f else 1f)
        }
    }

    companion object {
        /** Наибольший сдвиг, который кодируется, — в долях ширины/высоты кадра. */
        const val MAX_UV = 0.25f

        private const val LEVELS = 4 // основной + 3 уровня пирамиды

        /**
         * GLSL-функция для шейдеров-потребителей: vec2 vcFlow(sampler2D flowTex, vec2 uv) — сдвиг
         * в координатах текстуры (доли кадра; ось y как у текстуры), такой что cur(uv) ≈ prev(uv - vcFlow(uv)).
         * Кодировка: по 16 бит на компоненту (R,G = x старший/младший байт; B,A = y).
         * Билинейная фильтрация текстуры потока корректна: значение линейно по байтам.
         */
        val DECODE_GLSL: String = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
#define VC_HP highp
#else
#define VC_HP mediump
#endif
VC_HP vec2 vcFlow(VC_HP sampler2D flowTex, vec2 uv) {
  VC_HP vec4 t = texture2D(flowTex, uv) * 255.0;
  VC_HP vec2 v16 = vec2(t.r * 256.0 + t.g, t.b * 256.0 + t.a);
  return (v16 / 65535.0 * 2.0 - 1.0) * $MAX_UV;
}
"""

        private const val HEADER = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
"""

        private const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""

        // Яркость: ящик 4×4 по ячейке приёмника (ячейка = 1/размер приёмника в UV).
        private val LUMA_FRAGMENT = HEADER + """
uniform sampler2D uSrc;
uniform vec2 uCell;
varying vec2 vTexCoord;
void main() {
  float s = 0.0;
  for (int j = 0; j < 4; j++) {
    for (int i = 0; i < 4; i++) {
      vec2 o = (vec2(float(i), float(j)) - 1.5) * 0.25 * uCell;
      s += dot(texture2D(uSrc, vTexCoord + o).rgb, vec3(0.299, 0.587, 0.114));
    }
  }
  s /= 16.0;
  gl_FragColor = vec4(s, s, s, 1.0);
}
"""

        // Уровень пирамиды: среднее 2×2 исходных текселей.
        private val DOWN_FRAGMENT = HEADER + """
uniform sampler2D uSrc;
uniform vec2 uTexel;
varying vec2 vTexCoord;
void main() {
  vec2 o = 0.5 * uTexel;
  float s = texture2D(uSrc, vTexCoord + vec2(-o.x, -o.y)).r
          + texture2D(uSrc, vTexCoord + vec2( o.x, -o.y)).r
          + texture2D(uSrc, vTexCoord + vec2(-o.x,  o.y)).r
          + texture2D(uSrc, vTexCoord + vec2( o.x,  o.y)).r;
  s *= 0.25;
  gl_FragColor = vec4(s, s, s, 1.0);
}
"""

        private const val ENCODE_GLSL = """
vec4 vcEncode(vec2 f) {
  vec2 v = floor(clamp(f / $MAX_UV * 0.5 + 0.5, 0.0, 1.0) * 65535.0 + 0.5);
  vec2 hi = floor(v / 256.0);
  vec2 lo = v - hi * 256.0;
  return vec4(hi.x, lo.x, hi.y, lo.y) / 255.0;
}
"""

        /**
         * Поиск совпадения: радиус r пикселей вокруг начального потока (из грубого уровня или 0).
         * Цена — SAD по 5×5; небольшой штраф за отклонение, чтобы в плоских местах побеждал ноль/грубый поток.
         */
        private fun matchSource(r: Int): String = HEADER + DECODE_GLSL + ENCODE_GLSL + """
uniform sampler2D uPrev;
uniform sampler2D uCur;
uniform VC_HP sampler2D uCoarse;
uniform vec2 uSize;
uniform float uHasCoarse;
varying vec2 vTexCoord;

float cost(vec2 f) {
  vec2 tx = 1.0 / uSize;
  float s = 0.0;
  for (int j = -2; j <= 2; j++) {
    for (int i = -2; i <= 2; i++) {
      vec2 o = vec2(float(i), float(j)) * tx;
      s += abs(texture2D(uCur, vTexCoord + o).r - texture2D(uPrev, vTexCoord + o - f * tx).r);
    }
  }
  return s;
}

void main() {
  vec2 base = vec2(0.0);
  if (uHasCoarse > 0.5) base = vcFlow(uCoarse, vTexCoord) * uSize;
  float best = 1e9;
  vec2 bd = vec2(0.0);
  for (int dy = -$r; dy <= $r; dy++) {
    for (int dx = -$r; dx <= $r; dx++) {
      vec2 d = vec2(float(dx), float(dy));
      float c = cost(base + d) + 0.003 * dot(d, d);
      if (c < best) { best = c; bd = d; }
    }
  }
  vec2 f0 = base + bd;
  float cc = cost(f0);
  float xm = cost(f0 - vec2(1.0, 0.0));
  float xp = cost(f0 + vec2(1.0, 0.0));
  float ym = cost(f0 - vec2(0.0, 1.0));
  float yp = cost(f0 + vec2(0.0, 1.0));
  float dnx = xm - 2.0 * cc + xp;
  float dny = ym - 2.0 * cc + yp;
  vec2 sub = vec2(0.0);
  if (dnx > 1e-4) sub.x = clamp(0.5 * (xm - xp) / dnx, -0.5, 0.5);
  if (dny > 1e-4) sub.y = clamp(0.5 * (ym - yp) / dny, -0.5, 0.5);
  gl_FragColor = vcEncode((f0 + sub) / uSize);
}
"""

        // Краевое сглаживание: вес = пространственный * сходство яркости * «текстурность» соседа,
        // поэтому плоские места берут поток соседей с текстурой.
        private val SMOOTH_FRAGMENT = HEADER + DECODE_GLSL + ENCODE_GLSL + """
uniform VC_HP sampler2D uFlow;
uniform sampler2D uLuma;
uniform vec2 uSize;
varying vec2 vTexCoord;

float conf(vec2 q, vec2 tx) {
  float gx = texture2D(uLuma, q + vec2(tx.x, 0.0)).r - texture2D(uLuma, q - vec2(tx.x, 0.0)).r;
  float gy = texture2D(uLuma, q + vec2(0.0, tx.y)).r - texture2D(uLuma, q - vec2(0.0, tx.y)).r;
  return clamp(length(vec2(gx, gy)) * 20.0, 0.02, 1.0);
}

void main() {
  vec2 tx = 1.0 / uSize;
  float l0 = texture2D(uLuma, vTexCoord).r;
  vec2 acc = vec2(0.0);
  float wsum = 0.0;
  for (int j = -2; j <= 2; j++) {
    for (int i = -2; i <= 2; i++) {
      vec2 o = vec2(float(i), float(j));
      vec2 q = vTexCoord + o * tx;
      float dl = texture2D(uLuma, q).r - l0;
      float w = exp(-dot(o, o) / 4.5) * exp(-dl * dl / 0.03) * conf(q, tx);
      acc += vcFlow(uFlow, q) * w;
      wsum += w;
    }
  }
  gl_FragColor = vcEncode(acc / max(wsum, 1e-6));
}
"""

        private fun newTex(w: Int, h: Int): Tex {
            val id = GlUtil.createTexture(w, h, false)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            return Tex(id, GlUtil.createFboForTexture(id), w, h)
        }
    }
}
