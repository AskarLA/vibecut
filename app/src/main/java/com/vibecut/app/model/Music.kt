package com.vibecut.app.model

import android.net.Uri
import androidx.media3.common.MediaItem
import kotlin.math.abs

/** Один бит трека (время — от начала трека). */
data class Beat(val ms: Long, val strength: Float, val downbeat: Boolean, val manual: Boolean = false)

/** Какие биты показывать и использовать для прилипания и нарезки. */
enum class BeatMode(val title: String) {
    ALL("Каждый бит"),
    STRONG("Сильные доли"),
    OFF("Выкл"),
}

/** Что оставить от трека после разделения на голос и музыку. */
enum class StemMode(val title: String) {
    FULL("Как есть"),
    NO_VOCALS("Без голоса"),
    VOCALS("Только голос"),
}

/**
 * Музыка проекта. Играет с начала проекта; [startMs] — с какого места трека.
 * Биты хранятся во времени трека, а [beatsInProject] переводит их во время проекта.
 */
data class Music(
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val bpm: Float,
    val beats: List<Beat>,
    val envelope: FloatArray,
    val startMs: Long = 0L,
    val volume: Float = 1f,
    val beatMode: BeatMode = BeatMode.ALL,
    val stem: StemMode = StemMode.FULL,
) {
    /** Совместимость: плоский список времён (сила 0.5, сильная доля — каждый 4-й). */
    constructor(
        uri: Uri, name: String, durationMs: Long, bpm: Float, beatsMs: List<Long>, envelope: FloatArray,
    ) : this(uri, name, durationMs, bpm, beatsMs.mapIndexed { i, ms -> Beat(ms, 0.5f, i % 4 == 0) }, envelope)

    /** Времена битов с учётом режима (+ ручные метки); в режиме «Выкл» пусто. */
    val beatsMs: List<Long> by lazy {
        when (beatMode) {
            BeatMode.OFF -> emptyList()
            BeatMode.ALL -> beats.map { it.ms }
            BeatMode.STRONG -> beats.filter { it.manual || it.downbeat || it.strength >= STRONG_MIN }.map { it.ms }
        }.sorted()
    }

    /** Сколько миллисекунд проекта покрывает музыка. */
    fun lengthIn(projectMs: Long): Long = (durationMs - startMs).coerceIn(0L, projectMs)

    fun beatsInProject(projectMs: Long): List<Long> =
        beatsMs.map { it - startMs }.filter { it in 0..projectMs }

    fun withMode(mode: BeatMode): Music = copy(beatMode = mode)

    /** Убирает ближайшую видимую метку в пределах допуска, а если рядом пусто — ставит ручную. */
    fun toggleBeatAt(musicMs: Long, toleranceMs: Long = 120): Music {
        val shown = beatsMs.toSet()
        val visible = beats.filter { it.ms in shown }
        val near = visible.minByOrNull { abs(it.ms - musicMs) }?.takeIf { abs(it.ms - musicMs) <= toleranceMs }
        val next = if (near != null) beats - near
        else (beats + Beat(musicMs, 1f, false, manual = true)).sortedBy { it.ms }
        return copy(beats = next)
    }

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
        volume == other.volume && stem == other.stem && beats == other.beats && beatMode == other.beatMode && envelope === other.envelope
    override fun hashCode() = uri.hashCode() * 31 + startMs.hashCode()

    companion object {
        /** Порог силы для режима «Сильные доли». */
        const val STRONG_MIN = 0.6f
    }
}
