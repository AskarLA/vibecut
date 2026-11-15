package com.vibecut.app.ui

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.provider.FontRequest
import androidx.core.provider.FontsContractCompat
import com.vibecut.app.R
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * Шрифт каталога. Либо системный (systemFamily), либо Google Fonts (googleName) — скачивается
 * через провайдера Google Play Services. Все — с кириллицей.
 */
data class FontEntry(
    val id: String,
    val label: String,
    val systemFamily: String? = null,
    val googleName: String? = null,
    /** Толщина для запроса к Google Fonts. */
    val weight: Int = 400,
)

object Fonts {
    val all: List<FontEntry> = listOf(
        FontEntry("sans", "Обычный", systemFamily = "sans-serif"),
        FontEntry("serif", "С засечками", systemFamily = "serif"),
        FontEntry("mono", "Моноширинный", systemFamily = "monospace"),
        FontEntry("condensed", "Узкий", systemFamily = "sans-serif-condensed"),
        FontEntry("black", "Жирный", systemFamily = "sans-serif-black"),
        FontEntry("cursive", "Рукописный", systemFamily = "cursive"),
        FontEntry("montserrat", "Montserrat", googleName = "Montserrat", weight = 700),
        FontEntry("oswald", "Oswald", googleName = "Oswald", weight = 600),
        FontEntry("russo", "Russo One", googleName = "Russo One"),
        FontEntry("rubik", "Rubik", googleName = "Rubik", weight = 700),
        FontEntry("comfortaa", "Comfortaa", googleName = "Comfortaa", weight = 700),
        FontEntry("lobster", "Lobster", googleName = "Lobster"),
        FontEntry("pacifico", "Pacifico", googleName = "Pacifico"),
        FontEntry("unbounded", "Unbounded", googleName = "Unbounded", weight = 700),
        FontEntry("pangolin", "Pangolin", googleName = "Pangolin"),
        FontEntry("pressstart", "Press Start 2P", googleName = "Press Start 2P"),
        FontEntry("caveat", "Caveat", googleName = "Caveat", weight = 700),
        FontEntry("exo2", "Exo 2", googleName = "Exo 2", weight = 700),
        FontEntry("philosopher", "Philosopher", googleName = "Philosopher", weight = 700),
        FontEntry("ruslan", "Ruslan Display", googleName = "Ruslan Display"),
        FontEntry("yeseva", "Yeseva One", googleName = "Yeseva One"),
        FontEntry("playfair", "Playfair Display", googleName = "Playfair Display", weight = 700),
        FontEntry("amatic", "Amatic SC", googleName = "Amatic SC", weight = 700),
    )

    private val byId = all.associateBy { it.id }
    private val cache = ConcurrentHashMap<String, Typeface>()
    private val styled = ConcurrentHashMap<String, Typeface>()

    /** Растёт при каждой загрузке шрифта: превью читает его в рисовании и перерисовывается. */
    var version by mutableIntStateOf(0)
        private set

    private val thread by lazy { HandlerThread("fonts").also { it.start() } }
    private val handler by lazy { Handler(thread.looper) }

    /** Готовый шрифт или null, если ещё не загружен (системные доступны сразу). */
    fun cached(id: String): Typeface? {
        cache[id]?.let { return it }
        val e = byId[id] ?: return null
        val fam = e.systemFamily ?: return null
        return Typeface.create(fam, Typeface.NORMAL).also { cache[id] = it }
    }

    /** Шрифт с учётом жирности/курсива; пока Google-шрифт не скачан — системный sans. */
    fun styled(id: String, bold: Boolean, italic: Boolean): Typeface {
        val base = cached(id) ?: cached("sans")!!
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        return styled.getOrPut("${if (cache[id] != null) id else "sans"}/$style") { Typeface.create(base, style) }
    }

    /** Загружает шрифт (из кэша, системы или сети). При неудаче — sans, и повторим в следующий раз. */
    suspend fun typeface(context: Context, id: String): Typeface {
        cached(id)?.let { return it }
        val e = byId[id]
        val name = e?.googleName ?: return cached("sans")!!
        val app = context.applicationContext
        val tf = withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine<Typeface?> { cont ->
                val request = FontRequest(
                    "com.google.android.gms.fonts", "com.google.android.gms",
                    "name=$name&weight=${e.weight}&besteffort=true", R.array.com_google_android_gms_fonts_certs,
                )
                val cb = object : FontsContractCompat.FontRequestCallback() {
                    override fun onTypefaceRetrieved(typeface: Typeface) { if (cont.isActive) cont.resume(typeface) }
                    override fun onTypefaceRequestFailed(reason: Int) { if (cont.isActive) cont.resume(null) }
                }
                FontsContractCompat.requestFont(app, request, cb, handler)
            }
        }
        if (tf == null) return cached("sans")!!
        cache[id] = tf
        // Состояние Compose меняем с главного потока.
        Handler(Looper.getMainLooper()).post { version++ }
        return tf
    }

    /** Загружает набор шрифтов заранее: экспорт берёт их синхронно через cached(). */
    suspend fun preload(context: Context, ids: Collection<String>) {
        ids.distinct().forEach { typeface(context, it) }
    }
}
