package com.vibecut.app.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import com.vibecut.app.model.Clip
import com.vibecut.app.util.Diagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import kotlin.coroutines.coroutineContext

/**
 * Карты глубины кадров исходника: Depth Anything V2 Small (ONNX, int8, Apache-2.0) на процессоре.
 * Модель: pixel_values [1,3,H,W] (RGB 0..1, ImageNet mean/std, H и W кратны 14) -> predicted_depth [1,H,W],
 * относительная обратная глубина (больше = ближе). Каждую карту нормируем в 0..255 (255 = близко).
 * Анализ делается один раз на кусок клипа, превью и экспорт читают одни и те же карты.
 *
 * Файл: заголовок 16 байт (w, h, stepMs, count; little-endian Int) и count карт по w*h байт подряд.
 */
object DepthMaps {
    private const val ASSET = "depth/depth_anything_v2_small_q8.onnx"
    private const val STEP_MS = 200L
    private const val MAX_SIDE = 256
    private const val NET_LONG = 308 // длинная сторона входа сети; кратна 14
    private const val HEADER = 16
    private const val TAG = "DepthMaps"

    /** Две соседние карты и доля mix (0..1) для смешивания a -> b. Размер w*h байт, строки сверху вниз, 255 = близко. */
    class Depth(val w: Int, val h: Int, val a: ByteBuffer, val b: ByteBuffer, val mix: Float)

    private class Entry(val buf: ByteBuffer, val w: Int, val h: Int, val stepMs: Int, val count: Int) {
        val slices = arrayOfNulls<ByteBuffer>(count)
    }

    private val open = HashMap<String, Entry?>()
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    private fun key(clip: Clip) = "${clip.uri}|${clip.startMs}|${clip.endMs}".hashCode().toUInt().toString(16)

    private fun file(context: Context, clip: Clip) = File(context.cacheDir, "analysis/depth/${key(clip)}.bin")

    /** Есть ли модель в приложении. */
    fun hasModel(context: Context): Boolean =
        try { context.applicationContext.assets.open(ASSET).use { true } } catch (_: Exception) { false }

    /** Есть ли готовые карты глубины для куска клипа. */
    fun isReady(context: Context, clip: Clip): Boolean = file(context, clip).let { it.isFile && it.length() > HEADER }

    @Synchronized
    private fun session(context: Context): Pair<OrtEnvironment, OrtSession> {
        val e = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val s = session ?: run {
            val bytes = context.applicationContext.assets.open(ASSET).use { it.readBytes() }
            OrtSession.SessionOptions().use { o ->
                o.setIntraOpNumThreads(4)
                o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                e.createSession(bytes, o)
            }.also { session = it; Diagnostics.log(TAG, "Сессия глубины создана (CPU, 4 потока)") }
        }
        return e to s
    }

    /**
     * Глубина одного кадра: bitmap любого размера -> карта w*h байт (255 = близко).
     * Публично для теста. Вызывать не из GL-потока (долго).
     */
    @Synchronized
    fun estimate(context: Context, frame: Bitmap, w: Int, h: Int): ByteArray {
        val (environment, s) = session(context)
        val name = s.inputNames.first()
        // Если у модели вход фиксирован — подстраиваемся, иначе берём свой размер с сохранением пропорций.
        val shape = (s.inputInfo[name]!!.info as TensorInfo).shape
        val nh: Int
        val nw: Int
        if (shape.size == 4 && shape[2] > 0 && shape[3] > 0) {
            nh = shape[2].toInt(); nw = shape[3].toInt()
        } else {
            val sc = NET_LONG.toFloat() / maxOf(frame.width, frame.height)
            nw = (frame.width * sc / 14f).toInt().coerceAtLeast(1) * 14
            nh = (frame.height * sc / 14f).toInt().coerceAtLeast(1) * 14
        }
        val src = if (frame.width != nw || frame.height != nh) Bitmap.createScaledBitmap(frame, nw, nh, true) else frame
        val px = IntArray(nw * nh)
        src.getPixels(px, 0, nw, 0, 0, nw, nh)
        if (src !== frame) src.recycle()
        val plane = nw * nh
        val inp = ByteBuffer.allocateDirect(3 * plane * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        for (i in 0 until plane) {
            val p = px[i]
            inp.put(i, (((p shr 16) and 0xFF) / 255f - mean[0]) / std[0])
            inp.put(plane + i, (((p shr 8) and 0xFF) / 255f - mean[1]) / std[1])
            inp.put(2 * plane + i, ((p and 0xFF) / 255f - mean[2]) / std[2])
        }
        inp.rewind()
        OnnxTensor.createTensor(environment, inp, longArrayOf(1, 3, nh.toLong(), nw.toLong())).use { t ->
            s.run(mapOf(name to t)).use { res ->
                val out = res.get(0) as OnnxTensor
                val dims = (out.info as TensorInfo).shape
                val oh = dims[dims.size - 2].toInt()
                val ow = dims[dims.size - 1].toInt()
                return resample(out.floatBuffer, ow, oh, w, h)
            }
        }
    }

    /** Билинейно к w*h и нормировка по 2 и 98 перцентилям (устойчиво к выбросам) в 0..255. */
    private fun resample(f: FloatBuffer, ow: Int, oh: Int, w: Int, h: Int): ByteArray {
        val v = FloatArray(w * h)
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * oh / h - 0.5f).coerceIn(0f, oh - 1f)
            val y0 = fy.toInt(); val y1 = minOf(y0 + 1, oh - 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * ow / w - 0.5f).coerceIn(0f, ow - 1f)
                val x0 = fx.toInt(); val x1 = minOf(x0 + 1, ow - 1); val tx = fx - x0
                val a = f.get(y0 * ow + x0) * (1 - tx) + f.get(y0 * ow + x1) * tx
                val b = f.get(y1 * ow + x0) * (1 - tx) + f.get(y1 * ow + x1) * tx
                v[y * w + x] = a * (1 - ty) + b * ty
            }
        }
        val sorted = v.copyOf().also { it.sort() }
        val lo = sorted[(sorted.size * 0.02f).toInt()]
        val hi = sorted[(sorted.size * 0.98f).toInt().coerceAtMost(sorted.size - 1)]
        val k = 255f / maxOf(hi - lo, 1e-6f)
        return ByteArray(w * h) { ((v[it] - lo) * k + 0.5f).toInt().coerceIn(0, 255).toByte() }
    }

    /** Анализ куска клипа: кадры с шагом ~200 мс, прогресс 0..1. Отмена корутины удаляет недописанный файл. */
    suspend fun analyze(context: Context, clip: Clip, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val out = file(context, clip)
        if (isReady(context, clip)) { onProgress(1f); return@withContext }
        out.parentFile?.mkdirs()
        val tmp = File(out.path + ".part")
        val r = MediaMetadataRetriever()
        var done = false
        try {
            r.setDataSource(context, clip.uri)
            var vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            // Кадры из ретривера уже повёрнуты, а размеры в метаданных — нет.
            if (rot == 90 || rot == 270) { val t = vw; vw = vh; vh = t }
            require(vw > 0 && vh > 0) { "нет размера видео" }
            val sc = MAX_SIDE.toFloat() / maxOf(vw, vh)
            val w = (vw * sc).toInt().coerceAtLeast(2)
            val h = (vh * sc).toInt().coerceAtLeast(2)
            // Кадр просим сразу в размере входа сети, без лишнего масштабирования.
            val nsc = NET_LONG.toFloat() / maxOf(vw, vh)
            val fw = (vw * nsc / 14f).toInt().coerceAtLeast(1) * 14
            val fh = (vh * nsc / 14f).toInt().coerceAtLeast(1) * 14

            val count = ((clip.endMs - clip.startMs + STEP_MS - 1) / STEP_MS).toInt().coerceAtLeast(1) + 1
            var row = ByteArray(w * h)
            val t0 = System.currentTimeMillis()
            RandomAccessFile(tmp, "rw").use { raf ->
                raf.setLength(0)
                val head = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
                head.putInt(w).putInt(h).putInt(STEP_MS.toInt()).putInt(count)
                raf.write(head.array())
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    val tUs = (clip.startMs + i * STEP_MS).coerceAtMost(clip.endMs - 1).coerceAtLeast(0L) * 1000L
                    val frame = frameAt(r, tUs, fw, fh)
                    // Кадра нет (конец файла) — повторяем прошлую карту, а для первого пишем средний серый.
                    if (frame != null) { row = estimate(context, frame, w, h); frame.recycle() }
                    else if (i == 0) java.util.Arrays.fill(row, 128.toByte())
                    raf.write(row)
                    onProgress((i + 1f) / count)
                }
            }
            Diagnostics.log(TAG, "Глубина: $count кадров ${w}x$h за ${System.currentTimeMillis() - t0} мс")
            check(tmp.renameTo(out) || (out.delete() && tmp.renameTo(out))) { "не удалось сохранить карты глубины" }
            synchronized(open) { open.remove(key(clip)) }
            done = true
        } finally {
            runCatching { r.release() }
            if (!done) tmp.delete()
        }
    }

    private fun frameAt(r: MediaMetadataRetriever, tUs: Long, w: Int, h: Int): Bitmap? {
        val raw = if (Build.VERSION.SDK_INT >= 27) {
            r.getScaledFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST, w, h)
        } else {
            r.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
        } ?: return null
        val scaled = if (raw.width != w || raw.height != h) Bitmap.createScaledBitmap(raw, w, h, true) else raw
        if (scaled !== raw) raw.recycle()
        return if (scaled.config == Bitmap.Config.ARGB_8888) scaled else scaled.copy(Bitmap.Config.ARGB_8888, false).also { scaled.recycle() }
    }

    private fun entry(context: Context, clip: Clip): Entry? = synchronized(open) {
        val k = key(clip)
        if (open.containsKey(k)) {
            val e = open[k]
            if (e != null) return e
        }
        val f = file(context, clip)
        if (!f.isFile || f.length() <= HEADER) return null
        val e = try {
            RandomAccessFile(f, "r").use { raf ->
                val buf = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length()).order(ByteOrder.LITTLE_ENDIAN)
                val w = buf.getInt(0)
                val h = buf.getInt(4)
                val step = buf.getInt(8)
                val count = buf.getInt(12)
                if (w <= 0 || h <= 0 || step <= 0 || count <= 0 || raf.length() < HEADER + w.toLong() * h * count) null
                else Entry(buf, w, h, step, count)
            }
        } catch (_: Exception) {
            null
        }
        if (e != null) open[k] = e
        e
    }

    /** Срез карты i; один и тот же объект на один кадр — шейдер не перезагружает текстуру. */
    private fun slice(e: Entry, i: Int): ByteBuffer = synchronized(e) {
        e.slices[i] ?: run {
            val size = e.w * e.h
            val d = e.buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            d.position(HEADER + i * size)
            d.limit(HEADER + i * size + size)
            d.slice().also { e.slices[i] = it }
        }
    }

    /** Глубина в момент srcMs исходника (абсолютное время файла): два соседних кадра и доля. null — анализа нет. */
    fun depthAt(context: Context, clip: Clip, srcMs: Long): Depth? {
        val e = entry(context, clip) ?: return null
        val pos = ((srcMs - clip.startMs).toDouble() / e.stepMs).coerceIn(0.0, (e.count - 1).toDouble())
        val i0 = pos.toInt()
        val i1 = minOf(i0 + 1, e.count - 1)
        return Depth(e.w, e.h, slice(e, i0), slice(e, i1), (pos - i0).toFloat())
    }
}
