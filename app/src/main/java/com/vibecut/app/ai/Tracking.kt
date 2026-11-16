package com.vibecut.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facedetector.FaceDetector
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Transform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Положение главного человека в кадре исходника: центр и размер в долях кадра исходника (0..1, y вниз), уверенность.
 * srcMs — АБСОЛЮТНОЕ время в файле исходника (не от начала куска клипа).
 */
data class TrackPoint(val srcMs: Long, val cx: Float, val cy: Float, val size: Float, val conf: Float)

object Tracking {
    private const val FACE_MODEL = "mediapipe/blaze_face_short_range.tflite"
    private const val POSE_MODEL = "mediapipe/pose_landmarker_lite.task"
    private const val STEP_MS = 100L
    private const val MAX_SIDE = 480
    private const val REFRAME_STEP_MS = 500L
    private const val FOLLOW_STEP_MS = 100L
    private const val CACHE_VERSION = 1

    private fun key(clip: Clip) = "$CACHE_VERSION|${clip.uri}|${clip.startMs}|${clip.endMs}".hashCode().toUInt().toString(16)

    private fun file(context: Context, clip: Clip) = File(context.cacheDir, "analysis/track/${key(clip)}.txt")

    fun isReady(context: Context, clip: Clip): Boolean = file(context, clip).let { it.isFile && it.length() > 0 }

    fun cached(context: Context, clip: Clip): List<TrackPoint>? {
        val f = file(context, clip)
        if (!f.isFile) return null
        return runCatching {
            f.readLines().filter { it.isNotBlank() }.map {
                val p = it.split(' ')
                TrackPoint(p[0].toLong(), p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat())
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /**
     * Анализ с шагом ~100 мс: лицо (если нет — центр тела по позе), пропуски заполняются, затем сглаживание one-euro.
     * Поза запускается только в кадрах без лица — так быстрее. Кэш: cacheDir/analysis/track/<ключ>.
     */
    suspend fun analyze(context: Context, clip: Clip, onProgress: (Float) -> Unit): List<TrackPoint> =
        withContext(Dispatchers.IO) {
            cached(context, clip)?.let { onProgress(1f); return@withContext it }
            val r = MediaMetadataRetriever()
            var face: FaceDetector? = null
            var pose: PoseLandmarker? = null
            try {
                r.setDataSource(context, clip.uri)
                var vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                var vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                // Кадры из ретривера уже повёрнуты, а размеры в метаданных — нет.
                if (rot == 90 || rot == 270) { val t = vw; vw = vh; vh = t }
                require(vw > 0 && vh > 0) { "нет размера видео" }
                val sc = MAX_SIDE.toFloat() / max(vw, vh)
                val w = (vw * sc).toInt().coerceAtLeast(2)
                val h = (vh * sc).toInt().coerceAtLeast(2)

                val fd = FaceDetector.createFromOptions(
                    context,
                    FaceDetector.FaceDetectorOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetPath(FACE_MODEL).build())
                        .setRunningMode(RunningMode.IMAGE)
                        .setMinDetectionConfidence(0.4f)
                        .build()
                )
                face = fd
                val pl = PoseLandmarker.createFromOptions(
                    context,
                    PoseLandmarker.PoseLandmarkerOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetPath(POSE_MODEL).build())
                        .setRunningMode(RunningMode.IMAGE)
                        .setNumPoses(1)
                        .build()
                )
                pose = pl

                val count = ((clip.endMs - clip.startMs + STEP_MS - 1) / STEP_MS).toInt().coerceAtLeast(1)
                val raw = arrayOfNulls<TrackPoint>(count)
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    val srcMs = clip.startMs + i * STEP_MS
                    val tMs = srcMs.coerceAtMost(clip.endMs - 1).coerceAtLeast(0L)
                    val frame = frameAt(r, tMs * 1000L, w, h)
                    if (frame != null) {
                        raw[i] = detect(fd, pl, frame, srcMs)
                        frame.recycle()
                    }
                    onProgress((i + 1f) / count * 0.95f)
                }
                val result = smooth(fill(raw, clip.startMs))
                val out = file(context, clip)
                out.parentFile?.mkdirs()
                val tmp = File(out.path + ".part")
                tmp.writeText(result.joinToString("\n") { "${it.srcMs} ${it.cx} ${it.cy} ${it.size} ${it.conf}" })
                if (!tmp.renameTo(out)) { out.delete(); tmp.renameTo(out) }
                onProgress(1f)
                result
            } finally {
                runCatching { face?.close() }
                runCatching { pose?.close() }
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

    /** Лицо (самое крупное), иначе тело по позе; null — никого не нашли. */
    private fun detect(face: FaceDetector, pose: PoseLandmarker, frame: Bitmap, srcMs: Long): TrackPoint? {
        val img = BitmapImageBuilder(frame).build()
        try {
            val fw = frame.width.toFloat()
            val fh = frame.height.toFloat()
            val best = face.detect(img).detections()
                .maxByOrNull { it.boundingBox().width() * it.boundingBox().height() * (it.categories().firstOrNull()?.score() ?: 0.5f) }
            if (best != null) {
                val b = best.boundingBox() // в пикселях кадра
                return TrackPoint(
                    srcMs, (b.centerX() / fw).coerceIn(0f, 1f), (b.centerY() / fh).coerceIn(0f, 1f),
                    (b.height() / fh).coerceIn(0.02f, 1f), best.categories().firstOrNull()?.score() ?: 0.5f
                )
            }
            val lm = pose.detect(img).landmarks().firstOrNull() ?: return null
            // Плечи (11, 12) и бёдра (23, 24): центр торса; размер «головы» ~ 0.8 ширины плеч.
            if (lm.size <= 24) return null
            val pts = intArrayOf(11, 12, 23, 24).map { lm[it] }
            val cx = pts.map { it.x() }.average().toFloat()
            val cy = pts.map { it.y() }.average().toFloat()
            val shoulders = abs(lm[11].x() - lm[12].x())
            val vis = pts.map { it.visibility().orElse(0.5f) }.average().toFloat()
            return TrackPoint(srcMs, cx.coerceIn(0f, 1f), cy.coerceIn(0f, 1f), (shoulders * 0.8f).coerceIn(0.02f, 1f), vis * 0.7f)
        } finally {
            img.close()
        }
    }

    /** Пропуски — линейно между соседями, по краям — ближайшее значение; если людей нет совсем — центр с conf 0. */
    private fun fill(raw: Array<TrackPoint?>, startMs: Long): List<TrackPoint> {
        val known = raw.indices.filter { raw[it] != null }
        return List(raw.size) { i ->
            raw[i]?.let { return@List it }
            val t = startMs + i * STEP_MS
            if (known.isEmpty()) return@List TrackPoint(t, 0.5f, 0.5f, 0.3f, 0f)
            val prev = known.lastOrNull { it < i }
            val next = known.firstOrNull { it > i }
            val a = prev?.let { raw[it] }
            val b = next?.let { raw[it] }
            if (a != null && b != null) {
                val f = (i - prev).toFloat() / (next - prev)
                TrackPoint(t, lerp(a.cx, b.cx, f), lerp(a.cy, b.cy, f), lerp(a.size, b.size, f), 0f)
            } else {
                (a ?: b)!!.copy(srcMs = t, conf = 0f)
            }
        }
    }

    private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f

    /** Фильтр one-euro: на медленном движении гасит дрожь, на быстром почти не отстаёт. */
    private class OneEuro(val minCutoff: Float, val beta: Float, val dt: Float) {
        private var x = 0f
        private var dx = 0f
        private var init = false
        private fun alpha(cutoff: Float): Float {
            val tau = 1f / (2f * PI.toFloat() * cutoff)
            return 1f / (1f + tau / dt)
        }
        fun filter(v: Float): Float {
            if (!init) { init = true; x = v; return v }
            val d = (v - x) / dt
            dx += alpha(1f) * (d - dx)
            val cutoff = minCutoff + beta * abs(dx)
            x += alpha(cutoff) * (v - x)
            return x
        }
    }

    private fun smooth(pts: List<TrackPoint>): List<TrackPoint> {
        val dt = STEP_MS / 1000f
        val fx = OneEuro(1.0f, 4f, dt)
        val fy = OneEuro(1.0f, 4f, dt)
        val fs = OneEuro(0.6f, 1f, dt)
        return pts.map { it.copy(cx = fx.filter(it.cx), cy = fy.filter(it.cy), size = fs.filter(it.size)) }
    }

    // ---------- Геометрия кадра 9:16 ----------

    private const val FRAME_ASPECT = 9f / 16f

    /** Ширина видео в долях ширины кадра 9:16 при вписывании (масштаб 1). */
    private fun fitW(videoAspect: Float) = if (videoAspect >= FRAME_ASPECT) 1f else videoAspect / FRAME_ASPECT

    /** Высота видео в долях высоты кадра 9:16 при вписывании (масштаб 1). */
    private fun fitH(videoAspect: Float) = if (videoAspect >= FRAME_ASPECT) FRAME_ASPECT / videoAspect else 1f

    /** Масштаб, при котором видео закрывает весь кадр 9:16 без полей (16:9 → 3.16). */
    fun fillScale(videoAspect: Float): Float = 1f / min(fitW(videoAspect), fitH(videoAspect))

    /** Точка исходника (u, v в 0..1) → положение в кадре 9:16 (доли кадра от центра, y вниз) при трансформе клипа [t]. */
    private fun toFrame(u: Float, v: Float, videoAspect: Float, t: Transform): Pair<Float, Float> {
        // Вектор от центра видео в «пиксельных» единицах (9×16), чтобы поворот не искажал пропорции.
        val px = (u - 0.5f) * fitW(videoAspect) * t.scale * 9f
        val py = (v - 0.5f) * fitH(videoAspect) * t.scale * 16f
        val a = t.rotation * PI / 180.0
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        val rx = px * c - py * s
        val ry = px * s + py * c
        return (t.x + rx / 9f) to (t.y + ry / 16f)
    }

    /** Точка трека в момент [srcMs] (абсолютное время файла): линейная интерполяция, за краями — крайние значения. */
    private fun sampleAt(track: List<TrackPoint>, srcMs: Long): TrackPoint {
        if (track.size == 1 || srcMs <= track.first().srcMs) return track.first()
        if (srcMs >= track.last().srcMs) return track.last()
        var lo = 0
        var hi = track.lastIndex
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (track[mid].srcMs <= srcMs) lo = mid else hi = mid
        }
        val a = track[lo]
        val b = track[hi]
        val f = ((srcMs - a.srcMs).toFloat() / (b.srcMs - a.srcMs).coerceAtLeast(1L)).coerceIn(0f, 1f)
        return TrackPoint(srcMs, lerp(a.cx, b.cx, f), lerp(a.cy, b.cy, f), lerp(a.size, b.size, f), lerp(a.conf, b.conf, f))
    }

    /**
     * Автокадрирование в 9:16: ключи каждые ~500 мс, плавность EASE_IN_OUT.
     *
     * Видео вписано в кадр: ширина wF, высота hF (в долях кадра), для 16:9 wF = 1, hF = 0.316.
     * scale = 1 / min(wF, hF) — кадр заполнен без полей (16:9 → 3.16).
     * Точка (u, v) исходника попадает в X = x + scale·(u − 0.5)·wF, Y = y + scale·(v − 0.5)·hF.
     * Чтобы человек был в центре (X = 0): x = −scale·(u − 0.5)·wF, y аналогично.
     * Чтобы не было чёрных краёв: |x| ≤ (scale·wF − 1)/2, |y| ≤ (scale·hF − 1)/2.
     * Положение — среднее по окну трека ±250 мс: камера движется спокойнее, чем сам человек.
     */
    fun autoReframe(clip: Clip, track: List<TrackPoint>, videoAspect: Float): List<Keyframe> {
        if (track.isEmpty() || videoAspect <= 0f) return emptyList()
        val scale = fillScale(videoAspect)
        val wF = fitW(videoAspect)
        val hF = fitH(videoAspect)
        val maxX = ((scale * wF - 1f) / 2f).coerceAtLeast(0f)
        val maxY = ((scale * hF - 1f) / 2f).coerceAtLeast(0f)
        val len = clip.lengthMs
        val times = generateSequence(0L) { it + REFRAME_STEP_MS }.takeWhile { it < len }.toMutableList()
        times.add(len)
        val offs = longArrayOf(-250, -125, 0, 125, 250)
        return times.map { t ->
            var sx = 0f
            var sy = 0f
            for (d in offs) {
                val src = clip.startMs + clip.srcOffsetAt((t + d).coerceIn(0L, len))
                val p = sampleAt(track, src)
                sx += p.cx
                sy += p.cy
            }
            val u = sx / offs.size
            val v = sy / offs.size
            val x = (-scale * (u - 0.5f) * wF).coerceIn(-maxX, maxX)
            val y = (-scale * (v - 0.5f) * hF).coerceIn(-maxY, maxY)
            Keyframe(t, Transform(x, y, scale, 0f), Easing.EASE_IN_OUT)
        }
    }

    /**
     * «Следовать за лицом»: ключи (шаг 100 мс, линейно) для слоя. Время ключа — от начала слоя (layerStartMs).
     * Transform.x/y — АБСОЛЮТНОЕ положение точки над макушкой человека в кадре 9:16 (доли кадра от центра)
     * плюс offsetY (отрицательное — выше головы). Если слой применяет ключи как добавку к своим x/y,
     * базовые x/y слоя должны быть 0. [clipTransformAt] получает смещение от начала клипа в готовом видео
     * и возвращает собственный трансформ клипа (ключи + тряска, как в превью).
     */
    fun followKeyframes(
        clip: Clip, clipStartProjectMs: Long, track: List<TrackPoint>, layerStartMs: Long, layerEndMs: Long,
        offsetY: Float, videoAspect: Float, clipTransformAt: (Long) -> Transform,
    ): List<Keyframe> {
        if (track.isEmpty() || videoAspect <= 0f || layerEndMs <= layerStartMs) return emptyList()
        val span = layerEndMs - layerStartMs
        val times = generateSequence(0L) { it + FOLLOW_STEP_MS }.takeWhile { it < span }.toMutableList()
        times.add(span)
        return times.map { rel ->
            val out = (layerStartMs + rel - clipStartProjectMs).coerceIn(0L, clip.lengthMs)
            val p = sampleAt(track, clip.startMs + clip.srcOffsetAt(out))
            // Макушка — верх рамки лица.
            val (fx, fy) = toFrame(p.cx, p.cy - p.size / 2f, videoAspect, clipTransformAt(out))
            Keyframe(rel, Transform(fx, fy + offsetY, 1f, 0f), Easing.LINEAR)
        }
    }
}
