package com.vibecut.app.export

import android.content.Context
import android.media.MediaCodecList
import androidx.media3.common.MimeTypes

/** Разрешение вертикального ролика 9:16. */
enum class ExportRes(val label: String, val w: Int, val h: Int) {
    P720("720p", 720, 1280),
    P1080("1080p", 1080, 1920),
    K2("2K", 1440, 2560),
    K4("4K", 2160, 3840),
}

/**
 * Качество = сколько бит на пиксель кадра: битрейт растёт вместе с разрешением и частотой кадров.
 * Значения подняты: в эдитах много движения и эффектов, на 0.12 (7.5 Мбит/с в 1080p) появлялись квадраты,
 * а TikTok/Reels всё равно пережимают — чем чище исходник, тем лучше после них.
 */
enum class ExportQuality(val label: String, val bitsPerPixel: Float) {
    SMALL("Меньше файл", 0.09f),
    NORMAL("Рекомендуемое", 0.18f),
    HIGH("Высокое", 0.28f),
    MAX("Максимум", 0.4f),
}

enum class ExportCodec(val label: String, val hint: String, val mime: String) {
    H264("H.264", "Открывается везде", MimeTypes.VIDEO_H264),
    HEVC("H.265", "Файл меньше при том же качестве", MimeTypes.VIDEO_H265),
}

data class ExportSettings(
    val res: ExportRes = ExportRes.P1080,
    val fps: Int = 30,
    val quality: ExportQuality = ExportQuality.NORMAL,
    val codec: ExportCodec = ExportCodec.H264,
    /** Слоумо нейросетью RIFE: true — быстрее (меньший кадр для сети), false — чётче, но примерно вдвое дольше. */
    val aiFast: Boolean = true,
) {
    /** Короткая сторона кадра, на котором считает RIFE. */
    val aiShortSide get() = if (aiFast) 360 else 540

    val width get() = res.w
    val height get() = res.h

    /** Битрейт видео, бит/с. Для H.265 на треть меньше — он сжимает примерно настолько лучше. */
    val videoBitrate: Int
        get() {
            val bpp = quality.bitsPerPixel * if (codec == ExportCodec.HEVC) 0.67f else 1f
            return (res.w.toLong() * res.h * fps * bpp).toLong().coerceIn(1_000_000L, 120_000_000L).toInt()
        }

    /** Примерный размер файла: видео + звук AAC ~128 кбит/с. */
    fun estimateBytes(durationMs: Long): Long = (videoBitrate + 128_000L) * durationMs / 8000

    /** Короткая строка для экрана экспорта: «1080p · 30 к/с · H.264». */
    val summary get() = "${res.label} · $fps к/с · ${codec.label}"

    companion object {
        val FPS = listOf(24, 25, 30, 50, 60)

        private const val PREFS = "export_settings"

        /** Последние выбранные параметры: в следующий раз окно открывается с ними. */
        fun load(context: Context): ExportSettings {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val d = ExportSettings()
            return ExportSettings(
                res = ExportRes.entries.firstOrNull { it.name == p.getString("res", null) } ?: d.res,
                fps = p.getInt("fps", d.fps).takeIf { it in FPS } ?: d.fps,
                quality = ExportQuality.entries.firstOrNull { it.name == p.getString("quality", null) } ?: d.quality,
                codec = ExportCodec.entries.firstOrNull { it.name == p.getString("codec", null) } ?: d.codec,
                aiFast = p.getBoolean("aiFast", d.aiFast),
            )
        }

        fun save(context: Context, s: ExportSettings) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("res", s.res.name).putInt("fps", s.fps)
                .putString("quality", s.quality.name).putString("codec", s.codec.name).putBoolean("aiFast", s.aiFast)
                .apply()
        }
    }
}

/**
 * Что умеет кодировщик этого телефона: недоступные разрешения и кодеки в окне экспорта серые,
 * чтобы экспорт не падал на середине. Кадр 9:16 кодировщик может принять и «лёжа» (Media3 так делает
 * по умолчанию), поэтому проверяем обе ориентации.
 */
class EncoderSupport(context: Context) {
    private val encoders = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
    }.getOrDefault(emptyList())

    fun supports(codec: ExportCodec, res: ExportRes, fps: Int): Boolean = encoders.any { info ->
        val type = info.supportedTypes.firstOrNull { it.equals(codec.mime, ignoreCase = true) } ?: return@any false
        val v = runCatching { info.getCapabilitiesForType(type).videoCapabilities }.getOrNull() ?: return@any false
        runCatching {
            v.areSizeAndRateSupported(res.w, res.h, fps.toDouble()) || v.areSizeAndRateSupported(res.h, res.w, fps.toDouble())
        }.getOrDefault(false)
    }

    fun supports(codec: ExportCodec): Boolean = supports(codec, ExportRes.P720, 30)

    /**
     * Профиль и уровень для кодека: для H.264 — High (сжимает заметно лучше Baseline/Main при том же битрейте),
     * если его умеет хоть один кодировщик; иначе null — Media3 выберет сам.
     */
    fun bestProfile(codec: ExportCodec): Pair<Int, Int>? {
        if (codec != ExportCodec.H264) return null
        val high = android.media.MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
        return encoders.asSequence().mapNotNull { info ->
            val type = info.supportedTypes.firstOrNull { it.equals(codec.mime, ignoreCase = true) } ?: return@mapNotNull null
            runCatching { info.getCapabilitiesForType(type).profileLevels.filter { it.profile == high }.maxOfOrNull { it.level } }.getOrNull()
        }.firstOrNull()?.let { high to it }
    }

    /** VBR: битрейт тратится там, где в кадре движение, — при том же размере файла меньше квадратов. */
    fun supportsVbr(codec: ExportCodec): Boolean = encoders.any { info ->
        val type = info.supportedTypes.firstOrNull { it.equals(codec.mime, ignoreCase = true) } ?: return@any false
        runCatching {
            info.getCapabilitiesForType(type).encoderCapabilities
                .isBitrateModeSupported(android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        }.getOrDefault(false)
    }

    /** Лучшее доступное на этом телефоне: если сохранённое не поддерживается — снижаем разрешение/частоту. */
    fun fit(s: ExportSettings): ExportSettings {
        if (encoders.isEmpty()) return s
        val codec = if (supports(s.codec)) s.codec else ExportCodec.H264
        val res = ExportRes.entries.filter { it.ordinal <= s.res.ordinal }.lastOrNull { supports(codec, it, s.fps) }
            ?: ExportRes.entries.lastOrNull { supports(codec, it, 30) } ?: ExportRes.P720
        val fps = if (supports(codec, res, s.fps)) s.fps else 30
        return s.copy(codec = codec, res = res, fps = fps)
    }
}
