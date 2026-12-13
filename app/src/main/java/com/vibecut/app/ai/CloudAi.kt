package com.vibecut.app.ai

import com.vibecut.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Облачный ИИ (Gemini) для «Лучших моментов»: читает расшифровку кандидатов и оценивает каждого как отдельный
 * шортс, плюс придумывает ему название. Ключ — GEMINI_KEY в local.properties (вне git).
 * Уходит только текст расшифровки выбранных кусков: само видео с телефона не отправляется.
 * Временное решение для проверки: ключ лежит в APK, перед публикацией запросы надо вести через свой прокси.
 */
object CloudAi {
    // flash-lite: отвечает за секунды и дёшев; старшая flash на тесте думала дольше двух минут.
    private const val MODEL = "gemini-flash-lite-latest"
    private const val API = "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent"

    val hasKey: Boolean get() = BuildConfig.GEMINI_KEY.isNotBlank()

    /** Оценка кандидата: score 1…9, title — название шортса. */
    data class Rating(val score: Float, val title: String)

    /**
     * Один запрос на всех кандидатов: модель видит их рядом и сравнивает между собой.
     * Возвращает список той же длины, что texts; null — кандидата модель пропустила.
     */
    suspend fun rateMoments(texts: List<String>, query: String, english: Boolean): List<Rating?> = withContext(Dispatchers.IO) {
        check(hasKey) { "Нет ключа облачного ИИ" }
        val prompt = buildString {
            append("Ты опытный монтажёр коротких вертикальных видео (Shorts, Reels, TikTok). ")
            append("Ниже куски расшифровки одного длинного видео, каждый — кандидат в отдельный шортс. ")
            append("Оцени каждый от 1 до 9: законченная мысль, понятно без контекста, цепляет с первых слов, есть эмоция или польза. ")
            if (query.isNotBlank()) append("Автор ищет моменты про «${query.trim()}» — такие оценивай выше. ")
            append("Для каждого придумай title — цепляющее название шортса до 6 слов, по смыслу куска, без кликбейта-вранья, без эмодзи и хештегов. ")
            append(if (english) "Titles in English. " else "Названия по-русски. ")
            append("Верни массив объектов {index, score, title} для всех кусков.\n\n")
            texts.forEachIndexed { i, t -> append("[$i] «${t.take(1500)}»\n\n") }
        }
        val item = JSONObject()
            .put("type", "OBJECT")
            .put("properties", JSONObject()
                .put("index", JSONObject().put("type", "INTEGER"))
                .put("score", JSONObject().put("type", "NUMBER"))
                .put("title", JSONObject().put("type", "STRING")))
            .put("required", JSONArray(listOf("index", "score", "title")))
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", JSONObject().put("type", "ARRAY").put("items", item))
                .put("temperature", 0.3))
        parse(post(body), texts.size)
    }

    private fun post(body: JSONObject): JSONObject {
        val c = (URL(API).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", BuildConfig.GEMINI_KEY)
            connectTimeout = 15_000
            readTimeout = 90_000
        }
        try {
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code == 400 || code == 401 || code == 403) error("Ключ облачного ИИ не подошёл")
            if (code == 429) error("Лимит облачного ИИ исчерпан — попробуйте через минуту")
            if (code >= 500) error("Облачный ИИ сейчас перегружен — попробуйте ещё раз")
            if (code != 200) error("Облачный ИИ ответил кодом $code")
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } catch (e: SocketTimeoutException) {
            error("Облачный ИИ не ответил вовремя")
        } catch (e: java.io.IOException) {
            error("Нет интернета для облачного ИИ")
        } finally {
            c.disconnect()
        }
    }

    /** Разбор ответа Gemini: текст первого кандидата — JSON-массив оценок. Чистая функция — её проверяет тест. */
    fun parse(response: JSONObject, n: Int): List<Rating?> {
        val parts = response.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: error("Облачный ИИ вернул пустой ответ")
        val text = (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") }
        val arr = JSONArray(text.trim())
        val out = arrayOfNulls<Rating>(n)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val idx = o.optInt("index", -1)
            if (idx !in 0 until n || out[idx] != null) continue
            val score = o.optDouble("score", Double.NaN)
            if (score.isNaN()) continue
            // Модель иногда пишет название с маленькой буквы — в имени проекта это выглядит небрежно.
            out[idx] = Rating(score.toFloat().coerceIn(1f, 9f), o.optString("title").trim().replaceFirstChar { it.uppercaseChar() })
        }
        return out.toList()
    }
}
