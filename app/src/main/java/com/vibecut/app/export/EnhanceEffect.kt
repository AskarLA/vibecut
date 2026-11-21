package com.vibecut.app.export

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.util.Locale
import kotlin.math.roundToInt

/**
 * «ИИ-улучшение»: маленькая свёрточная сеть по яркости (веса — EnhanceWeights), исполняется шейдерами.
 * 7 проходов на кадр: L1 (2), L2 (2), L3 (2), L4 (1, прямо в выход Media3). Нет обучения или сила ~0 — 1 проход-копия.
 * Формула та же, что в EnhanceCpu (тесты, миниатюры): менять только вместе.
 */
@UnstableApi
class EnhanceEffect(val strength: (presentationTimeUs: Long) -> Float) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            EnhanceProgram(strength, useHdr)
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }

    // Сила меняется во времени, поэтому «пустым» эффект не объявляем.
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}

private const val ENH_VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val ENH_COPY = """#version 100
precision mediump float;
uniform sampler2D uTexSampler;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTexSampler, vUv); }
"""

private const val ENH_HEAD = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 vUv;
uniform vec2 uTexel;
// Отвод берём внутри кадра по центрам крайних пикселей: край = повтор крайнего пикселя.
vec2 tp(vec2 o) { return clamp(vUv + o * uTexel, 0.5 * uTexel, 1.0 - 0.5 * uTexel); }
"""

/** Строки в массивах весов идут сверху вниз; в текстурах Media3 верх — большее v, отсюда минус у y. */
private object EnhanceShaders {
    private fun f(x: Float) = String.format(Locale.US, "%.7f", x)
    private fun off(kx: Int, ky: Int, k: Int): String {
        val c = (k - 1) / 2
        return "vec2(${f((kx - c).toFloat())}, ${f(-(ky - c).toFloat())})"
    }

    /** L1: 5x5, 1→8; группа g — каналы 4g..4g+3. */
    fun l1(g: Int): String {
        val w = EnhanceWeights
        val sb = StringBuilder(ENH_HEAD)
        sb.append("uniform sampler2D uTex;\n")
        sb.append("float luma(vec2 p) { return dot(texture2D(uTex, p).rgb, vec3(0.299, 0.587, 0.114)); }\n")
        sb.append("void main() {\n  vec4 acc = vec4(${(0..3).joinToString(", ") { f(w.B1[4 * g + it]) }});\n")
        for (ky in 0 until 5) for (kx in 0 until 5) {
            val ws = (0..3).joinToString(", ") { f(w.W1[((4 * g + it) * 5 + ky) * 5 + kx]) }
            sb.append("  acc += luma(tp(${off(kx, ky, 5)})) * vec4($ws);\n")
        }
        sb.append("  gl_FragColor = clamp(acc, 0.0, 1.0);\n}\n")
        return sb.toString()
    }

    /** L2/L3: 3x3, 8→8; вход uA (каналы 0–3) и uB (4–7), mat4 заполняется по столбцам (столбец = входной канал). */
    fun mid(wt: FloatArray, bias: FloatArray, g: Int): String {
        val sb = StringBuilder(ENH_HEAD)
        sb.append("uniform sampler2D uA;\nuniform sampler2D uB;\n")
        sb.append("void main() {\n  vec4 acc = vec4(${(0..3).joinToString(", ") { f(bias[4 * g + it]) }});\n")
        sb.append("  vec2 p; vec4 a; vec4 b;\n")
        for (ky in 0 until 3) for (kx in 0 until 3) {
            fun mat(i0: Int) = "mat4(" + (0..3).joinToString(", ") { i ->
                (0..3).joinToString(", ") { j -> f(wt[(((4 * g + j) * 8 + i0 + i) * 3 + ky) * 3 + kx]) }
            } + ")"
            sb.append("  p = tp(${off(kx, ky, 3)}); a = texture2D(uA, p); b = texture2D(uB, p);\n")
            sb.append("  acc += ${mat(0)} * a + ${mat(4)} * b;\n")
        }
        sb.append("  gl_FragColor = clamp(acc, 0.0, 1.0);\n}\n")
        return sb.toString()
    }

    /** L4: 3x3, 8→1 без активации, остаток добавляем к исходному кадру. */
    fun last(): String {
        val w = EnhanceWeights
        val sb = StringBuilder(ENH_HEAD)
        sb.append("uniform sampler2D uA;\nuniform sampler2D uB;\nuniform sampler2D uSrc;\nuniform float uStrength;\n")
        sb.append("void main() {\n  float r = ${f(w.B4[0])};\n  vec2 p; vec4 a; vec4 b;\n")
        for (ky in 0 until 3) for (kx in 0 until 3) {
            fun v(i0: Int) = "vec4(" + (0..3).joinToString(", ") { f(w.W4[((i0 + it) * 3 + ky) * 3 + kx]) } + ")"
            sb.append("  p = tp(${off(kx, ky, 3)}); a = texture2D(uA, p); b = texture2D(uB, p);\n")
            sb.append("  r += dot(a, ${v(0)}) + dot(b, ${v(4)});\n")
        }
        sb.append("  vec4 src = texture2D(uSrc, vUv);\n")
        sb.append("  gl_FragColor = vec4(clamp(src.rgb + uStrength * r, 0.0, 1.0), src.a);\n}\n")
        return sb.toString()
    }
}

@UnstableApi
private class EnhanceProgram(
    private val strength: (Long) -> Float,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val copy = GlProgram(ENH_VERTEX, ENH_COPY)

    // Программы сети создаём лениво: при нулевой силе они не нужны.
    private var l1: Array<GlProgram>? = null
    private var l2: Array<GlProgram>? = null
    private var l3: Array<GlProgram>? = null
    private var l4: GlProgram? = null

    private var width = 1
    private var height = 1
    private var texW = 0
    private var texH = 0
    private val tex = IntArray(4) // A0, A1, B0, B1
    private val fbo = IntArray(4)

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth.coerceAtLeast(1)
        height = inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val s = strength(presentationTimeUs)
            if (s <= 0.001f || !EnhanceWeights.TRAINED) {
                drawCopy(inputTexId)
            } else {
                drawNet(inputTexId, s)
            }
            GlUtil.checkGlError()
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e, presentationTimeUs)
        }
    }

    private fun drawCopy(inputTexId: Int) {
        copy.use()
        copy.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        copy.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        copy.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun ensureTextures() {
        if (texW == width && texH == height && tex[0] != 0) return
        freeTextures()
        for (i in 0 until 4) {
            tex[i] = GlUtil.createTexture(width, height, false) // RGBA8: активации уже в 0..1
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[i])
            // NEAREST: отводы лежат ровно в центрах пикселей, интерполяция только размыла бы сеть.
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            fbo[i] = GlUtil.createFboForTexture(tex[i])
        }
        texW = width; texH = height
    }

    private fun freeTextures() {
        for (i in 0 until 4) {
            if (fbo[i] != 0) GlUtil.deleteFbo(fbo[i])
            if (tex[i] != 0) GlUtil.deleteTexture(tex[i])
            fbo[i] = 0; tex[i] = 0
        }
        texW = 0; texH = 0
    }

    /** Один проход: программа p рисует в fboId, входы — по порядку в именованные сэмплеры. */
    private fun pass(p: GlProgram, fboId: Int, inputs: List<Pair<String, Int>>) {
        GlUtil.focusFramebufferUsingCurrentContext(fboId, width, height)
        p.use()
        inputs.forEachIndexed { unit, (name, id) -> p.setSamplerTexIdUniform(name, id, unit) }
        p.setFloatsUniform("uTexel", floatArrayOf(1f / width, 1f / height))
        p.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        p.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawNet(inputTexId: Int, s: Float) {
        // Выходной буфер Media3 уже выбран перед drawFrame: запоминаем его ДО создания текстур —
        // createFboForTexture перепривязывает буфер, и первый кадр иначе рисовался мимо выхода (чёрный).
        val fb = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, fb, 0)
        val w = EnhanceWeights
        val p1 = l1 ?: Array(2) { GlProgram(ENH_VERTEX, EnhanceShaders.l1(it)) }.also { l1 = it }
        val p2 = l2 ?: Array(2) { GlProgram(ENH_VERTEX, EnhanceShaders.mid(w.W2, w.B2, it)) }.also { l2 = it }
        val p3 = l3 ?: Array(2) { GlProgram(ENH_VERTEX, EnhanceShaders.mid(w.W3, w.B3, it)) }.also { l3 = it }
        val p4 = l4 ?: GlProgram(ENH_VERTEX, EnhanceShaders.last()).also { l4 = it }
        ensureTextures()

        val a0 = tex[0]; val a1 = tex[1]; val b0 = tex[2]; val b1 = tex[3]
        pass(p1[0], fbo[0], listOf("uTex" to inputTexId))
        pass(p1[1], fbo[1], listOf("uTex" to inputTexId))
        pass(p2[0], fbo[2], listOf("uA" to a0, "uB" to a1))
        pass(p2[1], fbo[3], listOf("uA" to a0, "uB" to a1))
        pass(p3[0], fbo[0], listOf("uA" to b0, "uB" to b1)) // A0/A1 переиспользуем
        pass(p3[1], fbo[1], listOf("uA" to b0, "uB" to b1))
        // Последний проход — в выход Media3; uniform силы кладём до pass (он делает bindAttributesAndUniforms).
        p4.setFloatUniform("uStrength", s)
        pass(p4, fb[0], listOf("uA" to a0, "uB" to a1, "uSrc" to inputTexId))
    }

    override fun release() {
        super.release()
        try {
            copy.delete()
            l1?.forEach { it.delete() }
            l2?.forEach { it.delete() }
            l3?.forEach { it.delete() }
            l4?.delete()
            freeTextures()
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }
}

/** Та же сеть на процессоре: для тестов и миниатюр. Промежуточные слои округляются до 1/255, как в RGBA8. */
object EnhanceCpu {
    fun apply(src: Bitmap, strength: Float): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        if (strength <= 0.001f || !EnhanceWeights.TRAINED) {
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }
        val e = EnhanceWeights
        val y = FloatArray(w * h) {
            val c = px[it]
            (0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)) / 255f
        }
        // Раскладка активаций: [(y*w+x)*8 + канал].
        val l1 = FloatArray(w * h * 8)
        for (o in 0 until 8) for (yy in 0 until h) for (xx in 0 until w) {
            var acc = e.B1[o]
            for (ky in 0 until 5) for (kx in 0 until 5) {
                val sy = (yy + ky - 2).coerceIn(0, h - 1)
                val sx = (xx + kx - 2).coerceIn(0, w - 1)
                acc += y[sy * w + sx] * e.W1[(o * 5 + ky) * 5 + kx]
            }
            l1[(yy * w + xx) * 8 + o] = q(acc)
        }
        val l2 = conv8(l1, w, h, e.W2, e.B2)
        val l3 = conv8(l2, w, h, e.W3, e.B3)
        val out = IntArray(w * h)
        for (yy in 0 until h) for (xx in 0 until w) {
            var r = e.B4[0]
            for (ky in 0 until 3) for (kx in 0 until 3) {
                val sy = (yy + ky - 1).coerceIn(0, h - 1)
                val sx = (xx + kx - 1).coerceIn(0, w - 1)
                val base = (sy * w + sx) * 8
                for (i in 0 until 8) r += l3[base + i] * e.W4[(i * 3 + ky) * 3 + kx]
            }
            val c = px[yy * w + xx]
            fun ch(shift: Int): Int {
                val v = (((c shr shift) and 0xFF) / 255f + strength * r).coerceIn(0f, 1f)
                return (v * 255f).roundToInt()
            }
            out[yy * w + xx] = (c and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** clamp(0,1) и округление до 1/255 (хранение в RGBA8). */
    private fun q(x: Float): Float = (x.coerceIn(0f, 1f) * 255f).roundToInt() / 255f

    private fun conv8(inp: FloatArray, w: Int, h: Int, wt: FloatArray, bias: FloatArray): FloatArray {
        val out = FloatArray(w * h * 8)
        for (o in 0 until 8) for (yy in 0 until h) for (xx in 0 until w) {
            var acc = bias[o]
            for (ky in 0 until 3) for (kx in 0 until 3) {
                val sy = (yy + ky - 1).coerceIn(0, h - 1)
                val sx = (xx + kx - 1).coerceIn(0, w - 1)
                val base = (sy * w + sx) * 8
                for (i in 0 until 8) acc += inp[base + i] * wt[((o * 8 + i) * 3 + ky) * 3 + kx]
            }
            out[(yy * w + xx) * 8 + o] = q(acc)
        }
        return out
    }
}
