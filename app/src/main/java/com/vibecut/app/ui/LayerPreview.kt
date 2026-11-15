package com.vibecut.app.ui

import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.vibecut.app.model.OverlayClip
import com.vibecut.app.model.Transform
import kotlinx.coroutines.delay
import kotlin.math.abs

/** За сколько мс до начала слоя готовим плеер. */
private const val LAYER_LEAD_MS = 400L

/** Допустимое расхождение плеера с проектом, мс. */
private const val LAYER_DRIFT_MS = 80L

/**
 * Слои видео в превью: по одному плееру на дорожку (row), каждый показывает слой своей дорожки, активный
 * под плейхедом, с его положением и прозрачностью. Рисуется внутри рамки 9:16 поверх основного видео, снизу вверх по row.
 * videoEffects — эффекты для плееров слоёв (живой цветокор), ставятся один раз до первого prepare.
 */
@Composable
fun LayerPreview(
    layers: List<OverlayClip>,
    positionMs: () -> Long,
    playing: Boolean,
    videoEffects: List<Effect>,
    selectedId: Long?,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        // Пустая дорожка выпадает из композиции — плеер освобождается; снизу вверх по row.
        for (row in 0 until OverlayClip.MAX_ROWS) {
            val rowLayers = layers.filter { it.row == row }.sortedBy { it.atMs }
            if (rowLayers.isNotEmpty()) {
                androidx.compose.runtime.key(row) {
                    LayerRowPlayer(rowLayers, positionMs, playing, videoEffects, selectedId)
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun LayerRowPlayer(
    rowLayers: List<OverlayClip>,
    positionMs: () -> Long,
    playing: Boolean,
    videoEffects: List<Effect>,
    selectedId: Long?,
) {
    val context = LocalContext.current
    var videoSize by remember { mutableStateOf(VideoSize.UNKNOWN) }
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            if (videoEffects.isNotEmpty()) setVideoEffects(videoEffects)
        }
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
            }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.release()
        }
    }

    var alpha by remember { mutableFloatStateOf(0f) }
    var shownId by remember { mutableStateOf<Long?>(null) }
    var motion by remember { mutableStateOf(Transform()) }
    val curLayers by rememberUpdatedState(rowLayers)
    val curPlaying by rememberUpdatedState(playing)

    LaunchedEffect(player) {
        var loaded: OverlayClip? = null // слой, под который сейчас подготовлен плеер
        while (true) {
            val pos = positionMs()
            val ls = curLayers
            val active = ls.firstOrNull { it.activeAt(pos) }
            val upcoming = if (active == null) {
                ls.filter { it.atMs > pos && it.atMs - pos <= LAYER_LEAD_MS }.minByOrNull { it.atMs }
            } else null
            val target = active ?: upcoming
            if (target == null) {
                if (player.isPlaying) player.pause()
                alpha = 0f
            } else {
                val l = loaded
                if (l == null || l.id != target.id || l.uri != target.uri ||
                    l.startMs != target.startMs || l.endMs != target.endMs
                ) {
                    val item = MediaItem.Builder()
                        .setUri(target.uri)
                        .setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(target.startMs)
                                .setEndPositionMs(target.endMs)
                                .build()
                        )
                        .build()
                    player.setMediaItem(item)
                    player.prepare()
                    player.seekTo(0)
                    player.pause()
                }
                loaded = target
                shownId = target.id
                if (active == null) {
                    // Ещё до слоя: ждём на паузе на первом кадре.
                    if (player.isPlaying) player.pause()
                    alpha = 0f
                } else {
                    val t = (pos - active.atMs).coerceIn(0L, active.lengthMs)
                    motion = active.transformAt(t)
                    alpha = active.opacity.coerceIn(0f, 1f)
                    player.volume = active.volume.coerceIn(0f, 1f)
                    if (curPlaying) {
                        if (abs(player.currentPosition - t) > LAYER_DRIFT_MS) player.seekTo(t)
                        if (!player.isPlaying) player.play()
                    } else {
                        if (player.isPlaying) player.pause()
                        // На паузе ставим кадр точно, чтобы скраб показывал верный кадр.
                        if (player.currentPosition != t) player.seekTo(t)
                    }
                }
            }
            delay(33)
        }
    }

    // Вписываем кадр слоя в рамку 9:16 по его собственному размеру.
    val w = videoSize.width
    val h = videoSize.height
    val ar = if (w > 0 && h > 0) w * videoSize.pixelWidthHeightRatio / h else 9f / 16f
    val fit = if (ar >= 9f / 16f) Modifier.fillMaxWidth().aspectRatio(ar)
    else Modifier.fillMaxHeight().aspectRatio(ar, matchHeightConstraintsFirst = true)
    val selected = selectedId != null && selectedId == shownId

    // TextureView живёт всегда: прозрачность 0 его прячет.
    Box(
        Modifier.fillMaxSize().previewTransform(motion).graphicsLayer { this.alpha = alpha },
        contentAlignment = Alignment.Center
    ) {
        Box(fit) {
            AndroidView(
                factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                modifier = Modifier.fillMaxSize()
            )
            if (selected) Box(Modifier.fillMaxSize().border(1.5.dp, VC.Lime))
        }
    }
}
