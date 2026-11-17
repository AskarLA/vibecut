package com.vibecut.app.export

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.vibecut.app.ai.Rife
import com.vibecut.app.util.Diagnostics
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Дорисовка промежуточных кадров при замедлении: между соседними кадрами с разрывом больше 1/targetFps
 * вставляются смешанные кадры. blend(us) 0..1 — 1 = плавное смешивание, 0 = просто повтор кадра.
 * Время кадра здесь уже после смены скорости (составное время).
 * useAi(us) = true: промежуточные кадры считает нейросеть RIFE (если модель есть), иначе — оптический поток на GPU.
 * blend оставлен последним параметром, чтобы работал синтаксис SmoothSlowMoEffect { ... }.
 */
class SmoothSlowMoEffect(
    val targetFps: Float = 30f,
    val useAi: (presentationTimeUs: Long) -> Boolean = { false },
    /** Короткая сторона кадра для RIFE: 360 — вдвое быстрее, 540 — чётче (время нейросети ~ числу пикселей). */
    val aiShortSide: Int = 540,
    val blend: (presentationTimeUs: Long) -> Float,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        SmoothSlowMoProgram(context.applicationContext, targetFps, useAi, aiShortSide, blend, useHdr)
}

/**
 * Поток: на входе принимаем по одному кадру. Кадр сразу копируем в свою текстуру и отпускаем вход
 * (onInputFrameProcessed). Затем «задание» (промежуточные кадры + сам кадр) рисуется в пул выходных
 * текстур по мере освобождения; следующий вход разрешаем (onReadyToAcceptInputFrame) только когда
 * задание закончено. Всё вызывается из одного GL-потока, блокировки не нужны.
 */
private class SmoothSlowMoProgram(
    private val context: Context,
    private val fps: Float,
    private val useAi: (Long) -> Boolean,
    private val aiShortSide: Int,
    private val blend: (Long) -> Float,
    private val useHdr: Boolean,
) : GlShaderProgram {

    private companion object {
        const val POOL = 4
        const val MAX_INSERT = 16
        const val AI_WAIT_SEC = 120L

        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""

        // Простое смешивание/копирование: копия кадра и повтор кадра (blend = 0).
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

    // Промежуточный кадр по оптическому потоку. Поток F: cur(uv) ≈ prev(uv - F).
    // A = prev(uv - t*Ff), B = cur(uv - (1-t)*Fb) (Fb — поток от cur к prev, Fb ≈ -Ff).
    // Вес выборки падает там, где прямой и обратный потоки не сходятся (перекрытие).
    private fun flowFragment() = """
precision highp float;
""" + FlowEstimator.DECODE_GLSL + """
uniform sampler2D uPrev;
uniform sampler2D uCur;
uniform sampler2D uFf;
uniform sampler2D uFb;
uniform float uT;
uniform float uBlend;
varying vec2 vTexCoord;
void main() {
  vec2 uv = vTexCoord;
  vec2 ff = vcFlow(uFf, uv);
  vec2 fb = vcFlow(uFb, uv);
  vec4 a = texture2D(uPrev, uv - uT * ff);
  vec4 b = texture2D(uCur, uv - (1.0 - uT) * fb);
  // Проверка согласованности: поток туда-обратно должен давать ноль.
  float eA = length(ff + vcFlow(uFb, uv - ff));
  float eB = length(fb + vcFlow(uFf, uv - fb));
  float wA = (1.0 - uT) * (1.0 - smoothstep(0.004, 0.03, eA)) + 0.001;
  float wB = uT * (1.0 - smoothstep(0.004, 0.03, eB)) + 0.001;
  vec4 fl = (a * wA + b * wB) / (wA + wB);
  gl_FragColor = mix(texture2D(uPrev, uv), fl, uBlend);
}
"""

    // Кадр нейросети (низкое разрешение) растягивается на весь кадр; у краёв (внешние 2,5 %), где RIFE
    // ошибается, подмешивается перекрёстное смешение prev/cur (дёшево и на краю незаметно).
    private val aiFragment = """
precision highp float;
uniform sampler2D uPrev;
uniform sampler2D uCur;
uniform sampler2D uAi;
uniform float uT;
uniform float uBlend;
varying vec2 vTexCoord;
void main() {
  vec2 uv = vTexCoord;
  vec4 p = texture2D(uPrev, uv);
  vec4 base = mix(p, texture2D(uCur, uv), uT);
  vec2 e = min(uv, 1.0 - uv);
  float wAi = smoothstep(0.02, 0.03, min(e.x, e.y));
  vec4 r = mix(base, texture2D(uAi, uv), wAi);
  gl_FragColor = mix(p, r, uBlend);
}
"""

    private class Out(val info: GlTextureInfo) { var free = true }

    private var inputListener: GlShaderProgram.InputListener = object : GlShaderProgram.InputListener {}
    private var outputListener: GlShaderProgram.OutputListener = object : GlShaderProgram.OutputListener {}
    private var errorExecutor: Executor = Executor { it.run() }
    private var errorListener = GlShaderProgram.ErrorListener { }

    private var program: GlProgram? = null
    private var flowProgram: GlProgram? = null
    private var estimator: FlowEstimator? = null

    // Нейросеть: уменьшенные копии кадров, фоновый поток и результаты по номерам кадров задания.
    private var aiProgram: GlProgram? = null
    private var smallFbo: GlTextureInfo? = null
    private var smallW = 0
    private var smallH = 0
    private var aiTex = 0
    private var aiTexW = 0
    private var aiTexH = 0
    private var prevSmall: Bitmap? = null
    private var curSmall: Bitmap? = null
    private var jobAi: Array<Future<Bitmap>?> = emptyArray()
    private var aiBroken = false
    private var provider: GlObjectsProvider? = null
    private val aiExecutor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "rife").apply { isDaemon = true } }
    }
    // Свои копии потоков (оценщик может переиспользовать одну текстуру): вперёд и назад.
    private var ffTex: GlTextureInfo? = null
    private var fbTex: GlTextureInfo? = null
    private var flowReady = false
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
    private var jobT = FloatArray(0)
    private var jobBlend = FloatArray(0)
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
            provider = glObjectsProvider
            ensureResources(glObjectsProvider, inputTexture.width, inputTexture.height)
            // Копия входа в cur, после чего вход больше не нужен.
            GlUtil.focusFramebufferUsingCurrentContext(cur!!.fboId, width, height)
            drawMix(inputTexture.texId, inputTexture.texId, 1f)
            inputListener.onInputFrameProcessed(inputTexture)
            // Уменьшенная копия для нейросети — только если для этого кадра она включена.
            curSmall = if (!aiBroken && useAi(presentationTimeUs) && Rife.isAvailable(context)) readSmall(glObjectsProvider) else null

            val gap = presentationTimeUs - prevTimeUs
            var k = 0
            if (hasPrev && gap > 1_500_000.0 / fps) {
                k = ((gap * fps / 1_000_000.0).roundToInt() - 1).coerceIn(0, MAX_INSERT)
            }
            jobTimes = LongArray(k + 1)
            jobT = FloatArray(k + 1)
            jobBlend = FloatArray(k + 1)
            for (j in 1..k) {
                val f = j / (k + 1f)
                jobTimes[j - 1] = prevTimeUs + (gap * f).toLong()
                jobT[j - 1] = f
                jobBlend[j - 1] = blend(jobTimes[j - 1]).coerceIn(0f, 1f)
            }
            jobTimes[k] = presentationTimeUs
            jobT[k] = 1f
            jobBlend[k] = 1f
            // Поток считаем один раз на промежуток и только если плавность нужна.
            flowReady = false
            jobAi = arrayOfNulls(k + 1)
            val a = prevSmall
            val b = curSmall
            if (k > 0 && hasPrev && a != null && b != null) {
                // Кадры считаются в фоне по порядку; GL-поток ждёт только тот, что нужен прямо сейчас.
                for (j in 0 until k) if (jobBlend[j] > 0.01f) {
                    val t = jobT[j]
                    jobAi[j] = aiExecutor.submit<Bitmap> { Rife.interpolate(context, a, b, t) }
                }
            } else if (k > 0 && hasPrev && jobBlend.take(k).any { it > 0.01f }) computeFlows(glObjectsProvider)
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
                val isFinal = jobPos == jobTimes.size - 1
                var ai = false
                if (!isFinal && hasPrev && jobBlend[jobPos] > 0.01f && !flowReady && jobAi[jobPos] != null) {
                    // Нейросеть: ждём готовый кадр; при ошибке — запасной путь через оптический поток.
                    ai = awaitAndUpload(jobPos)
                    if (!ai) computeFlows(provider!!)
                }
                GlUtil.focusFramebufferUsingCurrentContext(o.info.fboId, width, height)
                // Промежуточные: prev -> cur; финальный: просто cur.
                if (isFinal || !hasPrev) drawMix(cur!!.texId, cur!!.texId, 1f)
                else if (ai) drawAi(jobT[jobPos], jobBlend[jobPos])
                else if (flowReady && jobBlend[jobPos] > 0.01f) drawFlow(jobT[jobPos], jobBlend[jobPos])
                else drawMix(prev!!.texId, prev!!.texId, 1f) // повтор кадра
                outputListener.onOutputFrameAvailable(o.info, jobTimes[jobPos])
                jobPos++
            }
            if (jobActive && jobPos >= jobTimes.size) {
                // Задание готово: cur становится prev, принимаем следующий кадр.
                jobActive = false
                val t = prev; prev = cur; cur = t
                prevSmall = curSmall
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
        flowReady = false
        jobAi.forEach { it?.cancel(true) }
        jobAi = emptyArray()
        prevSmall = null; curSmall = null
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
            flowProgram?.delete()
            flowProgram = null
            ffTex?.release(); fbTex?.release()
            ffTex = null; fbTex = null
            estimator?.release()
            estimator = null
            aiExecutor.shutdownNow()
            aiProgram?.delete(); aiProgram = null
            smallFbo?.release(); smallFbo = null
            if (aiTex != 0) GLES20.glDeleteTextures(1, intArrayOf(aiTex), 0)
            aiTex = 0
            prevSmall = null; curSmall = null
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
        smallFbo?.release(); smallFbo = null; smallW = 0
        prevSmall = null
        prev = newTexture(p)
        cur = newTexture(p)
        repeat(POOL) { outs += Out(newTexture(p)) }
        hasPrev = false
        flowReady = false
    }

    /** Поток вперёд (prev→cur) и назад (cur→prev), копируем в свои текстуры. */
    private fun computeFlows(p: GlObjectsProvider) {
        val est = estimator ?: FlowEstimator().also { estimator = it }
        val fwdSrc = est.estimate(prev!!.texId, cur!!.texId, width, height)
        val fw2 = est.flowWidth; val fh2 = est.flowHeight
        if (ffTex == null || fw2 != ffTexW || fh2 != ffTexH) {
            ffTex?.release(); fbTex?.release()
            ffTex = p.createBuffersForTexture(GlUtil.createTexture(fw2, fh2, true), fw2, fh2)
            fbTex = p.createBuffersForTexture(GlUtil.createTexture(fw2, fh2, true), fw2, fh2)
            ffTexW = fw2; ffTexH = fh2
        }
        GlUtil.focusFramebufferUsingCurrentContext(ffTex!!.fboId, fw2, fh2)
        drawMix(fwdSrc, fwdSrc, 1f)
        val bwdSrc = est.estimate(cur!!.texId, prev!!.texId, width, height)
        GlUtil.focusFramebufferUsingCurrentContext(fbTex!!.fboId, fw2, fh2)
        drawMix(bwdSrc, bwdSrc, 1f)
        flowReady = true
    }
    private var ffTexW = 0
    private var ffTexH = 0

    /** Промежуточный кадр в текущий фреймбуфер (после computeFlows). */
    private fun drawFlow(t: Float, b: Float) {
        val g = flowProgram ?: GlProgram(VERTEX, flowFragment()).also { flowProgram = it }
        g.use()
        g.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        g.setSamplerTexIdUniform("uPrev", prev!!.texId, 0)
        g.setSamplerTexIdUniform("uCur", cur!!.texId, 1)
        g.setSamplerTexIdUniform("uFf", ffTex!!.texId, 2)
        g.setSamplerTexIdUniform("uFb", fbTex!!.texId, 3)
        g.setFloatUniform("uT", t)
        g.setFloatUniform("uBlend", b)
        g.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    /** Уменьшенная копия cur (короткая сторона ≤ 540) в Bitmap; строки в порядке GL (снизу вверх), назад грузим так же. */
    private fun readSmall(p: GlObjectsProvider): Bitmap {
        if (smallFbo == null || smallW == 0) {
            val s = minOf(1f, aiShortSide.toFloat() / minOf(width, height))
            smallW = ((width * s).roundToInt() / 2 * 2).coerceAtLeast(2)
            smallH = ((height * s).roundToInt() / 2 * 2).coerceAtLeast(2)
            smallFbo?.release()
            smallFbo = p.createBuffersForTexture(GlUtil.createTexture(smallW, smallH, false), smallW, smallH)
        }
        GlUtil.focusFramebufferUsingCurrentContext(smallFbo!!.fboId, smallW, smallH)
        drawMix(cur!!.texId, cur!!.texId, 1f)
        val buf = ByteBuffer.allocateDirect(smallW * smallH * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, smallW, smallH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        GlUtil.checkGlError()
        buf.rewind()
        return Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(buf) }
    }

    /** Ждёт кадр нейросети и грузит в aiTex. false — ошибка: дальше весь проект идёт через оптический поток. */
    private fun awaitAndUpload(pos: Int): Boolean {
        val f = jobAi[pos] ?: return false
        return try {
            val bmp = f.get(AI_WAIT_SEC, TimeUnit.SECONDS)
            if (aiTex == 0 || aiTexW != bmp.width || aiTexH != bmp.height) {
                if (aiTex != 0) GLES20.glDeleteTextures(1, intArrayOf(aiTex), 0)
                aiTex = GlUtil.createTexture(bmp.width, bmp.height, false)
                aiTexW = bmp.width; aiTexH = bmp.height
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, aiTex)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            GlUtil.checkGlError()
            bmp.recycle()
            true
        } catch (e: Exception) {
            aiBroken = true
            jobAi.forEach { it?.cancel(true) }
            jobAi = arrayOfNulls(jobAi.size)
            Diagnostics.log("SmoothSlowMo", "RIFE не сработал, дальше оптический поток", e)
            false
        }
    }

    /** Кадр нейросети + смешение у краёв, всё в текущий фреймбуфер. */
    private fun drawAi(t: Float, b: Float) {
        val g = aiProgram ?: GlProgram(VERTEX, aiFragment).also { aiProgram = it }
        g.use()
        g.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        g.setSamplerTexIdUniform("uPrev", prev!!.texId, 0)
        g.setSamplerTexIdUniform("uCur", cur!!.texId, 1)
        g.setSamplerTexIdUniform("uAi", aiTex, 2)
        g.setFloatUniform("uT", t)
        g.setFloatUniform("uBlend", b)
        g.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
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
