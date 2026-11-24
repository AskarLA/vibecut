package com.vibecut.app.export

import com.vibecut.app.model.Looks
import com.vibecut.app.model.AdjustLayers
import com.vibecut.app.model.KProp
import com.vibecut.app.model.AdjustLayer
import com.vibecut.app.model.LookState
import com.vibecut.app.model.FrameFormats
import com.vibecut.app.model.FrameFormat
import com.vibecut.app.model.StemMode
import com.vibecut.app.audio.Stems
import com.vibecut.app.audio.DenoiseAudioProcessor
import com.vibecut.app.audio.Denoise
import com.vibecut.app.audio.Voiceover
import com.vibecut.app.ai.DepthMaps
import com.vibecut.app.ai.PersonMasks
import com.vibecut.app.model.FxKind
import com.vibecut.app.util.Diagnostics
import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Spannable
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedProvider
import com.vibecut.app.model.Music
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.TextLayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import com.vibecut.app.model.FxType
import com.vibecut.app.model.Transitions
import com.vibecut.app.model.OverlayClip
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.VideoEncoderSettings
import com.vibecut.app.model.Clip
import java.io.File

/** Склеивает клипы в один MP4 9:16 (размер, частота кадров, качество и кодек — из [ExportSettings]) и сохраняет в галерею. */
@OptIn(UnstableApi::class)
class Exporter(private val context: Context) {

    sealed interface State {
        data class Running(val percent: Int) : State
        data class Done(val savedTo: String) : State
        data class Failed(val message: String) : State
    }

    private companion object {
        const val SPEED_STEPS = 48
    }

    private val main = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null

    /** Вызывать с главного потока. onState тоже приходит на главный поток. */
    fun start(
        clips: List<Clip>,
        music: Music?,
        clipVolume: Float,
        watermark: Boolean,
        texts: List<TextLayer> = emptyList(),
        grade: ColorGrade = ColorGrade.NEUTRAL,
        beatsMs: List<Long> = emptyList(),
        /** Видео на слоях над основной дорожкой. */
        layers: List<OverlayClip> = emptyList(),
        /** Озвучка текста — звуковые дорожки поверх. */
        voiceovers: List<Voiceover> = emptyList(),
        settings: ExportSettings = ExportSettings(),
        /** Формат кадра проекта: пропорция отсюда, «разрешение» экспорта задаёт короткую сторону. */
        format: FrameFormat = FrameFormat.VERTICAL,
        /** Лук на весь ролик и корректирующие слои — поверх всего видео (после сложения слоёв). */
        look: LookState = LookState(),
        adjustLayers: List<AdjustLayer> = emptyList(),
        /** Сила ИИ-улучшения (0 — выкл.): сеть идёт по готовому кадру ролика, в разрешении экспорта. */
        enhance: Float = 0f,
        /** Анимации-графика: поверх видео, под текстом. */
        motion: List<com.vibecut.app.model.MotionLayer> = emptyList(),
        onState: (State) -> Unit,
    ) {
        val (outW, outH) = FrameFormats.exportSize(format, settings.res.w)
        val out = File(context.cacheDir, "vibecut_export_${System.currentTimeMillis()}.mp4")

        val starts = clips.runningFold(0L) { acc, c -> acc + c.lengthMs }
        // Текст «за человеком» рисуется в кадрах клипов (TextBehindGlEffect), остальной — поверх всего ролика.
        val behindTexts = texts.filter { it.behindPerson }
        val items = clips.mapIndexed { i, c ->
            val videoEffects = buildList {
                val clipMs = { us: Long -> (us / 1000 - starts[i]).coerceAtLeast(0L) }
                val hasTr = c.transitionOut != null || clips.getOrNull(i - 1)?.transitionOut != null
                // «Плавное замедление» первым: дорисованные кадры дальше проходят все эффекты по своему времени.
                c.effects.firstOrNull { it.enabled && it.type == FxType.SMOOTH_SLOWMO }?.let { e ->
                    // «Нейросеть RIFE» включена — промежуточные кадры рисует RIFE, иначе оптический поток на GPU.
                    add(SmoothSlowMoEffect(settings.fps.toFloat(), useAi = { us -> e.valueAt("ai", clipMs(us)) >= 0.5f }, aiShortSide = settings.aiShortSide) { us -> e.valueAt("blend", clipMs(us)) / 100f })
                }
                // Частота кадров ролика: лишние кадры выбрасываем сразу, до эффектов — им меньше работы.
                // Повысить частоту так нельзя: из 30 к/с при выборе 60 останется 30.
                add(FpsLimitEffect(settings.fps.toFloat()))
                // Шейдерные эффекты — на исходном кадре, до вписывания в 9:16 и до движения: так же, как в превью,
                // где движение добавляет Compose поверх уже обработанного кадра.
                // Нейросетевые (маска человека, глубина) — тоже на исходном кадре: маски посчитаны по нему же.
                // Время исходника = начало куска + srcOffsetAt (учитывает кривую скорости).
                for (type in FxType.entries) for (e in c.effects.filter { it.enabled && it.type == type }) when (type.kind) {
                    FxKind.SHADER -> add(FxGlEffect(type) { us -> fxFrameAt(e, c, clipMs(us), starts[i], beatsMs, format.aspect) })
                    FxKind.PERSON -> add(PersonGlEffect(type) { us ->
                        val ms = clipMs(us)
                        PersonFrame(PersonMasks.maskAt(context, c, c.startMs + c.srcOffsetAt(ms)), e.valuesAt(ms, starts[i] + ms, beatsMs))
                    })
                    FxKind.DEPTH -> add(DepthGlEffect(type) { us ->
                        val ms = clipMs(us)
                        DepthFrame(DepthMaps.depthAt(context, c, c.startMs + c.srcOffsetAt(ms)), e.valuesAt(ms, starts[i] + ms, beatsMs), ms)
                    })
                    FxKind.FACE -> add(FaceGlEffect { us ->
                        val ms = clipMs(us)
                        FaceFrame(com.vibecut.app.ai.Tracking.faceAt(context, c, c.startMs + c.srcOffsetAt(ms)), e.valuesAt(ms, starts[i] + ms, beatsMs))
                    })
                    FxKind.SLOWMO, FxKind.TILE -> Unit
                }
                // Шейдер перехода — после эффектов клипа, на том же исходном кадре, что и в превью.
                if (hasTr) add(TransitionGlEffect(format.aspect) { us -> Transitions.frame(clips, i, clipMs(us)).takeUnless { it.shaderIdle } })
                // Текст за человеком — на исходном кадре, как в превью; движение клипа учитывается внутри.
                if (behindTexts.isNotEmpty()) add(TextBehindGlEffect(format.aspect) { us ->
                    val ms = clipMs(us)
                    TextBehindFrame(
                        PersonMasks.maskAt(context, c, c.startMs + c.srcOffsetAt(ms)), behindTexts, starts[i] + ms,
                        c.transformAt(ms, starts[i], beatsMs) + Transitions.frame(clips, i, ms).move,
                    )
                })
                // Вертикальный кадр 9:16; клипы другой формы вписываются с полями.
                // «Плитка»: вписывание, движение и повтор кадра вокруг себя — одним шейдером, раньше всего
                // остального движения (как в After Effects: Motion Tile стоит до трансформации).
                val tiled = c.effects.any { it.type == FxType.MOTION_TILE && it.enabled }
                if (tiled) add(TileTransformEffect(format.aspect, outW, outH) { us ->
                    val ms = clipMs(us)
                    tileOf(c.effects, ms, c.transformAt(ms, starts[i], beatsMs) + Transitions.frame(clips, i, ms).move)
                })
                else add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT))
                // Ключевые кадры и тряска двигают уже готовый кадр 9:16 — как в превью.
                // Media3 передаёт время от начала всего ролика (проверено MotionExportTest),
                // поэтому вычитаем начало клипа, чтобы получить время внутри клипа.
                // Движение клипа + движение перехода на стыке.
                if (!tiled && (c.hasMotion || hasTr)) add(transformEffect { us ->
                    val ms = clipMs(us)
                    c.transformAt(ms, starts[i], beatsMs) + Transitions.frame(clips, i, ms).move
                })
                // Прозрачность по ключам: на главной дорожке кадр уходит в чёрный (под ним ничего нет),
                // как в превью, где плеер становится прозрачным над чёрным фоном.
                if (c.keyframes.any { it.has(KProp.OPACITY) && it.t.opacity < 0.999f }) add(opacityEffect { us -> c.transformAt(clipMs(us), starts[i], beatsMs).opacity })
                // Водяной знак — после движения, чтобы он не трясся вместе с кадром.
                // Цветокор после движения: виньетка остаётся по краям кадра, а не трясётся вместе с ним.
                // Эффекты создаём на каждый клип — LUT держит свою GL-текстуру, делить один объект нельзя.
                addAll(gradeEffects(grade))
            }
            EditedMediaItem.Builder(c.toMediaItem())
                // Шумоподавление голоса — первым, до громкости: шум убирается до усиления.
                .setEffects(Effects(
                    (if (c.denoise && Denoise.isAvailable()) listOf<AudioProcessor>(DenoiseAudioProcessor()) else emptyList()) + volumeProcessors(clipVolume),
                    videoEffects
                ))
                .apply { c.speed?.let { setSpeed(speedProvider(c)) } }
                .build()
        }
        val mainSeq = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO))
            .addItems(items)
            .build()
        val projectMs = clips.sumOf { it.lengthMs }
        // Растворения и слои: порядок дорожек и компоновку решает composeVideo (у компоновщика Media3
        // вход 0 рисуется СВЕРХУ, поэтому слои идут первыми, основная — последней; проверено LayerExportTest).
        val windows = Transitions.dissolveWindows(clips, starts, beatsMs)
        // Слои и растворения тоже прореживаем: компоновщик берёт ритм кадров у верхней дорожки.
        val dropFx = { listOf<Effect>(FpsLimitEffect(settings.fps.toFloat())) }
        val dissolve = dissolveSequence(windows, projectMs) { w ->
            // Сдвиг, куб, шторки, «по яркости»: старый клип сдвигается или вырезается маской на исходном кадре —
            // там же, где это делает второй плеер в превью. Время кадра дорожки — время проекта.
            val overlap = if (w.type.fadesOverlay) emptyList()
            else listOf<Effect>(OverlapGlEffect(format.aspect, premultiplied = false) { us -> w.overlapAt(us / 1000 - w.startMs) })
            dropFx() + overlap + listOf(
                Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT),
                transformEffect { w.motion },
            ) + gradeEffects(grade)
        }
        val layerSeqs = layerSequences(layers, projectMs, grade, volume = { volumeProcessors(it.volume) }, outW = outW, outH = outH, preEffects = { dropFx() })
        val (videoSeqs, compositor) = composeVideo(mainSeq, dissolve, windows, layers, layerSeqs, outW, outH)
        val sequences = videoSeqs.toMutableList()
        // Музыка — отдельная звуковая дорожка, Transformer смешивает её со звуком клипов.
        if (music != null && music.lengthIn(projectMs) > Clip.MIN_MS) {
            // «Без голоса» / «Только голос» — вместо трека берём дорожку, разделённую нейросетью (готова заранее).
            val stems = if (music.stem != StemMode.FULL) Stems.cached(context, music.uri) else null
            val track = when {
                stems == null -> music
                music.stem == StemMode.VOCALS -> music.copy(uri = android.net.Uri.fromFile(stems.first))
                else -> music.copy(uri = android.net.Uri.fromFile(stems.second))
            }
            val m = EditedMediaItem.Builder(track.toMediaItem(projectMs))
                .setRemoveVideo(true)
                .setEffects(Effects(volumeProcessors(music.volume), emptyList()))
                .build()
            sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItem(m).build()
        }
        sequences += voiceoverSequences(voiceovers, projectMs)
        // Текст — эффект всего ролика: его время идёт по проекту, а не по клипу.
        val composition = Composition.Builder(sequences)
            .setVideoCompositorSettings(compositor)
            // HDR с телефона (HLG/HDR10) переводим в обычный SDR: цветокор и эффекты рассчитаны на SDR,
            // а в HDR-значениях цвета «ехали» и эффекты выглядели не так, как в превью.
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            // Текст и водяной знак — поверх всего ролика, после сложения слоёв: слой не закроет знак.
            .apply {
                // Луки — до текста: текст и водяной знак не перекрашиваются. Время здесь — время всего ролика.
                val lookNow = if (look.isOff) null else Looks.mix(look.params, look.amount)
                val looks = listOfNotNull(
                    lookNow?.let { p -> LookEffect { p } },
                    if (adjustLayers.isNotEmpty()) LookEffect { us -> AdjustLayers.lookAt(adjustLayers, us / 1000) } else null,
                )
                // Сеть — первой, на готовом кадре нужного размера: так она чинит и «мыло» приближенных кадров
                // (шортсы из горизонтального видео), и квадраты сжатия исходника. Текст она не трогает.
                val enh = if (enhance > 0.001f) listOf(EnhanceEffect { enhance }) else emptyList()
                val top = enh + looks + listOfNotNull(motionOverlayEffect(motion, outW, outH), textOverlayEffect(texts.filterNot { it.behindPerson }, outW, outH), if (watermark) OverlayEffect(listOf(watermarkOverlay(outW))) else null)
                if (top.isNotEmpty()) setEffects(Effects(emptyList(), top))
            }
            .build()

        val t = Transformer.Builder(context)
            .setVideoMimeType(settings.codec.mime)
            // Битрейт из «Качества»; если кодировщик телефона не тянет размер или частоту — Media3 сам снизит (fallback).
            .setEncoderFactory(
                DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(encoderSettings(settings))
                    .setEnableFallback(true)
                    .build()
            )
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    main.removeCallbacksAndMessages(null)
                    transformer = null
                    try {
                        onState(State.Done(saveToGallery(out)))
                    } catch (e: Exception) {
                        onState(State.Failed("Видео собрано, но не сохранилось в галерею: ${e.message}"))
                    } finally {
                        out.delete()
                    }
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    main.removeCallbacksAndMessages(null)
                    transformer = null
                    out.delete()
                    // Код ошибки и причина — в журнал «Диагностики»: по ним видно, какой шаг сломался на телефоне.
                    val why = listOfNotNull(exportException.errorCodeName, exportException.message, exportException.cause?.message).joinToString(" · ")
                    Diagnostics.log("Экспорт", why, exportException)
                    onState(State.Failed(why.ifBlank { "Не удалось собрать видео" }))
                }
            })
            .build()
        transformer = t
        t.start(composition, out.absolutePath)

        // Прогресс Transformer отдаёт только по запросу — спрашиваем 5 раз в секунду.
        val holder = ProgressHolder()
        val tick = object : Runnable {
            override fun run() {
                val tr = transformer ?: return
                if (tr.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onState(State.Running(holder.progress))
                }
                main.postDelayed(this, 200)
            }
        }
        onState(State.Running(0))
        main.post(tick)
    }

    fun cancel() {
        main.removeCallbacksAndMessages(null)
        transformer?.cancel()
        transformer = null
    }

    /**
     * Кривая скорости для Transformer: ступеньки по [SPEED_STEPS] участков исходника.
     * Время, которое передаёт Transformer, считается от начала обрезанного куска (проверено экспортом).
     */
    /** Битрейт из «Качества», VBR и профиль High для H.264 — только если кодировщик телефона это умеет. */
    private fun encoderSettings(settings: ExportSettings): VideoEncoderSettings {
        val support = EncoderSupport(context)
        return VideoEncoderSettings.Builder()
            .setBitrate(settings.videoBitrate)
            .apply {
                if (support.supportsVbr(settings.codec)) setBitrateMode(android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                support.bestProfile(settings.codec)?.let { (profile, level) -> setEncodingProfileLevel(profile, level) }
            }
            .build()
    }

    private fun speedProvider(c: Clip): SpeedProvider {
        val lenUs = c.sourceLengthMs * 1000
        val segUs = (lenUs / SPEED_STEPS).coerceAtLeast(1)
        return object : SpeedProvider {
            override fun getSpeed(timeUs: Long): Float {
                val k = (timeUs / segUs).coerceIn(0, SPEED_STEPS - 1L)
                return c.speed!!.speedAt((k + 0.5f) / SPEED_STEPS)
            }

            override fun getNextSpeedChangeTimeUs(timeUs: Long): Long {
                val next = (timeUs / segUs + 1) * segUs
                return if (next >= lenUs) C.TIME_UNSET else next
            }
        }
    }

    /** Громкость через матрицу смешивания каналов: моно и стерео. */
    private fun volumeProcessors(volume: Float): List<AudioProcessor> {
        if (volume == 1f) return emptyList()
        val p = ChannelMixingAudioProcessor()
        p.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(1, 1).scaleBy(volume))
        p.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(2, 2).scaleBy(volume))
        return listOf(p)
    }

    private fun watermarkOverlay(frameW: Int): TextOverlay {
        val text = SpannableString("VibeCut").apply {
            val flags = Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            setSpan(ForegroundColorSpan(Color.WHITE), 0, length, flags)
            // 56 px при ширине 1080 — на 720p и 4K знак того же видимого размера.
            setSpan(AbsoluteSizeSpan(56 * frameW / 1080), 0, length, flags)
            setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, length, flags)
        }
        // Правый нижний угол кадра, полупрозрачно.
        val settings = StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0.88f, -0.9f)
            .setOverlayFrameAnchor(1f, -1f)
            .setAlphaScale(0.7f)
            .build()
        return TextOverlay.createStaticTextOverlay(text, settings)
    }

    /** Кладёт файл в «Фильмы/VibeCut». Возвращает понятное пользователю место. */
    private fun saveToGallery(file: File): String {
        val name = "VibeCut_${System.currentTimeMillis()}.mp4"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VibeCut")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri: Uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("галерея недоступна")
            resolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return "Галерея → Фильмы/VibeCut"
        }
        // Android 8–9: без разрешения на память пишем в папку приложения.
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
        val dst = File(dir, name)
        file.copyTo(dst, overwrite = true)
        return dst.absolutePath
    }
}
