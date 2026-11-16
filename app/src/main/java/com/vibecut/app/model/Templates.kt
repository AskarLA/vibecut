package com.vibecut.app.model

/** Стиль эдита (не копия чьего-то шаблона): темп, переходы, эффекты, тряска и цветокор. */
data class EditTemplate(
    val id: String,
    val title: String,
    val description: String,
    val pace: AutoEdit.Pace,
    val transitions: List<TransitionType>,
    val effects: List<ClipEffect>,
    /** Имя из Shake.PRESETS; null — без тряски. */
    val shakePreset: String?,
    /** Имя из LOOKS; цветокор применяет ведущий отдельно. */
    val lookName: String?,
    /** Цвет обложки (ARGB). */
    val accent: Int,
)

private fun fx(type: FxType, vararg p: Pair<String, Float>): ClipEffect =
    p.fold(ClipEffect(type = type)) { e, (id, v) -> Fx.setValue(e, id, 0L, v) }

val TEMPLATES: List<EditTemplate> = listOf(
    EditTemplate(
        "phonk", "Фонк-эдит", "Быстрые склейки, глитч, хлысты и тряска на бит",
        AutoEdit.Pace.FAST,
        listOf(TransitionType.GLITCH, TransitionType.WHIP_LEFT, TransitionType.WHIP_RIGHT, TransitionType.IMPACT),
        listOf(fx(FxType.RGB_SPLIT, "amount" to 35f), fx(FxType.MOTION_BLUR, "amount" to 100f)),
        "Бас на бит", "Neon Noir", 0xFFFF2D55.toInt(),
    ),
    EditTemplate(
        "cinema", "Кино", "Спокойный ритм, растворения, кинопечать и зерно",
        AutoEdit.Pace.SLOW,
        listOf(TransitionType.DISSOLVE, TransitionType.DISSOLVE_ZOOM, TransitionType.DIP_BLACK),
        listOf(fx(FxType.GRAIN, "amount" to 30f)),
        null, "Кинопечать", 0xFF3A6EA5.toInt(),
    ),
    EditTemplate(
        "sport", "Спорт-хайлайт", "Быстрый темп, рывки и смаз движения",
        AutoEdit.Pace.FAST,
        listOf(TransitionType.PUNCH_IN, TransitionType.PULL_OUT, TransitionType.WHIP_UP, TransitionType.IMPACT),
        listOf(fx(FxType.MOTION_BLUR, "amount" to 140f, "flow" to 100f)),
        "Удар", "Teal & Orange", 0xFFFF8A00.toInt(),
    ),
    EditTemplate(
        "amv", "Аниме-AMV", "Вспышки на сильных долях и мягкое свечение",
        AutoEdit.Pace.MEDIUM,
        listOf(TransitionType.FLASH, TransitionType.TWIST, TransitionType.FLASH, TransitionType.PUNCH_IN),
        listOf(fx(FxType.GLOW, "amount" to 90f)),
        null, "Пастель", 0xFFB26BFF.toInt(),
    ),
    EditTemplate(
        "vlog", "Влог", "Средний темп и мягкие переходы",
        AutoEdit.Pace.MEDIUM,
        listOf(TransitionType.DISSOLVE, TransitionType.BLUR, TransitionType.WHIP_LEFT),
        emptyList(),
        null, "Мягкая плёнка", 0xFF3DBE8B.toInt(),
    ),
    EditTemplate(
        "vhs", "Ретро VHS", "RGB-сдвиг, зерно и тёплый цвет",
        AutoEdit.Pace.MEDIUM,
        listOf(TransitionType.GLITCH, TransitionType.DIP_BLACK),
        listOf(fx(FxType.RGB_SPLIT, "amount" to 25f), fx(FxType.GRAIN, "amount" to 55f, "size" to 2f)),
        "Ручная камера", "Винтаж 70-х", 0xFFD9822B.toInt(),
    ),
    EditTemplate(
        "night", "Ночной город", "Неоновое свечение и синие тона",
        AutoEdit.Pace.MEDIUM,
        listOf(TransitionType.DISSOLVE, TransitionType.BLUR, TransitionType.DIP_BLACK),
        listOf(fx(FxType.GLOW, "amount" to 110f, "threshold" to 50f)),
        null, "Day for Night", 0xFF2B4BFF.toInt(),
    ),
    EditTemplate(
        "bass", "Бас-удар", "Радиальный смаз и толчки на каждый бит",
        AutoEdit.Pace.FAST,
        listOf(TransitionType.IMPACT, TransitionType.PUNCH_IN, TransitionType.TWIST),
        listOf(fx(FxType.ZOOM_BLUR, "amount" to 35f)),
        "Бас на бит", null, 0xFFE63946.toInt(),
    ),
    EditTemplate(
        "minimal", "Минимал", "Без эффектов, резкие склейки по биту",
        AutoEdit.Pace.MEDIUM,
        emptyList(), emptyList(), null, null, 0xFF8B8F86.toInt(),
    ),
)

/** Автонарезка под бит + переходы + эффекты на каждый кусок + тряска. Цветокор — отдельно (lookName). */
fun applyTemplate(t: EditTemplate, sources: List<Clip>, profiles: List<FloatArray>, music: Music): List<Clip> {
    val shake = t.shakePreset?.let { n -> Shake.PRESETS.firstOrNull { it.name == n } }
    return AutoEdit.build(sources, profiles, music, t.pace, t.transitions.isNotEmpty(), t.transitions).map { c ->
        // Свежие id эффектов: у каждого куска свои.
        c.copy(effects = t.effects.map { it.copy(id = Fx.nextId()) }, shake = shake)
    }
}
