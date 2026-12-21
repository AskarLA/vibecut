package com.vibecut.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import com.vibecut.app.model.Clip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Маски человека по кадрам исходника (MediaPipe selfie_multiclass_256x256).
 * Анализ делается один раз на кусок клипа и лежит в кэше; превью и экспорт читают одни и те же маски.
 *
 * Файл: заголовок 16 байт (w, h, stepMs, count; little-endian Int) и count кадров по w*h байт подряд.
 */
object PersonMasks {
    private const val MODEL = "mediapipe/selfie_multiclass_256x256.tflite"
    private const val STEP_MS = 66L
    private const val MAX_SIDE = 256
    private const val HEADER = 16

    /** Маска одного кадра: w*h байт, 0..255 = вероятность человека (строки сверху вниз, как в Bitmap). */
    class Mask(val w: Int, val h: Int, val bytes: ByteBuffer)

    private class Entry(val buf: ByteBuffer, val w: Int, val h: Int, val stepMs: Int, val count: Int) {
        var lastIdx = -1
        var last: Mask? = null
    }

    private val open = HashMap<String, Entry?>()

    private fun key(clip: Clip) = "${clip.uri}|${clip.startMs}|${clip.endMs}".hashCode().toUInt().toString(16)

    private fun file(context: Context, clip: Clip) =
        File(context.cacheDir, "analysis/person/${key(clip)}.bin")

    /** Есть ли готовые маски для куска клипа. */
    fun isReady(context: Context, clip: Clip): Boolean = file(context, clip).let { it.isFile && it.length() > HEADER }

    /** Анализ куска клипа: кадры с шагом ~66 мс (15 к/с), прогресс 0..1. Отмена корутины удаляет недописанный файл. */
    suspend fun analyze(context: Context, clip: Clip, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val out = file(context, clip)
        if (isReady(context, clip)) { onProgress(1f); return@withContext }
        out.parentFile?.mkdirs()
        val tmp = File(out.path + ".part")
        val r = MediaMetadataRetriever()
        var seg: ImageSegmenter? = null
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

            val s = ImageSegmenter.createFromOptions(
                context,
                ImageSegmenter.ImageSegmenterOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                    .setOutputConfidenceMasks(true)
                    .setOutputCategoryMask(false)
                    .build()
            )
            seg = s
            val count = ((clip.endMs - clip.startMs + STEP_MS - 1) / STEP_MS).toInt().coerceAtLeast(1)
            RandomAccessFile(tmp, "rw").use { raf ->
                raf.setLength(0)
                val head = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
                head.putInt(w).putInt(h).putInt(STEP_MS.toInt()).putInt(count)
                raf.write(head.array())
                val row = ByteArray(w * h)
                val times = LongArray(count) { i -> (clip.startMs + i * STEP_MS).coerceAtMost(clip.endMs - 1).coerceAtLeast(0L) }
                // Кадры одним проходом декодера (VideoFrames) — во много раз быстрее, чем по одному с перемоткой.
                VideoFrames.read(context, clip.uri, times, w, h) { i, frame ->
                    // Кадра нет (конец файла) — повторяем прошлую маску, а для первого пишем «человека нет».
                    if (frame == null) { if (i == 0) java.util.Arrays.fill(row, 0) }
                    else segmentInto(s, frame, w, h, row)
                    raf.write(row)
                    onProgress((i + 1f) / count)
                }
            }
            check(tmp.renameTo(out) || (out.delete() && tmp.renameTo(out))) { "не удалось сохранить маски" }
            synchronized(open) { open.remove(key(clip)) }
            done = true
        } finally {
            runCatching { seg?.close() }
            runCatching { r.release() }
            if (!done) tmp.delete()
        }
    }


    /**
     * Мультикласс: маска 0 — фон, остальные — волосы, кожа, одежда и т. д. Человек = 1 − фон.
     * Маски возвращаются размером кадра, поэтому w*h совпадает с row.
     */
    private fun segmentInto(seg: ImageSegmenter, frame: Bitmap, w: Int, h: Int, row: ByteArray) {
        // img.close() не вызываем: в MediaPipe он делает frame.recycle(), а кадр переиспользует VideoFrames.
        val img = BitmapImageBuilder(frame).build()
        val res = seg.segment(img)
        val masks = res.confidenceMasks().orElse(null)
        val bg = masks?.firstOrNull()
        if (bg == null) { java.util.Arrays.fill(row, 0); return }
        val fb = ByteBufferExtractor.extract(bg).asFloatBuffer()
        val n = minOf(w * h, fb.remaining())
        for (i in 0 until n) row[i] = ((1f - fb.get(i)).coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
        for (i in n until row.size) row[i] = 0
        masks.forEach { it.close() }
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
                if (w <= 0 || h <= 0 || count <= 0 || raf.length() < HEADER + w.toLong() * h * count) null
                else Entry(buf, w, h, step, count)
            }
        } catch (_: Exception) {
            null
        }
        if (e != null) open[k] = e
        e
    }

    /**
     * Готовые маски в кэш без нейросети (тесты: на эмуляторе MediaPipe не запускается).
     * mask(i, x, y) — 0..255 для кадра i (время startMs + i·stepMs) в точке (x, y) сетки w×h, строки сверху вниз.
     */
    @androidx.annotation.VisibleForTesting
    fun writeMasks(context: Context, clip: Clip, w: Int, h: Int, stepMs: Int, mask: (Int, Int, Int) -> Int) {
        val out = file(context, clip)
        out.parentFile?.mkdirs()
        val count = ((clip.endMs - clip.startMs + stepMs - 1) / stepMs).toInt().coerceAtLeast(1)
        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(0)
            val head = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
            head.putInt(w).putInt(h).putInt(stepMs).putInt(count)
            raf.write(head.array())
            val row = ByteArray(w * h)
            for (i in 0 until count) {
                for (y in 0 until h) for (x in 0 until w) row[y * w + x] = mask(i, x, y).coerceIn(0, 255).toByte()
                raf.write(row)
            }
        }
        synchronized(open) { open.remove(key(clip)) }
    }

    /** Маска в момент srcMs исходника (абсолютное время файла): ближайший кадр. null — анализа нет. */
    fun maskAt(context: Context, clip: Clip, srcMs: Long): Mask? {
        val e = entry(context, clip) ?: return null
        val idx = Math.round((srcMs - clip.startMs).toDouble() / e.stepMs).toInt().coerceIn(0, e.count - 1)
        synchronized(e) {
            // Тот же объект на тот же кадр — шейдер не перезагружает текстуру.
            if (e.lastIdx == idx) e.last?.let { return it }
            val size = e.w * e.h
            val d = e.buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            d.position(HEADER + idx * size)
            d.limit(HEADER + idx * size + size)
            val m = Mask(e.w, e.h, d.slice())
            e.lastIdx = idx
            e.last = m
            return m
        }
    }
}
