package com.vibecut.app.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Пресет — готовый набор: эффекты (с ключами, кривыми и «на бит»), ключи движения, тряска и кривая скорости.
 * Пустые части пресета клип не меняют. Свои пресеты сохраняются из любого клипа.
 */
data class EffectPreset(
    val id: String,
    val name: String,
    val hint: String,
    val effects: List<ClipEffect> = emptyList(),
    val keyframes: List<Keyframe> = emptyList(),
    val shake: Shake? = null,
    val speed: SpeedCurve? = null,
    val builtIn: Boolean = true,
) {
    /** Срабатывает на биты музыки сам. */
    val onBeats: Boolean get() = effects.any { it.beat != null } || shake?.onBeat == true
}

object EffectPresets {

    private fun fx(type: FxType, beat: BeatSync? = null, vararg values: Pair<String, Float>): ClipEffect {
        var e = ClipEffect(type = type, beat = beat)
        for ((k, v) in values) e = Fx.setValue(e, k, 0, v)
        return e
    }

    private fun keyed(e: ClipEffect, id: String, vararg keys: FxKey): ClipEffect =
        e.copy(params = e.params + (id to FxParam(keys.first().v, keys.toList())))

    /** Встроенные пресеты (1.4) и варианты тряски. */
    val BUILT_IN: List<EffectPreset> = listOf(
        EffectPreset(
            "zoom_punch_beat", "Зум-удар на бит", "Наезд, вспышка, тряска и смаз на каждый бит",
            effects = listOf(
                fx(FxType.ZOOM_PUNCH, BeatSync(1, 7)),
                fx(FxType.SHAKE, BeatSync(0, 9), "amount" to 35f, "speed" to 16f),
                fx(FxType.FLASH, BeatSync(0, 4), "amount" to 35f),
                fx(FxType.MOTION_BLUR),
            ),
        ),
        EffectPreset(
            "shake_tile", "Тряска без чёрных краёв", "Тряска камеры, края закрывает «Плитка» — без наезда",
            effects = listOf(fx(FxType.MOTION_TILE), fx(FxType.MOTION_BLUR)),
            shake = Shake("Без краёв", 0.6f, 0.5f, 0.45f, 0f, onBeat = false, cover = false),
        ),
        EffectPreset(
            "swipe_tile", "Свайп с плиткой", "Клип въезжает сбоку, за ним тянутся копии кадра со смазом",
            effects = listOf(fx(FxType.MOTION_TILE), fx(FxType.MOTION_BLUR, null, "amount" to 160f)),
            keyframes = listOf(
                Keyframe(0, Transform(x = 0.7f), Easing.EXPO_OUT, KProp.maskOf(KProp.X)),
                Keyframe(450, Transform(), Easing.EXPO_OUT, KProp.maskOf(KProp.X)),
            ),
        ),
        EffectPreset(
            "pull_tile", "Отъезд в плитку", "Камера отъезжает, кадр повторяется вокруг себя",
            effects = listOf(fx(FxType.MOTION_TILE), fx(FxType.MOTION_BLUR)),
            keyframes = listOf(
                Keyframe(0, Transform(), Easing.EASY_EASE, KProp.maskOf(KProp.SCALE)),
                Keyframe(900, Transform(scale = 0.5f), Easing.EASY_EASE, KProp.maskOf(KProp.SCALE)),
            ),
        ),
        EffectPreset(
            "velocity_slow", "Velocity-замедление", "Разгон, резкое замедление в середине и снова разгон",
            effects = listOf(fx(FxType.MOTION_BLUR)),
            speed = SpeedCurve.PRESETS.first { it.name == "Hero" },
        ),
        EffectPreset(
            "glitch_beat", "Глитч на бит", "Цифровой сбой и разъезд цветов на каждый бит",
            effects = listOf(
                fx(FxType.GLITCH, BeatSync(0, 6), "amount" to 80f),
                fx(FxType.RGB_SPLIT, BeatSync(0, 8), "amount" to 60f),
            ),
        ),
        EffectPreset(
            "neon_person", "Неоновый контур человека", "Нейросеть находит человека и обводит его неоном",
            effects = listOf(
                fx(FxType.PERSON_OUTLINE, null, "width" to 8f, "glow" to 85f, "hue" to 300f),
                fx(FxType.DEEP_GLOW, null, "amount" to 70f, "threshold" to 70f, "hue" to 300f, "tint" to 60f),
            ),
        ),
        EffectPreset(
            "depth_zoom", "3D-зум из фото", "Объём из обычного кадра: передний план наезжает сильнее фона",
            effects = listOf(keyed(ClipEffect(type = FxType.DEPTH_3D), "amount", FxKey(0, 0f, Easing.EASY_EASE), FxKey(2000, 100f, Easing.EASY_EASE))),
        ),
        // Варианты тряски.
        EffectPreset("shake_soft", "Мягкая тряска", "Лёгкая ручная камера", effects = listOf(fx(FxType.SHAKE, null, "amount" to 18f, "speed" to 4f, "rotation" to 25f, "zoom" to 25f))),
        EffectPreset("shake_hard", "Жёсткая тряска", "Сильная тряска со смазом", effects = listOf(fx(FxType.SHAKE, null, "amount" to 85f, "speed" to 18f, "rotation" to 50f), fx(FxType.MOTION_BLUR))),
        EffectPreset("shake_v", "Вертикальная тряска", "Трясёт только вверх-вниз", effects = listOf(fx(FxType.SHAKE, null, "amount" to 55f, "speed" to 12f, "axis" to 1f), fx(FxType.MOTION_BLUR))),
        EffectPreset("shake_h", "Горизонтальная тряска", "Трясёт только влево-вправо", effects = listOf(fx(FxType.SHAKE, null, "amount" to 55f, "speed" to 12f, "axis" to 2f), fx(FxType.MOTION_BLUR))),
        EffectPreset("shake_rot", "Поворотная тряска", "Кадр качается поворотом", effects = listOf(fx(FxType.SHAKE, null, "amount" to 60f, "speed" to 8f, "rotation" to 80f, "axis" to 3f), fx(FxType.MOTION_BLUR))),
        EffectPreset("shake_3d", "3D-тряска", "Тряска с наклоном в глубину и смазом", effects = listOf(fx(FxType.SHAKE_3D), fx(FxType.MOTION_BLUR))),
    )

    /**
     * Пресет на клип: эффекты тех же типов заменяются, остальные остаются. Ключи движения растягиваются,
     * если длиннее клипа, а последний ключ прилипает к ближайшему биту (beatsInClipMs — выходное время клипа).
     */
    fun apply(p: EffectPreset, clip: Clip, beatsInClipMs: List<Long> = emptyList()): Clip {
        val types = p.effects.map { it.type }.toSet()
        val effects = clip.effects.filterNot { it.type in types } + p.effects.map { it.copy(id = Fx.nextId()) }
        var keys = clip.keyframes
        if (p.keyframes.isNotEmpty()) {
            val len = clip.lengthMs
            val span = p.keyframes.last().timeMs.coerceAtLeast(1L)
            val k = if (span > len) len.toFloat() / span else 1f
            keys = p.keyframes.map { it.copy(timeMs = (it.timeMs * k).toLong()) }
            val last = keys.last().timeMs
            val prev = keys.getOrNull(keys.size - 2)?.timeMs ?: 0L
            val snap = beatsInClipMs.filter { it in (prev + 100)..len }.minByOrNull { kotlin.math.abs(it - last) }
            if (snap != null && kotlin.math.abs(snap - last) <= last / 2) keys = keys.dropLast(1) + keys.last().copy(timeMs = snap)
        }
        return clip.copy(
            effects = effects,
            keyframes = keys,
            shake = p.shake ?: clip.shake,
            speed = p.speed ?: clip.speed,
        )
    }

    /** Свой пресет из клипа: эффекты, ключи, тряска и скорость как есть. */
    fun fromClip(name: String, clip: Clip): EffectPreset = EffectPreset(
        id = "user_" + System.currentTimeMillis(), name = name, hint = "Свой пресет",
        effects = clip.effects, keyframes = clip.keyframes, shake = clip.shake, speed = clip.speed, builtIn = false,
    )

    // ---- Свои пресеты: SharedPreferences, формат эффектов и ключей — как в проекте ----

    private const val PREFS = "fx_presets"
    private const val KEY = "user"

    fun loadUser(context: Context): List<EffectPreset> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        val store = ProjectStore(context)
        return runCatching {
            val a = JSONArray(raw)
            List(a.length()) { i -> fromJson(store, a.getJSONObject(i)) }
        }.getOrDefault(emptyList())
    }

    fun saveUser(context: Context, list: List<EffectPreset>) {
        val store = ProjectStore(context)
        val a = JSONArray().also { arr -> list.filter { !it.builtIn }.forEach { arr.put(toJson(store, it)) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, a.toString()).apply()
    }

    private fun toJson(store: ProjectStore, p: EffectPreset) = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("effects", JSONArray().also { a -> p.effects.forEach { a.put(store.effectToJson(it)) } })
        put("keyframes", JSONArray().also { a -> p.keyframes.forEach { a.put(store.keyframeToJson(it)) } })
        p.speed?.let { s ->
            put("speed", JSONObject().apply {
                put("name", s.name)
                put("values", JSONArray().also { a -> s.values.forEach { a.put(it.toDouble()) } })
            })
        }
        p.shake?.let { s ->
            put("shake", JSONObject().apply {
                put("name", s.name); put("amplitude", s.amplitude.toDouble()); put("frequency", s.frequency.toDouble())
                put("rotation", s.rotation.toDouble()); put("zoom", s.zoom.toDouble()); put("onBeat", s.onBeat); put("cover", s.cover)
            })
        }
    }

    private fun fromJson(store: ProjectStore, o: JSONObject): EffectPreset {
        val fx = o.optJSONArray("effects")?.let { a -> List(a.length()) { a.getJSONObject(it) }.mapNotNull { store.effectFromJson(it) } } ?: emptyList()
        val keys = o.optJSONArray("keyframes")?.let { a -> List(a.length()) { store.keyframeFromJson(a.getJSONObject(it)) } }?.sortedBy { it.timeMs } ?: emptyList()
        val speed = o.optJSONObject("speed")?.let { s ->
            SpeedCurve(s.getString("name"), s.getJSONArray("values").let { a -> List(a.length()) { a.getDouble(it).toFloat() } })
        }
        val shake = o.optJSONObject("shake")?.let { s ->
            Shake(
                s.getString("name"), s.getDouble("amplitude").toFloat(), s.getDouble("frequency").toFloat(),
                s.getDouble("rotation").toFloat(), s.getDouble("zoom").toFloat(), s.getBoolean("onBeat"), s.optBoolean("cover", true),
            )
        }
        return EffectPreset(o.getString("id"), o.getString("name"), "Свой пресет", fx, keys, shake, speed, builtIn = false)
    }
}
