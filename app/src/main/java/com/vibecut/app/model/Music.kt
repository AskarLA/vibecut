package com.vibecut.app.model

import android.net.Uri
import androidx.media3.common.MediaItem

/**
 * Музыка проекта. Играет с начала проекта; [startMs] — с какого места трека.
 * Биты хранятся во времени трека, а [beatsInProject] переводит их во время проекта.
 */
data class Music(
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val bpm: Float,
    val beatsMs: List<Long>,
    val envelope: FloatArray,
    val startMs: Long = 0L,
    val volume: Float = 1f,
) {
    /** Сколько миллисекунд проекта покрывает музыка. */
    fun lengthIn(projectMs: Long): Long = (durationMs - startMs).coerceIn(0L, projectMs)

    fun beatsInProject(projectMs: Long): List<Long> =
        beatsMs.map { it - startMs }.filter { it in 0..projectMs }

    fun toMediaItem(projectMs: Long): MediaItem = MediaItem.Builder()
        .setUri(uri)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs)
                .setEndPositionMs(startMs + lengthIn(projectMs))
                .build()
        )
        .build()

    // FloatArray сравнивается по ссылке — этого достаточно для Compose.
    override fun equals(other: Any?) = other is Music && uri == other.uri && startMs == other.startMs &&
        volume == other.volume && beatsMs == other.beatsMs && envelope === other.envelope
    override fun hashCode() = uri.hashCode() * 31 + startMs.hashCode()
}
