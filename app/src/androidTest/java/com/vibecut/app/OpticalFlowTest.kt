package com.vibecut.app

import android.graphics.Bitmap
import android.opengl.GLES20
import android.util.Log
import androidx.media3.common.util.GlUtil
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.export.FlowEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Оптический поток на синтетике: многомасштабный шум, второй кадр = первый со сдвигом.
 * Ось y: текстура из Bitmap — строка 0 битмапа = v 0, то есть y вниз, как в экранных координатах.
 * Поэтому «контент сдвинулся на 5 px вверх по экрану» = поток y = −5 (в координатах текстуры).
 */
@RunWith(AndroidJUnit4::class)
class OpticalFlowTest {

    private val w = 540
    private val h = 960

    /** Значение шума в точке (x, y) — функция непрерывных координат, поэтому сдвиг получается точным. */
    private fun pattern(x: Int, y: Int): Float {
        var sum = 0f
        var norm = 0f
        // Несколько масштабов: грубые уровни пирамиды тоже должны видеть структуру.
        val cells = intArrayOf(96, 48, 24, 12)
        for ((o, c) in cells.withIndex()) {
            val gx = (x + 400).toFloat() / c
            val gy = (y + 400).toFloat() / c
            val ix = floor(gx).toInt()
            val iy = floor(gy).toInt()
            var fx = gx - ix
            var fy = gy - iy
            fx = fx * fx * (3 - 2 * fx)
            fy = fy * fy * (3 - 2 * fy)
            val a = hash(ix, iy, o)
            val b = hash(ix + 1, iy, o)
            val cc = hash(ix, iy + 1, o)
            val d = hash(ix + 1, iy + 1, o)
            val v = (a + (b - a) * fx) * (1 - fy) + (cc + (d - cc) * fx) * fy
            sum += v
            norm += 1f
        }
        return ((sum / norm - 0.5f) * 2.5f + 0.5f).coerceIn(0f, 1f)
    }

    private fun hash(ix: Int, iy: Int, o: Int): Float {
        var v = ix * 374761393 + iy * 668265263 + o * 1274126177 + 12345
        v = (v xor (v ushr 13)) * 1274126177
        v = v xor (v ushr 16)
        return (v and 0xFFFFFF) / 16777215f
    }

    /** Кадр: содержимое prev, сдвинутое на (dx, dy) пикселей (dy вниз по битмапу). */
    private fun bitmap(dx: Int, dy: Int): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val g = (pattern(x - dx, y - dy) * 255f).toInt()
            px[y * w + x] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Медианный поток в центре кадра в пикселях кадра: (x, y). */
    private fun medianFlow(dx: Int, dy: Int): Pair<Float, Float> {
        val prevBmp = bitmap(0, 0)
        val curBmp = bitmap(dx, dy)
        val exec = Executors.newSingleThreadExecutor()
        try {
            return exec.submit(Callable {
                val display = GlUtil.getDefaultEglDisplay()
                val context = GlUtil.createEglContext(display)
                val surface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
                val est = FlowEstimator()
                try {
                    val prevTex = GlUtil.createTexture(prevBmp)
                    val curTex = GlUtil.createTexture(curBmp)
                    val flowTex = est.estimate(prevTex, curTex, w, h)
                    val fw = est.flowWidth
                    val fh = est.flowHeight

                    val fbo = GlUtil.createFboForTexture(flowTex)
                    GlUtil.focusFramebufferUsingCurrentContext(fbo, fw, fh)
                    val buf = ByteBuffer.allocateDirect(fw * fh * 4)
                    GLES20.glReadPixels(0, 0, fw, fh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                    GlUtil.checkGlError()

                    val xs = ArrayList<Float>()
                    val ys = ArrayList<Float>()
                    for (j in fh / 4 until fh * 3 / 4) for (i in fw / 4 until fw * 3 / 4) {
                        val o = (j * fw + i) * 4
                        fun b(k: Int) = (buf.get(o + k).toInt() and 0xFF)
                        val x16 = b(0) * 256 + b(1)
                        val y16 = b(2) * 256 + b(3)
                        val ux = (x16 / 65535f * 2f - 1f) * FlowEstimator.MAX_UV
                        val uy = (y16 / 65535f * 2f - 1f) * FlowEstimator.MAX_UV
                        xs += ux * w
                        ys += uy * h
                    }
                    xs.sort(); ys.sort()
                    Log.i("OpticalFlowTest", "shift=($dx,$dy) flow=${fw}x$fh median=(${xs[xs.size / 2]}, ${ys[ys.size / 2]})")
                    GlUtil.deleteFbo(fbo)
                    GlUtil.deleteTexture(prevTex)
                    GlUtil.deleteTexture(curTex)
                    Pair(xs[xs.size / 2], ys[ys.size / 2])
                } finally {
                    est.release()
                    GlUtil.destroyEglSurface(display, surface)
                    GlUtil.destroyEglContext(display, context)
                }
            }).get()
        } finally {
            exec.shutdown()
        }
    }

    @Test
    fun shift_8_minus5() {
        val (fx, fy) = medianFlow(8, -5)
        assertEquals("flow x", 8f, fx, 1f)
        assertEquals("flow y", -5f, fy, 1f)
    }

    @Test
    fun zeroShift() {
        val (fx, fy) = medianFlow(0, 0)
        assertTrue("|flow|=${hypot(fx, fy)}", abs(hypot(fx, fy)) < 0.5f)
    }

    @Test
    fun largeShift_40() {
        val (fx, fy) = medianFlow(40, -24)
        assertEquals("flow x", 40f, fx, 2f)
        assertEquals("flow y", -24f, fy, 2f)
    }
}
