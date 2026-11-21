package com.vibecut.app.ai

import com.vibecut.app.model.Motion
import com.vibecut.app.model.MotionLayer
import com.vibecut.app.model.MotionTemplates

/**
 * Анимация по описанию — целиком на телефоне, без сети и без языковой модели:
 * шаблон подбирается по словам, из описания берутся надпись (в кавычках или после двоеточия),
 * число для счётчика, цвета, длительность, место в кадре и «неон».
 * Результат — обычный слой: всё понятое видно в summary и правится вручную.
 */
object MotionPrompt {

    class Result(val layer: MotionLayer, val summary: String)

    private val COLORS: List<Pair<String, Int>> = listOf(
        "красн" to 0xFFFF3B30, "алый" to 0xFFFF3B30, "оранжев" to 0xFFFF9F1C, "жёлт" to 0xFFFFD60A, "желт" to 0xFFFFD60A,
        "золот" to 0xFFFFC23C, "салатов" to 0xFFB6FF3C, "лайм" to 0xFFB6FF3C, "кислотн" to 0xFFB6FF3C, "зелён" to 0xFF2ECC71,
        "зелен" to 0xFF2ECC71, "бирюз" to 0xFF22C7C7, "голуб" to 0xFF4FC3F7, "син" to 0xFF3D5AFE, "фиолет" to 0xFFB26BFF,
        "сиренев" to 0xFFB26BFF, "розов" to 0xFFFF2D95, "малинов" to 0xFFE91E63, "бел" to 0xFFFFFFFF, "чёрн" to 0xFF0B0C08,
        "черн" to 0xFF0B0C08, "сер" to 0xFF8B8F86,
    ).map { (k, v) -> k to v.toInt() }

    private val COLOR_NAMES = mapOf(
        0xFFFF3B30.toInt() to "красный", 0xFFFF9F1C.toInt() to "оранжевый", 0xFFFFD60A.toInt() to "жёлтый",
        0xFFFFC23C.toInt() to "золотой", 0xFFB6FF3C.toInt() to "лаймовый", 0xFF2ECC71.toInt() to "зелёный",
        0xFF22C7C7.toInt() to "бирюзовый", 0xFF4FC3F7.toInt() to "голубой", 0xFF3D5AFE.toInt() to "синий",
        0xFFB26BFF.toInt() to "фиолетовый", 0xFFFF2D95.toInt() to "розовый", 0xFFE91E63.toInt() to "малиновый",
        0xFFFFFFFF.toInt() to "белый", 0xFF0B0C08.toInt() to "чёрный", 0xFF8B8F86.toInt() to "серый",
    )

    /** Слово с основой stem (в начале слова) — чтобы «син» не находился в «косинус». */
    private fun hasStem(text: String, stem: String): Boolean =
        Regex("(^|[^\\p{L}])" + Regex.escape(stem)).containsMatchIn(text)

    /** Подбор шаблона: сумма совпавших основ; у переходов — отдельная логика (слово «переход» + вид). */
    fun pickTemplate(p: String): String {
        if (hasStem(p, "переход") || hasStem(p, "шторк")) {
            return when {
                hasStem(p, "круг") -> "tr_circle"
                hasStem(p, "полос") -> "tr_bars"
                else -> "tr_wipe"
            }
        }
        var best = "title_pop"
        var bestScore = 0
        for (t in MotionTemplates.all) {
            if (t.category == "Переходы") continue
            val score = t.keywords.sumOf { k -> if (if (k.contains(' ')) p.contains(k) else hasStem(p, k)) k.length else 0 }
            if (score > bestScore) { bestScore = score; best = t.id }
        }
        return best
    }

    /** Текст в кавычках «...», "...", '...' или после двоеточия / тире. */
    fun quoted(raw: String): List<String> {
        val res = Regex("[«\"“']([^»\"”']{1,120})[»\"”']").findAll(raw).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
        if (res.isNotEmpty()) return res
        val after = Regex("[:—]\\s*(.+)$").find(raw)?.groupValues?.get(1)?.trim()
        return if (after.isNullOrEmpty()) emptyList() else listOf(after)
    }

    /** Число с множителем: «10к», «1.5 млн», «250 000». null — числа нет. */
    fun number(p: String): String? {
        val m = Regex("(\\d+(?:[.,]\\d+)?(?:[ \\u00A0]\\d{3})*)\\s*(к|k|тыс|млн|m|млрд)?(?![\\p{L}])").findAll(p)
            .firstOrNull { !Regex("^\\s*(сек|с(?!\\p{L}))").containsMatchIn(p.substring(it.range.last + 1)) } ?: return null
        val base = m.groupValues[1].replace(" ", "").replace(" ", "").replace(',', '.').toDoubleOrNull() ?: return null
        val mul = when (m.groupValues[2]) {
            "к", "k", "тыс" -> 1_000.0
            "млн", "m" -> 1_000_000.0
            "млрд" -> 1_000_000_000.0
            else -> 1.0
        }
        val v = (base * mul).toLong()
        val s = v.toString()
        return s.reversed().chunked(3).joinToString(" ").reversed()
    }

    fun parse(prompt: String, atMs: Long, projectMs: Long): Result {
        val raw = prompt.trim()
        val p = raw.lowercase()
        val tid = pickTemplate(p)
        val t = MotionTemplates.byId(tid)
        val notes = ArrayList<String>()
        notes += "шаблон «${t.title}»"

        // Длительность: «5 секунд», «3 с», «2.5 сек».
        val sec = Regex("(\\d+(?:[.,]\\d+)?)\\s*(секунд\\p{L}*|сек|с)(?![\\p{L}])").find(p)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        val len = sec?.let { (it * 1000).toLong().coerceIn(Motion.MIN_MS, 30_000L) }
        if (len != null) notes += "длина ${"%.1f".format(len / 1000f)} с"

        var layer = Motion.newLayer(tid, atMs, projectMs, len)
        val doc = Motion.docOf(layer)
        val textKeys = doc.texts.keys.toList()
        val texts = HashMap<String, String>()

        // Надписи: по порядку в ключи шаблона; у списка — пункты через запятую.
        val q = quoted(raw).filterNot { tid.startsWith("counter") && it.any(Char::isDigit) && it.length < 14 }
        if (tid == "list3" && q.size == 1 && q.first().contains(',')) {
            q.first().split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).forEachIndexed { i, s -> texts["item${i + 1}"] = s }
        } else {
            val free = textKeys.filterNot { it == "count" }
            q.zip(free).forEach { (s, k) -> texts[k] = s }
        }
        if ("count" in textKeys) number(p)?.let { n ->
            // Валюта и «+» из описания идут к числу.
            val tail = when {
                p.contains("₽") || hasStem(p, "рубл") -> " ₽"
                p.contains("$") || hasStem(p, "доллар") -> " $"
                p.contains("+") -> "+"
                else -> ""
            }
            texts["count"] = n + tail
        }
        if (texts.isNotEmpty()) notes += "текст: " + texts.values.joinToString(" / ") { "«$it»" }

        // Цвета: «фон X» / «на X фоне» — фон, остальные по порядку: основной, акцент.
        val colors = HashMap<String, Int>()
        val found = ArrayList<Pair<Int, Int>>() // позиция в тексте, цвет
        for ((stem, col) in COLORS) {
            Regex("(^|[^\\p{L}])" + Regex.escape(stem)).findAll(p).forEach { found += it.range.first to col }
        }
        found.sortBy { it.first }
        val bgAt = found.firstOrNull { (pos, _) ->
            val around = p.substring(maxOf(0, pos - 12), minOf(p.length, pos + 24))
            around.contains("фон")
        }
        if (bgAt != null && "bg" in doc.colors) colors["bg"] = bgAt.second
        val rest = found.filter { it != bgAt }.map { it.second }.distinct()
        val order = listOf("primary", "accent").filter { it in doc.colors }
        rest.zip(order).forEach { (col, k) -> colors[k] = col }
        if (colors.isNotEmpty()) notes += "цвет: " + colors.values.joinToString(", ") { COLOR_NAMES[it] ?: "свой" }

        val glow = hasStem(p, "неон") || hasStem(p, "свечен") || hasStem(p, "светящ")
        if (glow && tid != "title_neon") notes += "свечение"

        // Место в кадре.
        val y = when {
            hasStem(p, "сверху") || hasStem(p, "вверху") || hasStem(p, "наверх") -> -0.3f
            hasStem(p, "снизу") || hasStem(p, "внизу") -> 0.3f
            hasStem(p, "по центру") || hasStem(p, "в центре") || hasStem(p, "посередин") -> 0f
            else -> layer.y
        }
        if (y != layer.y) notes += if (y < 0) "сверху" else if (y > 0) "снизу" else "по центру"

        layer = Motion.clamp(layer.copy(texts = texts, colors = colors, glow = glow && tid != "title_neon", y = y), projectMs)
        return Result(layer, notes.joinToString(" · ").replaceFirstChar { it.uppercase() })
    }
}
