package com.vibecut.app.model

import java.util.concurrent.atomic.AtomicLong

enum class TextAlignment { LEFT, CENTER, RIGHT }

/** Подсветка звучащего слова: NONE — нет; COLOR — слово цветом выделения; BOX — плашка цвета выделения под словом. */
enum class KaraokeMode { NONE, COLOR, BOX }

/** Анимация появления/исчезновения текста. */
enum class TextAnim(val label: String) {
    NONE("Нет"), FADE("Появление"), POP("Выскок"), SLIDE_UP("Снизу"),
    TYPEWRITER("Печать"), BLUR_IN("Из размытия"), SCALE("Наезд"), BOUNCE("Пружина"),
}

/** Градиентная заливка: angleDeg 0 — слева направо, 90 — сверху вниз. */
data class TextGradient(val from: Int, val to: Int, val angleDeg: Float = 90f)

/**
 * Текстовый слой поверх видео. Время — ПРОЕКТНОЕ (мс).
 * x, y — центр текста в долях кадра от центра: 0,0 — центр, +0.5 — правый/нижний край.
 * size 1f ≈ высота текста 1/14 высоты кадра.
 * Все размеры эффектов (обводка, тень, свечение, отступ фона) — в «em», то есть в долях размера шрифта,
 * чтобы вид не зависел от разрешения кадра.
 * keyframes: время от начала слоя; Transform — добавка: x/y складываются с x/y слоя, scale умножает,
 * rotation прибавляется к rotation слоя.
 */
data class TextLayer(
    val id: Long,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val x: Float = 0f,
    val y: Float = 0f,
    val size: Float = 1f,
    val colorArgb: Int = 0xFFF4F5F0.toInt(),
    val bold: Boolean = true,
    /** Обводка включена (для старых проектов — просто флаг, ширина и цвет ниже). */
    val outline: Boolean = false,
    val shadow: Boolean = true,
    val fontId: String = "sans",
    val italic: Boolean = false,
    val uppercase: Boolean = false,
    /** Межбуквенный интервал, em (−0.1..0.5). */
    val letterSpacing: Float = 0f,
    /** Множитель высоты строки (0.8..2). */
    val lineHeight: Float = 1f,
    val align: TextAlignment = TextAlignment.CENTER,
    val opacity: Float = 1f,
    /** Поворот, градусы по часовой. */
    val rotation: Float = 0f,
    val outlineColor: Int = 0xFF000000.toInt(),
    val outlineWidth: Float = 0.14f,
    val shadowColor: Int = 0xCC000000.toInt(),
    val shadowBlur: Float = 0.12f,
    val shadowDx: Float = 0f,
    val shadowDy: Float = 0.05f,
    val glow: Boolean = false,
    val glowColor: Int = 0xFFB6FF3C.toInt(),
    val glowRadius: Float = 0.3f,
    val boxEnabled: Boolean = false,
    val boxColor: Int = 0xFF000000.toInt(),
    val boxOpacity: Float = 0.6f,
    val boxPadding: Float = 0.3f,
    val boxRadius: Float = 0.25f,
    val gradient: TextGradient? = null,
    val animIn: TextAnim = TextAnim.NONE,
    val animInMs: Long = 500L,
    val animOut: TextAnim = TextAnim.NONE,
    val animOutMs: Long = 500L,
    val keyframes: List<Keyframe> = emptyList(),
    /** Выделенное слово: символы [accentFrom, accentTo) показанного текста рисуются цветом accentColor. -1 — нет. */
    val accentFrom: Int = -1,
    val accentTo: Int = -1,
    val accentColor: Int = 0xFFB6FF3C.toInt(),
    /** Слой — субтитр (из распознавания речи): их правят списком и стилизуют все сразу. */
    val subtitle: Boolean = false,
    /** Начало каждого слова текста (проектные мс) — для караоке; пусто или не совпало по числу слов — делим поровну. */
    val wordTimes: List<Long> = emptyList(),
    /** Номера слов, в которых распознавание не уверено (подсвечиваются только в редакторе). */
    val unsure: List<Int> = emptyList(),
    val karaoke: KaraokeMode = KaraokeMode.NONE,
    /** Эмодзи после текста (автоэмодзи); пусто — нет. */
    val emoji: String = "",
    /** Текст за человеком: рисуется на кадре клипа, а человек по маске нейросети — поверх текста. */
    val behindPerson: Boolean = false,
)

val TEXT_COLORS: List<Int> = listOf(
    0xFFF4F5F0.toInt(),
    0xFFB6FF3C.toInt(),
    0xFF22C7C7.toInt(),
    0xFFFF5C8A.toInt(),
    0xFFFFB020.toInt(),
    0xFF7C5CFF.toInt(),
)

object TextLayers {
    private const val MIN_LEN_MS = 500L
    private const val DEFAULT_LEN_MS = 3000L
    private val counter = AtomicLong(1)

    fun nextId(): Long = counter.getAndIncrement()

    /**
     * Субтитр в стиле шортсов с подкастов: белый жирный текст с тенью чуть ниже центра, без плашки;
     * accent — выделенное цветом слово (символы текста). Этим же видом пользуются «Автосубтитры» и «Лучшие моменты».
     */
    fun subtitle(id: Long, text: String, startMs: Long, endMs: Long, accent: IntRange? = null): TextLayer = TextLayer(
        id = id, text = text, startMs = startMs, endMs = endMs,
        y = 0.14f, size = 0.62f, fontId = "black", bold = true, lineHeight = 0.95f,
        colorArgb = 0xFFFFFFFF.toInt(),
        outline = true, outlineWidth = 0.07f, outlineColor = 0xFF000000.toInt(),
        shadow = true, shadowColor = 0xB3000000.toInt(), shadowBlur = 0.18f, shadowDy = 0.05f,
        uppercase = false, boxEnabled = false,
        accentFrom = accent?.first ?: -1, accentTo = accent?.let { it.last + 1 } ?: -1,
        accentColor = 0xFFB6FF3C.toInt(),
        animIn = TextAnim.POP, animInMs = 120L,
        subtitle = true,
    )

    /**
     * Новый текст слоя с сохранением выделенного слова: если выделенное слово осталось в тексте —
     * выделение переезжает на него, иначе снимается (старые номера символов указывали бы не туда).
     */
    fun withText(l0: TextLayer, text: String): TextLayer {
        // Текст поправили руками — пометки «не уверен» больше не нужны.
        val l = l0.copy(unsure = emptyList())
        if (l.accentFrom < 0 || l.accentTo <= l.accentFrom) return l.copy(text = text)
        val word = l.text.substring(l.accentFrom.coerceIn(0, l.text.length), l.accentTo.coerceIn(0, l.text.length))
        val at = if (word.isBlank()) -1 else text.indexOf(word)
        return if (at < 0) l.copy(text = text, accentFrom = -1, accentTo = -1)
        else l.copy(text = text, accentFrom = at, accentTo = at + word.length)
    }

    /** Стиль одного слоя на все субтитры: текст, время, выделенное слово и ключи у каждого свои. */
    fun applySubtitleStyle(all: List<TextLayer>, style: TextLayer): List<TextLayer> = all.map {
        if (!it.subtitle) it
        else style.copy(
            id = it.id, text = it.text, startMs = it.startMs, endMs = it.endMs,
            accentFrom = it.accentFrom, accentTo = it.accentTo, keyframes = it.keyframes, subtitle = true,
            wordTimes = it.wordTimes, unsure = it.unsure, emoji = it.emoji,
        )
    }

    /** Границы слов (символы) в тексте: слова — куски между пробелами. */
    fun wordRanges(text: String): List<IntRange> {
        val res = ArrayList<IntRange>()
        var i = 0
        while (i < text.length) {
            while (i < text.length && text[i].isWhitespace()) i++
            val s = i
            while (i < text.length && !text[i].isWhitespace()) i++
            if (i > s) res.add(s until i)
        }
        return res
    }

    /**
     * Какое слово звучит в момент timeMs: по wordTimes, а если их нет или число слов изменилось после правки —
     * время слоя делится между словами пропорционально их длине. -1 — слов нет.
     */
    fun activeWord(l: TextLayer, timeMs: Long): Int {
        val ranges = wordRanges(l.text)
        if (ranges.isEmpty()) return -1
        val starts: List<Long> = if (l.wordTimes.size == ranges.size) l.wordTimes else {
            val w = ranges.map { it.last - it.first + 2 }
            val sum = w.sum().toFloat()
            var acc = 0
            ranges.indices.map { i -> (l.startMs + (l.endMs - l.startMs) * acc / sum).toLong().also { acc += w[i] } }
        }
        val i = starts.indexOfLast { it <= timeMs }
        return i.coerceIn(0, ranges.size - 1)
    }

    fun visibleAt(layers: List<TextLayer>, timeMs: Long): List<TextLayer> =
        layers.filter { timeMs >= it.startMs && timeMs < it.endMs && it.text.isNotBlank() }

    fun newAt(timeMs: Long, projectMs: Long): TextLayer {
        val total = projectMs.coerceAtLeast(MIN_LEN_MS)
        val start = timeMs.coerceIn(0L, total - MIN_LEN_MS)
        val end = (start + DEFAULT_LEN_MS).coerceAtMost(total)
        return clamp(TextLayer(nextId(), "Текст", start, end), projectMs)
    }

    /** Держит слой внутри проекта и не даёт ему стать короче 500 мс. */
    fun clamp(layer: TextLayer, projectMs: Long): TextLayer {
        val total = projectMs.coerceAtLeast(MIN_LEN_MS)
        val start = layer.startMs.coerceIn(0L, total - MIN_LEN_MS)
        val end = layer.endMs.coerceIn(start + MIN_LEN_MS, total)
        return layer.copy(
            startMs = start,
            endMs = end,
            x = layer.x.coerceIn(-0.5f, 0.5f),
            y = layer.y.coerceIn(-0.5f, 0.5f),
            size = layer.size.coerceIn(0.3f, 3f),
            letterSpacing = layer.letterSpacing.coerceIn(-0.1f, 0.5f),
            lineHeight = layer.lineHeight.coerceIn(0.8f, 2f),
            opacity = layer.opacity.coerceIn(0f, 1f),
        )
    }
}
