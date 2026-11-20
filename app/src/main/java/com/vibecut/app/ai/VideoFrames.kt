package com.vibecut.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.vibecut.app.util.Diagnostics
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Кадры видео для нейросетей одним сплошным проходом декодера.
 *
 * Почему не MediaMetadataRetriever.getFrameAtTime(OPTION_CLOSEST): каждый такой вызов заново
 * перематывает к ключевому кадру и декодирует всё до нужного — на видео с телефона (ключевой кадр раз в 1–2 с)
 * это в 10–30 раз больше работы, чем один проход подряд. Здесь каждый кадр декодируется ровно один раз,
 * а в маленький RGB переводятся только нужные.
 *
 * Если аппаратный декодер не отдал YUV (редкие устройства, 10-битное HDR) — тихо переходим на старый путь
 * через MediaMetadataRetriever, чтобы анализ всё равно работал.
 */
object VideoFrames {
    private const val TAG = "VideoFrames"

    /** Размер кадра «как на экране» (с учётом поворота). */
    fun uprightSize(context: Context, uri: Uri): Pair<Int, Int> {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            var vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = vw; vw = vh; vh = t }
            return vw to vh
        } finally {
            runCatching { r.release() }
        }
    }

    /**
     * Кадры в моменты timesMs (мс файла, по возрастанию), уменьшенные до w×h (ARGB_8888, повёрнуты как на экране).
     * onFrame(i, bmp) вызывается по порядку для каждого i; bmp = null — кадра нет (конец файла).
     * Bitmap живёт только внутри onFrame (он переиспользуется), не сохранять и не recycle.
     */
    suspend fun read(
        context: Context, uri: Uri, timesMs: LongArray, w: Int, h: Int,
        onFrame: suspend (Int, Bitmap?) -> Unit,
    ) {
        if (timesMs.isEmpty()) return
        val done = try {
            decode(context, uri, timesMs, w, h, onFrame)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: CallerError) {
            throw e.cause!!
        } catch (e: Exception) {
            // Ошибку на середине не повторяем с начала: отдаём остаток старым путём.
            Diagnostics.log(TAG, "Декодер не подошёл, кадры через MediaMetadataRetriever: ${e.message}", e)
            -1
        }
        if (done < timesMs.size) retrieverFallback(context, uri, timesMs, maxOf(done, 0), w, h, onFrame)
    }

    /** Возвращает, сколько кадров отдано; -1 при ошибке до первого кадра. */
    private suspend fun decode(
        context: Context, uri: Uri, timesMs: LongArray, w: Int, h: Int,
        onFrame: suspend (Int, Bitmap?) -> Unit,
    ): Int {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        var next = 0
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: error("нет видеодорожки")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val rotation = if (fmt.containsKey("rotation-degrees")) fmt.getInteger("rotation-degrees") else rotationOf(context, uri)
            ex.seekTo(timesMs[0] * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()

            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val px = IntArray(w * h)
            var map: SampleMap? = null
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            val lastUs = timesMs.last() * 1000
            while (next < timesMs.size) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inIdx = c.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val sz = ex.readSampleData(c.getInputBuffer(inIdx)!!, 0)
                        // Дальше последнего нужного момента + запас на B-кадры не читаем.
                        if (sz < 0 || ex.sampleTime > lastUs + 500_000) {
                            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(inIdx, 0, sz, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = c.dequeueOutputBuffer(info, 10_000)
                if (outIdx < 0) continue
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val tUs = info.presentationTimeUs
                // Кадр подходит всем моментам, до которых он ближе следующего (полкадра 30 к/с ≈ 16 мс).
                if (info.size > 0 && next < timesMs.size && tUs >= timesMs[next] * 1000 - 16_000) {
                    val img = c.getOutputImage(outIdx)
                    if (img == null || img.format != ImageFormat.YUV_420_888) {
                        img?.close()
                        c.releaseOutputBuffer(outIdx, false)
                        error("декодер отдаёт не YUV 4:2:0")
                    }
                    try {
                        val m = map?.takeIf { it.matches(img) } ?: SampleMap(img, rotation, w, h).also { map = it }
                        m.convert(img, px)
                    } finally {
                        img.close()
                    }
                    bmp.setPixels(px, 0, w, 0, 0, w, h)
                    while (next < timesMs.size && tUs >= timesMs[next] * 1000 - 16_000) {
                        deliver(onFrame, next, bmp)
                        next++
                    }
                }
                c.releaseOutputBuffer(outIdx, false)
                if (eos) break
            }
            // Видео кончилось раньше — оставшимся моментам кадра нет.
            while (next < timesMs.size) { deliver(onFrame, next, null); next++ }
            bmp.recycle()
            return next
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: CallerError) {
            throw e
        } catch (e: Exception) {
            if (next == 0) throw e
            Diagnostics.log(TAG, "Декодер остановился на кадре $next: ${e.message}", e)
            return next
        } finally {
            codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
            ex.release()
        }
    }

    /**
     * Только ключевые кадры — ближайшие к моментам timesMs (как OPTION_CLOSEST_SYNC), но одним декодером на всё видео.
     * Для обзора длинного видео (смены сцен, динамичность): MediaMetadataRetriever на каждый кадр создаёт новый
     * декодер, здесь он один, а между кадрами только сбрасывается (flush). Ключевой кадр декодируется сам по себе,
     * перемотка дешёвая. Кадр, совпавший с прошлым, отдаётся повторно без декодирования.
     * onFrame(i, bmp): bmp живёт только внутри вызова; null — кадра нет. При ошибке декодера — старый путь.
     */
    suspend fun readSync(
        context: Context, uri: Uri, timesMs: LongArray, w: Int, h: Int,
        onFrame: suspend (Int, Bitmap?) -> Unit,
    ) {
        if (timesMs.isEmpty()) return
        var next = 0
        var fallbackFrom = -1
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: error("нет видеодорожки")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val rotation = if (fmt.containsKey("rotation-degrees")) fmt.getInteger("rotation-degrees") else rotationOf(context, uri)
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val px = IntArray(w * h)
            var map: SampleMap? = null
            var lastSyncUs = Long.MIN_VALUE
            var lastOk = false
            var started = false
            val info = MediaCodec.BufferInfo()
            while (next < timesMs.size) {
                currentCoroutineContext().ensureActive()
                ex.seekTo(timesMs[next] * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val syncUs = ex.sampleTime
                if (syncUs < 0) { deliver(onFrame, next++, null); continue }
                if (syncUs == lastSyncUs) { deliver(onFrame, next++, if (lastOk) bmp else null); continue }
                // Сброс только после первого кадра: слишком ранний flush заставил бы заново слать настройки кодека (csd).
                if (started) c.flush()
                started = true
                // Один ключевой кадр и сразу «конец потока»: декодер отдаёт его, не дожидаясь следующих кадров.
                var queued = false
                var eosQueued = false
                var got = false
                var spins = 0
                while (!got) {
                    currentCoroutineContext().ensureActive()
                    if (!eosQueued) {
                        val inIdx = c.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            if (!queued) {
                                val sz = ex.readSampleData(c.getInputBuffer(inIdx)!!, 0)
                                if (sz < 0) { c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eosQueued = true }
                                else { c.queueInputBuffer(inIdx, 0, sz, syncUs, 0); queued = true }
                            } else {
                                c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                eosQueued = true
                            }
                        }
                    }
                    val outIdx = c.dequeueOutputBuffer(info, 10_000)
                    if (outIdx >= 0) {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (info.size > 0) {
                            val img = c.getOutputImage(outIdx)
                            if (img == null || img.format != ImageFormat.YUV_420_888) {
                                img?.close(); c.releaseOutputBuffer(outIdx, false)
                                error("декодер отдаёт не YUV 4:2:0")
                            }
                            try {
                                val m = map?.takeIf { it.matches(img) } ?: SampleMap(img, rotation, w, h).also { map = it }
                                m.convert(img, px)
                            } finally {
                                img.close()
                            }
                            bmp.setPixels(px, 0, w, 0, 0, w, h)
                            got = true
                        }
                        c.releaseOutputBuffer(outIdx, false)
                        if (eos) break
                    } else if (++spins > 300) break // ~3 с без кадра: этот ключевой кадр пропускаем
                }
                lastSyncUs = syncUs
                lastOk = got
                deliver(onFrame, next++, if (got) bmp else null)
            }
            bmp.recycle()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: CallerError) {
            throw e.cause!!
        } catch (e: Exception) {
            Diagnostics.log(TAG, "Ключевые кадры через MediaMetadataRetriever: ${e.message}", e)
            fallbackFrom = next
        } finally {
            codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
            ex.release()
        }
        // Декодер не подошёл — остаток кадров старым путём.
        if (fallbackFrom >= 0) syncFallback(context, uri, timesMs, fallbackFrom, w, h, onFrame)
    }

    private suspend fun syncFallback(
        context: Context, uri: Uri, timesMs: LongArray, from: Int, w: Int, h: Int,
        onFrame: suspend (Int, Bitmap?) -> Unit,
    ) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            for (i in from until timesMs.size) {
                currentCoroutineContext().ensureActive()
                val raw = if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(timesMs[i] * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w, h)
                else r.getFrameAtTime(timesMs[i] * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                val f = raw?.let { if (it.width != w || it.height != h) Bitmap.createScaledBitmap(it, w, h, true).also { s -> if (s !== it) it.recycle() } else it }
                onFrame(i, f)
                f?.recycle()
            }
        } finally {
            runCatching { r.release() }
        }
    }

    /** Ошибка в обработке кадра (нейросеть) — не повод переключаться на запасной декодер, её пробрасываем как есть. */
    private class CallerError(cause: Exception) : Exception(cause)

    private suspend fun deliver(onFrame: suspend (Int, Bitmap?) -> Unit, i: Int, bmp: Bitmap?) {
        try {
            onFrame(i, bmp)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw CallerError(e)
        }
    }

    private fun rotationOf(context: Context, uri: Uri): Int {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            0
        } finally {
            runCatching { r.release() }
        }
    }

    /**
     * Заранее посчитанные смещения в плоскостях Y и UV для каждого пикселя маленького кадра:
     * поворот, обрезка (crop) и шаги строк учтены один раз, а не на каждом кадре.
     * Яркость усредняется по 4 точкам внутри пикселя — меньше «лесенки», чем у ближайшего соседа.
     */
    private class SampleMap(img: Image, rotation: Int, private val w: Int, private val h: Int) {
        private val yRow = img.planes[0].rowStride
        private val yPix = img.planes[0].pixelStride
        private val uvRow = img.planes[1].rowStride
        private val uvPix = img.planes[1].pixelStride
        private val vRow = img.planes[2].rowStride
        private val vPix = img.planes[2].pixelStride
        private val iw = img.width
        private val ih = img.height
        private val yOff = Array(4) { IntArray(w * h) }
        private val uOff = IntArray(w * h)
        private val vOff = IntArray(w * h)

        init {
            val crop = img.cropRect
            val cl = crop.left; val ct = crop.top
            val cw = crop.width().coerceAtLeast(1); val ch = crop.height().coerceAtLeast(1)
            val sub = floatArrayOf(0.25f, 0.75f)
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                for (k in 0 until 4) {
                    val fx = (x + sub[k and 1]) / w
                    val fy = (y + sub[k shr 1]) / h
                    // Точка «как на экране» -> точка в кадре декодера (повёрнут по часовой на rotation).
                    val (sx, sy) = when (rotation) {
                        90 -> fy to 1f - fx
                        180 -> 1f - fx to 1f - fy
                        270 -> 1f - fy to fx
                        else -> fx to fy
                    }
                    val px = (cl + (sx * cw).toInt()).coerceIn(0, iw - 1)
                    val py = (ct + (sy * ch).toInt()).coerceIn(0, ih - 1)
                    yOff[k][i] = py * yRow + px * yPix
                    if (k == 0) {
                        uOff[i] = (py / 2) * uvRow + (px / 2) * uvPix
                        vOff[i] = (py / 2) * vRow + (px / 2) * vPix
                    }
                }
            }
        }

        fun matches(img: Image) = img.width == iw && img.height == ih &&
            img.planes[0].rowStride == yRow && img.planes[1].rowStride == uvRow && img.planes[2].rowStride == vRow &&
            img.planes[0].pixelStride == yPix && img.planes[1].pixelStride == uvPix

        /** YUV (BT.601, ограниченный диапазон — так пишут камеры телефонов) -> ARGB. */
        fun convert(img: Image, out: IntArray) {
            val yb = img.planes[0].buffer
            val ub = img.planes[1].buffer
            val vb = img.planes[2].buffer
            val y0 = yOff[0]; val y1 = yOff[1]; val y2 = yOff[2]; val y3 = yOff[3]
            for (i in 0 until w * h) {
                val yy = ((yb.get(y0[i]).toInt() and 0xFF) + (yb.get(y1[i]).toInt() and 0xFF) +
                    (yb.get(y2[i]).toInt() and 0xFF) + (yb.get(y3[i]).toInt() and 0xFF)) shr 2
                val u = (ub.get(uOff[i]).toInt() and 0xFF) - 128
                val v = (vb.get(vOff[i]).toInt() and 0xFF) - 128
                val c = (yy - 16).coerceAtLeast(0) * 1192
                val r = ((c + 1634 * v) shr 10).coerceIn(0, 255)
                val g = ((c - 833 * v - 400 * u) shr 10).coerceIn(0, 255)
                val b = ((c + 2066 * u) shr 10).coerceIn(0, 255)
                out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    /** Старый путь: по кадру через MediaMetadataRetriever (медленно, но работает везде). */
    private suspend fun retrieverFallback(
        context: Context, uri: Uri, timesMs: LongArray, from: Int, w: Int, h: Int,
        onFrame: suspend (Int, Bitmap?) -> Unit,
    ) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            for (i in from until timesMs.size) {
                currentCoroutineContext().ensureActive()
                val f = frameAt(r, timesMs[i] * 1000, w, h)
                onFrame(i, f)
                f?.recycle()
            }
        } finally {
            runCatching { r.release() }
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
}
