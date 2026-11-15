package com.vibecut.app.util

import android.content.ContentUris
import android.content.Context
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.vibecut.app.export.Exporter
import com.vibecut.app.export.FxFrame
import com.vibecut.app.export.FxGlEffect
import com.vibecut.app.export.LiveGradeEffect
import com.vibecut.app.export.liveGradeOf
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.FxType
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/** Диагностика: сведения об устройстве и видео, самопроверка экспорта и превью, журнал ошибок. */
@OptIn(UnstableApi::class)
object Diagnostics {

    private const val MAX_LOG = 30
    private const val TEST_TIMEOUT_MS = 60_000L
    private val buffer = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** Запись в журнал (потокобезопасно). Заодно пишет в logcat. */
    fun log(tag: String, message: String, error: Throwable? = null) {
        Log.e("VibeCut/$tag", message, error)
        val cause = error?.let { " | ${it.javaClass.simpleName}: ${it.message}" }.orEmpty()
        val line = "${timeFmt.format(Date())} [$tag] $message$cause"
        synchronized(buffer) {
            buffer.addLast(line)
            while (buffer.size > MAX_LOG) buffer.removeFirst()
        }
    }

    val entries: List<String>
        get() = synchronized(buffer) { buffer.toList() }

    // ---------- Устройство ----------

    suspend fun device(context: Context): List<Pair<String, String>> = withContext(Dispatchers.Default) {
        val r = mutableListOf<Pair<String, String>>()
        r += "Модель" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})"
        r += "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        r += "Процессор" to (if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE)
        r += "ABI" to Build.SUPPORTED_ABIS.joinToString()
        r += gpuInfo()
        r += codecInfo("video/avc", "H.264")
        r += codecInfo("video/hevc", "HEVC")
        r
    }

    /** Свой EGL-контекст ES2 на 1×1 pbuffer: читаем строки GPU и точность шейдера. */
    private fun gpuInfo(): List<Pair<String, String>> {
        val r = mutableListOf<Pair<String, String>>()
        var display = EGL14.EGL_NO_DISPLAY
        var ctx = EGL14.EGL_NO_CONTEXT
        var surf = EGL14.EGL_NO_SURFACE
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize" }
            val cfgAttr = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val cfgs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            check(EGL14.eglChooseConfig(display, cfgAttr, 0, cfgs, 0, 1, n, 0) && n[0] > 0) { "eglChooseConfig" }
            ctx = EGL14.eglCreateContext(display, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            surf = EGL14.eglCreatePbufferSurface(display, cfgs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surf, surf, ctx)) { "eglMakeCurrent" }

            r += "GL_VENDOR" to (GLES20.glGetString(GLES20.GL_VENDOR) ?: "?")
            r += "GL_RENDERER" to (GLES20.glGetString(GLES20.GL_RENDERER) ?: "?")
            r += "GL_VERSION" to (GLES20.glGetString(GLES20.GL_VERSION) ?: "?")
            val range = IntArray(2)
            val prec = IntArray(1)
            GLES20.glGetShaderPrecisionFormat(GLES20.GL_FRAGMENT_SHADER, GLES20.GL_HIGH_FLOAT, range, 0, prec, 0)
            r += "highp во фрагментном шейдере" to if (prec[0] > 0) "да (точность ${prec[0]} бит)" else "НЕТ"
            val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
            for (e in listOf("GL_EXT_YUV_target", "GL_EXT_color_buffer_half_float", "GL_EXT_color_buffer_float", "GL_OES_EGL_image_external", "GL_OES_texture_float")) {
                r += e to if (ext.contains(e)) "есть" else "нет"
            }
            val sz = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, sz, 0)
            r += "GL_MAX_TEXTURE_SIZE" to sz[0].toString()
        } catch (e: Throwable) {
            log("Diag", "GPU: не удалось прочитать", e)
            r += "GPU" to "ОШИБКА: ${e.message}"
        } finally {
            try {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surf)
                if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, ctx)
                if (display != EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(display)
            } catch (_: Throwable) {
            }
        }
        return r
    }

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
        else !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")

    /** Декодеры и кодировщики формата: имя, железный ли, сколько экземпляров одновременно. */
    private fun codecInfo(mime: String, title: String): List<Pair<String, String>> {
        val r = mutableListOf<Pair<String, String>>()
        try {
            val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { i -> i.supportedTypes.any { it.equals(mime, true) } }
            for ((enc, label) in listOf(false to "Декодер", true to "Кодировщик")) {
                val list = all.filter { it.isEncoder == enc }
                if (enc && mime != "video/avc") continue // экспорт идёт только в H.264
                if (list.isEmpty()) {
                    r += "$label $title" to "НЕТ"
                    continue
                }
                for (i in list) {
                    val max = try {
                        i.getCapabilitiesForType(mime).maxSupportedInstances.toString()
                    } catch (_: Throwable) {
                        "?"
                    }
                    r += "$label $title" to "${i.name} · ${if (isHardware(i)) "железный" else "программный"} · экз. $max"
                }
            }
        } catch (e: Throwable) {
            r += title to "ОШИБКА: ${e.message}"
        }
        return r
    }

    // ---------- Видео ----------

    suspend fun video(context: Context, uri: Uri): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val r = mutableListOf<Pair<String, String>>()
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val idx = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            if (idx == null) {
                r += "Видеодорожка" to "НЕ НАЙДЕНА"
                return@withContext r
            }
            val f = ex.getTrackFormat(idx)
            val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
            fun int(k: String): Int? = if (f.containsKey(k)) f.getInteger(k) else null
            r += "Кодек" to mime
            r += "Размер" to "${int(MediaFormat.KEY_WIDTH)}×${int(MediaFormat.KEY_HEIGHT)}"
            r += "Кадров в секунду" to (if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                try { f.getInteger(MediaFormat.KEY_FRAME_RATE).toString() } catch (_: Throwable) { f.getFloat(MediaFormat.KEY_FRAME_RATE).toString() }
            } else "?")
            r += "Поворот" to "${int(MediaFormat.KEY_ROTATION) ?: 0}°"
            r += "Битрейт" to (int(MediaFormat.KEY_BIT_RATE)?.let { "${it / 1000} кбит/с" } ?: "?")
            val transfer = int(MediaFormat.KEY_COLOR_TRANSFER)
            val standard = int(MediaFormat.KEY_COLOR_STANDARD)
            val range = int(MediaFormat.KEY_COLOR_RANGE)
            r += "COLOR_TRANSFER" to when (transfer) {
                MediaFormat.COLOR_TRANSFER_ST2084 -> "ST2084 (HDR10)"
                MediaFormat.COLOR_TRANSFER_HLG -> "HLG (HDR)"
                MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR"
                MediaFormat.COLOR_TRANSFER_LINEAR -> "линейный"
                null -> "не указан"
                else -> "код $transfer"
            }
            r += "COLOR_STANDARD" to when (standard) {
                MediaFormat.COLOR_STANDARD_BT709 -> "BT.709"
                MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC -> "BT.601"
                MediaFormat.COLOR_STANDARD_BT2020 -> "BT.2020"
                null -> "не указан"
                else -> "код $standard"
            }
            r += "COLOR_RANGE" to when (range) {
                MediaFormat.COLOR_RANGE_FULL -> "полный"
                MediaFormat.COLOR_RANGE_LIMITED -> "ограниченный"
                null -> "не указан"
                else -> "код $range"
            }
            // 10 бит (HEVC Main10) почти всегда означает HDR/HLG с телефонной камеры.
            val profile = int(MediaFormat.KEY_PROFILE)
            if (profile != null) r += "Профиль" to profile.toString()
            val hdr = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG ||
                    (mime == "video/hevc" && profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10) ||
                    standard == MediaFormat.COLOR_STANDARD_BT2020
            r += "isHdr" to hdr.toString()
        } catch (e: Throwable) {
            log("Diag", "Чтение формата видео", e)
            r += "Видео" to "ОШИБКА: ${e.message}"
        } finally {
            ex.release()
        }
        r
    }

    // ---------- Самопроверка ----------

    private val strongGrade = ColorGrade(exposure = 20f, contrast = 30f, saturation = 40f, temperature = 20f, vignette = 40f)

    suspend fun selfTest(context: Context, clip: Clip, onProgress: (String) -> Unit): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        // Чистый кусок 0.5 с без чужих эффектов, чтобы каждая проверка проверяла одно.
        val start = clip.startMs
        val end = minOf(start + 500, clip.sourceMs)
        fun piece(s: Long = start, e: Long = end) = Clip(uri = clip.uri, sourceMs = clip.sourceMs, startMs = s, endMs = e)
        val base = piece()

        class Case(val name: String, val clips: List<Clip>, val grade: ColorGrade = ColorGrade.NEUTRAL)

        val cases = mutableListOf(Case("Экспорт без эффектов", listOf(base)))
        for (t in FxType.entries) {
            val title = if (t == FxType.MOTION_BLUR) "${t.title} (+ оптический поток)" else t.title
            cases += Case(title, listOf(base.copy(effects = listOf(ClipEffect(type = t)))))
        }
        cases += Case("Цветокор (LUT + виньетка)", listOf(base), strongGrade)
        val mid = start + 300
        if (clip.sourceMs - start >= 600) {
            for (tt in listOf(TransitionType.GLITCH, TransitionType.DISSOLVE)) {
                cases += Case(
                    "Переход: ${tt.title}",
                    listOf(piece(start, mid).copy(transitionOut = Transition(tt, 300L)), piece(mid, mid + 300)),
                )
            }
        }

        val total = cases.size + 1
        cases.forEachIndexed { i, c ->
            onProgress("${i + 1}/$total: ${c.name}")
            out += c.name to runExport(context, c.clips, c.grade)
        }
        onProgress("$total/$total: Превью (плеер + шейдеры)")
        out += "Превью: вспышка + цветокор" to previewTest(context, base)
        return out
    }

    /** Один пробный экспорт. Возвращает «OK, 1.2 с» или «ОШИБКА: текст (1.2 с)». */
    private suspend fun runExport(context: Context, clips: List<Clip>, grade: ColorGrade): String {
        val t0 = System.currentTimeMillis()
        val marker = MediaMarker(context)
        fun secs() = "%.1f с".format((System.currentTimeMillis() - t0) / 1000.0)
        val exporter = Exporter(context)
        try {
            val result: Exporter.State? = withContext(Dispatchers.Main) {
                withTimeoutOrNull(TEST_TIMEOUT_MS) {
                    suspendCancellableCoroutine<Exporter.State> { cont ->
                        cont.invokeOnCancellation { exporter.cancel() }
                        try {
                            exporter.start(clips, null, 1f, false, grade = grade) { s ->
                                if ((s is Exporter.State.Done || s is Exporter.State.Failed) && cont.isActive) cont.resume(s)
                            }
                        } catch (e: Throwable) {
                            if (cont.isActive) cont.resume(Exporter.State.Failed("${e.javaClass.simpleName}: ${e.message}"))
                        }
                    }
                }
            }
            return when (result) {
                is Exporter.State.Done -> "OK, ${secs()}"
                is Exporter.State.Failed -> {
                    log("Экспорт", result.message)
                    "ОШИБКА: ${result.message} (${secs()})"
                }
                else -> {
                    withContext(Dispatchers.Main) { exporter.cancel() }
                    log("Экспорт", "Таймаут 60 с")
                    "ОШИБКА: не уложился в 60 с (завис)"
                }
            }
        } finally {
            marker.deleteNew()
        }
    }

    /** Следит за галереей: удаляет файлы VibeCut_*.mp4, появившиеся после создания метки (Exporter всегда их сохраняет). */
    private class MediaMarker(private val context: Context) {
        private val startedAt = System.currentTimeMillis()
        private val maxId: Long = if (Build.VERSION.SDK_INT >= 29) queryMaxId() else 0L

        private fun queryMaxId(): Long = try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
                "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?", arrayOf("VibeCut_%"),
                "${MediaStore.Video.Media._ID} DESC",
            )?.use { if (it.moveToFirst()) it.getLong(0) else 0L } ?: 0L
        } catch (_: Throwable) {
            0L
        }

        fun deleteNew() {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val ids = mutableListOf<Long>()
                    context.contentResolver.query(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Video.Media._ID),
                        "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ? AND ${MediaStore.Video.Media._ID} > ?",
                        arrayOf("VibeCut_%", maxId.toString()), null,
                    )?.use { while (it.moveToNext()) ids += it.getLong(0) }
                    for (id in ids) {
                        context.contentResolver.delete(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id), null, null)
                    }
                } else {
                    val dir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES) ?: context.filesDir
                    dir.listFiles { f: File -> f.name.startsWith("VibeCut_") && f.lastModified() >= startedAt - 1000 }?.forEach { it.delete() }
                }
            } catch (e: Throwable) {
                log("Diag", "Не удалось удалить пробный файл", e)
            }
        }
    }

    /** Превью: ExoPlayer с шейдерами рисует в ImageReader ~1 с; смотрим ошибку плеера и приход кадров. */
    private suspend fun previewTest(context: Context, clip: Clip): String {
        val live = withContext(Dispatchers.Default) { liveGradeOf(strongGrade, 1L) }
        return withContext(Dispatchers.Main) {
            var player: ExoPlayer? = null
            var reader: ImageReader? = null
            try {
                val frames = AtomicInteger(0)
                reader = ImageReader.newInstance(640, 360, PixelFormat.RGBA_8888, 3).also { rd ->
                    rd.setOnImageAvailableListener({ r -> frames.incrementAndGet(); r.acquireLatestImage()?.close() }, Handler(Looper.getMainLooper()))
                }
                var error: PlaybackException? = null
                var first = false
                val effects = listOf<Effect>(
                    FxGlEffect(FxType.FLASH) { FxFrame(mapOf("amount" to 50f)) },
                    LiveGradeEffect { live },
                )
                val p = ExoPlayer.Builder(context).build()
                player = p
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(e: PlaybackException) { error = e }
                    override fun onRenderedFirstFrame() { first = true }
                })
                p.setVideoEffects(effects)
                p.setVideoSurface(reader.surface)
                p.setMediaItem(clip.toMediaItem())
                p.prepare()
                p.playWhenReady = true
                // Ждём первый кадр или ошибку (до 8 с), потом ещё секунду считаем кадры.
                var waited = 0
                while (!first && error == null && waited < 8000) { delay(100); waited += 100 }
                delay(1000)
                val e = error
                if (e != null) {
                    val msg = "${e.errorCodeName}: ${e.cause?.message ?: e.message}"
                    log("Превью", msg, e)
                    "ОШИБКА: $msg"
                } else if (!first) {
                    log("Превью", "Первый кадр не пришёл за 8 с")
                    "ОШИБКА: первый кадр не пришёл за 8 с"
                } else if (frames.get() == 0) {
                    "ОШИБКА: плеер сообщил о кадре, но на поверхность кадры не дошли"
                } else {
                    "OK, кадров на поверхность: ${frames.get()}"
                }
            } catch (t: Throwable) {
                log("Превью", "Исключение при проверке", t)
                "ОШИБКА: ${t.javaClass.simpleName}: ${t.message}"
            } finally {
                try { player?.release() } catch (_: Throwable) {}
                try { reader?.close() } catch (_: Throwable) {}
            }
        }
    }
}
