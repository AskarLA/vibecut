package com.vibecut.app.export

import android.content.Context
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.util.concurrent.Executor
import kotlin.math.floor

/**
 * Частота кадров ролика: оставляет не больше [fps] кадров в секунду по сетке времени.
 *
 * Почему не FrameDropEffect из Media3: его «умный» режим выбирает кадр, ближайший к шагу сетки, и при
 * 30 -> 24 не выбрасывает ничего (проверено ExportSettingsTest), а простой режим считает кадры по
 * известной входной частоте — после кривой скорости она уже другая. Здесь кадр с временем t попадает
 * в ячейку round(t / шаг); из каждой ячейки берётся первый кадр. 30 -> 24: из каждых 5 кадров 4.
 *
 * Кадр не копируется: вход сразу отдаётся дальше, а отпускается, когда его отпустит следующий эффект.
 */
@UnstableApi
class FpsLimitEffect(val fps: Float) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = FpsLimitProgram(fps)
}

@UnstableApi
private class FpsLimitProgram(fps: Float) : GlShaderProgram {
    private val stepUs = 1_000_000.0 / fps

    private var inputListener: GlShaderProgram.InputListener = object : GlShaderProgram.InputListener {}
    private var outputListener: GlShaderProgram.OutputListener = object : GlShaderProgram.OutputListener {}
    private var errorListener = GlShaderProgram.ErrorListener { }
    private var errorExecutor: Executor = Executor { it.run() }

    private var lastSlot = Long.MIN_VALUE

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
        val slot = floor(presentationTimeUs / stepUs + 0.5).toLong()
        if (slot > lastSlot) {
            lastSlot = slot
            // Тот же кадр уходит дальше; вход отпустим в releaseOutputFrame.
            outputListener.onOutputFrameAvailable(inputTexture, presentationTimeUs)
        } else {
            // Лишний кадр: сразу отпускаем и просим следующий.
            inputListener.onInputFrameProcessed(inputTexture)
            inputListener.onReadyToAcceptInputFrame()
        }
    }

    override fun releaseOutputFrame(outputTexture: GlTextureInfo) {
        inputListener.onInputFrameProcessed(outputTexture)
        inputListener.onReadyToAcceptInputFrame()
    }

    override fun signalEndOfCurrentInputStream() {
        lastSlot = Long.MIN_VALUE
        outputListener.onCurrentOutputStreamEnded()
    }

    override fun flush() {
        lastSlot = Long.MIN_VALUE
        inputListener.onFlush()
        inputListener.onReadyToAcceptInputFrame()
    }

    override fun release() = Unit
}
