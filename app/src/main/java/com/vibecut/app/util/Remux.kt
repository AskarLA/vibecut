package com.vibecut.app.util

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

/**
 * Фрагментированный MP4 (так сохраняют загрузчики с YouTube и некоторые камеры) → обычный MP4.
 *
 * Почему: у такого файла в заголовке длительность 0 и нет общего индекса кадров. Android отдаёт длительность 0
 * (на Samsung вместо 63 минут получалось 41 мс), а Media3 считает файл неперематываемым — превью не листается,
 * экспорт куска из середины невозможен. Перекладываем дорожки как есть, без перекодирования: качество то же,
 * часовое видео — десятки секунд. Результат хранится в filesDir/remux (на него ссылаются проекты) и переиспользуется.
 */
object Remux {
    private const val TAG = "Пересборка видео"
    private val known = HashMap<String, Uri>()

    /** Тот же uri, если файл обычный; иначе uri пересобранной копии. onProgress(0..1) — только во время пересборки. */
    fun seekableUri(context: Context, uri: Uri, onProgress: (Float) -> Unit = {}): Uri {
        if (uri.scheme == "file" && uri.path?.contains("/remux/") == true) return uri
        val key = uri.toString()
        synchronized(known) { known[key]?.let { return it } }
        // Пересборка одна за раз: два экрана не пишут один и тот же файл.
        val result = if (!isFragmented(context, uri)) uri else synchronized(this) { remux(context, uri, onProgress) } ?: uri
        synchronized(known) { known[key] = result }
        return result
    }

    /** Длительности нет ни у ретривера, ни у дорожек — признак фрагментированного MP4. */
    private fun isFragmented(context: Context, uri: Uri): Boolean {
        val r = MediaMetadataRetriever()
        val meta = try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { r.release() }
        }
        if (meta > 0) return false
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(context, uri, null)
            ex.trackCount > 0 && (0 until ex.trackCount).none {
                val f = ex.getTrackFormat(it)
                f.containsKey(MediaFormat.KEY_DURATION) && f.getLong(MediaFormat.KEY_DURATION) > 0
            }
        } catch (_: Exception) {
            false
        } finally {
            ex.release()
        }
    }

    private fun remux(context: Context, uri: Uri, onProgress: (Float) -> Unit): Uri? {
        val total = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull()?.takeIf { it > 0 } ?: (uri.path?.let { File(it).length() } ?: 0L)
        val dir = File(context.filesDir, "remux").apply { mkdirs() }
        val out = File(dir, "${Integer.toHexString(uri.toString().hashCode())}_$total.mp4")
        if (out.isFile && out.length() > 0) return Uri.fromFile(out)
        val tmp = File(out.path + ".part")
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            ex.setDataSource(context, uri, null)
            val m = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            val map = IntArray(ex.trackCount) { -1 }
            var maxIn = 1 shl 20
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                if (mime.startsWith("video/") && f.containsKey("rotation-degrees")) m.setOrientationHint(f.getInteger("rotation-degrees"))
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxIn = maxOf(maxIn, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                map[i] = m.addTrack(f)
                ex.selectTrack(i)
            }
            check(map.any { it >= 0 }) { "нет дорожек видео и звука" }
            m.start()
            var buf = ByteBuffer.allocateDirect(maxIn)
            val info = MediaCodec.BufferInfo()
            var done = 0L
            var lastReport = 0L
            while (true) {
                val track = ex.sampleTrackIndex
                if (track < 0) break
                val need = ex.sampleSize
                if (need > buf.capacity()) buf = ByteBuffer.allocateDirect(need.toInt())
                buf.clear()
                val sz = ex.readSampleData(buf, 0)
                if (sz < 0) break
                if (map[track] >= 0) {
                    info.set(0, sz, ex.sampleTime,
                        if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    m.writeSampleData(map[track], buf, info)
                }
                done += sz
                if (total > 0 && done - lastReport > 8L shl 20) { lastReport = done; onProgress((done.toFloat() / total).coerceIn(0f, 1f)) }
                ex.advance()
            }
            m.stop()
            m.release()
            muxer = null
            check(tmp.renameTo(out)) { "не удалось сохранить" }
            onProgress(1f)
            Diagnostics.log(TAG, "Фрагментированный MP4 пересобран в обычный: ${out.length() shr 20} МБ")
            return Uri.fromFile(out)
        } catch (e: Exception) {
            Diagnostics.log(TAG, "Не удалось пересобрать фрагментированный MP4", e)
            tmp.delete()
            return null
        } finally {
            muxer?.let { runCatching { it.release() } }
            ex.release()
        }
    }
}
