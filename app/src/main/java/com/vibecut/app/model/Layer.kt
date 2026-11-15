package com.vibecut.app.model

import android.net.Uri

/**
 * Видео на слое над основной дорожкой (как дорожки в CapCut/Premiere): своё место на шкале,
 * своё положение в кадре и прозрачность. Кусок исходника — [startMs, endMs), скорость обычная.
 */
data class OverlayClip(
    val id: Long = Clip.nextId(),
    val uri: Uri,
    val sourceMs: Long,
    val startMs: Long = 0L,
    val endMs: Long = sourceMs,
    /** Где слой начинается на шкале проекта, мс. */
    val atMs: Long,
    /** Дорожка слоя: 0 — сразу над основной, выше — поверх неё. */
    val row: Int = 0,
    /** Положение в кадре, если нет ключей. */
    val transform: Transform = Transform.IDENTITY,
    /** Ключи положения; время — от начала слоя. Если есть, transform не используется. */
    val keyframes: List<Keyframe> = emptyList(),
    /** Непрозрачность 0..1. */
    val opacity: Float = 1f,
    /** Громкость звука слоя 0..1; по умолчанию звук слоя выключен — звучит основная дорожка и музыка. */
    val volume: Float = 0f,
) {
    val lengthMs: Long get() = endMs - startMs
    /** Конец слоя на шкале проекта. */
    val endAtMs: Long get() = atMs + lengthMs

    /** Положение в момент layerMs от начала слоя. */
    fun transformAt(layerMs: Long): Transform =
        if (keyframes.isEmpty()) transform else Keyframes.at(keyframes, layerMs)

    /** Виден ли слой в момент проекта posMs. */
    fun activeAt(posMs: Long): Boolean = posMs >= atMs && posMs < endAtMs

    companion object {
        /** Больше трёх слоёв телефон не потянет: каждый слой — ещё один декодер видео в превью. */
        const val MAX_ROWS = 3
    }
}
