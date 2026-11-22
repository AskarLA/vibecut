package com.vibecut.app.export

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.OverlayClip
import com.vibecut.app.model.Transitions

// Видеослои в экспорте.
//
// Порядок рисования в DefaultVideoCompositor (по байткоду drawFrame): кадры берутся в порядке
// индекса входа и рисуются С КОНЦА списка, то есть вход 0 — самый верхний, последний — самый нижний.
// Индекс входа = индекс дорожки в Composition. Поэтому основная дорожка стоит ПОСЛЕДНЕЙ,
// а выше неё: растворения, затем слои от нижнего ряда к верхнему (верхний ряд — индекс 0).
// Прозрачность делается альфой настроек входа; в паузах Transformer вставляет ЧЁРНЫЕ непрозрачные
// кадры, поэтому вне окна слоя альфа = 0.

private val HIDDEN: OverlaySettings = StaticOverlaySettings.Builder().setAlphaScale(0f).build()

/** Ряды слоёв по возрастанию: i-я дорожка из [layerSequences] — это i-й ряд. */
private fun rowsOf(layers: List<OverlayClip>): List<Int> = layers.map { it.row }.distinct().sorted()

/**
 * Видео-дорожки слоёв (по одной на ряд, с паузами), снизу вверх (по возрастанию row).
 * [volume] — аудиообработчики громкости слоя; при volume ≤ 0 звук слоя отключается.
 * [preEffects] — необязательные эффекты ДО вписывания в кадр (нужны тестам; в приложении пусто).
 */
@OptIn(UnstableApi::class)
fun layerSequences(
    layers: List<OverlayClip>,
    totalMs: Long,
    grade: ColorGrade,
    volume: (OverlayClip) -> List<AudioProcessor>,
    /** Размер готового кадра (из параметров экспорта). */
    outW: Int = 1080,
    outH: Int = 1920,
    preEffects: (OverlayClip) -> List<Effect> = { emptyList() },
): List<EditedMediaItemSequence> {
    val out = ArrayList<EditedMediaItemSequence>()
    for (row in rowsOf(layers)) {
        val clips = layers.filter { it.row == row && it.lengthMs > 0 }.sortedBy { it.atMs }
        if (clips.isEmpty()) continue
        val withAudio = clips.any { it.volume > 0f }
        val types = if (withAudio) setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO) else setOf(C.TRACK_TYPE_VIDEO)
        val b = EditedMediaItemSequence.Builder(types)
        var cursor = 0L
        var added = false
        for (c in clips) {
            // Слои одного ряда не должны перекрываться: наехавшее начало обрезаем.
            val cut = (cursor - c.atMs).coerceAtLeast(0L)
            val start = c.startMs + cut
            if (start >= c.endMs) continue
            val at = c.atMs + cut
            if (at > cursor) b.addGap((at - cursor) * 1000)
            val item = MediaItem.Builder()
                .setUri(c.uri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(start)
                        .setEndPositionMs(c.endMs)
                        .build()
                )
                .build()
            // Вписывание 9:16 оставляет прозрачные поля (Transformer чистит кадр в (0,0,0,0)),
            // потом положение по ключам (время кадра — от начала проекта), потом цветокор.
            val fx = ArrayList<Effect>()
            fx += preEffects(c)
            fx += Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT)
            if (c.keyframes.isNotEmpty() || !c.transform.isIdentity) {
                fx += transformEffect { us -> c.transformAt((us / 1000 - c.atMs).coerceAtLeast(0L)) }
            }
            fx += gradeEffects(grade)
            val em = EditedMediaItem.Builder(item)
                .setEffects(Effects(if (c.volume > 0f) volume(c) else emptyList(), fx))
                .setRemoveAudio(c.volume <= 0f)
                .build()
            b.addItem(em)
            cursor = at + (c.endMs - start)
            added = true
        }
        if (!added) continue
        if (totalMs > cursor) b.addGap((totalMs - cursor) * 1000)
        out += b.build()
    }
    return out
}

/**
 * Порядок дорожек и компоновка: [слои сверху вниз..., растворения?, основная].
 * Без слоёв — прежняя проверенная схема (основная первой, растворения вторыми).
 * Музыку лид добавляет в конец списка (аудиодорожка на кадры не влияет).
 * Дорожки [layerSeqs] должны быть получены из [layerSequences] с теми же [layers].
 */
@OptIn(UnstableApi::class)
fun composeVideo(
    main: EditedMediaItemSequence,
    dissolve: EditedMediaItemSequence?,
    dissolveWindows: List<Transitions.DissolveWindow>,
    layers: List<OverlayClip>,
    layerSeqs: List<EditedMediaItemSequence>,
    outW: Int = 1080,
    outH: Int = 1920,
): Pair<List<EditedMediaItemSequence>, VideoCompositorSettings> {
    // Маски наложения (шторки, куб, сдвиг) рисуются альфой старого клипа — он должен лежать НАД основной,
    // как в схеме со слоями. Прежняя схема (основная сверху) годится только для растворений.
    val masked = dissolve != null && dissolveWindows.any { it.durationMs > 0 && !it.type.fadesOverlay }
    if (layerSeqs.isEmpty() && !masked) {
        return if (dissolve != null) listOf(main, dissolve) to dissolveCompositorSettings(dissolveWindows, outW, outH)
        else listOf(main) to VideoCompositorSettings.DEFAULT
    }
    val rows = rowsOf(layers)
    val n = layerSeqs.size
    val list = ArrayList<EditedMediaItemSequence>()
    list += layerSeqs.asReversed()
    if (dissolve != null) list += dissolve
    list += main
    val dissolveIdx = if (dissolve != null) n else -1
    val ws = dissolveWindows.filter { it.durationMs > 0 }.sortedBy { it.startMs }
    val opaque: OverlaySettings = StaticOverlaySettings.Builder().build()
    val settings = object : VideoCompositorSettings {
        override fun getOutputSize(inputSizes: List<Size>): Size = Size(outW, outH)

        override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
            val ms = presentationTimeUs / 1000
            if (inputId < n) {
                // Вход 0 — верхний ряд.
                val row = rows.getOrNull(n - 1 - inputId) ?: return HIDDEN
                val l = layers.firstOrNull { it.row == row && it.activeAt(ms) } ?: return HIDDEN
                // Прозрачность слоя × прозрачность по ключам — так же, как в превью (LayerPreview).
                val a = (l.opacity * l.transformAt((ms - l.atMs).coerceAtLeast(0L)).opacity).coerceIn(0f, 1f)
                return if (a >= 1f) opaque
                else StaticOverlaySettings.Builder().setAlphaScale(a).build()
            }
            if (inputId == dissolveIdx) {
                // Продолжение уходящего клипа лежит НАД основной (там уже входящий клип B):
                // кадр = a·A + (1 − a)·B, a = dissolveAlpha — та же смесь, что в превью.
                val w = ws.firstOrNull { ms >= it.startMs && ms < it.startMs + it.durationMs } ?: return HIDDEN
                val a = Transitions.overlayAlpha(w.type, ms - w.startMs, w.durationMs)
                return StaticOverlaySettings.Builder().setAlphaScale(a).build()
            }
            return opaque
        }
    }
    return list to settings
}
