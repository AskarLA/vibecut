package com.vibecut.app.export

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.vibecut.app.audio.Voiceover
import java.io.File
import kotlin.math.max

/**
 * Звуковые дорожки озвучки: пересекающиеся реплики раскладываются по разным дорожкам (одна дорожка играет по очереди).
 * Паузы между репликами — addGap. Реплики, выходящие за ролик, обрезаются по [totalMs].
 */
@OptIn(UnstableApi::class)
fun voiceoverSequences(list: List<Voiceover>, totalMs: Long): List<EditedMediaItemSequence> {
    val items = list.filter { it.durationMs > 0 && it.atMs < totalMs }.sortedBy { it.atMs }
    if (items.isEmpty()) return emptyList()
    // Жадно: реплика идёт на первую дорожку, которая к её началу освободилась.
    val lanes = ArrayList<MutableList<Voiceover>>()
    val ends = ArrayList<Long>()
    for (v in items) {
        val i = ends.indexOfFirst { it <= v.atMs }
        if (i >= 0) {
            lanes[i] += v
            ends[i] = v.atMs + v.durationMs
        } else {
            lanes += mutableListOf(v)
            ends += v.atMs + v.durationMs
        }
    }
    return lanes.map { lane ->
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        var cursor = 0L
        for (v in lane) {
            val gap = v.atMs - cursor
            if (gap > 0) b.addGap(gap * 1000)
            val len = minOf(v.durationMs, totalMs - v.atMs)
            val mi = MediaItem.Builder()
                .setUri(Uri.fromFile(File(v.file)))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(0).setEndPositionMs(len).build()
                )
                .build()
            b.addItem(
                EditedMediaItem.Builder(mi)
                    .setRemoveVideo(true)
                    .setEffects(Effects(volumeProcessors(v.volume), emptyList()))
                    .build()
            )
            cursor = max(cursor, v.atMs) + len
        }
        b.build()
    }
}

/** Громкость через матрицу смешивания каналов (как у музыки в Exporter): моно и стерео. */
@OptIn(UnstableApi::class)
private fun volumeProcessors(volume: Float): List<AudioProcessor> {
    if (volume == 1f) return emptyList()
    val p = ChannelMixingAudioProcessor()
    p.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(1, 1).scaleBy(volume))
    p.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(2, 2).scaleBy(volume))
    return listOf(p)
}
