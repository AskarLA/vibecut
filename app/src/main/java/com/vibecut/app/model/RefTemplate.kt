package com.vibecut.app.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Крупность плана в слоте шаблона (по размеру лица в референсе). */
enum class RefShot(val title: String) { CLOSE("Крупный"), MEDIUM("Средний"), WIDE("Общий"), ANY("Любой") }

/** Насколько движется кадр в слоте. */
enum class RefMotion(val title: String) { STATIC("Статика"), MEDIUM("Движение"), HIGH("Сильное движение") }

/**
 * Событие, найденное в референсе: вспышка, затемнение, зум-удар, тряска.
 * Кадры — номера кадров референса [startFrame, endFrame]. approx — измерено приблизительно.
 */
data class RefEvent(val type: String, val startFrame: Int, val endFrame: Int, val intensity: Float, val approx: Boolean = false) {
    companion object {
        const val FLASH = "flash"
        const val BLACKOUT = "blackout"
        const val ZOOM_PUNCH = "zoom_punch"
        const val SHAKE = "shake"
    }
}

/**
 * Слот шаблона — один шот референса [startFrame, endFrame) с тем, что с ним сделано:
 * ключи движения (время — мс от начала слота, формат ключей VibeCut), тряска, эффекты и переход в следующий.
 * Требования к клипу (крупность, движение, лицо) — для подбора своих клипов в фазе 6.
 */
data class RefSlot(
    val startFrame: Int,
    val endFrame: Int,
    val shot: RefShot = RefShot.ANY,
    val motion: RefMotion = RefMotion.STATIC,
    val hasFace: Boolean? = null,
    val keyframes: List<Keyframe> = emptyList(),
    val shake: Shake? = null,
    val effects: List<ClipEffect> = emptyList(),
    val transitionOut: Transition? = null,
    /** Переход определён приблизительно (по правилам, а не точным измерением). */
    val transitionApprox: Boolean = false,
    /** Склейка в начале слота попадает в бит (±1 кадр). */
    val cutOnBeat: Boolean = false,
)

/**
 * Шаблон «Повторить эдит»: структура чужого ролика, измеренная по кадрам. Версионированный JSON
 * в библиотеке приложения (files/ref_templates). Всё в форматах VibeCut — ключи, тряска, эффекты, переходы.
 */
data class RefTemplate(
    val id: String,
    val name: String,
    val source: String,
    val fps: Float,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val bpm: Float,
    val beatsMs: List<Long>,
    val slots: List<RefSlot>,
    val events: List<RefEvent>,
    val createdAt: Long = System.currentTimeMillis(),
    /** Сколько шёл анализ, мс (для отчёта о скорости). */
    val analysisMs: Long = 0L,
    /** Настоящее время каждого кадра от начала, мс: кадры в роликах идут не строго ровно. Пусто — по fps. */
    val timesMs: List<Long> = emptyList(),
) {
    fun frameMs(frame: Int): Long = timesMs.getOrNull(frame) ?: Math.round(frame * 1000.0 / fps)

    /** Сводка по-русски: «12 шотов, 128 BPM, зумы на биты, 3 вспышки, тряска в 2 шотах». */
    fun summary(): String {
        val parts = ArrayList<String>()
        parts += "${slots.size} ${plural(slots.size, "шот", "шота", "шотов")}"
        if (bpm > 0f) parts += "${Math.round(bpm)} BPM"
        val onBeat = slots.drop(1).count { it.cutOnBeat }
        if (slots.size > 1 && onBeat > 0) parts += if (onBeat == slots.size - 1) "все склейки в бит" else "$onBeat из ${slots.size - 1} склеек в бит"
        val zooms = events.count { it.type == RefEvent.ZOOM_PUNCH }
        if (zooms > 0) {
            val beatZooms = events.filter { it.type == RefEvent.ZOOM_PUNCH }.count { e -> beatsMs.any { kotlin.math.abs(it - frameMs(e.startFrame)) <= 1000 / fps } }
            parts += if (beatZooms > 0 && beatZooms * 2 >= zooms) "зумы на биты" else "$zooms ${plural(zooms, "зум-удар", "зум-удара", "зум-ударов")}"
        }
        val flashes = events.count { it.type == RefEvent.FLASH } + slots.count { it.transitionOut?.type == TransitionType.FLASH }
        if (flashes > 0) parts += "$flashes ${plural(flashes, "вспышка", "вспышки", "вспышек")}"
        val moving = slots.count { it.keyframes.isNotEmpty() }
        if (moving > 0) parts += "движение камеры в $moving ${plural(moving, "шоте", "шотах", "шотах")}"
        val shaky = slots.count { it.shake != null }
        if (shaky > 0) parts += "тряска в $shaky ${plural(shaky, "шоте", "шотах", "шотах")}"
        val tr = slots.mapNotNull { it.transitionOut?.type }.groupingBy { it }.eachCount()
        if (tr.isNotEmpty()) parts += "переходы: " + tr.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key.title.lowercase()} ×${it.value}" }
        return parts.joinToString(", ")
    }

    companion object {
        const val VERSION = 1

        fun plural(n: Int, one: String, few: String, many: String): String {
            val m10 = n % 10
            val m100 = n % 100
            return when {
                m10 == 1 && m100 != 11 -> one
                m10 in 2..4 && m100 !in 12..14 -> few
                else -> many
            }
        }
    }
}

/** Библиотека шаблонов «Повторить эдит»: files/ref_templates/<id>.json. */
object RefTemplates {
    private fun dir(c: Context) = File(c.filesDir, "ref_templates").apply { mkdirs() }
    private fun safe(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }

    fun save(c: Context, t: RefTemplate) {
        if (!safe(t.id)) return
        File(dir(c), "${t.id}.json").writeText(toJson(ProjectStore(c), t).toString())
    }

    fun list(c: Context): List<RefTemplate> {
        val store = ProjectStore(c)
        return (dir(c).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { f -> runCatching { fromJson(store, JSONObject(f.readText())) }.getOrNull() }
            .sortedByDescending { it.createdAt }
    }

    fun delete(c: Context, id: String) {
        if (safe(id)) File(dir(c), "$id.json").delete()
    }

    fun toJson(store: ProjectStore, t: RefTemplate): JSONObject = JSONObject().apply {
        put("version", RefTemplate.VERSION)
        put("id", t.id); put("name", t.name); put("source", t.source)
        put("fps", t.fps.toDouble()); put("width", t.width); put("height", t.height)
        put("durationMs", t.durationMs); put("bpm", t.bpm.toDouble())
        put("beats", JSONArray().also { a -> t.beatsMs.forEach { a.put(it) } })
        put("createdAt", t.createdAt); put("analysisMs", t.analysisMs)
        put("times", JSONArray().also { a -> t.timesMs.forEach { a.put(it) } })
        put("events", JSONArray().also { a ->
            t.events.forEach { e ->
                a.put(JSONObject().apply {
                    put("type", e.type); put("start", e.startFrame); put("end", e.endFrame)
                    put("intensity", e.intensity.toDouble()); if (e.approx) put("approx", true)
                })
            }
        })
        put("slots", JSONArray().also { a ->
            t.slots.forEach { s ->
                a.put(JSONObject().apply {
                    put("start", s.startFrame); put("end", s.endFrame)
                    put("shot", s.shot.name); put("motion", s.motion.name)
                    s.hasFace?.let { put("face", it) }
                    put("keyframes", JSONArray().also { k -> s.keyframes.forEach { k.put(store.keyframeToJson(it)) } })
                    s.shake?.let { sh ->
                        put("shake", JSONObject().apply {
                            put("name", sh.name); put("amplitude", sh.amplitude.toDouble()); put("frequency", sh.frequency.toDouble())
                            put("rotation", sh.rotation.toDouble()); put("zoom", sh.zoom.toDouble()); put("onBeat", sh.onBeat)
                        })
                    }
                    put("effects", JSONArray().also { k -> s.effects.forEach { k.put(store.effectToJson(it)) } })
                    s.transitionOut?.let { tr ->
                        put("transition", JSONObject().apply { put("type", tr.type.name); put("ms", tr.durationMs); put("color", tr.color) })
                    }
                    if (s.transitionApprox) put("trApprox", true)
                    if (s.cutOnBeat) put("onBeat", true)
                })
            }
        })
    }

    fun fromJson(store: ProjectStore, o: JSONObject): RefTemplate {
        fun <T> arr(name: String, f: (JSONObject) -> T): List<T> =
            o.optJSONArray(name)?.let { a -> List(a.length()) { f(a.getJSONObject(it)) } } ?: emptyList()
        val beats = o.optJSONArray("beats")?.let { a -> List(a.length()) { a.getLong(it) } } ?: emptyList()
        return RefTemplate(
            id = o.getString("id"), name = o.optString("name"), source = o.optString("source"),
            fps = o.optDouble("fps", 30.0).toFloat(), width = o.optInt("width"), height = o.optInt("height"),
            durationMs = o.optLong("durationMs"), bpm = o.optDouble("bpm", 0.0).toFloat(), beatsMs = beats,
            createdAt = o.optLong("createdAt"), analysisMs = o.optLong("analysisMs"),
            timesMs = o.optJSONArray("times")?.let { a -> List(a.length()) { a.getLong(it) } } ?: emptyList(),
            events = arr("events") { e ->
                RefEvent(e.getString("type"), e.getInt("start"), e.getInt("end"), e.optDouble("intensity", 1.0).toFloat(), e.optBoolean("approx"))
            },
            slots = arr("slots") { s ->
                RefSlot(
                    startFrame = s.getInt("start"), endFrame = s.getInt("end"),
                    shot = RefShot.entries.firstOrNull { it.name == s.optString("shot") } ?: RefShot.ANY,
                    motion = RefMotion.entries.firstOrNull { it.name == s.optString("motion") } ?: RefMotion.STATIC,
                    hasFace = if (s.has("face")) s.getBoolean("face") else null,
                    keyframes = s.optJSONArray("keyframes")?.let { a -> List(a.length()) { store.keyframeFromJson(a.getJSONObject(it)) } } ?: emptyList(),
                    shake = s.optJSONObject("shake")?.let { sh ->
                        Shake(sh.getString("name"), sh.getDouble("amplitude").toFloat(), sh.getDouble("frequency").toFloat(),
                            sh.getDouble("rotation").toFloat(), sh.getDouble("zoom").toFloat(), sh.getBoolean("onBeat"))
                    },
                    effects = s.optJSONArray("effects")?.let { a -> List(a.length()) { a.getJSONObject(it) }.mapNotNull { store.effectFromJson(it) } } ?: emptyList(),
                    transitionOut = s.optJSONObject("transition")?.let { tr ->
                        TransitionType.entries.firstOrNull { it.name == tr.optString("type") }
                            ?.let { Transition(it, tr.optLong("ms", Transition.DEFAULT_MS), tr.optInt("color", Transition.DEFAULT_COLOR)) }
                    },
                    transitionApprox = s.optBoolean("trApprox"),
                    cutOnBeat = s.optBoolean("onBeat"),
                )
            },
        )
    }
}
