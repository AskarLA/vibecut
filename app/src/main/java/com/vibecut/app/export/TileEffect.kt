@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.vibecut.app.export

import android.content.Context
import android.graphics.Matrix
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.FxType
import com.vibecut.app.model.Transform

/**
 * Кадр для «Плитки» (Motion Tile): движение клипа и настройки плитки в этот момент.
 * tile = false — только вписывание в кадр и движение (за краями — пусто), как обычно.
 * tileW, tileH — размер плитки в долях кадра; limit — до какой доли кадра тянутся плитки (3 = 300%).
 */
data class TileFrame(
    val t: Transform,
    val tile: Boolean,
    val tileW: Float = 1f,
    val tileH: Float = 1f,
    val mirror: Boolean = true,
    val phase: Float = 0f,
    val limit: Float = 3f,
)

/** Настройки плитки из эффекта MOTION_TILE клипа в момент clipMs; null — эффекта нет или он выключен. */
fun tileOf(effects: List<ClipEffect>, clipMs: Long, t: Transform): TileFrame {
    val e = effects.firstOrNull { it.type == FxType.MOTION_TILE && it.enabled } ?: return TileFrame(t, false)
    val v = e.valuesAt(clipMs)
    return TileFrame(
        t, true,
        tileW = ((v["width"] ?: 100f) / 100f).coerceIn(0.05f, 1f),
        tileH = ((v["height"] ?: 100f) / 100f).coerceIn(0.05f, 1f),
        mirror = (v["mirror"] ?: 1f) >= 0.5f,
        phase = (v["phase"] ?: 0f) / 100f,
        limit = ((v["output"] ?: 300f) / 100f).coerceIn(1f, 10f),
    )
}

/**
 * Вписывание в кадр + движение (ключи, тряска, переходы) + плитка за один проход — вместо Presentation и
 * transformEffect. Плитка повторяет кадр вокруг него (с зеркальными краями — без швов), поэтому
 * отъезд, тряска, поворот и сдвиг не открывают чёрных краёв. Матрица движения строится тем же кодом,
 * что в transformEffect, — положение совпадает с обычным путём до пикселя.
 *
 * outW/outH — размер выхода (экспорт); null — выход той же площади, что вход, но в пропорции кадра (превью).
 */
class TileTransformEffect(
    private val frameAspect: Float,
    private val outW: Int?,
    private val outH: Int?,
    private val resolve: (presentationTimeUs: Long) -> TileFrame?,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        try {
            TileProgram(frameAspect, outW, outH, resolve, useHdr)
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
}

private const val TILE_VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val TILE_FRAGMENT = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
varying vec2 vUv;
uniform vec3 uR0;
uniform vec3 uR1;
uniform vec2 uFit;
uniform float uTile;
uniform vec2 uTileSize;
uniform float uMirror;
uniform float uPhase;
uniform float uLimit;
void main() {
  // Точка выхода в NDC кадра -> куда она была до движения (обратная матрица) -> доли видео (-1..1 — само видео).
  vec2 p = vUv * 2.0 - 1.0;
  vec2 q = vec2(dot(uR0, vec3(p, 1.0)), dot(uR1, vec3(p, 1.0)));
  vec2 c = q / uFit;
  if (uTile < 0.5) {
    if (abs(c.x) > 1.0 || abs(c.y) > 1.0) { gl_FragColor = vec4(0.0); return; }
    gl_FragColor = texture2D(uTexSampler, c * 0.5 + 0.5);
    return;
  }
  if (abs(c.x) > uLimit || abs(c.y) > uLimit) { gl_FragColor = vec4(0.0); return; }
  // Номер плитки и место внутри неё; зеркальные края — каждая вторая плитка отражена.
  vec2 t = (c / uTileSize + 1.0) * 0.5 + vec2(uPhase, 0.0);
  vec2 m = uMirror > 0.5 ? (1.0 - abs(1.0 - mod(t, 2.0))) : fract(t);
  gl_FragColor = texture2D(uTexSampler, m);
}
"""

private class TileProgram(
    private val frameAspect: Float,
    private val fixedW: Int?,
    private val fixedH: Int?,
    private val resolve: (Long) -> TileFrame?,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(TILE_VERTEX, TILE_FRAGMENT)
    private var inAspect = 1f

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        inAspect = inputWidth.toFloat() / inputHeight.coerceAtLeast(1)
        if (fixedW != null && fixedH != null) return Size(fixedW, fixedH)
        // Превью: та же площадь, что у входа, в пропорции кадра (чётные стороны — для кодеков и текстур).
        val area = inputWidth.toDouble() * inputHeight
        val h = Math.sqrt(area / frameAspect)
        val w = h * frameAspect
        return Size(((w / 2).toInt() * 2).coerceAtLeast(2), ((h / 2).toInt() * 2).coerceAtLeast(2))
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val f = resolve(presentationTimeUs) ?: TileFrame(Transform.IDENTITY, false)
            val inv = inverseMotion(f.t, frameAspect)
            // Вписывание видео в кадр: шире кадра — полосы сверху и снизу, уже — по бокам.
            val sx = minOf(1f, inAspect / frameAspect)
            val sy = minOf(1f, frameAspect / inAspect)
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatsUniform("uR0", floatArrayOf(inv[0], inv[1], inv[2]))
            program.setFloatsUniform("uR1", floatArrayOf(inv[3], inv[4], inv[5]))
            program.setFloatsUniform("uFit", floatArrayOf(sx, sy))
            program.setFloatUniform("uTile", if (f.tile) 1f else 0f)
            program.setFloatsUniform("uTileSize", floatArrayOf(f.tileW, f.tileH))
            program.setFloatUniform("uMirror", if (f.mirror) 1f else 0f)
            program.setFloatUniform("uPhase", f.phase)
            program.setFloatUniform("uLimit", f.limit)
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

/**
 * Обратная матрица движения в NDC кадра (строки 0 и 1 аффинной 3×3). Прямая строится ровно как
 * в transformEffect: масштаб (с растяжением по высоте), пропорции, поворот, обратно, сдвиг.
 */
internal fun inverseMotion(t: Transform, aspect: Float): FloatArray {
    val m = motionMatrix(t, aspect)
    val inv = Matrix()
    if (!m.invert(inv)) inv.reset()
    val v = FloatArray(9)
    inv.getValues(v)
    return v
}

/** Прямая матрица движения в NDC кадра — ровно как в transformEffect (одна на «Плитку» и текст за человеком). */
internal fun motionMatrix(t: Transform, aspect: Float): Matrix = Matrix().apply {
    postScale(t.scale, t.scale * t.sy)
    postScale(aspect, 1f)
    postRotate(-t.rotation)
    postScale(1f / aspect, 1f)
    postTranslate(2f * t.x, -2f * t.y)
}
