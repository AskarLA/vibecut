package com.vibecut.app.ai

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.vibecut.app.audio.BeatAnalyzer
import com.vibecut.app.model.Clip
import com.vibecut.app.model.FxType
import com.vibecut.app.model.RefEvent
import com.vibecut.app.model.RefShot
import com.vibecut.app.model.RefSlot
import com.vibecut.app.model.RefTemplate
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import com.vibecut.app.util.Diagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * «Повторить эдит», анализ: чужой ролик → шаблон по номерам кадров. Без нейросетей-генераторов —
 * только измерения и правила: склейки и переходы, вспышки и затемнения, движение камеры в шотах
 * (ключи VibeCut с кривыми и тряска), биты музыки, крупность по лицу. Долгая работа: прогресс и отмена.
 */
object EditAnalyzer {
    /** Последние измерения (для тестов и диагностики): оценка склейки, тот же кадр без движения, гистограммы, доля согласных блоков. */
    @androidx.annotation.VisibleForTesting @Volatile var debug: Array<FloatArray>? = null
    /** Время этапов последнего анализа, мс: чтение кадров, движение, всего. */
    @Volatile var debugTimes: LongArray? = null

    /** Длинная сторона кадра анализа. */
    private const val SIDE = 160
    /** Дольше — анализируем только начало. */
    private const val MAX_MS = 180_000L

    /** Время каждого кадра видео (мс файла) по дорожке — точнее, чем делить длительность на частоту. */
    fun frameTimes(context: Context, uri: Uri): LongArray {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: error("в файле нет видео")
            ex.selectTrack(track)
            val out = ArrayList<Long>()
            while (true) {
                val t = ex.sampleTime
                if (t < 0) break
                out += t / 1000
                ex.advance()
            }
            return out.distinct().sorted().filter { it - (out.minOrNull() ?: 0L) <= MAX_MS }.toLongArray()
        } finally {
            ex.release()
        }
    }

    suspend fun analyze(context: Context, uri: Uri, name: String, onProgress: (String, Float) -> Unit): RefTemplate =
        withContext(Dispatchers.Default) {
            val t0 = System.currentTimeMillis()
            onProgress("Читаю кадры", 0f)
            val times = frameTimes(context, uri)
            require(times.size >= 3) { "слишком короткое видео" }
            val n = times.size
            val fps = (n - 1) * 1000f / (times.last() - times.first()).coerceAtLeast(1L)
            val frameMs = 1000f / fps
            val (vw, vh) = VideoFrames.uprightSize(context, uri)
            require(vw > 0 && vh > 0) { "нет размера видео" }
            val k = SIDE.toFloat() / max(vw, vh)
            val w = ((vw * k).toInt() / 2 * 2).coerceAtLeast(16)
            val h = ((vh * k).toInt() / 2 * 2).coerceAtLeast(16)

            // 1. Кадры и их признаки.
            val tRead0 = System.currentTimeMillis()
            val feats = ArrayList<FrameFeat>(n)
            VideoFrames.read(context, uri, times, w, h) { i, bmp ->
                val f = bmp?.let { EditMath.features(it) } ?: feats.lastOrNull()
                if (f != null) feats += f
                if (i % 10 == 0) onProgress("Читаю кадры", 0.55f * (i + 1) / n)
            }
            require(feats.size >= 3) { "кадры не прочитались" }
            val tRead = System.currentTimeMillis() - tRead0
            val nf = feats.size

            // 2. Движение и разница соседних кадров.
            val sims = Array(nf) { Sim.IDENT }
            // Движение относительно кадра ANCHOR назад — для пути камеры (малое покадровое движение копится точнее).
            val far = arrayOfNulls<Sim>(nf)
            val score = FloatArray(nf)
            var tMotion = 0L
            for (i in 1 until nf) {
                coroutineContext.ensureActive()
                val tm = System.nanoTime()
                val m = EditMath.estimateMotion(feats[i - 1].gray, feats[i].gray, w, h, seed = i)
                sims[i] = m
                // Якоря — только на каждом ANCHOR-м кадре: между ними путь идёт по покадровому движению.
                if (i >= EditMath.ANCHOR && i % EditMath.ANCHOR == 0) far[i] = EditMath.estimateMotion(feats[i - EditMath.ANCHOR].gray, feats[i].gray, w, h, seed = i + 7).takeIf { it.inliers >= 0.2f }
                tMotion += System.nanoTime() - tm
                val wd = EditMath.warpDiff(feats[i - 1].gray, feats[i].gray, w, h, if (m.inliers > 0f) m else Sim.IDENT)
                score[i] = 0.6f * wd + 0.4f * EditMath.histDist(feats[i - 1].hist, feats[i].hist)
                if (i % 10 == 0) onProgress("Ищу склейки и движение", 0.55f + 0.3f * i / nf)
            }
            val luma = FloatArray(nf) { feats[it].luma }
            debug = arrayOf(score.copyOf(), FloatArray(nf) { if (it == 0) 0f else EditMath.warpDiff(feats[it - 1].gray, feats[it].gray, w, h, Sim.IDENT) },
                FloatArray(nf) { if (it == 0) 0f else EditMath.histDist(feats[it - 1].hist, feats[it].hist) }, FloatArray(nf) { sims[it].inliers }, luma)

            // 3. Склейки: сначала вспышки и затемнения (на их краях всплески разницы — не склейки), потом резкие, потом растворения.
            data class Cut(val frame: Int, val tr: Transition?, val approx: Boolean, val window: IntRange)
            val cuts = ArrayList<Cut>()
            val events = ArrayList<RefEvent>()
            val busy = BooleanArray(nf)
            fun differ(a: Int, b: Int): Boolean =
                0.6f * EditMath.warpDiff(feats[a].gray, feats[b].gray, w, h, Sim.IDENT) + 0.4f * EditMath.histDist(feats[a].hist, feats[b].hist) > 0.15f
            fun pulses(rs: List<IntRange>, type: String, tr: TransitionType, base: (IntRange) -> Float) {
                for (r in rs) {
                    val before = r.first - 1
                    val after = r.last + 1
                    for (i in max(0, before)..min(nf - 1, after + 1)) busy[i] = true
                    if (before >= 0 && after < nf && differ(before, after)) {
                        val mid = (r.first + r.last + 1) / 2
                        cuts += Cut(mid, Transition(tr, ((r.last - r.first + 3) * frameMs).toLong().coerceIn(Transition.MIN_MS, Transition.MAX_MS)), false, r)
                    } else events += EditMath.event(type, r, base(r))
                }
            }
            pulses(EditMath.flashes(luma), RefEvent.FLASH, TransitionType.FLASH) { r ->
                val b = luma[max(0, r.first - 1)]
                ((r.maxOf { luma[it] } - b) / (1f - b).coerceAtLeast(0.05f)).coerceIn(0f, 1f)
            }
            pulses(EditMath.blackouts(luma), RefEvent.BLACKOUT, TransitionType.DIP_BLACK) { 1f }
            for (c in EditMath.detectCuts(score)) if (!busy[c]) cuts += Cut(c, null, false, c..c)

            // Растворения: края окна различаются, средний кадр — смесь краёв, внутри нет резкой склейки.
            val dissolves = ArrayList<Triple<Int, Int, Float>>()
            for (i in 4 until nf - 4) {
                var best: Pair<Int, Float>? = null
                for (half in intArrayOf(4, 6, 8, 10, 12, 15)) {
                    val a = i - half
                    val b = i + half
                    if (a < 0 || b >= nf) continue
                    if (cuts.any { it.frame in a + 1..b } || (a..b).any { busy[it] }) continue
                    if (EditMath.histDist(feats[a].hist, feats[b].hist) < 0.25f) continue
                    val e = EditMath.dissolveError(feats[a].gray, feats[i].gray, feats[b].gray)
                    if (e < 0.3f && (best == null || e < best.second)) best = half to e
                }
                best?.let { dissolves += Triple(i, it.first, it.second) }
            }
            for ((i, half, _) in dissolves.sortedBy { it.third }) {
                if (cuts.any { abs(it.frame - i) <= half + 2 }) continue
                cuts += Cut(i, Transition(TransitionType.DISSOLVE, (2 * half * frameMs).toLong().coerceIn(Transition.MIN_MS, Transition.MAX_MS)), false, (i - half)..(i + half))
            }
            cuts.sortBy { it.frame }
            // Переход на резкой склейке — по смазу и движению вокруг неё.
            for (k in cuts.indices) {
                val c = cuts[k]
                if (c.tr != null) continue
                EditMath.classifyCut(c.frame, feats, sims, score, w, h, fps)?.let { (tr, approx) -> cuts[k] = c.copy(tr = tr, approx = approx, window = (c.frame - 4)..(c.frame + 4)) }
            }

            // 4. Биты.
            onProgress("Ищу биты", 0.86f)
            val beat = runCatching { BeatAnalyzer.analyze(context, uri) }.onFailure { Diagnostics.log("Повторить эдит", "биты: ${it.message}", it) }.getOrNull()
            val bpm = beat?.bpm ?: 0f
            val beatsMs = beat?.beatsMs ?: emptyList()

            // 5. Лица (крупность плана). На эмуляторе нейросеть лица не работает — тогда «любой».
            onProgress("Ищу лица", 0.9f)
            val track = runCatching {
                val clip = Clip.load(context, uri) ?: error("клип не открылся")
                Tracking.analyze(context, clip) { p -> onProgress("Ищу лица", 0.9f + 0.08f * p) } to clip
            }.onFailure { Diagnostics.log("Повторить эдит", "лица: ${it.message}", it) }.getOrNull()

            // 6. Слоты.
            onProgress("Собираю шаблон", 0.98f)
            val bounds = listOf(0) + cuts.map { it.frame } + listOf(nf)
            val slots = ArrayList<RefSlot>()
            for (k in 0 until bounds.size - 1) {
                coroutineContext.ensureActive()
                val s = bounds[k]
                val e = bounds[k + 1]
                if (e - s < 1) continue
                // Кадры перехода на краях шота (смаз, хлыст) — не движение камеры шота.
                val skip = HashSet<Int>()
                cuts.getOrNull(k - 1)?.let { c -> if (c.tr != null) skip += c.window }
                cuts.getOrNull(k)?.let { c -> if (c.tr != null) skip += c.window }
                val shotSims = (s + 1 until e).map { i -> if (i in skip || sims[i].inliers < 0.2f) Sim.IDENT else sims[i] }
                // Якорь годится, только если весь его отрезок внутри шота и вне кадров перехода.
                val shotFar = (s + 1 until e).map { i -> far[i]?.takeIf { i - EditMath.ANCHOR >= s && (i - EditMath.ANCHOR..i).none { it in skip } } }
                // Два пути: через якоря — точный медленный ход (ключи), покадровый — быстрые рывки (тряска, зум-удары).
                // У покадрового медленный дрейф ошибки, но сглаживание его убирает; у пути через якоря — «пила»
                // на каждом якоре, которую нельзя принимать за тряску.
                val raw = EditMath.path(shotSims, w, h, shotFar)
                val fine = EditMath.path(shotSims, w, h)
                val win = max(3, Math.round(fps * 0.25f)) or 1
                fun smoothed(p: EditMath.Path) = EditMath.Path(EditMath.smooth(p.logS, win), EditMath.smooth(p.x, win), EditMath.smooth(p.y, win), EditMath.smooth(p.rot, win))
                val sm = smoothed(raw)
                for (z in EditMath.zoomPunches(fine)) events += RefEvent(RefEvent.ZOOM_PUNCH, s + z, s + z + 4, 1f)
                val shake = EditMath.shakeOf(fine, smoothed(fine), fps)
                if (shake != null) events += RefEvent(RefEvent.SHAKE, s, e - 1, shake.amplitude)
                // Вспышки и затемнения внутри шота — ключами эффекта клипа.
                val fx = events.filter { (it.type == RefEvent.FLASH || it.type == RefEvent.BLACKOUT) && it.startFrame >= s && it.endFrame < e }.map { ev ->
                    val st = ((ev.startFrame - s) * frameMs).toLong()
                    val en = ((ev.endFrame + 1 - s) * frameMs).toLong()
                    if (ev.type == RefEvent.FLASH) EditMath.pulseEffect(FxType.FLASH, "amount", 100f * ev.intensity, st, en)
                    else EditMath.pulseEffect(FxType.EXPOSURE, "amount", -2f, st, en)
                }
                val startMs = times[min(s, n - 1)] - times[0]
                val onBeat = k > 0 && beatsMs.any { abs(it - startMs) <= frameMs + 1 }
                // Крупность: медиана размера лица в слоте.
                var shot = RefShot.ANY
                var face: Boolean? = null
                track?.let { (pts, clip) ->
                    val from = clip.startMs + startMs
                    val to = clip.startMs + (times[min(e - 1, n - 1)] - times[0])
                    val inside = pts.filter { it.srcMs in from..to }
                    if (inside.isNotEmpty()) {
                        val faces = inside.filter { it.conf > 0.5f }
                        face = faces.size * 2 >= inside.size
                        val size = faces.map { it.size }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
                        shot = when {
                            face != true -> RefShot.WIDE
                            size > 0.3f -> RefShot.CLOSE
                            size > 0.12f -> RefShot.MEDIUM
                            else -> RefShot.WIDE
                        }
                    }
                }
                val next = cuts.getOrNull(k)
                slots += RefSlot(
                    startFrame = s, endFrame = e, shot = shot, motion = EditMath.motionLevel(sm), hasFace = face,
                    keyframes = EditMath.keyframes(sm, fps), shake = shake, effects = fx,
                    transitionOut = next?.tr, transitionApprox = next?.approx == true, cutOnBeat = onBeat,
                )
            }
            val durationMs = times.last() - times.first() + frameMs.toLong()
            debugTimes = longArrayOf(tRead, tMotion / 1_000_000, System.currentTimeMillis() - t0)
            RefTemplate(
                id = "ref_" + System.currentTimeMillis(), name = name, source = uri.toString(), fps = fps,
                width = vw, height = vh, durationMs = durationMs, bpm = bpm, beatsMs = beatsMs,
                slots = slots, events = events.sortedBy { it.startFrame }, analysisMs = System.currentTimeMillis() - t0,
                timesMs = times.take(nf).map { it - times[0] },
            )
        }
}
