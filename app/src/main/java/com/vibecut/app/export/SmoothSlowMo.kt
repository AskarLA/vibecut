package com.vibecut.app.export

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.util.concurrent.Executor
import kotlin.math.roundToInt

/**
 * Дорисовка промежуточных кадров при замедлении: между соседними кадрами с разрывом больше 1/targetFps
 * вставляются смешанные кадры. blend(us) 0..1 — 1 = плавное смешивание, 0 = просто повтор кадра.
 * Время кадра здесь уже после смены скорости (составное время).
 */
class SmoothSlowMoEffect(
    val targetFps: Float = 30f,
    val blend: (presentationTimeUs: Long) -> Float,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        SmoothSlowMoProgram(targetFps, blend, useHdr)
}

/**
 * Поток: на входе принимаем по одному кадру. Кадр сразу копируем в свою текстуру и отпускаем вход
 * (onInputFrameProcessed). Затем «задание» (промежуточные кадры + сам кадр) рисуется в пул выходных
 * текстур по мере освобождения; следующий вход разрешаем (onReadyToAcceptInputFrame) только когда
 * задание закончено. Всё вызывается из одного GL-потока, блокировки не нужны.
 */
private class SmoothSlowMoProgram(
    private val fps: Float,
    private val blend: (Long) -> Float,
    private val useHdr: Boolean,
) : GlShaderProgram {

    private companion object {
        const val POOL = 4
        const val MAX_INSERT = 16

        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""

        // Смешивание двух кадров. Именно эту функцию заменит оптический поток (варп по вектору движения).
        const val FRAGMENT = """
precision mediump float;
uniform sampler2D uTexA;
uniform sampler2D uTexB;
uniform float uMix;
varying vec2 vTexCoord;
void main() {
  gl_FragColor = mix(texture2D(uTexA, vTexCoord), texture2D(uTexB, vTexCoord), uMix);
}
"""
    }

    private class Out(val info: GlTextureInfo) { var free = true }

    private var inputListener: GlShaderProgram.InputListener = object : GlShaderProgram.InputListener {}
    private var outputListener: GlShaderProgram.OutputListener = object : GlShaderProgram.OutputListener {}
    private var errorExecutor: Executor = Executor { it.run() }
    private var errorListener = GlShaderProgram.ErrorListener { }

    private var program: GlProgram? = null
    private var width = 0
    private var height = 0

    // prev — прошлый кадр, cur — текущий (копии во внутренних текстурах).
    private var prev: GlTextureInfo? = null
    private var cur: GlTextureInfo? = null
    private var hasPrev = false
    private var prevTimeUs = 0L

    private val outs = ArrayList<Out>()

    // Задание: времена и коэффициенты по порядку; последний элемент — сам кадр.
    private var jobTimes = LongArray(0)
    private var jobMix = FloatArray(0)
    private var jobPos = 0
    private var jobActive = false
    private var endPending = false

    override fun setInputListener(inputListener: GlShaderProgram.InputListener) {
        this.inputListener = inputListener
        inputListener.onReadyToAcceptInputFrame()
    }

    override fun setOutputListener(outputListener: GlShaderProgram.OutputListener) {
        this.outputListener = outputListener
    }

    override fun setErrorListener(executor: Executor, errorListener: GlShaderProgram.ErrorListener) {
        errorExecutor = executor
        this.errorListener = errorListener
    }

    override fun queueInputFrame(glObjectsProvider: GlObjectsProvider, inputTexture: GlTextureInfo, presentationTimeUs: Long) {
        try {
            ensureResources(glObjectsProvider, inputTexture.width, inputTexture.height)
            // Копия входа в cur, после чего вход больше не нужен.
            GlUtil.focusFramebufferUsingCurrentContext(cur!!.fboId, width, height)
            drawMix(inputTexture.texId, inputTexture.texId, 1f)
            inputListener.onInputFrameProcessed(inputTexture)

            val gap = presentationTimeUs - prevTimeUs
            var k = 0
            if (hasPrev && gap > 1_500_000.0 / fps) {
                k = ((gap * fps / 1_000_000.0).roundToInt() - 1).coerceIn(0, MAX_INSERT)
            }
            jobTimes = LongArray(k + 1)
            jobMix = FloatArray(k + 1)
            for (j in 1..k) {
                val f = j / (k + 1f)
                jobTimes[j - 1] = prevTimeUs + (gap * f).toLong()
                jobMix[j - 1] = f * blend(jobTimes[j - 1]).coerceIn(0f, 1f)
            }
            jobTimes[k] = presentationTimeUs
            jobMix[k] = 1f
            jobPos = 0
            jobActive = true
            prevTimeUs = presentationTimeUs
            pump()
        } catch (e: Exception) {
            fail(e)
        }
    }

    /** Рисуем задание, пока есть свободные выходные текстуры. */
    private fun pump() {
        try {
            while (jobActive && jobPos < jobTimes.size) {
                val o = outs.firstOrNull { it.free } ?: return
                o.free = false
                GlUtil.focusFramebufferUsingCurrentContext(o.info.fboId, width, height)
                val isFinal = jobPos == jobTimes.size - 1
                // Промежуточные: prev -> cur; финальный: просто cur.
                if (isFinal || !hasPrev) drawMix(cur!!.texId, cur!!.texId, 1f)
                else drawMix(prev!!.texId, cur!!.texId, jobMix[jobPos])
                outputListener.onOutputFrameAvailable(o.info, jobTimes[jobPos])
                jobPos++
            }
            if (jobActive && jobPos >= jobTimes.size) {
                // Задание готово: cur становится prev, принимаем следующий кадр.
                jobActive = false
                val t = prev; prev = cur; cur = t
                hasPrev = true
                if (endPending) {
                    endPending = false
                    outputListener.onCurrentOutputStreamEnded()
                } else {
                    inputListener.onReadyToAcceptInputFrame()
                }
            }
        } catch (e: Exception) {
            fail(e)
        }
    }

    override fun releaseOutputFrame(outputTexture: GlTextureInfo) {
        outs.firstOrNull { it.info.texId == outputTexture.texId }?.free = true
        pump()
    }

    override fun signalEndOfCurrentInputStream() {
        if (jobActive) endPending = true else outputListener.onCurrentOutputStreamEnded()
    }

    override fun flush() {
        outs.forEach { it.free = true }
        jobActive = false
        endPending = false
        hasPrev = false
        inputListener.onFlush()
        inputListener.onReadyToAcceptInputFrame()
    }

    override fun release() {
        try {
            outs.forEach { it.info.release() }
            outs.clear()
            prev?.release(); cur?.release()
            prev = null; cur = null
            program?.delete()
            program = null
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }

    private fun ensureResources(p: GlObjectsProvider, w: Int, h: Int) {
        if (program == null) program = GlProgram(VERTEX, FRAGMENT)
        if (prev != null && w == width && h == height) return
        // Первый кадр или смена размера: пересоздаём текстуры.
        outs.forEach { it.info.release() }
        outs.clear()
        prev?.release(); cur?.release()
        width = w; height = h
        prev = newTexture(p)
        cur = newTexture(p)
        repeat(POOL) { outs += Out(newTexture(p)) }
        hasPrev = false
    }

    private fun newTexture(p: GlObjectsProvider): GlTextureInfo =
        p.createBuffersForTexture(GlUtil.createTexture(width, height, useHdr), width, height)

    /** Рисует mix(A, B, m) в текущий фреймбуфер. */
    private fun drawMix(texA: Int, texB: Int, m: Float) {
        val g = program!!
        g.use()
        g.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        g.setSamplerTexIdUniform("uTexA", texA, 0)
        g.setSamplerTexIdUniform("uTexB", texB, 1)
        g.setFloatUniform("uMix", m)
        g.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun fail(e: Exception) {
        errorExecutor.execute { errorListener.onError(VideoFrameProcessingException.from(e)) }
    }
}
