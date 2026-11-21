package com.vibecut.app.model

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin

/*
 * Анимации-графика (титры, плашки, счётчики, переходы) как ДАННЫЕ, а не код:
 * вид кадра — чистая функция от времени (аналог seek(t)), поэтому превью и экспорт совпадают
 * и любой кадр можно посчитать в любом порядке. Рисует их export/MotionRender.kt.
 */

enum class MgKind { TEXT, BOX, CIRCLE, RING, LINE }

enum class MgEase { LINEAR, OUT_CUBIC, IN_CUBIC, IN_OUT, OUT_BACK, OUT_ELASTIC }

/**
 * Движения. Первые — разовые (вход или выход, out = true), остальные — циклы (LOOPS):
 * у цикла durMs — период, atMs — с какого момента он идёт.
 */
enum class MgMove { FADE, POP, GROW, SLIDE, WIPE, TYPE, DRAW, SPIN, COUNT, PULSE, FLOAT, WIGGLE, ROTATE, BLINK, FLICKER }

val MG_LOOPS = setOf(MgMove.PULSE, MgMove.FLOAT, MgMove.WIGGLE, MgMove.ROTATE, MgMove.BLINK, MgMove.FLICKER)

/**
 * Одно движение элемента. Время — от начала слоя (мс).
 * dx, dy — откуда въезжает (или куда уезжает при out) — в единицах элемента; для WIPE dx < 0 — справа налево.
 * amount — сила; у SLIDE amount = 0 — без растворения (шторки переходов).
 */
data class MgAnim(
    val move: MgMove,
    val atMs: Long,
    val durMs: Long,
    val ease: MgEase = MgEase.OUT_CUBIC,
    val out: Boolean = false,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val amount: Float = 1f,
)

/**
 * Элемент анимации. Единица размера u — меньшая сторона кадра, поэтому одна анимация
 * выглядит одинаково в 9:16, 16:9 и 1:1. frame = true — x, y, w, h, dx, dy в долях кадра (полноэкранные переходы).
 * x, y — точка привязки от центра слоя; anchor — где по горизонтали эта точка: 0 — левый край, 0.5 — центр, 1 — правый.
 * TEXT: size 1 — высота строки 0.1u; w > 0 — перенос по словам на этой ширине.
 * fitText — ширина плашки по ширине текста с этим ключом (плюс pad с каждой стороны): длинный текст — длинная плашка.
 */
data class MgEl(
    val kind: MgKind,
    val x: Float = 0f,
    val y: Float = 0f,
    val w: Float = 0f,
    val h: Float = 0f,
    val color: String = "primary",
    val text: String? = null,
    /** Неизменяемый текст без ключа (например, знак кавычки). */
    val literal: String? = null,
    val size: Float = 1f,
    val font: String = "black",
    val upper: Boolean = false,
    val radius: Float = 0f,
    val stroke: Float = 0f,
    val fitText: String? = null,
    val pad: Float = 0.04f,
    val anchor: Float = 0.5f,
    val counter: Boolean = false,
    val glow: Boolean = false,
    val shadow: Boolean = false,
    val rotation: Float = 0f,
    val frame: Boolean = false,
    val anims: List<MgAnim> = emptyList(),
)

/** Готовая анимация: элементы снизу вверх, цвета и тексты по ключам (их правят без пересборки). */
data class MgDoc(
    val els: List<MgEl>,
    val colors: Map<String, Int>,
    val texts: Map<String, String>,
)

/** Состояние элемента в момент t. */
class MgState {
    var alpha = 1f
    var scale = 1f
    var dx = 0f
    var dy = 0f
    var rot = 0f
    var reveal = 1f
    var wipe = 1f
    var wipeDir = 1
    var draw = 1f
    var count = 1f
}

/** Слой анимации на таймлайне. Время — проектное (мс). x, y — сдвиг от центра кадра в долях кадра. */
data class MotionLayer(
    val id: Long,
    val templateId: String,
    val startMs: Long,
    val endMs: Long,
    val texts: Map<String, String> = emptyMap(),
    val colors: Map<String, Int> = emptyMap(),
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    /** Свечение у всех текстов (неон). */
    val glow: Boolean = false,
) {
    val lengthMs: Long get() = endMs - startMs
}

object Motion {
    const val MIN_MS = 800L

    fun ease(e: MgEase, p0: Float): Float {
        val p = p0.coerceIn(0f, 1f)
        return when (e) {
            MgEase.LINEAR -> p
            MgEase.OUT_CUBIC -> 1f - (1f - p).pow(3)
            MgEase.IN_CUBIC -> p * p * p
            MgEase.IN_OUT -> if (p < 0.5f) 4f * p * p * p else 1f - (-2f * p + 2f).pow(3) / 2f
            MgEase.OUT_BACK -> {
                val c = 1.70158f
                val q = p - 1f
                1f + (c + 1f) * q * q * q + c * q * q
            }
            MgEase.OUT_ELASTIC -> if (p == 0f || p == 1f) p
            else 2f.pow(-10f * p) * sin((p * 10f - 0.75f) * (2f * PI.toFloat() / 3f)) + 1f
        }
    }

    /** Детерминированный «шум» 0..1 по целому числу: без Random, чтобы кадры не зависели от порядка. */
    fun hash01(n: Long): Float {
        var x = n * 0x9E3779B97F4A7C15uL.toLong()
        x = x xor (x ushr 31)
        x *= 0xBF58476D1CE4E5B9uL.toLong()
        x = x xor (x ushr 29)
        return ((x ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF.toFloat()
    }

    /** Состояние элемента в момент tMs (мс от начала слоя). Чистая функция. */
    fun stateAt(el: MgEl, tMs: Long): MgState {
        val s = MgState()
        for (a in el.anims) {
            if (a.move in MG_LOOPS) {
                if (tMs < a.atMs) continue
                val elapsed = tMs - a.atMs
                val ph = elapsed.toFloat() / a.durMs.coerceAtLeast(1L)
                val wave = sin(2f * PI.toFloat() * ph)
                when (a.move) {
                    MgMove.PULSE -> s.scale *= 1f + a.amount * 0.06f * (0.5f - 0.5f * cos(2f * PI.toFloat() * ph))
                    MgMove.FLOAT -> s.dy += a.amount * 0.02f * wave
                    MgMove.WIGGLE -> s.rot += a.amount * 4f * wave
                    MgMove.ROTATE -> s.rot += 360f * ph * (if (a.amount < 0) -1f else 1f)
                    MgMove.BLINK -> if (ph - floor(ph) >= 0.5f) s.alpha = 0f
                    MgMove.FLICKER -> {
                        // Мерцание неона: короткие провалы яркости раз в несколько «тиков» по 70 мс.
                        val r = hash01(elapsed / 70 + a.atMs * 31)
                        if (r < 0.14f * a.amount) s.alpha *= 0.3f
                    }
                    else -> {}
                }
                continue
            }
            val raw = ((tMs - a.atMs).toFloat() / a.durMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            val e = ease(a.ease, raw)
            val q = if (a.out) 1f - e else e
            val q01 = q.coerceIn(0f, 1f)
            when (a.move) {
                MgMove.FADE -> s.alpha *= q01
                MgMove.POP -> { s.scale *= max(0f, 0.2f + 0.8f * q); s.alpha *= (q01 * 3f).coerceAtMost(1f) }
                MgMove.GROW -> s.scale *= max(0f, q)
                MgMove.SLIDE -> {
                    s.dx += (1f - q) * a.dx
                    s.dy += (1f - q) * a.dy
                    if (a.amount > 0f) s.alpha *= (q01 * 3f).coerceAtMost(1f)
                }
                MgMove.WIPE -> { s.wipe = min(s.wipe, q01); if (a.dx < 0f) s.wipeDir = -1 }
                MgMove.TYPE -> s.reveal = min(s.reveal, q01)
                MgMove.DRAW -> s.draw = min(s.draw, q01)
                MgMove.SPIN -> { s.rot += (1f - q) * 360f * a.amount; s.alpha *= (q01 * 3f).coerceAtMost(1f) }
                MgMove.COUNT -> s.count = q01
                else -> {}
            }
        }
        return s
    }

    /**
     * Текст счётчика: первое число в строке растёт от 0 до себя по k (0..1); остальное (+, «K», слова) — как есть.
     * Разделитель групп («10 000», «10,000») сохраняется; «4,5» — дробь с тем же числом знаков.
     */
    fun counterText(raw: String, k: Float): String {
        if (k >= 1f) return raw
        val m = Regex("""\d[\d\s .,]*\d|\d""").find(raw) ?: return raw
        val num = m.value
        val seps = num.filter { !it.isDigit() }
        val lastSep = num.indexOfLast { !it.isDigit() }
        val decimal = seps.length == 1 && (seps[0] == ',' || seps[0] == '.') && num.length - lastSep - 1 != 3
        val str = if (decimal) {
            val digitsAfter = num.length - lastSep - 1
            val v = num.replace(',', '.').toDoubleOrNull() ?: return raw
            "%.${digitsAfter}f".format(java.util.Locale.ROOT, v * k).replace('.', seps[0])
        } else {
            val target = num.filter { it.isDigit() }.toLongOrNull() ?: return raw
            val v = (target * k.toDouble()).roundToLong()
            if (seps.isNotEmpty()) group(v, seps[0]) else v.toString()
        }
        return raw.substring(0, m.range.first) + str + raw.substring(m.range.last + 1)
    }

    private fun group(v: Long, sep: Char): String {
        val s = v.toString()
        val sb = StringBuilder()
        s.forEachIndexed { i, c ->
            if (i > 0 && (s.length - i) % 3 == 0) sb.append(sep)
            sb.append(c)
        }
        return sb.toString()
    }

    // ---- Слои на таймлайне ----

    fun newLayer(templateId: String, atMs: Long, projectMs: Long, lengthMs: Long? = null): MotionLayer {
        val t = MotionTemplates.byId(templateId)
        val len = (lengthMs ?: t.defaultMs).coerceAtLeast(MIN_MS)
        return clamp(MotionLayer(Clip.nextId(), t.id, atMs, atMs + len, y = t.defaultY), projectMs)
    }

    /** Внутри проекта и не короче минимума; если в конце места нет — начало сдвигается назад. */
    fun clamp(l: MotionLayer, projectMs: Long): MotionLayer {
        val total = projectMs.coerceAtLeast(MIN_MS)
        val len = l.lengthMs.coerceIn(MIN_MS, total)
        val start = l.startMs.coerceIn(0L, total - len)
        return l.copy(
            startMs = start, endMs = start + len,
            x = l.x.coerceIn(-0.5f, 0.5f), y = l.y.coerceIn(-0.5f, 0.5f), scale = l.scale.coerceIn(0.3f, 3f),
        )
    }

    fun clampAll(list: List<MotionLayer>, projectMs: Long): List<MotionLayer> =
        list.filter { it.startMs < projectMs }.map { clamp(it, projectMs) }

    fun duplicate(list: List<MotionLayer>, id: Long, projectMs: Long): List<MotionLayer> {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return list
        val src = list[i]
        val copy = clamp(src.copy(id = Clip.nextId(), startMs = src.endMs, endMs = src.endMs + src.lengthMs), projectMs)
        return list.toMutableList().apply { add(i + 1, copy) }
    }

    /** Другой шаблон: тексты и цвета с теми же ключами переходят в новый. */
    fun switchTemplate(l: MotionLayer, templateId: String): MotionLayer {
        val doc = MotionTemplates.byId(templateId).build(l.lengthMs)
        return l.copy(
            templateId = templateId,
            texts = l.texts.filterKeys { it in doc.texts },
            colors = l.colors.filterKeys { it in doc.colors },
        )
    }

    /** Документ слоя: шаблон под длину слоя + правки пользователя поверх. */
    fun docOf(l: MotionLayer): MgDoc {
        val base = MotionTemplates.byId(l.templateId).build(l.lengthMs)
        val doc = base.copy(
            texts = base.texts + l.texts.filterKeys { it in base.texts },
            colors = base.colors + l.colors.filterKeys { it in base.colors },
        )
        return if (l.glow) doc.copy(els = doc.els.map { if (it.kind == MgKind.TEXT) it.copy(glow = true) else it }) else doc
    }

    fun visibleAt(list: List<MotionLayer>, ms: Long): List<MotionLayer> = list.filter { ms >= it.startMs && ms < it.endMs }

    /** Название слоя для таймлайна: первый текст, иначе имя шаблона. */
    fun title(l: MotionLayer): String {
        val doc = docOf(l)
        val first = doc.texts.values.firstOrNull { it.isNotBlank() }
        return first?.replace('\n', ' ') ?: MotionTemplates.byId(l.templateId).title
    }

    // ---- Сохранение ----

    fun toJson(l: MotionLayer): JSONObject = JSONObject().apply {
        put("id", l.id); put("t", l.templateId); put("s", l.startMs); put("e", l.endMs)
        if (l.texts.isNotEmpty()) put("texts", JSONObject().also { o -> l.texts.forEach { (k, v) -> o.put(k, v) } })
        if (l.colors.isNotEmpty()) put("colors", JSONObject().also { o -> l.colors.forEach { (k, v) -> o.put(k, v) } })
        if (l.x != 0f) put("x", l.x.toDouble())
        if (l.y != 0f) put("y", l.y.toDouble())
        if (l.scale != 1f) put("sc", l.scale.toDouble())
        if (l.glow) put("glow", true)
    }

    fun fromJson(o: JSONObject): MotionLayer? {
        val t = o.optString("t", "")
        if (MotionTemplates.find(t) == null) return null
        fun strMap(j: JSONObject?): Map<String, String> = j?.keys()?.asSequence()?.associateWith { j.getString(it) } ?: emptyMap()
        fun intMap(j: JSONObject?): Map<String, Int> = j?.keys()?.asSequence()?.associateWith { j.getInt(it) } ?: emptyMap()
        return MotionLayer(
            id = Clip.nextId(), templateId = t,
            startMs = o.getLong("s"), endMs = o.getLong("e"),
            texts = strMap(o.optJSONObject("texts")), colors = intMap(o.optJSONObject("colors")),
            x = o.optDouble("x", 0.0).toFloat(), y = o.optDouble("y", 0.0).toFloat(),
            scale = o.optDouble("sc", 1.0).toFloat(), glow = o.optBoolean("glow", false),
        )
    }

    fun listToJson(list: List<MotionLayer>): JSONArray = JSONArray().also { a -> list.forEach { a.put(toJson(it)) } }

    fun listFromJson(a: JSONArray?): List<MotionLayer> {
        if (a == null) return emptyList()
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { fromJson(it) } }
    }
}
