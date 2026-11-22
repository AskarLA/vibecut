package com.vibecut.app.ui

import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.vibecut.app.model.Transform
import com.vibecut.app.model.Transitions
import kotlinx.coroutines.delay
import kotlin.math.abs

/** За сколько мс до окна готовим второй плеер, чтобы первый кадр был уже декодирован. */
private const val DISSOLVE_LEAD_MS = 300L

/** Допустимое расхождение плеера с проектом, мс. */
private const val DISSOLVE_DRIFT_MS = 80L

/**
 * Растворение в превью: пока плейхед внутри окна, поверх основного видео второй плеер показывает
 * продолжение уходящего клипа и тает. Вне окон ничего не рисует и ничего не декодирует.
 * videoEffects — эффекты для второго плеера (живой цветокор), их даёт редактор; ставятся до prepare.
 */
@OptIn(UnstableApi::class)
@Composable
fun DissolvePreview(
    windows: List<Transitions.DissolveWindow>,
    positionMs: () -> Long,
    playing: Boolean,
    videoEffects: List<Effect>,
    fit: Modifier,
    modifier: Modifier = Modifier,
    /** Пропорция кадра проекта — для масок и 3D-граней наложения. */
    frameAspect: Float = 9f / 16f,
    /** Эффекты GPU сломались — без шейдера наложения (виды с маской покажутся как растворение). */
    noShader: Boolean = false,
) {
    val context = LocalContext.current
    // Окно, которое сейчас в плеере: шейдер наложения читает его на GL-потоке.
    val loadedRef = remember { java.util.concurrent.atomic.AtomicReference<Transitions.DissolveWindow?>(null) }
    val player = remember(frameAspect, noShader) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f // звук идёт из основного плеера
            // Тот же шейдер наложения, что в экспорте; время кадра в превью — от начала исходника.
            val overlap = if (noShader) emptyList() else listOf<Effect>(com.vibecut.app.export.OverlapGlEffect(frameAspect, premultiplied = true) { us ->
                loadedRef.get()?.let { w -> w.overlapAt(us / 1000 - w.srcStartMs) }
            })
            val all = overlap + videoEffects
            if (all.isNotEmpty()) setVideoEffects(all)
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }

    var alpha by remember { mutableFloatStateOf(0f) }
    var motion by remember { androidx.compose.runtime.mutableStateOf(Transform()) }
    val curWindows by rememberUpdatedState(windows)
    val curPlaying by rememberUpdatedState(playing)

    LaunchedEffect(player) {
        var loaded: Transitions.DissolveWindow? = null // окно, для которого сейчас подготовлен плеер
        while (true) {
            val pos = positionMs()
            val ws = curWindows
            val inside = ws.firstOrNull { pos >= it.startMs && pos < it.startMs + it.durationMs }
            val upcoming = ws.firstOrNull { pos < it.startMs && it.startMs - pos <= DISSOLVE_LEAD_MS }
            val w = inside ?: upcoming
            if (w == null) {
                // Вне окон: тишина и ничего не декодируем.
                if (player.isPlaying) player.pause()
                if (loaded != null) {
                    player.clearMediaItems()
                    loaded = null
                    loadedRef.set(null)
                }
                alpha = 0f
            } else {
                if (loaded != w) {
                    val item = MediaItem.Builder()
                        .setUri(w.from.uri)
                        .setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(w.srcStartMs)
                                .setEndPositionMs(w.srcStartMs + w.durationMs)
                                .build()
                        )
                        .build()
                    player.setMediaItem(item)
                    player.prepare()
                    player.seekTo(0)
                    player.pause()
                    loaded = w
                    loadedRef.set(w)
                    motion = w.motion
                }
                if (inside == null) {
                    // Ещё до окна: держим на паузе на первом кадре.
                    if (player.isPlaying) player.pause()
                    alpha = 0f
                } else {
                    val t = (pos - w.startMs).coerceIn(0L, w.durationMs)
                    // Растворения тают целиком; у шторок, куба и сдвига прозрачность рисует маска шейдера.
                    alpha = if (noShader) Transitions.dissolveAlpha(t, w.durationMs) else Transitions.overlayAlpha(w.type, t, w.durationMs)
                    if (curPlaying) {
                        if (abs(player.currentPosition - t) > DISSOLVE_DRIFT_MS) player.seekTo(t)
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

    // TextureView живёт всегда: пересоздание поверхности дорого, прозрачность 0 его прячет.
    Box(modifier.previewTransform(motion).graphicsLayer { this.alpha = alpha }) {
        androidx.compose.ui.viewinterop.AndroidView(
            // Не непрозрачный: альфа маски показывает основной плеер под ним.
            factory = { ctx -> TextureView(ctx).also { it.isOpaque = false; player.setVideoTextureView(it) } },
            modifier = fit
        )
    }
}
