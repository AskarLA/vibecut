package com.vibecut.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.max

/** Общий кэш кадров-миниатюр: ключ — uri + время, округлённое до 250 мс. */
object ThumbCache {
    private const val STEP_MS = 250L
    private const val THUMB_W = 64
    private const val THUMB_H = 114

    private val cache = LruCache<String, Bitmap>(200)
    private val retrievers = HashMap<String, MediaMetadataRetriever>()

    /** Растёт при каждом новом кадре — composable читает его и перерисовывается. */
    var version by mutableIntStateOf(0)
        private set

    fun roundMs(ms: Long): Long = (ms / STEP_MS) * STEP_MS
    private fun key(uri: Uri, ms: Long) = "$uri#${roundMs(ms)}"

    fun get(uri: Uri, ms: Long): Bitmap? = synchronized(cache) { cache.get(key(uri, ms)) }

    /** Грузит кадр (вызывать на IO). Один retriever на uri, доступ к нему под замком. */
    suspend fun load(context: Context, uri: Uri, ms: Long) {
        if (get(uri, ms) != null) return
        val bmp = withContext(Dispatchers.IO) {
            coroutineContext.ensureActive()
            synchronized(retrievers) {
                try {
                    val r = retrievers.getOrPut(uri.toString()) {
                        // Старые retriever'ы освобождаем, чтобы не копить декодеры.
                        if (retrievers.size >= 6) {
                            retrievers.values.forEach { runCatching { it.release() } }
                            retrievers.clear()
                        }
                        MediaMetadataRetriever().apply { setDataSource(context.applicationContext, uri) }
                    }
                    val us = roundMs(ms) * 1000L
                    if (Build.VERSION.SDK_INT >= 27) {
                        r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, THUMB_W, THUMB_H)
                    } else {
                        r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let {
                            val h = max(1, it.height * THUMB_W / max(1, it.width))
                            Bitmap.createScaledBitmap(it, THUMB_W, h, true).also { s -> if (s !== it) it.recycle() }
                        }
                    }
                } catch (e: Exception) {
                    null
                }
            }
        }
        if (bmp != null) {
            synchronized(cache) { cache.put(key(uri, ms), bmp) }
            version++
        }
    }
}

/** Кадры-миниатюры вдоль куска видео [srcStartMs, srcEndMs) шириной width: плитки по высоте, кадры из кэша. */
@Composable
fun Filmstrip(uri: Uri, srcStartMs: Long, srcEndMs: Long, width: Dp, height: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val tileW = height * 9f / 16f
    val count = if (width.value <= 0f) 0 else ceil(width.value / tileW.value).toInt().coerceIn(1, 80)
    val span = (srcEndMs - srcStartMs).coerceAtLeast(1L)
    fun timeOf(i: Int) = srcStartMs + (span * (i + 0.5f) / count).toLong()

    // Грузим по очереди слева направо; смена куска отменяет прежнюю загрузку.
    LaunchedEffect(uri, srcStartMs, srcEndMs, count) {
        for (i in 0 until count) ThumbCache.load(context, uri, timeOf(i))
    }

    val v = ThumbCache.version // подписка на появление новых кадров
    Row(modifier.width(width).height(height).clipToBounds().background(VC.Card)) {
        for (i in 0 until count) {
            val bmp = remember(v, uri, i, srcStartMs, srcEndMs, count) { ThumbCache.get(uri, timeOf(i)) }
            Box(Modifier.width(tileW).fillMaxHeight().background(VC.Bg)) {
                if (bmp != null) {
                    Image(
                        bmp.asImageBitmap(), null,
                        modifier = Modifier.width(tileW).fillMaxHeight(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
        }
    }
}
