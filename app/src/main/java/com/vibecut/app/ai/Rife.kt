package com.vibecut.app.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import com.vibecut.app.util.Diagnostics
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Нейросетевая дорисовка кадра RIFE 4.25 lite (ONNX, MIT) на процессоре.
 * Модель: img0, img1 [1,3,H,W] RGB 0..1, timestep [1,1,1,1] -> frame [1,3,H,W]; H и W кратны 64.
 * NNAPI не используем: у модели динамические H/W и много grid_sample, драйверы либо отказываются,
 * либо режут граф на куски и выходит медленнее процессора.
 */
object Rife {
    private const val ASSET = "rife/rife_v425lite.onnx"
    private const val PAD = 64
    private const val TAG = "Rife"

    private var available: Boolean? = null
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    @Synchronized
    fun isAvailable(context: Context): Boolean {
        available?.let { return it }
        val ok = try {
            context.applicationContext.assets.open(ASSET).use { true }
        } catch (e: Exception) {
            false
        }
        available = ok
        return ok
    }

    /** Кадры одного размера, t 0..1 — положение между a и b. Вызывать не из GL-потока (долго). */
    @Synchronized
    fun interpolate(context: Context, a: Bitmap, b: Bitmap, t: Float): Bitmap {
        require(a.width == b.width && a.height == b.height) { "Размеры кадров различаются" }
        val w = a.width
        val h = a.height
        val pw = (w + PAD - 1) / PAD * PAD
        val ph = (h + PAD - 1) / PAD * PAD
        val environment = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val s = session ?: createSession(context, environment).also { session = it }

        val plane = pw * ph
        val inA = toTensorData(a, pw, ph)
        val inB = toTensorData(b, pw, ph)
        val shape = longArrayOf(1, 3, ph.toLong(), pw.toLong())
        val tt = FloatBuffer.wrap(floatArrayOf(t.coerceIn(0f, 1f)))
        OnnxTensor.createTensor(environment, inA, shape).use { ta ->
            OnnxTensor.createTensor(environment, inB, shape).use { tb ->
                OnnxTensor.createTensor(environment, tt, longArrayOf(1, 1, 1, 1)).use { tt0 ->
                    s.run(mapOf("img0" to ta, "img1" to tb, "timestep" to tt0)).use { res ->
                        val out = (res.get(0) as OnnxTensor).floatBuffer
                        val px = IntArray(w * h)
                        for (y in 0 until h) for (x in 0 until w) {
                            val i = y * pw + x
                            val r = (out.get(i) * 255f + 0.5f).toInt().coerceIn(0, 255)
                            val g = (out.get(plane + i) * 255f + 0.5f).toInt().coerceIn(0, 255)
                            val bl = (out.get(2 * plane + i) * 255f + 0.5f).toInt().coerceIn(0, 255)
                            px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
                        }
                        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                    }
                }
            }
        }
    }

    private fun createSession(context: Context, environment: OrtEnvironment): OrtSession {
        val bytes = context.applicationContext.assets.open(ASSET).use { it.readBytes() }
        OrtSession.SessionOptions().use { o ->
            o.setIntraOpNumThreads(4)
            o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            val s = environment.createSession(bytes, o)
            Diagnostics.log(TAG, "Сессия RIFE создана (CPU, 4 потока)")
            return s
        }
    }

    /** Bitmap -> NCHW float 0..1 с паддингом до pw×ph повтором краёв (чтобы на границе не было чёрной рамки). */
    private fun toTensorData(bmp: Bitmap, pw: Int, ph: Int): FloatBuffer {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val plane = pw * ph
        val buf = ByteBuffer.allocateDirect(3 * plane * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val k = 1f / 255f
        for (y in 0 until ph) {
            val sy = minOf(y, h - 1)
            for (x in 0 until pw) {
                val p = px[sy * w + minOf(x, w - 1)]
                val i = y * pw + x
                buf.put(i, ((p shr 16) and 0xFF) * k)
                buf.put(plane + i, ((p shr 8) and 0xFF) * k)
                buf.put(2 * plane + i, (p and 0xFF) * k)
            }
        }
        buf.rewind()
        return buf
    }
}
