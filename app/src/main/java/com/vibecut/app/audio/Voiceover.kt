package com.vibecut.app.audio

import android.content.Context
import android.media.MediaExtractor
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/** Озвучка: речь, синтезированная системным TextToSpeech на телефоне, лежит WAV-файлом. */
data class Voiceover(
    val id: Long,
    val text: String,
    /** Начало в проекте, мс. */
    val atMs: Long,
    /** Абсолютный путь WAV в filesDir/voice. */
    val file: String,
    val durationMs: Long,
    val volume: Float = 1f,
    val voiceName: String = "",
    val rate: Float = 1f,
    val pitch: Float = 1f,
) {
    val endMs: Long get() = atMs + durationMs
}

object Voiceovers {
    data class VoiceInfo(val name: String, val locale: String, val offline: Boolean, val quality: Int)

    /** Запускает движок и ждёт готовности; null — движка нет или он не завёлся. */
    private suspend fun open(context: Context): TextToSpeech? = suspendCancellableCoroutine { cont ->
        var tts: TextToSpeech? = null
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                if (cont.isActive) cont.resume(tts)
            } else {
                tts?.shutdown()
                if (cont.isActive) cont.resume(null)
            }
        }
        cont.invokeOnCancellation { tts?.shutdown() }
    }

    /** Русские голоса: офлайн первыми, внутри — по качеству. Пусто, если русского голоса нет. */
    suspend fun voices(context: Context): List<VoiceInfo> {
        val tts = open(context) ?: return emptyList()
        try {
            val all = tts.voices ?: return emptyList()
            return all.filter { it.locale.language == "ru" }
                .map { VoiceInfo(it.name, it.locale.toLanguageTag(), !it.isNetworkConnectionRequired, it.quality) }
                .sortedWith(compareByDescending<VoiceInfo> { it.offline }.thenByDescending { it.quality }.thenBy { it.name })
        } finally {
            tts.shutdown()
        }
    }

    /** Синтез в WAV (filesDir/voice) и его длительность в мс. Бросает исключение, если движка нет или синтез упал. */
    suspend fun synthesize(context: Context, text: String, voiceName: String?, rate: Float, pitch: Float): Pair<File, Long> {
        val tts = open(context) ?: throw IllegalStateException("Нет движка озвучки")
        val dir = File(context.filesDir, "voice").apply { mkdirs() }
        val out = File(dir, "v_${System.currentTimeMillis()}.wav")
        try {
            val voice = tts.voices?.firstOrNull { it.name == voiceName }
            if (voice != null) tts.voice = voice else tts.language = Locale("ru", "RU")
            tts.setSpeechRate(rate)
            tts.setPitch(pitch)
            val uid = "vc_${System.nanoTime()}"
            suspendCancellableCoroutine<Unit> { cont ->
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == uid && cont.isActive) cont.resume(Unit)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == uid && cont.isActive) cont.resumeWithException(IllegalStateException("Синтез не удался"))
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (utteranceId == uid && cont.isActive) cont.resumeWithException(IllegalStateException("Синтез не удался (код $errorCode)"))
                    }
                })
                val r = tts.synthesizeToFile(text, Bundle(), out, uid)
                if (r != TextToSpeech.SUCCESS && cont.isActive) cont.resumeWithException(IllegalStateException("Движок отклонил текст"))
            }
        } catch (e: Exception) {
            out.delete()
            throw e
        } finally {
            tts.shutdown()
        }
        val ms = withContext(Dispatchers.IO) { durationMs(out) }
        if (ms <= 0) {
            out.delete()
            throw IllegalStateException("Получилась пустая озвучка")
        }
        return out to ms
    }

    private fun durationMs(f: File): Long {
        if (!f.exists() || f.length() < 100) return 0
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(f.absolutePath)
            var us = 0L
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                if (fmt.containsKey(android.media.MediaFormat.KEY_DURATION)) us = maxOf(us, fmt.getLong(android.media.MediaFormat.KEY_DURATION))
            }
            us / 1000
        } catch (e: Exception) {
            0L
        } finally {
            ex.release()
        }
    }

    fun toJson(v: Voiceover): JSONObject = JSONObject()
        .put("id", v.id).put("text", v.text).put("atMs", v.atMs).put("file", v.file)
        .put("durationMs", v.durationMs).put("volume", v.volume.toDouble())
        .put("voiceName", v.voiceName).put("rate", v.rate.toDouble()).put("pitch", v.pitch.toDouble())

    /** null, если запись повреждена или WAV-файла уже нет. */
    fun fromJson(o: JSONObject): Voiceover? = try {
        val file = o.getString("file")
        if (!File(file).exists()) null
        else Voiceover(
            id = o.getLong("id"), text = o.optString("text"), atMs = o.getLong("atMs"), file = file,
            durationMs = o.getLong("durationMs"), volume = o.optDouble("volume", 1.0).toFloat(),
            voiceName = o.optString("voiceName"), rate = o.optDouble("rate", 1.0).toFloat(),
            pitch = o.optDouble("pitch", 1.0).toFloat(),
        )
    } catch (e: Exception) {
        null
    }
}

/**
 * Предпрослушка в превью: по одному ExoPlayer на озвучку, играет тот, под чьим интервалом плейхед.
 * Вызывать с главного потока из того же цикла, что синхронизирует музыку.
 */
class VoiceoverPlayer(private val context: Context) {
    private val players = HashMap<Long, ExoPlayer>()

    fun sync(list: List<Voiceover>, positionMs: Long, playing: Boolean) {
        // Удалённые озвучки — освободить.
        val ids = list.mapTo(HashSet()) { it.id }
        players.keys.filter { it !in ids }.forEach { players.remove(it)?.release() }
        for (v in list) {
            val active = positionMs >= v.atMs && positionMs < v.endMs
            val p = players[v.id]
            if (!active) {
                if (p != null && p.isPlaying) p.pause()
                continue
            }
            val pl = p ?: ExoPlayer.Builder(context).build().also {
                it.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(v.file))))
                it.prepare()
                players[v.id] = it
            }
            pl.volume = v.volume
            val target = positionMs - v.atMs
            val drift = abs(pl.currentPosition - target)
            if (playing) {
                if (!pl.isPlaying) {
                    pl.seekTo(target)
                    pl.play()
                } else if (drift > 150) pl.seekTo(target)
            } else {
                if (pl.isPlaying) pl.pause()
                if (drift > 150) pl.seekTo(target)
            }
        }
    }

    fun release() {
        players.values.forEach { it.release() }
        players.clear()
    }
}
