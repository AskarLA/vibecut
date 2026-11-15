package com.vibecut.app.export

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.vibecut.app.model.Transitions
import kotlin.math.max

// Растворения в экспорте: вторая видеодорожка с продолжением уходящего клипа поверх основной.
// Без слоёв: в Composition она идёт ВТОРОЙ (индекс 1), основная — первой (индекс 0, рисуется поверх).
// Со слоями порядок и альфа другие — см. composeVideo в LayerTrack.kt (там вход 0 тоже сверху).

private const val MAIN_INPUT = 0
private const val OUT_W = 1080
private const val OUT_H = 1920

/** Вторая дорожка для растворений или null, если их нет. itemEffects — эффекты кадра продолжения (вписывание 9:16, положение, цветокор), их даёт Exporter. */
@OptIn(UnstableApi::class)
fun dissolveSequence(
    windows: List<Transitions.DissolveWindow>,
    totalMs: Long,
    itemEffects: (Transitions.DissolveWindow) -> List<Effect>,
): EditedMediaItemSequence? {
    val ws = windows.filter { it.durationMs > 0 }.sortedBy { it.startMs }
    if (ws.isEmpty()) return null
    // Набор типов {VIDEO} уже требует видеодорожку, даже если дорожка начинается с паузы.
    // experimentalSetForceVideoTrack в 1.9.2 только для конструктора без типов (иначе IllegalStateException).
    val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO))
    var cursor = 0L
    for (w in ws) {
        val gap = w.startMs - cursor
        if (gap > 0) b.addGap(gap * 1000)
        val item = MediaItem.Builder()
            .setUri(w.from.uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(w.srcStartMs)
                    .setEndPositionMs(w.srcStartMs + w.durationMs)
                    .build()
            )
            .build()
        b.addItem(
            EditedMediaItem.Builder(item)
                .setRemoveAudio(true)
                .setEffects(Effects(emptyList(), itemEffects(w)))
                .build()
        )
        cursor = max(cursor, w.startMs) + w.durationMs
    }
    // Хвост-пауза, чтобы дорожка не была короче основной.
    if (totalMs > cursor) b.addGap((totalMs - cursor) * 1000)
    return b.build()
}

/** Компоновка: основная дорожка внизу, растворения сверху с прозрачностью по времени; размер кадра 1080×1920. */
@OptIn(UnstableApi::class)
fun dissolveCompositorSettings(windows: List<Transitions.DissolveWindow>): VideoCompositorSettings {
    val ws = windows.filter { it.durationMs > 0 }.sortedBy { it.startMs }
    val opaque: OverlaySettings = StaticOverlaySettings.Builder().build()
    val hidden: OverlaySettings = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
    return object : VideoCompositorSettings {
        override fun getOutputSize(inputSizes: List<Size>): Size = Size(OUT_W, OUT_H)

        // presentationTimeUs — время кадра в композиции (проверено логом: оба входа приходят с одним временем).
        // Основная дорожка (вход 0) рисуется ПОВЕРХ второй (проверено тестом: при прозрачной второй
        // дорожке кадр был чистым B). Поэтому в окне растворения вторая дорожка непрозрачна, а основная
        // становится полупрозрачной: итог = (1 − a)·B + a·A — та же смесь, что в превью.
        override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
            val ms = presentationTimeUs / 1000
            val w = ws.firstOrNull { ms >= it.startMs && ms < it.startMs + it.durationMs }
            if (inputId != MAIN_INPUT) return if (w == null) hidden else opaque
            if (w == null) return opaque
            val a = Transitions.dissolveAlpha(ms - w.startMs, w.durationMs)
            return StaticOverlaySettings.Builder().setAlphaScale(1f - a).build()
        }
    }
}
