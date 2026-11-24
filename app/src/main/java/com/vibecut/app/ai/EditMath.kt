package com.vibecut.app.ai

import android.graphics.Bitmap
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Easing
import com.vibecut.app.model.FxKey
import com.vibecut.app.model.FxParam
import com.vibecut.app.model.FxType
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.RefEvent
import com.vibecut.app.model.RefMotion
import com.vibecut.app.model.Shake
import com.vibecut.app.model.Transform
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Признаки кадра для анализа: яркость в оттенках серого (w×h), средняя яркость и насыщенность 0..1, резкость, гистограмма. */
class FrameFeat(val gray: ByteArray, val luma: Float, val sat: Float, val sharp: Float, val hist: FloatArray)

/**
 * Движение содержимого от прошлого кадра к текущему — подобие в пикселях анализа (центр кадра — 0, y вниз):
 * x' = a·x − b·y + tx, y' = b·x + a·y + ty. inliers — доля блоков, согласных с движением (0 — не нашлось).
 */
data class Sim(val a: Float, val b: Float, val tx: Float, val ty: Float, val inliers: Float = 1f) {
    val scale: Float get() = hypot(a, b)
    /** Поворот в градусах в координатах с y вниз — так же, как Transform.rotation в VibeCut. */
    val rotDeg: Float get() = Math.toDegrees(atan2(b, a).toDouble()).toFloat()

    /** Сначала this, потом next. */
    fun then(next: Sim): Sim = Sim(
        next.a * a - next.b * b, next.a * b + next.b * a,
        next.a * tx - next.b * ty + next.tx, next.b * tx + next.a * ty + next.ty, min(inliers, next.inliers),
    )

    fun inverse(): Sim {
        val d = (a * a + b * b).coerceAtLeast(1e-9f)
        val ia = a / d
        val ib = -b / d
        return Sim(ia, ib, -(ia * tx - ib * ty), -(ib * tx + ia * ty), inliers)
    }

    companion object {
        val IDENT = Sim(1f, 0f, 0f, 0f, 1f)
    }
}

/**
 * Измерения для «Повторить эдит» — чистые функции над кадрами (без декодера), их проверяют тесты.
 * Всё детерминировано: случайный выбор в RANSAC — с фиксированным зерном.
 */
object EditMath {

    /** Признаки кадра bmp (уже уменьшенного до w×h). */
    fun features(bmp: Bitmap): FrameFeat {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val gray = ByteArray(w * h)
        val hist = FloatArray(48)
        var lsum = 0L
        var ssum = 0L
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val l = (r * 54 + g * 183 + b * 19) shr 8
            gray[i] = l.toByte()
            lsum += l
            ssum += maxOf(r, g, b) - minOf(r, g, b)
            hist[r shr 4] += 1f; hist[16 + (g shr 4)] += 1f; hist[32 + (b shr 4)] += 1f
        }
        val n = px.size.toFloat()
        for (k in hist.indices) hist[k] /= n
        // Резкость — средний модуль лапласиана.
        var lap = 0L
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val v = 4 * u(gray[i]) - u(gray[i - 1]) - u(gray[i + 1]) - u(gray[i - w]) - u(gray[i + w])
            lap += abs(v)
        }
        return FrameFeat(gray, lsum / n / 255f, ssum / n / 255f, lap / ((w - 2f) * (h - 2f)) / 255f, hist)
    }

    private fun u(b: Byte) = b.toInt() and 0xFF

    /** Расстояние гистограмм 0..1 (половина суммы модулей по трём каналам). */
    fun histDist(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (k in a.indices) s += abs(a[k] - b[k])
        return s / 6f
    }

    // ---------- Движение камеры: поиск блоков + подобие по RANSAC ----------

    private fun down2(src: ByteArray, w: Int, h: Int): ByteArray {
        val w2 = w / 2
        val h2 = h / 2
        val out = ByteArray(w2 * h2)
        for (y in 0 until h2) for (x in 0 until w2) {
            val i = 2 * y * w + 2 * x
            out[y * w2 + x] = ((u(src[i]) + u(src[i + 1]) + u(src[i + w]) + u(src[i + w + 1])) / 4).toByte()
        }
        return out
    }

    private fun sad(a: ByteArray, b: ByteArray, w: Int, ax: Int, ay: Int, bx: Int, by: Int, bs: Int): Int {
        var s = 0
        for (y in 0 until bs) {
            var ia = (ay + y) * w + ax
            var ib = (by + y) * w + bx
            for (x in 0 until bs) { s += abs(u(a[ia]) - u(b[ib])); ia++; ib++ }
        }
        return s
    }

    /**
     * Движение содержимого prev → cur. Блоки 8×8 на сетке; для каждого текстурного блока — лучший сдвиг
     * (грубо на половинном размере ±6, потом уточнение ±2 на полном). По парам «центр блока → куда уехал»
     * подбирается подобие RANSAC-ом и уточняется наименьшими квадратами по согласным блокам.
     */
    fun estimateMotion(prev: ByteArray, cur: ByteArray, w: Int, h: Int, seed: Int = 1): Sim {
        val bs = 8
        val p2 = down2(prev, w, h)
        val c2 = down2(cur, w, h)
        val w2 = w / 2
        val h2 = h / 2
        val coarseR = 6
        val fineR = 2
        val margin = coarseR * 2 + fineR + 2
        val src = ArrayList<FloatArray>()
        val dst = ArrayList<FloatArray>()
        var y = margin
        while (y + bs + margin <= h) {
            var x = margin
            while (x + bs + margin <= w) {
                // Блок без текстуры не даёт движения — пропускаем.
                var mn = 255; var mx = 0
                for (yy in 0 until bs) for (xx in 0 until bs) { val v = u(prev[(y + yy) * w + x + xx]); mn = min(mn, v); mx = max(mx, v) }
                if (mx - mn >= 12) {
                    // Грубо: на половинном размере, блок 4×4.
                    val hx = x / 2
                    val hy = y / 2
                    var best = Int.MAX_VALUE; var bdx = 0; var bdy = 0
                    for (dy in -coarseR..coarseR) for (dx in -coarseR..coarseR) {
                        val tx = hx + dx; val ty = hy + dy
                        if (tx < 0 || ty < 0 || tx + bs / 2 > w2 || ty + bs / 2 > h2) continue
                        val s = sad(p2, c2, w2, hx, hy, tx, ty, bs / 2)
                        if (s < best) { best = s; bdx = dx; bdy = dy }
                    }
                    // Точно: на полном размере вокруг удвоенного грубого сдвига.
                    var best2 = Int.MAX_VALUE; var fx = 0; var fy = 0
                    for (dy in -fineR..fineR) for (dx in -fineR..fineR) {
                        val tx = x + bdx * 2 + dx; val ty = y + bdy * 2 + dy
                        if (tx < 0 || ty < 0 || tx + bs > w || ty + bs > h) continue
                        val s = sad(prev, cur, w, x, y, tx, ty, bs)
                        if (s < best2) { best2 = s; fx = bdx * 2 + dx; fy = bdy * 2 + dy }
                    }
                    // Совпадение плохое (другой кадр) — блок не участвует.
                    if (best2 < bs * bs * 18) {
                        // Доли пикселя: парабола через ошибки соседних сдвигов (за кадр наезд двигает край на ~0,3 пикселя).
                        fun sub(s0: Int, sm: Int, sp: Int): Float {
                            val d = sm - 2 * s0 + sp
                            return if (d <= 0) 0f else ((sm - sp) / (2f * d)).coerceIn(-0.5f, 0.5f)
                        }
                        fun sadAt(ox: Int, oy: Int): Int {
                            val tx = x + ox; val ty = y + oy
                            return if (tx < 0 || ty < 0 || tx + bs > w || ty + bs > h) Int.MAX_VALUE / 4 else sad(prev, cur, w, x, y, tx, ty, bs)
                        }
                        val sx = sub(best2, sadAt(fx - 1, fy), sadAt(fx + 1, fy))
                        val sy = sub(best2, sadAt(fx, fy - 1), sadAt(fx, fy + 1))
                        val cx = x + bs / 2f - w / 2f
                        val cy = y + bs / 2f - h / 2f
                        src += floatArrayOf(cx, cy)
                        dst += floatArrayOf(cx + fx + sx, cy + fy + sy)
                    }
                }
                x += bs
            }
            y += bs
        }
        if (src.size < 6) return Sim(1f, 0f, 0f, 0f, 0f)
        val rnd = java.util.Random(seed.toLong())
        var bestIn: List<Int> = emptyList()
        repeat(80) {
            val i = rnd.nextInt(src.size)
            var j = rnd.nextInt(src.size)
            if (j == i) j = (j + 1) % src.size
            val m = fit(listOf(i, j), src, dst) ?: return@repeat
            val inl = src.indices.filter { k -> err(m, src[k], dst[k]) < 1.2f }
            if (inl.size > bestIn.size) bestIn = inl
        }
        if (bestIn.size < 4) return Sim(1f, 0f, 0f, 0f, 0f)
        val m = fit(bestIn, src, dst) ?: return Sim(1f, 0f, 0f, 0f, 0f)
        return m.copy(inliers = bestIn.size / src.size.toFloat())
    }

    private fun err(m: Sim, p: FloatArray, q: FloatArray): Float {
        val x = m.a * p[0] - m.b * p[1] + m.tx
        val y = m.b * p[0] + m.a * p[1] + m.ty
        return hypot(x - q[0], y - q[1])
    }

    /** Подобие наименьшими квадратами по точкам idx (замкнутая формула через центрированные суммы). */
    private fun fit(idx: List<Int>, src: List<FloatArray>, dst: List<FloatArray>): Sim? {
        var sx = 0.0; var sy = 0.0; var su = 0.0; var sv = 0.0
        for (k in idx) { sx += src[k][0]; sy += src[k][1]; su += dst[k][0]; sv += dst[k][1] }
        val n = idx.size.toDouble()
        val mx = sx / n; val my = sy / n; val mu = su / n; val mv = sv / n
        var num1 = 0.0; var num2 = 0.0; var den = 0.0
        for (k in idx) {
            val dx = src[k][0] - mx; val dy = src[k][1] - my
            val du = dst[k][0] - mu; val dv = dst[k][1] - mv
            num1 += dx * du + dy * dv
            num2 += dx * dv - dy * du
            den += dx * dx + dy * dy
        }
        if (den < 1e-6) return null
        val a = num1 / den
        val b = num2 / den
        return Sim(a.toFloat(), b.toFloat(), (mu - a * mx + b * my).toFloat(), (mv - b * mx - a * my).toFloat())
    }

    /** Разница cur и prev, сдвинутого движением m (0..1): малая — тот же план, большая — другой кадр. */
    fun warpDiff(prev: ByteArray, cur: ByteArray, w: Int, h: Int, m: Sim): Float {
        val inv = m.inverse()
        var s = 0L
        var n = 0
        var y = 1
        while (y < h - 1) {
            var x = 1
            while (x < w - 1) {
                val cx = x - w / 2f
                val cy = y - h / 2f
                val px = (inv.a * cx - inv.b * cy + inv.tx + w / 2f).roundToInt()
                val py = (inv.b * cx + inv.a * cy + inv.ty + h / 2f).roundToInt()
                if (px in 0 until w && py in 0 until h) {
                    s += abs(u(cur[y * w + x]) - u(prev[py * w + px])); n++
                }
                x += 2
            }
            y += 2
        }
        return if (n == 0) 1f else s / n.toFloat() / 255f
    }

    // ---------- Склейки ----------

    private fun median(v: List<Float>): Float {
        if (v.isEmpty()) return 0f
        val s = v.sorted()
        return s[s.size / 2]
    }

    /**
     * Резкие склейки по оценке score[i] (кадр i против i−1): порог адаптивный — медиана окрестности ±10 кадров
     * плюс шесть её отклонений, но не ниже minScore; склейка — местный максимум в ±2 кадрах.
     */
    fun detectCuts(score: FloatArray, minScore: Float = 0.12f): List<Int> {
        val out = ArrayList<Int>()
        for (i in 1 until score.size) {
            val win = (max(1, i - 10)..min(score.size - 1, i + 10)).filter { it != i }.map { score[it] }
            val m = median(win)
            val mad = median(win.map { abs(it - m) })
            val thr = max(minScore, m + 6f * mad + 0.06f)
            if (score[i] <= thr) continue
            if ((max(1, i - 2)..min(score.size - 1, i + 2)).any { it != i && score[it] > score[i] }) continue
            out += i
        }
        return out
    }

    /** Отрезки [s, e] кадров, где flag истинен, длиной не больше maxLen. */
    fun runs(n: Int, maxLen: Int, flag: (Int) -> Boolean): List<IntRange> {
        val out = ArrayList<IntRange>()
        var i = 0
        while (i < n) {
            if (!flag(i)) { i++; continue }
            var e = i
            while (e + 1 < n && flag(e + 1)) e++
            if (e - i + 1 <= maxLen) out += i..e
            i = e + 1
        }
        return out
    }

    /**
     * Вспышки: кадры намного ярче окрестности (на 0.25 выше медианы ±12 кадров и ярче 0.8). Затемнения —
     * наоборот (темнее 0.06 и на 0.2 ниже медианы). Длина до 12 кадров.
     */
    fun flashes(luma: FloatArray): List<IntRange> = runs(luma.size, 12) { i ->
        val win = (max(0, i - 12)..min(luma.size - 1, i + 12)).map { luma[it] }
        luma[i] > 0.8f && luma[i] - median(win) > 0.25f
    }

    fun blackouts(luma: FloatArray): List<IntRange> = runs(luma.size, 20) { i ->
        val win = (max(0, i - 15)..min(luma.size - 1, i + 15)).map { luma[it] }
        luma[i] < 0.06f && median(win) - luma[i] > 0.2f
    }

    /**
     * Растворение вокруг кадра mid на n кадров в обе стороны: края сильно различаются, а средний кадр —
     * почти ровно смесь краёв пополам. Возвращает ошибку смеси относительно разницы краёв (меньше — вероятнее).
     */
    fun dissolveError(a: ByteArray, mid: ByteArray, b: ByteArray): Float {
        var e = 0L
        var d = 0L
        var i = 0
        while (i < a.size) {
            val av = u(a[i]); val bv = u(b[i])
            e += abs(u(mid[i]) * 2 - av - bv)
            d += abs(av - bv)
            i += 3
        }
        return if (d == 0L) 1f else e / (2f * d)
    }

    // ---------- Движение внутри шота: плавное (ключи) и тряска ----------

    /** Путь камеры по кадрам шота: накопленное подобие → (ln масштаба, x, y в долях кадра, поворот°). */
    class Path(val logS: FloatArray, val x: FloatArray, val y: FloatArray, val rot: FloatArray) {
        val size get() = logS.size
    }

    /**
     * sims[k] — движение кадра k+1 относительно k. far[k] (если не null) — движение кадра k+1 относительно
     * кадра k+1−ANCHOR: тогда путь строится через «якоря» — ошибка не копится от кадра к кадру,
     * а маленькое покадровое движение (наезд — доли пикселя за кадр) измеряется на большем сдвиге.
     */
    fun path(sims: List<Sim>, w: Int, h: Int, far: List<Sim?>? = null): Path {
        val n = sims.size + 1
        val cs = arrayOfNulls<Sim>(n)
        cs[0] = Sim.IDENT
        for (k in sims.indices) {
            val t = k + 1
            val f = far?.getOrNull(k)
            cs[t] = if (f != null && t - ANCHOR >= 0) cs[t - ANCHOR]!!.then(f) else cs[t - 1]!!.then(sims[k])
        }
        val ls = FloatArray(n); val px = FloatArray(n); val py = FloatArray(n); val pr = FloatArray(n)
        for (t in 0 until n) {
            val c = cs[t]!!
            ls[t] = ln(c.scale.coerceAtLeast(1e-3f))
            px[t] = c.tx / w
            py[t] = c.ty / h
            pr[t] = c.rotDeg
        }
        return Path(ls, px, py, pr)
    }

    /** Через сколько кадров берётся «якорь» для пути камеры. */
    const val ANCHOR = 5

    /**
     * Скользящее среднее окна win. У краёв окно симметрично сужается (на самом краю — сам кадр):
     * иначе начало и конец плавного наезда сдвигались бы к середине и наезд читался бы меньше.
     */
    fun smooth(v: FloatArray, win: Int): FloatArray {
        val r = win / 2
        return FloatArray(v.size) { i ->
            val rr = minOf(r, i, v.size - 1 - i)
            var s = 0f
            for (k in i - rr..i + rr) s += v[k]
            s / (2 * rr + 1)
        }
    }

    /**
     * Тряска по остатку пути (путь минус сглаженный): амплитуда сдвига и поворота, частота по смене знака.
     * Перевод в параметры Shake VibeCut (сдвиг до 6 % кадра, поворот до 6°, частота 1..14 Гц). null — тряски нет.
     */
    fun shakeOf(p: Path, sm: Path, fps: Float): Shake? {
        val n = p.size
        if (n < 6) return null
        var sxy = 0.0; var sr = 0.0; var changes = 0
        var prev = 0f
        for (i in 0 until n) {
            val rx = p.x[i] - sm.x[i]; val ry = p.y[i] - sm.y[i]; val rr = p.rot[i] - sm.rot[i]
            sxy += (rx * rx + ry * ry).toDouble(); sr += (rr * rr).toDouble()
            if (i > 0 && rx * prev < 0f) changes++
            if (rx != 0f) prev = rx
        }
        val rmsXY = sqrt(sxy / n).toFloat()
        val rmsRot = sqrt(sr / n).toFloat()
        // Ниже — дрожь самой оценки движения, а не тряска.
        if (rmsXY < 0.006f && rmsRot < 0.5f) return null
        val hz = changes / 2f / (n / fps)
        return Shake(
            "Из референса",
            amplitude = (rmsXY * 1.41f / 0.06f).coerceIn(0f, 1f),
            frequency = ((hz - 1f) / 13f).coerceIn(0f, 1f),
            rotation = (rmsRot * 1.41f / 6f).coerceIn(0f, 1f),
            zoom = 0f, onBeat = false,
        )
    }

    /**
     * Ключи VibeCut по сглаженному пути: упрощение Рамера — Дугласа — Пекера в четырёх измерениях
     * (допуски: 1 % масштаба, 0.6 % кадра, 0.6°), кривая каждого участка — по скорости на его концах.
     * Время ключа — мс от начала шота. Почти неподвижный шот — без ключей.
     */
    fun keyframes(sm: Path, fps: Float): List<Keyframe> {
        val n = sm.size
        if (n < 2) return emptyList()
        fun range(v: FloatArray) = v.max() - v.min()
        if (range(sm.logS) < 0.015f && range(sm.x) < 0.01f && range(sm.y) < 0.01f && range(sm.rot) < 0.7f) return emptyList()
        // Ключей не больше ~4 в секунду: шаблон правят руками, лишние ключи от дрожи оценки только мешают.
        // Если вышло больше — допуски вдвое шире, и так до нужного числа.
        val maxKeys = max(2, Math.round(n / fps * 4f) + 1)
        var tolK = 1f
        var keep = BooleanArray(n)
        while (true) {
            keep = BooleanArray(n)
            keep[0] = true; keep[n - 1] = true
            val k = tolK
            fun dev(i: Int, a: Int, b: Int): Float {
                val t = (i - a).toFloat() / (b - a)
                fun d(v: FloatArray, tol: Float) = abs(v[i] - (v[a] + (v[b] - v[a]) * t)) / (tol * k)
                return maxOf(d(sm.logS, 0.01f), d(sm.x, 0.006f), d(sm.y, 0.006f), d(sm.rot, 0.6f))
            }
            fun rdp(a: Int, b: Int) {
                if (b - a < 2) return
                var bi = -1; var bd = 1f
                for (i in a + 1 until b) { val d = dev(i, a, b); if (d > bd) { bd = d; bi = i } }
                if (bi < 0) return
                keep[bi] = true
                rdp(a, bi); rdp(bi, b)
            }
            rdp(0, n - 1)
            if (keep.count { it } <= maxKeys || tolK > 64f) break
            tolK *= 2f
        }
        val idx = (0 until n).filter { keep[it] }
        fun speed(i: Int): Float {
            val j = min(n - 1, i + 1); val k = max(0, i - 1)
            return (abs(sm.logS[j] - sm.logS[k]) / 0.01f + abs(sm.x[j] - sm.x[k]) / 0.006f + abs(sm.y[j] - sm.y[k]) / 0.006f + abs(sm.rot[j] - sm.rot[k]) / 0.6f) / (j - k).coerceAtLeast(1)
        }
        return idx.mapIndexed { k, i ->
            val ease = if (k == idx.lastIndex) Easing.DEFAULT else {
                val j = idx[k + 1]
                val avg = (abs(sm.logS[j] - sm.logS[i]) / 0.01f + abs(sm.x[j] - sm.x[i]) / 0.006f + abs(sm.y[j] - sm.y[i]) / 0.006f + abs(sm.rot[j] - sm.rot[i]) / 0.6f) / (j - i)
                val v0 = speed(i) / avg.coerceAtLeast(1e-4f)
                val v1 = speed(j) / avg.coerceAtLeast(1e-4f)
                when {
                    v0 < 0.4f && v1 < 0.4f -> Easing.EASY_EASE
                    v0 < 0.4f -> Easing.EASY_EASE_IN
                    v1 < 0.4f -> Easing.EASY_EASE_OUT
                    else -> Easing.LINEAR
                }
            }
            Keyframe(
                Math.round(i * 1000.0 / fps),
                Transform(x = sm.x[i], y = sm.y[i], scale = exp(sm.logS[i].toDouble()).toFloat(), rotation = sm.rot[i]),
                ease,
            )
        }
    }

    /** Насколько движется шот: средний покадровый сдвиг и изменение масштаба. */
    fun motionLevel(p: Path): RefMotion {
        if (p.size < 2) return RefMotion.STATIC
        var s = 0f
        for (i in 1 until p.size) s += abs(p.x[i] - p.x[i - 1]) + abs(p.y[i] - p.y[i - 1]) + abs(p.logS[i] - p.logS[i - 1])
        val m = s / (p.size - 1)
        return when {
            m < 0.002f -> RefMotion.STATIC
            m < 0.008f -> RefMotion.MEDIUM
            else -> RefMotion.HIGH
        }
    }

    /**
     * Зум-удары: масштаб (слегка сглаженный по 3 кадрам, чтобы дрожь оценки не считалась ударом) вырос
     * больше чем на 8 % за 4 кадра. Возвращает кадры начала (от начала шота).
     */
    fun zoomPunches(p: Path): List<Int> {
        val ls = smooth(p.logS, 3)
        val out = ArrayList<Int>()
        var i = 0
        while (i + 4 < ls.size) {
            if (ls[i + 4] - ls[i] > 0.08f) { out += i; i += 8 } else i++
        }
        return out
    }

    // ---------- Переходы ----------

    /**
     * Вид перехода на резкой склейке cut по кадрам окна ±4: смаз (провал резкости) плюс сильный сдвиг — хлыст
     * в сторону движения; плюс изменение масштаба — рывок вперёд/назад; только провал резкости — расфокус;
     * несколько всплесков разницы подряд — глитч. null — простая склейка. Второе значение — «приблизительно».
     */
    fun classifyCut(cut: Int, feats: List<FrameFeat>, sims: Array<Sim>, score: FloatArray, w: Int, h: Int, fps: Float): Pair<Transition, Boolean>? {
        val n = feats.size
        val lo = max(1, cut - 4)
        val hi = min(n - 1, cut + 4)
        // Резкость сравниваем с более мягкой из сторон: иначе на стыке резкого и мягкого шота мягкий выглядел бы «смазом».
        val before = (max(0, cut - 20) until max(0, cut - 6)).map { feats[it].sharp }
        val after = (min(n, cut + 6) until min(n, cut + 20)).map { feats[it].sharp }
        val base = listOf(before, after).filter { it.isNotEmpty() }.minOfOrNull { median(it) }?.coerceAtLeast(1e-4f) ?: return null
        val minSharp = (lo..hi).minOf { feats[it].sharp }
        var tx = 0f; var ty = 0f; var ls = 0f; var nMoves = 0
        var frames = 0
        for (i in lo..hi) {
            if (i == cut) continue
            val s = sims[i]
            if (s.inliers < 0.3f) continue
            if (abs(s.tx) / w > 0.03f || abs(s.ty) / h > 0.03f || abs(ln(s.scale.coerceAtLeast(1e-3f))) > 0.025f) frames++
            tx += s.tx / w; ty += s.ty / h; ls += ln(s.scale.coerceAtLeast(1e-3f)); nMoves++
        }
        val spikes = (lo..hi).count { score[it] > 0.25f }
        val dur = { k: Int -> (k * 1000f / fps).toLong().coerceIn(Transition.MIN_MS, Transition.MAX_MS) }
        val blurry = minSharp < 0.55f * base
        if (spikes >= 3) return Transition(TransitionType.GLITCH, dur(hi - lo + 1)) to true
        if (blurry && frames >= 2) {
            if (abs(ls) > 0.06f && abs(ls) * 8f > abs(tx) + abs(ty)) {
                return Transition(if (ls > 0) TransitionType.PUNCH_IN else TransitionType.PULL_OUT, dur(frames * 2)) to false
            }
            val type = if (abs(tx) >= abs(ty)) {
                if (tx < 0) TransitionType.WHIP_LEFT else TransitionType.WHIP_RIGHT
            } else {
                if (ty < 0) TransitionType.WHIP_UP else TransitionType.WHIP_DOWN
            }
            return Transition(type, dur(frames * 2)) to false
        }
        if (blurry) return Transition(TransitionType.BLUR, dur(hi - lo + 1)) to true
        return null
    }

    /** Ключи вспышки (или затемнения) для эффекта клипа: от 0 к пику на кадрах события и обратно. Время — мс от начала шота. */
    fun pulseEffect(type: FxType, id: String, peak: Float, startMs: Long, endMs: Long): ClipEffect {
        val keys = ArrayList<FxKey>()
        if (startMs > 0) keys += FxKey(0, 0f, Easing.HOLD)
        keys += FxKey(startMs, peak, Easing.HOLD)
        keys += FxKey(endMs, 0f, Easing.HOLD)
        val e = ClipEffect(type = type)
        return e.copy(params = e.params + (id to FxParam(0f, keys.distinctBy { it.timeMs })))
    }

    /** Событие в шаблоне из отрезка кадров. */
    fun event(type: String, r: IntRange, intensity: Float, approx: Boolean = false) = RefEvent(type, r.first, r.last, intensity, approx)
}
