package com.vibecut.app.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import org.json.JSONObject

/**
 * Язык и тема интерфейса. Тексты в коде остаются русскими (это и есть ключи словаря), а английский
 * подставляется при показе: словарь assets/i18n/en.json, шаблоны с {0} ловят строки с числами и именами.
 * Так не нужно переписывать сотни экранов на ресурсы, а новый русский текст без перевода просто остаётся русским.
 */
object I18n {
    enum class Lang(val label: String) { RU("Русский"), EN("English") }
    enum class Theme(val label: String) { SYSTEM("Как в системе"), DARK("Тёмная"), LIGHT("Светлая") }

    @Volatile var lang = Lang.RU
        private set
    var theme = Theme.SYSTEM
        private set

    private const val PREFS = "vibecut_ui"
    private var exact: Map<String, String> = emptyMap()
    private var patterns: List<Pat> = emptyList()
    private val cache = object : LinkedHashMap<String, String>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 4000
    }

    /** Шаблон: русский текст с местами {n}/%d -> регулярка; en — английский с теми же местами. */
    private class Pat(val prefix: String, val regex: Regex, val slots: List<String>, val en: String, val weight: Int)

    /** Читает настройки до первого кадра: тема нужна уже для цвета окна. */
    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        theme = p.getString("theme", null)?.let { runCatching { Theme.valueOf(it) }.getOrNull() } ?: Theme.SYSTEM
        lang = p.getString("lang", null)?.let { runCatching { Lang.valueOf(it) }.getOrNull() } ?: systemLang(context)
        VC.dark = isDark(context)
        if (lang == Lang.EN && exact.isEmpty()) load(context)
    }

    fun setLang(context: Context, l: Lang) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lang", l.name).apply()
        init(context)
        synchronized(cache) { cache.clear() }
    }

    fun setTheme(context: Context, t: Theme) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("theme", t.name).apply()
        init(context)
    }

    fun isDark(context: Context): Boolean = when (theme) {
        Theme.DARK -> true
        Theme.LIGHT -> false
        Theme.SYSTEM -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    /** Без своей настройки: русский для телефонов на языках СНГ, иначе английский. */
    private fun systemLang(context: Context): Lang {
        val code = context.resources.configuration.locales[0]?.language ?: "ru"
        return if (code in setOf("ru", "uk", "be", "kk", "uz", "ky", "tg", "az", "hy", "ka")) Lang.RU else Lang.EN
    }

    private fun load(context: Context) {
        val json = runCatching { context.assets.open("i18n/en.json").bufferedReader().use { it.readText() } }.getOrNull() ?: return
        val o = JSONObject(json)
        val ex = HashMap<String, String>(o.length() * 2)
        val pats = ArrayList<Pat>()
        val slotRe = Regex("""\{\d+\}|%[-0-9.]*[dsf]""")
        for (key in o.keys()) {
            if (o.isNull(key)) continue
            val en = o.getString(key)
            if (!slotRe.containsMatchIn(key)) { ex[key] = en; continue }
            // Литералы между местами; без русских букв в литералах шаблон бесполезен (только «{0} · {1}»).
            val slots = slotRe.findAll(key).map { it.value }.toList()
            val lits = key.split(slotRe)
            if (lits.none { hasCyr(it) }) continue
            val sb = StringBuilder("^")
            lits.forEachIndexed { i, lit ->
                sb.append(Regex.escape(lit))
                if (i < slots.size) sb.append(if (i == slots.size - 1 && lits.last().isEmpty()) "(.+)" else "(.+?)")
            }
            sb.append("$")
            pats += Pat(lits[0], Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL), slots, en, lits.sumOf { it.length })
            ex[key] = en // на случай, если строку показали как есть
        }
        exact = ex
        patterns = pats.sortedByDescending { it.weight }
    }

    /** Перевод строки для показа. Для русского языка и строк без кириллицы — как есть. */
    fun tr(s: String): String {
        if (lang == Lang.RU || s.isEmpty() || !hasCyr(s)) return s
        synchronized(cache) { cache[s]?.let { return it } }
        val r = translate(s, 0).replace(ONE_PLURAL, "1 $1")
        synchronized(cache) { cache[s] = r }
        return r
    }

    private fun translate(s: String, depth: Int): String {
        if (!hasCyr(s)) return s
        exact[s]?.let { return it }
        val t = s.trim()
        if (t.length != s.length && t.isNotEmpty()) {
            exact[t]?.let { return s.replace(t, it) }
        }
        if (depth > 4) return s
        for (p in patterns) {
            if (!s.startsWith(p.prefix)) continue
            val m = p.regex.matchEntire(s) ?: continue
            return fill(p, m.groupValues.drop(1), depth)
        }
        // Строка склеена из кусков («Эффект · 2 с», «Заголовок: текст») — переводим куски по отдельности.
        for (sep in SEPARATORS) {
            if (!s.contains(sep)) continue
            val parts = s.split(sep)
            val out = parts.map { translate(it, depth + 1) }
            if (out != parts) return out.joinToString(sep)
        }
        // Короткое «число + слово» («3 клипа», «5 дн назад»): слова по отдельности. Только с цифрой,
        // чтобы не перекраивать по словам тексты пользователя.
        if (depth == 0 && s.any { it.isDigit() } && s.count { it == ' ' } in 1..3) {
            val parts = s.split(' ')
            val out = parts.map { exact[it] ?: it }
            if (out != parts) return out.joinToString(" ")
        }
        return s
    }

    private fun fill(p: Pat, values: List<String>, depth: Int): String {
        var out = p.en
        // {n}: по номеру; %d/%s: по порядку среди %-мест.
        val pct = ArrayList<String>()
        p.slots.forEachIndexed { i, slot ->
            val v = translate(values.getOrElse(i) { "" }, depth + 1)
            if (slot.startsWith("{")) out = out.replace(slot, v) else pct += v
        }
        if (pct.isNotEmpty()) {
            var k = 0
            out = Regex("""%[-0-9.]*[dsf]""").replace(out) { m -> pct.getOrElse(k++) { m.value } }
        }
        return out
    }

    /** «1 clips» после склеенных русских форм -> «1 clip». */
    private val ONE_PLURAL = Regex("""(?<![\d.,])1 (clip|layer|keyframe|key|effect|project|video|moment|shot|track|beat|transition|word|second|minute|frame|phrase|file|template|preset|cut|slot|item|short|day|hour|photo|line)s\b""")

    private val SEPARATORS = listOf("\n", " · ", " — ", " – ", ": ", ". ", ", ", " / ", " (")

    private fun hasCyr(s: String): Boolean {
        for (c in s) if (c in 'Ѐ'..'ӿ') return true
        return false
    }
}

/** Короткий вызов перевода для мест, где текст идёт не через Text (тосты, подписи на Canvas). */
fun tr(s: String): String = I18n.tr(s)

// Обёртки над Material3 Text: весь интерфейс импортирует их вместо material3.Text, и перевод
// происходит в одном месте. Подписи совпадают с Material3 1.4 (проверено по jar).

@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    autoSize: TextAutoSize? = null,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
) = androidx.compose.material3.Text(
    I18n.tr(text), modifier, color, autoSize, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing,
    textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, onTextLayout, style,
)

/** Размеченный текст (субтитры, караоке) — это содержимое пользователя, его не переводим. */
@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    autoSize: TextAutoSize? = null,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    inlineContent: Map<String, InlineTextContent> = mapOf(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) = androidx.compose.material3.Text(
    text, modifier, color, autoSize, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing,
    textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, inlineContent, onTextLayout, style,
)
