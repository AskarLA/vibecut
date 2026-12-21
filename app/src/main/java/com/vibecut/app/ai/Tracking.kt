package com.vibecut.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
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
import kotlinx.coroutines.withContext
import java.io.File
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
data class TrackPoint(
    val srcMs: Long, val cx: Float, val cy: Float, val size: Float, val conf: Float,
    /** С этой точки начинается новый план исходника (склейка): камера переходит сразу, а не плывёт. */
    val cut: Boolean = false,
)

object Tracking {
    private const val FACE_MODEL = "mediapipe/blaze_face_short_range.tflite"
    private const val POSE_MODEL = "mediapipe/pose_landmarker_lite.task"
    /** Шаг трека — кадр 30 к/с: склейка исходника находится с точностью до кадра (при 100 мс камера
     *  переключалась на 2–3 кадра позже и на долю секунды показывала пустое место — микрофон, стену). */
    private const val STEP_MS = 33L
    /** Нейросети лица и позы — на каждом 3-м кадре (~100 мс) и на каждой склейке; между ними — интерполяция. */
    private const val DETECT_EVERY = 3
    /** Склейка ставится на полкадра раньше времени запроса: кадр нового плана может прийти чуть раньше. */
    private const val CUT_LEAD_MS = 16L
    private const val MAX_SIDE = 480
    private const val REFRAME_STEP_MS = 500L
    private const val FOLLOW_STEP_MS = 100L
    // 2: выбор «того же» лица, голова по позе вместо бёдер, склейки исходника.
    // 3: шаг в кадр (склейки точно), мелкие лица на общих планах (поиск по частям кадра).
    private const val CACHE_VERSION = 3
    /** Средняя разница миниатюр соседних кадров, выше которой считаем, что в исходнике склейка. */
    private const val CUT_DIFF = 0.16f
    /** Мёртвая зона камеры (доли ширины кадра): внутри неё лицо может двигаться, камера стоит. */
    private const val DEAD_ZONE = 0.06f
    /** Доля оставшегося расстояния, которую камера проходит за 100 мс, — плавно, без рывков. */
    private const val FOLLOW = 0.3f

    private fun key(clip: Clip) = "$CACHE_VERSION|${clip.uri}|${clip.startMs}|${clip.endMs}".hashCode().toUInt().toString(16)

    private fun file(context: Context, clip: Clip) = File(context.cacheDir, "analysis/track/${key(clip)}.txt")

    fun isReady(context: Context, clip: Clip): Boolean = file(context, clip).let { it.isFile && it.length() > 0 }

    private val mem = java.util.concurrent.ConcurrentHashMap<String, List<TrackPoint>>()

    /** Трек из кэша в памяти (файл читается один раз) — для шейдеров, которые спрашивают каждый кадр. */
    fun trackFor(context: Context, clip: Clip): List<TrackPoint>? {
        val k = key(clip)
        mem[k]?.let { return it }
        return cached(context, clip)?.also { mem[k] = it }
    }

    /** Центр и размер лица в момент srcMs (абсолютное время файла); null — трека нет. */
    fun faceAt(context: Context, clip: Clip, srcMs: Long): TrackPoint? = trackFor(context, clip)?.takeIf { it.isNotEmpty() }?.let { pointAt(it, srcMs) }

    /** Готовый трек в кэш (тесты: на эмуляторе нейросеть лица не запускается). */
    @androidx.annotation.VisibleForTesting
    fun writeTrack(context: Context, clip: Clip, points: List<TrackPoint>) {
        val f = file(context, clip)
        f.parentFile?.mkdirs()
        f.writeText(points.joinToString("\n") { "${it.srcMs} ${it.cx} ${it.cy} ${it.size} ${it.conf} ${if (it.cut) 1 else 0}" })
        mem.remove(key(clip))
    }

    fun cached(context: Context, clip: Clip): List<TrackPoint>? {
        val f = file(context, clip)
        if (!f.isFile) return null
        return runCatching {
            f.readLines().filter { it.isNotBlank() }.map {
                val p = it.split(' ')
                TrackPoint(p[0].toLong(), p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p.getOrNull(5) == "1")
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
                val cuts = BooleanArray(count)
                val times = LongArray(count) { i -> (clip.startMs + i * STEP_MS).coerceAtMost(clip.endMs - 1).coerceAtLeast(0L) }
                var prev: TrackPoint? = null
                var prevThumb: FloatArray? = null
                // Кадры одним проходом декодера (VideoFrames) — во много раз быстрее, чем по одному с перемоткой.
                VideoFrames.read(context, clip.uri, times, w, h) { i, frame ->
                    if (frame != null) {
                        val thumb = grayThumb(frame)
                        val cut = prevThumb?.let { thumbDiff(it, thumb) > CUT_DIFF } ?: false
                        prevThumb = thumb
                        cuts[i] = cut
                        val srcMs = clip.startMs + i * STEP_MS
                        // На новом плане «того же» человека нет — берём самое крупное лицо заново.
                        if (cut || i % DETECT_EVERY == 0) {
                            val pick = chooseFace(faces(fd, frame, srcMs), if (cut) null else prev) ?: poseHead(pl, frame, srcMs)
                            if (pick != null) { raw[i] = pick; prev = pick }
                            if (cut && pick == null) prev = null
                        }
                    }
                    onProgress((i + 1f) / count * 0.95f)
                }
                val result = smooth(fill(raw, cuts, clip.startMs))
                val out = file(context, clip)
                out.parentFile?.mkdirs()
                val tmp = File(out.path + ".part")
                tmp.writeText(result.joinToString("\n") { "${it.srcMs} ${it.cx} ${it.cy} ${it.size} ${it.conf} ${if (it.cut) 1 else 0}" })
                if (!tmp.renameTo(out)) { out.delete(); tmp.renameTo(out) }
                onProgress(1f)
                result
            } finally {
                runCatching { face?.close() }
                runCatching { pose?.close() }
                runCatching { r.release() }
            }
        }


    /** Все лица кадра (центр, высота рамки, уверенность). */
    private fun faces(face: FaceDetector, frame: Bitmap, srcMs: Long): List<TrackPoint> {
        // img.close() не вызываем: в MediaPipe он делает frame.recycle(), а кадр чужой (VideoFrames переиспользует его).
        // Убитый кадр потом уходил в позу/следующий кадр — падение в нативном коде (SIGSEGV).
        val fw = frame.width.toFloat()
        val fh = frame.height.toFloat()
        fun detectIn(bmp: Bitmap, ox: Int): List<TrackPoint> = face.detect(BitmapImageBuilder(bmp).build()).detections().map { d ->
            val b = d.boundingBox()
            TrackPoint(
                srcMs, ((ox + b.centerX()) / fw).coerceIn(0f, 1f), (b.centerY() / fh).coerceIn(0f, 1f),
                (b.height() / fh).coerceIn(0.02f, 1f), d.categories().firstOrNull()?.score() ?: 0.5f,
            )
        }
        val whole = detectIn(frame, 0)
        if (whole.isNotEmpty() || frame.width < frame.height * 1.2f) return whole
        // Общий план: нейросеть смотрит на кадр 128×128, и мелкое лицо в широком кадре ей не видно —
        // камера вставала по центру, на микрофоны. Ищем ещё в трёх квадратах (слева, по центру, справа).
        val side = frame.height
        val found = ArrayList<TrackPoint>()
        for (ox in intArrayOf(0, (frame.width - side) / 2, frame.width - side)) {
            val tile = Bitmap.createBitmap(frame, ox, 0, side, side)
            try {
                for (p in detectIn(tile, ox)) if (found.none { abs(it.cx - p.cx) < 0.05f && abs(it.cy - p.cy) < 0.08f }) found.add(p)
            } finally {
                if (tile !== frame) tile.recycle()
            }
        }
        return found
    }

    /**
     * Кого вести: того же человека, что и раньше (ближайшее лицо в пределах четверти кадра), — иначе камера
     * прыгала бы между собеседниками на каждом кадре. Нового (или после склейки) — самое крупное и уверенное.
     */
    private fun chooseFace(faces: List<TrackPoint>, prev: TrackPoint?): TrackPoint? {
        if (faces.isEmpty()) return null
        if (prev != null) {
            val near = faces.minByOrNull { abs(it.cx - prev.cx) + abs(it.cy - prev.cy) * 0.5f }!!
            if (abs(near.cx - prev.cx) < 0.25f && abs(near.cy - prev.cy) < 0.3f) return near
        }
        return faces.maxByOrNull { it.size * it.size * it.conf }
    }

    /**
     * Лица не видно (повернулся, закрыл рукой) — голова по позе: нос, глаза и уши.
     * Раньше брался центр торса — и камера уезжала на бёдра и ноги.
     */
    private fun poseHead(pose: PoseLandmarker, frame: Bitmap, srcMs: Long): TrackPoint? {
        // Без img.close(): он делает frame.recycle() (см. faces).
        val img = BitmapImageBuilder(frame).build()
        val lm = pose.detect(img).landmarks().firstOrNull() ?: return null
        if (lm.size <= 12) return null
        val head = intArrayOf(0, 2, 5, 7, 8).map { lm[it] }.filter { it.visibility().orElse(0f) > 0.5f }
        if (head.isEmpty()) return null
        val cx = head.map { it.x() }.average().toFloat()
        val cy = head.map { it.y() }.average().toFloat()
        val shoulders = abs(lm[11].x() - lm[12].x())
        return TrackPoint(srcMs, cx.coerceIn(0f, 1f), cy.coerceIn(0f, 1f), (shoulders * 0.6f).coerceIn(0.02f, 1f), 0.5f)
    }

    /** Яркость 24×24 — для поиска склеек в исходнике. */
    private fun grayThumb(frame: Bitmap): FloatArray {
        val t = Bitmap.createScaledBitmap(frame, 24, 24, true)
        val px = IntArray(24 * 24)
        t.getPixels(px, 0, 24, 0, 0, 24, 24)
        if (t !== frame) t.recycle()
        return FloatArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 0.3f + (c shr 8 and 255) * 0.59f + (c and 255) * 0.11f) / 255f }
    }

    private fun thumbDiff(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += abs(a[i] - b[i])
        return s / a.size
    }

    /**
     * Пропуски внутри одного плана: короткие (до 1 с) — линейно между соседями, длинные — держим последнее
     * положение (кадр не «уезжает»). Через склейку не интерполируем: у нового плана своё положение.
     * План совсем без людей — центр.
     */
    private fun fill(raw: Array<TrackPoint?>, cuts: BooleanArray, startMs: Long): List<TrackPoint> {
        val out = ArrayList<TrackPoint>(raw.size)
        var shotStart = 0
        for (i in 0..raw.size) {
            if (i == raw.size || (i > shotStart && cuts[i])) {
                val known = (shotStart until i).filter { raw[it] != null }
                for (k in shotStart until i) {
                    val cut = k == shotStart && cuts[k]
                    val t = startMs + k * STEP_MS - (if (cut) CUT_LEAD_MS else 0L)
                    val r = raw[k]
                    if (r != null) { out.add(r.copy(srcMs = t, cut = cut)); continue }
                    if (known.isEmpty()) { out.add(TrackPoint(t, 0.5f, 0.5f, 0.3f, 0f, cut)); continue }
                    val prev = known.lastOrNull { it < k }
                    val next = known.firstOrNull { it > k }
                    val a = prev?.let { raw[it] }
                    val b = next?.let { raw[it] }
                    val p = if (a != null && b != null && (next!! - prev!!) * STEP_MS <= 1000L) {
                        val f = (k - prev).toFloat() / (next - prev)
                        TrackPoint(t, lerp(a.cx, b.cx, f), lerp(a.cy, b.cy, f), lerp(a.size, b.size, f), 0f)
                    } else (a ?: b)!!.copy(srcMs = t, conf = 0f)
                    out.add(p.copy(cut = cut))
                }
                shotStart = i
            }
        }
        return out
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
        var fx = OneEuro(1.0f, 4f, dt)
        var fy = OneEuro(1.0f, 4f, dt)
        var fs = OneEuro(0.6f, 1f, dt)
        return pts.map {
            // Новый план — фильтр с нуля, иначе положение «тянулось» бы от прошлого человека.
            if (it.cut) { fx = OneEuro(1.0f, 4f, dt); fy = OneEuro(1.0f, 4f, dt); fs = OneEuro(0.6f, 1f, dt) }
            it.copy(cx = fx.filter(it.cx), cy = fy.filter(it.cy), size = fs.filter(it.size))
        }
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

    /** Лицо в момент [srcMs] — для рамки трекера в превью. */
    fun faceAt(track: List<TrackPoint>, srcMs: Long): TrackPoint = sampleAt(track, srcMs)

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
     * [zoom] > 1 — приближение к человеку: так камере есть куда ехать и в вертикальном видео,
     * которое уже совпадает с кадром (без приближения там двигать нечего).
     */
    fun autoReframe(
        clip: Clip, track: List<TrackPoint>, videoAspect: Float, frameAspect: Float = FRAME_ASPECT, zoom: Float = 1f,
    ): List<Keyframe> {
        if (track.isEmpty() || videoAspect <= 0f) return emptyList()
        // Вписывание видео в кадр проекта (а не только в 9:16). Масштаб постоянный — без зумов.
        val wF = if (videoAspect >= frameAspect) 1f else videoAspect / frameAspect
        val hF = if (videoAspect >= frameAspect) frameAspect / videoAspect else 1f
        val scale = zoom.coerceAtLeast(1f) / min(wF, hF)
        val maxX = ((scale * wF - 1f) / 2f).coerceAtLeast(0f)
        val maxY = ((scale * hF - 1f) / 2f).coerceAtLeast(0f)
        val len = clip.lengthMs
        fun target(src: Long): Pair<Float, Float> {
            // Среднее за ±200 мс внутри того же плана: мелкое дрожание детектора не двигает камеру.
            val near = longArrayOf(-200, -100, 0, 100, 200).map { src + it }.filter { s2 ->
                val lo = min(s2, src); val hi = max(s2, src)
                track.none { it.cut && it.srcMs > lo && it.srcMs <= hi }
            }.map { pointAt(track, it) }
            val p = TrackPoint(src, near.map { it.cx }.average().toFloat(), near.map { it.cy }.average().toFloat(), 0f, 0f)
            // Лицо — чуть выше центра (на уровне верхней трети), как ставит оператор.
            val x = (-scale * (p.cx - 0.5f) * wF).coerceIn(-maxX, maxX)
            val y = (-scale * (p.cy - 0.42f) * hF).coerceIn(-maxY, maxY)
            return x to y
        }
        val keys = ArrayList<Keyframe>()
        var camX = 0f
        var camY = 0f
        var lastSrc = Long.MIN_VALUE
        var t = 0L
        while (true) {
            val src = clip.startMs + clip.srcOffsetAt(t.coerceIn(0L, len))
            val (tx, ty) = target(src)
            val cutPt = if (lastSrc == Long.MIN_VALUE) null else track.firstOrNull { it.cut && it.srcMs > lastSrc && it.srcMs <= src }
            if (keys.isEmpty()) {
                camX = tx; camY = ty
                keys.add(Keyframe(t, Transform(camX, camY, scale, 0f), Easing.LINEAR))
            } else if (cutPt != null) {
                // Склейка в исходнике: камера встаёт на новый план ровно в кадр склейки (ступенька из двух ключей).
                // Раньше переключались на шаге 100 мс — и до 3 кадров нового плана показывали старое место.
                val co = clip.outOffsetAt(cutPt.srcMs - clip.startMs).coerceIn(1L, len)
                if (co - 1 > keys.last().timeMs) keys.add(Keyframe(co - 1, Transform(camX, camY, scale, 0f), Easing.LINEAR))
                val (nx, ny) = target(cutPt.srcMs)
                camX = nx; camY = ny
                if (co > keys.last().timeMs) keys.add(Keyframe(co, Transform(camX, camY, scale, 0f), Easing.LINEAR))
            } else {
                // Мёртвая зона: пока лицо рядом с центром, камера стоит; вышло — плавно догоняет.
                fun follow(cam: Float, target: Float): Float {
                    val err = target - cam
                    if (abs(err) <= DEAD_ZONE) return cam
                    return cam + (err - kotlin.math.sign(err) * DEAD_ZONE) * FOLLOW
                }
                val nx = follow(camX, tx)
                val ny = follow(camY, ty)
                if (abs(nx - camX) > 0.002f || abs(ny - camY) > 0.002f || t >= len) {
                    camX = nx; camY = ny
                    keys.add(Keyframe(t, Transform(camX, camY, scale, 0f), Easing.LINEAR))
                }
            }
            lastSrc = src
            if (t >= len) break
            t = (t + FOLLOW_STEP_MS).coerceAtMost(len)
        }
        if (keys.last().timeMs != len) keys.add(Keyframe(len, Transform(camX, camY, scale, 0f), Easing.LINEAR))
        return keys
    }

    /** Точка трека в момент srcMs без смешивания через склейку: у каждого плана своё положение. */
    private fun pointAt(track: List<TrackPoint>, srcMs: Long): TrackPoint {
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
        if (b.cut) return a
        val f = ((srcMs - a.srcMs).toFloat() / (b.srcMs - a.srcMs).coerceAtLeast(1L)).coerceIn(0f, 1f)
        return TrackPoint(srcMs, lerp(a.cx, b.cx, f), lerp(a.cy, b.cy, f), lerp(a.size, b.size, f), lerp(a.conf, b.conf, f))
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
        offsetY: Float, videoAspect: Float,
        anchorV: Float = -0.5f, base: Transform = Transform(scale = 1f),
        clipTransformAt: (Long) -> Transform,
    ): List<Keyframe> {
        if (track.isEmpty() || videoAspect <= 0f || layerEndMs <= layerStartMs) return emptyList()
        val span = layerEndMs - layerStartMs
        val times = generateSequence(0L) { it + FOLLOW_STEP_MS }.takeWhile { it < span }.toMutableList()
        times.add(span)
        return times.map { rel ->
            val out = (layerStartMs + rel - clipStartProjectMs).coerceIn(0L, clip.lengthMs)
            val p = sampleAt(track, clip.startMs + clip.srcOffsetAt(out))
            // anchorV = −0.5 — макушка (верх рамки лица, для текста), 0 — центр лица (для слоёв-стикеров).
            val (fx, fy) = toFrame(p.cx, p.cy + p.size * anchorV, videoAspect, clipTransformAt(out))
            Keyframe(rel, base.copy(x = fx, y = fy + offsetY), Easing.LINEAR)
        }
    }
}
