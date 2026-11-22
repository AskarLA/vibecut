package com.vibecut.app.model

/** Анимируемые свойства положения. bit — флаг в маске ключа. */
enum class KProp(val title: String, val bit: Int) {
    X("Позиция X", 1), Y("Позиция Y", 2), SCALE("Масштаб", 4), SY("Растяжение по высоте", 8),
    ROTATION("Поворот", 16), OPACITY("Прозрачность", 32);

    fun read(t: Transform): Float = when (this) {
        X -> t.x; Y -> t.y; SCALE -> t.scale; SY -> t.sy; ROTATION -> t.rotation; OPACITY -> t.opacity
    }

    fun write(t: Transform, v: Float): Transform = when (this) {
        X -> t.copy(x = v); Y -> t.copy(y = v); SCALE -> t.copy(scale = v); SY -> t.copy(sy = v)
        ROTATION -> t.copy(rotation = v); OPACITY -> t.copy(opacity = v)
    }

    val default: Float get() = read(Transform.IDENTITY)

    companion object {
        const val ALL = 63
        fun maskOf(vararg p: KProp): Int = p.fold(0) { m, x -> m or x.bit }
    }
}

/**
 * Ключевой кадр: timeMs — смещение от начала клипа во ВЫХОДНОМ времени (мс).
 * mask — какие свойства этот ключ задаёт (KProp.bit). По умолчанию все — так работали ключи до
 * «раздельных измерений»; ключ только для X (маска X) не влияет на Y, масштаб и остальное.
 * easing — кривая от этого ключа до следующего ключа того же свойства.
 */
data class Keyframe(val timeMs: Long, val t: Transform, val easing: Easing = Easing.DEFAULT, val mask: Int = KProp.ALL) {
    fun has(p: KProp): Boolean = mask and p.bit != 0
}

/** Чистые функции над списком ключевых кадров. Список всегда отсортирован по timeMs. */
object Keyframes {

    /** Ключи одного свойства по порядку. */
    fun keysOf(list: List<Keyframe>, p: KProp): List<Keyframe> = list.filter { it.has(p) }

    /**
     * Значение свойства в момент timeMs: между ключами этого свойства — кривая левого ключа.
     * Нет ключей у свойства — значение по умолчанию (нет сдвига, масштаб 1, прозрачность 1).
     * Перелёт (кривая вне 0..1) допустим. Одна функция для превью и экспорта.
     */
    fun valueAt(list: List<Keyframe>, p: KProp, timeMs: Long): Float {
        var a: Keyframe? = null
        var b: Keyframe? = null
        for (k in list) {
            if (!k.has(p)) continue
            if (k.timeMs <= timeMs) a = k else { b = k; break }
        }
        if (a == null && b == null) return p.default
        if (a == null) return p.read(b!!.t)
        if (b == null) return p.read(a.t)
        val span = (b.timeMs - a.timeMs).coerceAtLeast(1L)
        val f = ((timeMs - a.timeMs).toFloat() / span).coerceIn(0f, 1f)
        val va = p.read(a.t)
        return va + (p.read(b.t) - va) * a.easing.apply(f)
    }

    /** Transform в момент timeMs — каждое свойство по своим ключам. */
    fun at(list: List<Keyframe>, timeMs: Long): Transform {
        if (list.isEmpty()) return Transform.IDENTITY
        // Быстрый путь — все ключи на все свойства (обычный случай).
        if (list.all { it.mask == KProp.ALL }) {
            if (timeMs <= list.first().timeMs) return list.first().t
            if (timeMs >= list.last().timeMs) return list.last().t
            val i = list.indexOfLast { it.timeMs <= timeMs }
            val a = list[i]
            val b = list[i + 1]
            val span = (b.timeMs - a.timeMs).coerceAtLeast(1L)
            val f = ((timeMs - a.timeMs).toFloat() / span).coerceIn(0f, 1f)
            return Transform.lerp(a.t, b.t, a.easing.apply(f))
        }
        var t = Transform.IDENTITY
        for (p in KProp.entries) t = p.write(t, valueAt(list, p, timeMs))
        return t
    }

    fun indexNear(list: List<Keyframe>, timeMs: Long, toleranceMs: Long = 80): Int {
        var best = -1
        var bestDist = Long.MAX_VALUE
        list.forEachIndexed { i, k ->
            val d = kotlin.math.abs(k.timeMs - timeMs)
            if (d <= toleranceMs && d < bestDist) {
                best = i
                bestDist = d
            }
        }
        return best
    }

    /**
     * Ставит ключ в timeMs для свойств mask со значениями из t. Если рядом уже есть ключ — он получает
     * эти свойства (время ключа не меняется, чтобы он не «дрейфовал» от правок).
     */
    fun upsert(list: List<Keyframe>, timeMs: Long, t: Transform, toleranceMs: Long = 80, mask: Int = KProp.ALL): List<Keyframe> {
        val i = indexNear(list, timeMs, toleranceMs)
        val result = if (i >= 0) {
            val k = list[i]
            var nt = k.t
            for (p in KProp.entries) if (mask and p.bit != 0) nt = p.write(nt, p.read(t))
            list.toMutableList().also { it[i] = k.copy(t = nt, mask = k.mask or mask) }
        } else {
            // Свойства не из маски хранят текущее значение — на случай, если их потом добавят в ключ.
            list + Keyframe(timeMs, t, easingBefore(list, timeMs), mask)
        }
        return result.sortedBy { it.timeMs }
    }

    /** Убирает свойства mask из ключа рядом с timeMs; ключ без свойств удаляется. */
    fun removeNear(list: List<Keyframe>, timeMs: Long, toleranceMs: Long = 80, mask: Int = KProp.ALL): List<Keyframe> {
        val i = indexNear(list, timeMs, toleranceMs)
        if (i < 0) return list
        val left = list[i].mask and mask.inv()
        return if (left == 0) list.filterIndexed { idx, _ -> idx != i }
        else list.toMutableList().also { it[i] = it[i].copy(mask = left) }
    }

    /** Есть ли рядом с timeMs ключ, задающий хоть одно свойство из mask. */
    fun hasKeyNear(list: List<Keyframe>, timeMs: Long, mask: Int = KProp.ALL, toleranceMs: Long = 80): Boolean {
        val i = indexNear(list, timeMs, toleranceMs)
        return i >= 0 && list[i].mask and mask != 0
    }

    fun shift(list: List<Keyframe>, deltaMs: Long): List<Keyframe> =
        list.map { it.copy(timeMs = it.timeMs + deltaMs) }

    /**
     * Вырезает [fromMs, toMs] и сдвигает так, чтобы fromMs стал 0. На обоих концах добавляются
     * интерполированные кадры — иначе после разреза анимация «поплыла» бы.
     */
    fun slice(list: List<Keyframe>, fromMs: Long, toMs: Long): List<Keyframe> {
        if (list.isEmpty()) return list
        // Краевые ключи — только на свойства, у которых вообще есть ключи.
        val used = list.fold(0) { m, k -> m or k.mask }
        val inside = list.filter { it.timeMs in fromMs..toMs }.toMutableList()
        if (inside.none { it.timeMs == fromMs }) inside.add(Keyframe(fromMs, at(list, fromMs), easingBefore(list, fromMs), used))
        if (inside.none { it.timeMs == toMs }) inside.add(Keyframe(toMs, at(list, toMs), easingBefore(list, toMs), used))
        return shift(inside.sortedBy { it.timeMs }, -fromMs)
    }

    /** Easing сегмента, внутри которого лежит timeMs (кадр строго левее), иначе DEFAULT. */
    private fun easingBefore(list: List<Keyframe>, timeMs: Long): Easing =
        list.lastOrNull { it.timeMs < timeMs }?.easing ?: Easing.DEFAULT

    fun setEasing(list: List<Keyframe>, index: Int, easing: Easing): List<Keyframe> =
        if (index !in list.indices) list
        else list.toMutableList().also { it[index] = it[index].copy(easing = easing) }

    /** Одна кривая сразу на несколько ключей (по индексам) — «Easy Ease» на выделение. */
    fun setEasing(list: List<Keyframe>, indices: Collection<Int>, easing: Easing): List<Keyframe> =
        list.mapIndexed { i, k -> if (i in indices) k.copy(easing = easing) else k }

    /** Переносит кадр во времени; при столкновении (< 1 мс до другого кадра) возвращает список как есть. */
    fun move(list: List<Keyframe>, index: Int, newTimeMs: Long, maxMs: Long): List<Keyframe> {
        if (index !in list.indices) return list
        val t = newTimeMs.coerceIn(0L, maxMs.coerceAtLeast(0L))
        if (list.withIndex().any { (i, k) -> i != index && kotlin.math.abs(k.timeMs - t) < 1L }) return list
        return list.toMutableList().also { it[index] = it[index].copy(timeMs = t) }.sortedBy { it.timeMs }
    }

    /**
     * Сдвиг нескольких ключей на deltaMs (перетаскивание выделения). Не даёт выйти за [0, maxMs]
     * и наехать на невыделенный ключ: тогда возвращает список как есть.
     */
    fun moveMany(list: List<Keyframe>, indices: Set<Int>, deltaMs: Long, maxMs: Long): List<Keyframe> {
        if (indices.isEmpty() || deltaMs == 0L) return list
        val sel = list.filterIndexed { i, _ -> i in indices }
        if (sel.isEmpty()) return list
        val d = deltaMs.coerceIn(-sel.minOf { it.timeMs }, maxMs - sel.maxOf { it.timeMs })
        val moved = list.mapIndexed { i, k -> if (i in indices) k.copy(timeMs = k.timeMs + d) else k }
        val times = moved.map { it.timeMs }
        if (times.toSet().size != times.size) return list
        return moved.sortedBy { it.timeMs }
    }

    /** Ключи для буфера обмена: время от первого выделенного ключа. */
    fun copy(list: List<Keyframe>, indices: Set<Int>): List<Keyframe> {
        val sel = list.filterIndexed { i, _ -> i in indices }
        if (sel.isEmpty()) return emptyList()
        val t0 = sel.first().timeMs
        return sel.map { it.copy(timeMs = it.timeMs - t0) }
    }

    /** Вставка из буфера с момента atMs (можно в другой клип); ключи за концом клипа отбрасываются. */
    fun paste(list: List<Keyframe>, clip: List<Keyframe>, atMs: Long, maxMs: Long): List<Keyframe> {
        var out = list
        for (k in clip) {
            val t = atMs + k.timeMs
            if (t < 0 || t > maxMs) continue
            val i = indexNear(out, t, 1)
            out = if (i >= 0) out.toMutableList().also { it[i] = k.copy(timeMs = out[i].timeMs) }
            else out + k.copy(timeMs = t)
            out = out.sortedBy { it.timeMs }
        }
        return out
    }

    /** Ближайший ключ до (dir < 0) или после (dir > 0) момента timeMs, с учётом маски. null — нет. */
    fun neighbor(list: List<Keyframe>, timeMs: Long, dir: Int, mask: Int = KProp.ALL): Long? {
        val times = list.filter { it.mask and mask != 0 }.map { it.timeMs }
        return if (dir < 0) times.filter { it < timeMs - 1 }.maxOrNull() else times.filter { it > timeMs + 1 }.minOrNull()
    }

    /** Ближайшая точка прилипания (биты, метки, плейхед) в пределах radiusMs, иначе ms как есть. */
    fun snap(ms: Long, targets: List<Long>, radiusMs: Long): Long {
        val best = targets.minByOrNull { kotlin.math.abs(it - ms) } ?: return ms
        return if (kotlin.math.abs(best - ms) <= radiusMs) best else ms
    }
}
