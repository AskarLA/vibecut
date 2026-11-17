package com.vibecut.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.Ort
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Замер: RIFE и глубина на обычном процессорном пути и через XNNPACK. Результат — в logcat (тег OrtSpeed). */
@RunWith(AndroidJUnit4::class)
class OrtSpeedTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun asset(path: String): ByteArray? =
        try { ctx.assets.open(path).use { it.readBytes() } } catch (_: Exception) { null }

    private fun zeros(n: Int): FloatBuffer =
        ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun time(env: OrtEnvironment, model: ByteArray, mode: Ort.Mode, inputs: (OrtEnvironment) -> Map<String, OnnxTensor>): Long {
        Ort.options(mode).use { o ->
            env.createSession(model, o).use { s ->
                val inp = inputs(env)
                try {
                    s.run(inp).close() // прогрев
                    val t0 = System.nanoTime()
                    repeat(3) { s.run(inp).close() }
                    return (System.nanoTime() - t0) / 3_000_000
                } finally {
                    inp.values.forEach { it.close() }
                }
            }
        }
    }

    @Test
    fun rifeAndDepth() {
        val env = OrtEnvironment.getEnvironment()
        val rife = asset("rife/rife_v425lite.onnx")
        val depth = asset("depth/depth_anything_v2_small_q8.onnx")
        assumeTrue("нет моделей в assets", rife != null || depth != null)
        val report = StringBuilder()
        if (rife != null) {
            val w = 960; val h = 576
            val shape = longArrayOf(1, 3, h.toLong(), w.toLong())
            for (m in Ort.Mode.entries) {
                val ms = runCatching {
                    time(env, rife, m) { e ->
                        mapOf(
                            "img0" to OnnxTensor.createTensor(e, zeros(3 * w * h), shape),
                            "img1" to OnnxTensor.createTensor(e, zeros(3 * w * h), shape),
                            "timestep" to OnnxTensor.createTensor(e, FloatBuffer.wrap(floatArrayOf(0.5f)), longArrayOf(1, 1, 1, 1)),
                        )
                    }
                }.fold({ "$it мс" }, { "ошибка: ${it.message?.take(100)}" })
                report.append("RIFE ${w}x$h $m: $ms\n")
            }
        }
        if (depth != null) {
            val w = 168; val h = 308
            for (m in Ort.Mode.entries) {
                val ms = runCatching {
                    time(env, depth, m) { e ->
                        val name = OrtSession.SessionOptions().use { o -> e.createSession(depth, o).use { it.inputNames.first() } }
                        mapOf(name to OnnxTensor.createTensor(e, zeros(3 * w * h), longArrayOf(1, 3, h.toLong(), w.toLong())))
                    }
                }.fold({ "$it мс" }, { "ошибка: ${it.message?.take(100)}" })
                report.append("Глубина ${w}x$h $m: $ms\n")
            }
        }
        Log.i("OrtSpeed", report.toString())
        // Видно и в выводе am instrument.
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("stream", report.toString()) })
    }
}
