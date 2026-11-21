package com.vibecut.app.model

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Проект целиком: всё, что нужно, чтобы восстановить редактор. */
data class Project(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val clips: List<Clip>,
    val music: Music?,
    val clipVolume: Float,
    val texts: List<TextLayer>,
    /** Цветокор всего ролика. */
    val grade: ColorGrade = ColorGrade.NEUTRAL,
    /** Видео на слоях над основной дорожкой. */
    val overlays: List<OverlayClip> = emptyList(),
    /** Озвучка текста (синтез речи) — отдельные звуковые дорожки. */
    val voiceovers: List<com.vibecut.app.audio.Voiceover> = emptyList(),
    /** Маркеры на шкале. */
    val markers: List<Marker> = emptyList(),
    /** Формат кадра (размер холста): старые проекты — 9:16. */
    val format: FrameFormat = FrameFormat.VERTICAL,
    /** Лук на весь ролик (поверх цветокора). */
    val look: LookState = LookState(),
    /** Корректирующие слои цвета на таймлайне. */
    val adjustLayers: List<AdjustLayer> = emptyList(),
    /** Сила ИИ-улучшения кадра (0 — выключено). */
    val enhance: Float = 0f,
    /** Анимации-графика (ИИ-анимации). */
    val motion: List<MotionLayer> = emptyList(),
)

/**
 * Хранилище проектов: `filesDir/projects/<id>.json` и `<id>.jpg`.
 * ВСЕ методы работают с файлами — вызывать не на главном потоке (Dispatchers.IO).
 */
class ProjectStore(context: Context) {

    private val dir = File(context.filesDir, "projects").apply { mkdirs() }

    private fun isSafeId(id: String) = id.isNotEmpty() && id.none { it == '/' || it == '\\' || it == '.' }
    private fun jsonFile(id: String) = File(dir, "$id.json")
    private fun thumbFile(id: String) = File(dir, "$id.jpg")

    /** Список проектов, самые свежие (по updatedAt) первыми. Битые файлы пропускаются. */
    fun list(): List<ProjectSummary> {
        dir.mkdirs()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            try {
                val o = JSONObject(f.readText())
                val id = o.getString("id")
                val thumb = thumbFile(id)
                ProjectSummary(
                    id = id,
                    name = o.getString("name"),
                    // Длина и число клипов лежат в корне, чтобы не собирать клипы ради списка.
                    durationMs = o.optLong("durationMs", 0L),
                    clipCount = o.optInt("clipCount", 0),
                    updatedAt = o.getLong("updatedAt"),
                    thumbPath = if (thumb.exists()) thumb.absolutePath else null,
                )
            } catch (e: Exception) {
                null
            }
        }.sortedByDescending { it.updatedAt }
    }

    /** Загружает проект; null, если файла нет или он нечитаем. */
    fun load(id: String): Project? {
        if (!isSafeId(id)) return null
        return try {
            val f = jsonFile(id)
            if (!f.exists()) return null
            val o = JSONObject(f.readText())
            Project(
                id = o.getString("id"),
                name = o.getString("name"),
                createdAt = o.getLong("createdAt"),
                updatedAt = o.getLong("updatedAt"),
                clips = o.getJSONArray("clips").objects().map { clipFromJson(it) },
                music = o.optJSONObject("music")?.let { musicFromJson(it) },
                clipVolume = o.optDouble("clipVolume", 1.0).toFloat(),
                // Счётчик id у TextLayers снаружи не сдвинуть — выдаём свежие id.
                texts = o.optJSONArray("texts")?.objects()?.map { textFromJson(it) } ?: emptyList(),
                // Старые файлы без цветокора открываются без изменений цвета.
                grade = o.optJSONObject("grade")?.let { gradeFromJson(it) } ?: ColorGrade.NEUTRAL,
                // Старые файлы без слоёв — пустой список.
                overlays = o.optJSONArray("overlays")?.objects()?.map { overlayFromJson(it) } ?: emptyList(),
                voiceovers = o.optJSONArray("voiceovers")?.objects()?.mapNotNull { com.vibecut.app.audio.Voiceovers.fromJson(it) } ?: emptyList(),
                markers = o.optJSONArray("markers")?.objects()?.map { m ->
                    Marker(Clip.nextId(), m.getLong("ms"), m.optInt("c", 0), m.optString("l", ""))
                } ?: emptyList(),
                format = o.optJSONObject("format")?.let { frameFormatFromJson(it) } ?: FrameFormat.VERTICAL,
                look = lookStateFromJson(o.optJSONObject("look")),
                adjustLayers = adjustLayersFromJson(o.optJSONArray("adjust")),
                enhance = o.optDouble("enhance", 0.0).toFloat().coerceIn(0f, 1.5f),
                motion = Motion.listFromJson(o.optJSONArray("motion")),
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Сохраняет проект атомарно (tmp + rename). Поле updatedAt ставится на «сейчас»
     * (в файл и в превью списка), значение из [p] игнорируется.
     * [thumbnail] — если не null, пишется как JPEG шириной 360 px, качество 80.
     */
    fun save(p: Project, thumbnail: Bitmap? = null) {
        if (!isSafeId(p.id)) return
        dir.mkdirs()
        writeAtomic(jsonFile(p.id), projectToJson(p, System.currentTimeMillis()).toString().toByteArray())
        if (thumbnail != null && thumbnail.width > 0 && thumbnail.height > 0) {
            val w = 360
            val h = (thumbnail.height * w / thumbnail.width.toFloat()).toInt().coerceAtLeast(1)
            val scaled = if (thumbnail.width == w) thumbnail else Bitmap.createScaledBitmap(thumbnail, w, h, true)
            try {
                val tmp = File(dir, "${p.id}.jpg.tmp")
                tmp.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                replace(tmp, thumbFile(p.id))
            } finally {
                if (scaled !== thumbnail) scaled.recycle()
            }
        }
    }

    /** Создаёт новый проект с новым id, текущими датами и сразу сохраняет. */
    fun create(name: String, clips: List<Clip>): Project {
        val now = System.currentTimeMillis()
        val p = Project(UUID.randomUUID().toString(), name, now, now, clips, null, 1f, emptyList())
        save(p)
        return p
    }

    /** Переименовывает проект (заодно обновляет updatedAt). */
    fun rename(id: String, name: String) {
        val p = load(id) ?: return
        save(p.copy(name = name))
    }

    /** Копия проекта с новым id и именем «<имя> (копия)»; превью копируется. */
    fun duplicate(id: String): Project? {
        val p = load(id) ?: return null
        val now = System.currentTimeMillis()
        val copy = p.copy(
            id = UUID.randomUUID().toString(),
            name = p.name + " (копия)",
            createdAt = now,
            updatedAt = now,
        )
        save(copy)
        val thumb = thumbFile(id)
        if (thumb.exists()) {
            try {
                thumb.copyTo(thumbFile(copy.id), overwrite = true)
            } catch (e: Exception) {
                // Без превью проект всё равно рабочий.
            }
        }
        return copy
    }

    /** Удаляет JSON и превью проекта. */
    fun delete(id: String) {
        if (!isSafeId(id)) return
        jsonFile(id).delete()
        thumbFile(id).delete()
        File(dir, "$id.json.tmp").delete()
    }

    /** Первое свободное имя «Проект N». */
    fun nextName(): String {
        val used = list().map { it.name }.toSet()
        var n = 1
        while ("Проект $n" in used) n++
        return "Проект $n"
    }

    // ---------- запись ----------

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().use { it.write(bytes); it.fd.sync() }
        replace(tmp, target)
    }

    private fun replace(tmp: File, target: File) {
        if (!tmp.renameTo(target)) {
            // Некоторые ФС не заменяют существующий файл при rename.
            target.delete()
            if (!tmp.renameTo(target)) throw java.io.IOException("Не удалось записать ${target.name}")
        }
    }

    // ---------- JSON: запись ----------

    private fun projectToJson(p: Project, updatedAt: Long) = JSONObject().apply {
        put("version", 4)
        put("id", p.id)
        put("name", p.name)
        put("createdAt", p.createdAt)
        put("updatedAt", updatedAt)
        put("durationMs", p.clips.sumOf { it.lengthMs })
        put("clipCount", p.clips.size)
        put("clipVolume", p.clipVolume.toDouble())
        put("clips", JSONArray().also { a -> p.clips.forEach { a.put(clipToJson(it)) } })
        p.music?.let { put("music", musicToJson(it)) }
        put("texts", JSONArray().also { a -> p.texts.forEach { a.put(textToJson(it)) } })
        if (!p.grade.isNeutral) put("grade", gradeToJson(p.grade))
        if (p.overlays.isNotEmpty()) put("overlays", JSONArray().also { a -> p.overlays.forEach { a.put(overlayToJson(it)) } })
        if (p.voiceovers.isNotEmpty()) put("voiceovers", JSONArray().also { a -> p.voiceovers.forEach { a.put(com.vibecut.app.audio.Voiceovers.toJson(it)) } })
        if (p.format != FrameFormat.VERTICAL) put("format", p.format.toJson())
        if (!p.look.isOff) put("look", p.look.toJson())
        if (p.adjustLayers.isNotEmpty()) put("adjust", p.adjustLayers.toJsonArray())
        if (p.enhance > 0f) put("enhance", p.enhance.toDouble())
        if (p.motion.isNotEmpty()) put("motion", Motion.listToJson(p.motion))
        if (p.markers.isNotEmpty()) put("markers", JSONArray().also { a ->
            p.markers.forEach { m ->
                a.put(JSONObject().put("id", m.id).put("ms", m.ms).put("c", m.color).put("l", m.label))
            }
        })
    }

    private fun overlayToJson(c: OverlayClip) = JSONObject().apply {
        put("uri", c.uri.toString())
        put("sourceMs", c.sourceMs)
        put("startMs", c.startMs)
        put("endMs", c.endMs)
        put("atMs", c.atMs)
        if (c.row != 0) put("row", c.row)
        if (c.transform != Transform.IDENTITY) put("transform", transformToJson(c.transform))
        if (c.keyframes.isNotEmpty()) put("keyframes", JSONArray().also { a ->
            c.keyframes.forEach { k ->
                a.put(transformToJson(k.t).apply {
                    put("timeMs", k.timeMs)
                    if (k.easing != Easing.DEFAULT) put("easing", easingToJson(k.easing))
                })
            }
        })
        if (c.opacity != 1f) put("opacity", c.opacity.toDouble())
        if (c.volume != 0f) put("volume", c.volume.toDouble())
    }

    private fun transformToJson(t: Transform) = JSONObject().apply {
        put("x", t.x.toDouble()); put("y", t.y.toDouble())
        put("scale", t.scale.toDouble()); put("rotation", t.rotation.toDouble())
    }

    private fun transformFromJson(o: JSONObject) = Transform(
        o.optDouble("x", 0.0).toFloat(), o.optDouble("y", 0.0).toFloat(),
        o.optDouble("scale", 1.0).toFloat(), o.optDouble("rotation", 0.0).toFloat(),
    )

    private fun overlayFromJson(o: JSONObject): OverlayClip {
        val sourceMs = o.getLong("sourceMs")
        return OverlayClip(
            id = Clip.nextId(), // id живут только в сессии
            uri = Uri.parse(o.getString("uri")),
            sourceMs = sourceMs,
            startMs = o.optLong("startMs", 0L),
            endMs = o.optLong("endMs", sourceMs),
            atMs = o.optLong("atMs", 0L),
            row = o.optInt("row", 0).coerceIn(0, OverlayClip.MAX_ROWS - 1),
            transform = o.optJSONObject("transform")?.let { transformFromJson(it) } ?: Transform.IDENTITY,
            keyframes = o.optJSONArray("keyframes")?.objects()?.map { k ->
                Keyframe(
                    k.getLong("timeMs"), transformFromJson(k),
                    k.optJSONObject("easing")?.let { easingFromJson(it) } ?: Easing.DEFAULT,
                )
            }?.sortedBy { it.timeMs } ?: emptyList(),
            opacity = o.optDouble("opacity", 1.0).toFloat(),
            volume = o.optDouble("volume", 0.0).toFloat(),
        )
    }

    private fun clipToJson(c: Clip) = JSONObject().apply {
        put("uri", c.uri.toString())
        put("sourceMs", c.sourceMs)
        put("startMs", c.startMs)
        put("endMs", c.endMs)
        c.speed?.let { s ->
            put("speed", JSONObject().apply {
                put("name", s.name)
                put("values", JSONArray().also { a -> s.values.forEach { a.put(it.toDouble()) } })
            })
        }
        if (c.denoise) put("denoise", true)
        put("keyframes", JSONArray().also { a ->
            c.keyframes.forEach { k ->
                a.put(JSONObject().apply {
                    put("timeMs", k.timeMs)
                    put("x", k.t.x.toDouble())
                    put("y", k.t.y.toDouble())
                    put("scale", k.t.scale.toDouble())
                    put("rotation", k.t.rotation.toDouble())
                    if (k.easing != Easing.DEFAULT) put("easing", easingToJson(k.easing))
                })
            }
        })
        c.transitionOut?.let { t ->
            put("transition", JSONObject().apply { put("type", t.type.name); put("ms", t.durationMs) })
        }
        if (c.effects.isNotEmpty()) put("effects", JSONArray().also { a -> c.effects.forEach { a.put(effectToJson(it)) } })
        c.shake?.let { s ->
            put("shake", JSONObject().apply {
                put("name", s.name)
                put("amplitude", s.amplitude.toDouble())
                put("frequency", s.frequency.toDouble())
                put("rotation", s.rotation.toDouble())
                put("zoom", s.zoom.toDouble())
                put("onBeat", s.onBeat)
            })
        }
    }

    private fun musicToJson(m: Music) = JSONObject().apply {
        put("uri", m.uri.toString())
        put("name", m.name)
        put("durationMs", m.durationMs)
        put("bpm", m.bpm.toDouble())
        put("beats", JSONArray().also { a ->
            m.beats.forEach { b ->
                a.put(JSONObject().put("ms", b.ms).put("s", b.strength.toDouble()).put("d", b.downbeat).put("m", b.manual))
            }
        })
        put("beatMode", m.beatMode.name)
        put("envelope", floatsToBase64(m.envelope))
        put("startMs", m.startMs)
        put("volume", m.volume.toDouble())
        if (m.stem != StemMode.FULL) put("stem", m.stem.name)
    }

    private fun textToJson(t: TextLayer) = JSONObject().apply {
        put("id", t.id)
        put("text", t.text)
        put("startMs", t.startMs)
        put("endMs", t.endMs)
        put("x", t.x.toDouble())
        put("y", t.y.toDouble())
        put("size", t.size.toDouble())
        put("colorArgb", t.colorArgb)
        put("bold", t.bold)
        put("outline", t.outline)
        put("shadow", t.shadow)
        put("fontId", t.fontId)
        put("italic", t.italic)
        put("uppercase", t.uppercase)
        put("letterSpacing", t.letterSpacing.toDouble())
        put("lineHeight", t.lineHeight.toDouble())
        put("align", t.align.name)
        put("opacity", t.opacity.toDouble())
        put("rotation", t.rotation.toDouble())
        put("outlineColor", t.outlineColor)
        put("outlineWidth", t.outlineWidth.toDouble())
        put("shadowColor", t.shadowColor)
        put("shadowBlur", t.shadowBlur.toDouble())
        put("shadowDx", t.shadowDx.toDouble())
        put("shadowDy", t.shadowDy.toDouble())
        put("glow", t.glow)
        put("glowColor", t.glowColor)
        put("glowRadius", t.glowRadius.toDouble())
        put("boxEnabled", t.boxEnabled)
        put("boxColor", t.boxColor)
        put("boxOpacity", t.boxOpacity.toDouble())
        put("boxPadding", t.boxPadding.toDouble())
        put("boxRadius", t.boxRadius.toDouble())
        if (t.accentFrom >= 0) { put("accentFrom", t.accentFrom); put("accentTo", t.accentTo); put("accentColor", t.accentColor) }
        if (t.subtitle) put("subtitle", true)
        if (t.wordTimes.isNotEmpty()) put("wordTimes", org.json.JSONArray(t.wordTimes))
        if (t.unsure.isNotEmpty()) put("unsure", org.json.JSONArray(t.unsure))
        if (t.karaoke != KaraokeMode.NONE) put("karaoke", t.karaoke.name)
        if (t.emoji.isNotEmpty()) put("emoji", t.emoji)
        t.gradient?.let { g ->
            put("gradient", JSONObject().apply {
                put("from", g.from); put("to", g.to); put("angle", g.angleDeg.toDouble())
            })
        }
        put("animIn", t.animIn.name)
        put("animInMs", t.animInMs)
        put("animOut", t.animOut.name)
        put("animOutMs", t.animOutMs)
        if (t.keyframes.isNotEmpty()) put("keyframes", JSONArray().also { a ->
            t.keyframes.forEach { k ->
                a.put(transformToJson(k.t).apply {
                    put("timeMs", k.timeMs)
                    if (k.easing != Easing.DEFAULT) put("easing", easingToJson(k.easing))
                })
            }
        })
    }

    // ---------- JSON: чтение ----------

    private fun clipFromJson(o: JSONObject): Clip {
        val sourceMs = o.getLong("sourceMs")
        return Clip(
            id = Clip.nextId(), // id живут только в сессии
            uri = Uri.parse(o.getString("uri")),
            sourceMs = sourceMs,
            startMs = o.optLong("startMs", 0L),
            endMs = o.optLong("endMs", sourceMs),
            denoise = o.optBoolean("denoise", false),
            speed = o.optJSONObject("speed")?.let { s ->
                SpeedCurve(s.getString("name"), s.getJSONArray("values").let { a ->
                    List(a.length()) { a.getDouble(it).toFloat() }
                })
            },
            keyframes = o.optJSONArray("keyframes")?.objects()?.map { k ->
                Keyframe(
                    k.getLong("timeMs"),
                    Transform(
                        k.getDouble("x").toFloat(),
                        k.getDouble("y").toFloat(),
                        k.getDouble("scale").toFloat(),
                        k.getDouble("rotation").toFloat(),
                    ),
                    k.optJSONObject("easing")?.let { easingFromJson(it) } ?: Easing.DEFAULT,
                )
            } ?: emptyList(),
            effects = o.optJSONArray("effects")?.objects()?.mapNotNull { effectFromJson(it) } ?: emptyList(),
            // Неизвестный тип (файл из новой версии) — просто склейка.
            transitionOut = o.optJSONObject("transition")?.let { t ->
                TransitionType.entries.firstOrNull { it.name == t.optString("type") }
                    ?.let { Transition(it, t.optLong("ms", Transition.DEFAULT_MS)) }
            },
            shake = o.optJSONObject("shake")?.let { s ->
                Shake(
                    name = s.getString("name"),
                    amplitude = s.getDouble("amplitude").toFloat(),
                    frequency = s.getDouble("frequency").toFloat(),
                    rotation = s.getDouble("rotation").toFloat(),
                    zoom = s.getDouble("zoom").toFloat(),
                    onBeat = s.getBoolean("onBeat"),
                )
            },
        )
    }

    private fun easingToJson(e: Easing) = JSONObject().apply {
        put("name", e.name)
        put("x1", e.x1.toDouble()); put("y1", e.y1.toDouble())
        put("x2", e.x2.toDouble()); put("y2", e.y2.toDouble())
    }

    private fun easingFromJson(e: JSONObject): Easing {
        val name = e.optString("name")
        return Easing.PRESETS.firstOrNull { it.name == name } ?: Easing(
            name.ifEmpty { Easing.CUSTOM },
            e.getDouble("x1").toFloat(), e.getDouble("y1").toFloat(),
            e.getDouble("x2").toFloat(), e.getDouble("y2").toFloat(),
        )
    }

    private fun effectToJson(e: ClipEffect) = JSONObject().apply {
        put("id", e.id)
        put("type", e.type.name)
        put("enabled", e.enabled)
        put("params", JSONObject().also { po ->
            e.params.forEach { (name, p) ->
                po.put(name, JSONObject().apply {
                    put("value", p.value.toDouble())
                    if (p.keys.isNotEmpty()) put("keys", JSONArray().also { a ->
                        p.keys.forEach { k ->
                            a.put(JSONObject().apply {
                                put("t", k.timeMs)
                                put("v", k.v.toDouble())
                                if (k.easing != Easing.DEFAULT) put("easing", easingToJson(k.easing))
                            })
                        }
                    })
                })
            }
        })
    }

    /** null — неизвестный тип (файл из более новой версии): эффект пропускаем. */
    private fun effectFromJson(o: JSONObject): ClipEffect? {
        val type = FxType.entries.firstOrNull { it.name == o.optString("type") } ?: return null
        val po = o.optJSONObject("params")
        // Параметры берём по спецификации типа: недостающие получают значения по умолчанию.
        val params = type.specs.associate { spec ->
            val pj = po?.optJSONObject(spec.id)
            spec.id to if (pj == null) FxParam(spec.default) else FxParam(
                value = pj.optDouble("value", spec.default.toDouble()).toFloat(),
                keys = pj.optJSONArray("keys")?.objects()?.map { k ->
                    FxKey(
                        k.getLong("t"), k.getDouble("v").toFloat(),
                        k.optJSONObject("easing")?.let { easingFromJson(it) } ?: Easing.DEFAULT,
                    )
                }?.sortedBy { it.timeMs } ?: emptyList(),
            )
        }
        return ClipEffect(
            id = if (o.has("id")) o.getLong("id") else Fx.nextId(),
            type = type, params = params, enabled = o.optBoolean("enabled", true),
        )
    }

    private fun musicFromJson(o: JSONObject) = Music(
        uri = Uri.parse(o.getString("uri")),
        name = o.getString("name"),
        durationMs = o.getLong("durationMs"),
        bpm = o.getDouble("bpm").toFloat(),
        beats = if (o.has("beats")) o.getJSONArray("beats").let { a ->
            List(a.length()) {
                val b = a.getJSONObject(it)
                Beat(b.getLong("ms"), b.optDouble("s", 0.5).toFloat(), b.optBoolean("d", false), b.optBoolean("m", false))
            }
        } else o.getJSONArray("beatsMs").let { a -> List(a.length()) { Beat(a.getLong(it), 0.5f, it % 4 == 0) } },
        beatMode = runCatching { BeatMode.valueOf(o.optString("beatMode", "ALL")) }.getOrDefault(BeatMode.ALL),
        envelope = base64ToFloats(o.optString("envelope", "")),
        startMs = o.optLong("startMs", 0L),
        volume = o.optDouble("volume", 1.0).toFloat(),
        stem = runCatching { StemMode.valueOf(o.optString("stem", "FULL")) }.getOrDefault(StemMode.FULL),
    )

    private fun textFromJson(o: JSONObject): TextLayer {
        val d = TextLayer(0, "", 0, 0) // значения по умолчанию для старых проектов
        fun f(k: String, def: Float) = o.optDouble(k, def.toDouble()).toFloat()
        return TextLayer(
            id = TextLayers.nextId(),
            text = o.getString("text"),
            startMs = o.getLong("startMs"),
            endMs = o.getLong("endMs"),
            x = f("x", 0f),
            y = f("y", 0f),
            size = f("size", 1f),
            colorArgb = o.optInt("colorArgb", d.colorArgb),
            bold = o.optBoolean("bold", true),
            outline = o.optBoolean("outline", false),
            shadow = o.optBoolean("shadow", true),
            fontId = o.optString("fontId", d.fontId).ifEmpty { d.fontId },
            italic = o.optBoolean("italic", false),
            uppercase = o.optBoolean("uppercase", false),
            letterSpacing = f("letterSpacing", d.letterSpacing),
            lineHeight = f("lineHeight", d.lineHeight),
            align = TextAlignment.entries.firstOrNull { it.name == o.optString("align") } ?: d.align,
            opacity = f("opacity", d.opacity),
            rotation = f("rotation", d.rotation),
            outlineColor = o.optInt("outlineColor", d.outlineColor),
            outlineWidth = f("outlineWidth", d.outlineWidth),
            shadowColor = o.optInt("shadowColor", d.shadowColor),
            shadowBlur = f("shadowBlur", d.shadowBlur),
            shadowDx = f("shadowDx", d.shadowDx),
            shadowDy = f("shadowDy", d.shadowDy),
            glow = o.optBoolean("glow", false),
            glowColor = o.optInt("glowColor", d.glowColor),
            glowRadius = f("glowRadius", d.glowRadius),
            boxEnabled = o.optBoolean("boxEnabled", false),
            boxColor = o.optInt("boxColor", d.boxColor),
            boxOpacity = f("boxOpacity", d.boxOpacity),
            boxPadding = f("boxPadding", d.boxPadding),
            boxRadius = f("boxRadius", d.boxRadius),
            accentFrom = o.optInt("accentFrom", -1),
            accentTo = o.optInt("accentTo", -1),
            accentColor = o.optInt("accentColor", d.accentColor),
            subtitle = o.optBoolean("subtitle", false),
            wordTimes = o.optJSONArray("wordTimes")?.let { a -> List(a.length()) { a.getLong(it) } } ?: emptyList(),
            unsure = o.optJSONArray("unsure")?.let { a -> List(a.length()) { a.getInt(it) } } ?: emptyList(),
            karaoke = KaraokeMode.entries.firstOrNull { it.name == o.optString("karaoke") } ?: KaraokeMode.NONE,
            emoji = o.optString("emoji", ""),
            gradient = o.optJSONObject("gradient")?.let { g ->
                TextGradient(g.optInt("from", d.colorArgb), g.optInt("to", d.colorArgb), g.optDouble("angle", 90.0).toFloat())
            },
            animIn = TextAnim.entries.firstOrNull { it.name == o.optString("animIn") } ?: TextAnim.NONE,
            animInMs = o.optLong("animInMs", d.animInMs),
            animOut = TextAnim.entries.firstOrNull { it.name == o.optString("animOut") } ?: TextAnim.NONE,
            animOutMs = o.optLong("animOutMs", d.animOutMs),
            keyframes = o.optJSONArray("keyframes")?.objects()?.map { k ->
                Keyframe(
                    k.getLong("timeMs"), transformFromJson(k),
                    k.optJSONObject("easing")?.let { easingFromJson(it) } ?: Easing.DEFAULT,
                )
            }?.sortedBy { it.timeMs } ?: emptyList(),
        )
    }

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

    // ---- Цветокор ----
    private fun wheelToJson(w: ColorWheel) = JSONObject().apply {
        put("x", w.x.toDouble()); put("y", w.y.toDouble()); put("luma", w.luma.toDouble())
    }

    private fun wheelFromJson(o: JSONObject?) = if (o == null) ColorWheel() else ColorWheel(
        o.optDouble("x", 0.0).toFloat(), o.optDouble("y", 0.0).toFloat(), o.optDouble("luma", 0.0).toFloat()
    )

    private fun curveToJson(c: GradeCurve) = JSONArray().also { a -> c.points.forEach { a.put(it.toDouble()) } }

    private fun curveFromJson(a: JSONArray?): GradeCurve {
        if (a == null || a.length() != GradeCurve.IDENTITY.size) return GradeCurve()
        return GradeCurve(List(a.length()) { a.getDouble(it).toFloat() })
    }

    private fun gradeToJson(g: ColorGrade) = JSONObject().apply {
        put("exposure", g.exposure.toDouble()); put("contrast", g.contrast.toDouble())
        put("highlights", g.highlights.toDouble()); put("shadows", g.shadows.toDouble())
        put("whites", g.whites.toDouble()); put("blacks", g.blacks.toDouble())
        put("temperature", g.temperature.toDouble()); put("tint", g.tint.toDouble())
        put("saturation", g.saturation.toDouble()); put("vibrance", g.vibrance.toDouble())
        put("lift", wheelToJson(g.lift)); put("gamma", wheelToJson(g.gamma))
        put("gain", wheelToJson(g.gain)); put("offset", wheelToJson(g.offset))
        put("master", curveToJson(g.master)); put("red", curveToJson(g.red))
        put("green", curveToJson(g.green)); put("blue", curveToJson(g.blue))
        g.look?.let { put("look", it) }
        put("lookAmount", g.lookAmount.toDouble())
        put("vignette", g.vignette.toDouble())
    }

    private fun gradeFromJson(o: JSONObject): ColorGrade {
        fun f(k: String, d: Double = 0.0) = o.optDouble(k, d).toFloat()
        return ColorGrade(
            exposure = f("exposure"), contrast = f("contrast"), highlights = f("highlights"), shadows = f("shadows"),
            whites = f("whites"), blacks = f("blacks"), temperature = f("temperature"), tint = f("tint"),
            saturation = f("saturation"), vibrance = f("vibrance"),
            lift = wheelFromJson(o.optJSONObject("lift")), gamma = wheelFromJson(o.optJSONObject("gamma")),
            gain = wheelFromJson(o.optJSONObject("gain")), offset = wheelFromJson(o.optJSONObject("offset")),
            master = curveFromJson(o.optJSONArray("master")), red = curveFromJson(o.optJSONArray("red")),
            green = curveFromJson(o.optJSONArray("green")), blue = curveFromJson(o.optJSONArray("blue")),
            look = if (o.has("look")) o.getString("look") else null,
            lookAmount = f("lookAmount", 80.0),
            vignette = f("vignette"),
        )
    }

    private fun floatsToBase64(f: FloatArray): String {
        val buf = ByteBuffer.allocate(f.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.asFloatBuffer().put(f)
        return Base64.encodeToString(buf.array(), Base64.NO_WRAP)
    }

    private fun base64ToFloats(s: String): FloatArray {
        if (s.isEmpty()) return FloatArray(0)
        val bytes = Base64.decode(s, Base64.NO_WRAP)
        val out = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out)
        return out
    }
}
