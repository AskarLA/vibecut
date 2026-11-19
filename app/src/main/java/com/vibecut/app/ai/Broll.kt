package com.vibecut.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.vibecut.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Вставки из бесплатных стоков (как B-roll): поиск видео по словам из речи и скачивание.
 * Источник — Pixabay (ключ PIXABAY_KEY), а если его нет — Pexels (PEXELS_KEY); оба бесплатны и для коммерческих
 * роликов, условие обоих API — показывать, откуда видео. Ключи — из local.properties (не в git).
 * В запрос уходят только слова поиска.
 */
object Broll {
    private const val API = "https://api.pexels.com/videos/search"
    private const val PIXABAY_API = "https://pixabay.com/api/videos/"

    private val usePixabay: Boolean get() = BuildConfig.PIXABAY_KEY.isNotBlank()
    val hasKey: Boolean get() = usePixabay || BuildConfig.PEXELS_KEY.isNotBlank()

    /** Чьи видео показываем — для подписи под результатами. */
    val sourceName: String get() = if (usePixabay) "Pixabay" else "Pexels"

    class Video(
        val id: Long,
        val thumbUrl: String,
        val fileUrl: String,
        val durationSec: Int,
        val author: String,
        val pageUrl: String,
        /** Ширина/высота файла: горизонтальный ролик вставка растянет на весь вертикальный кадр. */
        val width: Int = 0,
        val height: Int = 0,
    ) {
        val aspect: Float get() = if (width > 0 && height > 0) width.toFloat() / height else 9f / 16f
    }

    /**
     * Поиск: вертикальные ролики, язык запроса — locale (Pexels понимает запросы на русском и других языках).
     * Возвращает до perPage роликов, у каждого — файл не больше ~1080×1920, чтобы быстро качался.
     */
    suspend fun search(query: String, locale: String = "ru-RU", perPage: Int = 12): List<Video> = withContext(Dispatchers.IO) {
        check(hasKey) { "Нет ключа стоков" }
        if (usePixabay) return@withContext searchPixabay(query, locale.substringBefore('-'), perPage)
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val url = URL("$API?query=$q&orientation=portrait&size=medium&per_page=$perPage&locale=$locale")
        val c = (url.openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", BuildConfig.PEXELS_KEY)
            connectTimeout = 10_000
            readTimeout = 15_000
        }
        try {
            val code = c.responseCode
            if (code == 401 || code == 403) error("Ключ Pexels не подошёл — проверьте PEXELS_KEY")
            if (code == 429) error("Лимит Pexels на этот час исчерпан, попробуйте позже")
            if (code != 200) error("Pexels ответил кодом $code")
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val arr = json.optJSONArray("videos") ?: return@withContext emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val v = arr.getJSONObject(i)
                val files = v.optJSONArray("video_files") ?: return@mapNotNull null
                // Файл: вертикальный, высота от 960 и не больше 1920 — самый маленький из подходящих.
                val cand = (0 until files.length()).map { files.getJSONObject(it) }
                    .filter { it.optString("file_type") == "video/mp4" && it.optInt("height") >= it.optInt("width") }
                val pick = cand.filter { it.optInt("height") in 960..1920 }.minByOrNull { it.optInt("height") }
                    ?: cand.minByOrNull { kotlin.math.abs(it.optInt("height") - 1280) } ?: return@mapNotNull null
                Video(
                    id = v.getLong("id"),
                    thumbUrl = v.optString("image"),
                    fileUrl = pick.getString("link"),
                    durationSec = v.optInt("duration"),
                    author = v.optJSONObject("user")?.optString("name").orEmpty(),
                    pageUrl = v.optString("url"),
                    width = pick.optInt("width"), height = pick.optInt("height"),
                )
            }
        } finally {
            c.disconnect()
        }
    }

    /**
     * Pixabay: язык запроса — lang («ru»), вертикальных фильтров у видео нет, поэтому берём любые и
     * вставка потом растягивает кадр на весь экран. Файл — «medium» (обычно 1280–1920 по длинной стороне).
     */
    private fun searchPixabay(query: String, lang: String, perPage: Int): List<Video> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val url = URL("$PIXABAY_API?key=${BuildConfig.PIXABAY_KEY}&q=$q&lang=$lang&per_page=${perPage.coerceIn(3, 200)}&safesearch=true")
        val c = (url.openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 15_000 }
        try {
            val code = c.responseCode
            if (code == 400 || code == 401 || code == 403) error("Ключ Pixabay не подошёл — проверьте PIXABAY_KEY")
            if (code == 429) error("Лимит Pixabay исчерпан — подождите минуту")
            if (code != 200) error("Pixabay ответил кодом $code")
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val arr = json.optJSONArray("hits") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val v = arr.getJSONObject(i)
                val vids = v.optJSONObject("videos") ?: return@mapNotNull null
                val pick = listOf("medium", "small", "large").mapNotNull { vids.optJSONObject(it) }
                    .firstOrNull { it.optString("url").isNotBlank() } ?: return@mapNotNull null
                Video(
                    id = v.getLong("id"),
                    thumbUrl = pick.optString("thumbnail").ifBlank { vids.optJSONObject("tiny")?.optString("thumbnail").orEmpty() },
                    fileUrl = pick.getString("url"),
                    durationSec = v.optInt("duration"),
                    author = v.optString("user"),
                    pageUrl = v.optString("pageURL"),
                    width = pick.optInt("width"), height = pick.optInt("height"),
                )
            }
        } finally {
            c.disconnect()
        }
    }

    /** Превью ролика (уменьшенное), null — не загрузилось. */
    suspend fun thumb(url: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 15_000 }
            try {
                val o = BitmapFactory.Options().apply { inSampleSize = 4 }
                c.inputStream.use { BitmapFactory.decodeStream(it, null, o) }
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }

    /** Скачивает ролик в filesDir/broll (повторно не качает). Прогресс 0..1. */
    suspend fun download(context: Context, v: Video, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "broll").apply { mkdirs() }
        val out = File(dir, "${sourceName.lowercase()}_${v.id}.mp4")
        if (out.isFile && out.length() > 0) { onProgress(1f); return@withContext out }
        val tmp = File(out.path + ".part")
        val c = (URL(v.fileUrl).openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 30_000 }
        try {
            val total = c.contentLengthLong
            c.inputStream.use { input ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            check(tmp.renameTo(out)) { "Не удалось сохранить ролик" }
            out
        } finally {
            c.disconnect()
            tmp.delete()
        }
    }

    private val STOP = setOf(
        "это", "этот", "эта", "эти", "того", "потому", "который", "которая", "когда", "тоже", "очень", "просто",
        "чтобы", "если", "может", "были", "было", "будет", "есть", "вообще", "сейчас", "только", "можно", "нужно",
        "какой", "такой", "своей", "кстати", "значит", "короче", "типа", "потом", "здесь", "тогда", "вот", "ведь",
        "понимаешь", "знаешь", "конечно", "наверное", "например", "реально", "кажется", "действительно",
        "that", "this", "with", "from", "have", "were", "they", "there", "would", "about", "really", "just",
    )

    // Окончания глаголов и наречий: показать в стоке можно предмет («телефон»), а не «сидел» или «постоянно».
    private val VERB_ADV = listOf("ться", "тся", "ешь", "ишь", "ете", "ите", "ть", "ет", "ит", "ют", "ят", "ат", "ла", "ли", "ло", "л", "но", "ко", "ро", "ing", "ly")

    /** Слова для поиска из фразы: 1–2 значимых слова (от 4 букв), предметы раньше глаголов и наречий. */
    fun keywords(text: String): List<String> =
        text.lowercase().split(' ', ',', '.', '!', '?', ';', ':', '«', '»', '"', '—', '-')
            .map { it.trim() }.filter { it.length >= 4 && it !in STOP && it.any(Char::isLetter) }
            .distinct()
            .sortedByDescending { w -> w.length - if (VERB_ADV.any { w.endsWith(it) }) 8 else 0 }
            .take(2)
}
