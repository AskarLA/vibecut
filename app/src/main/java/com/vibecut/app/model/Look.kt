package com.vibecut.app.model

/**
 * Параметры «лука» — цветового стиля кадра в духе Magic Bullet Looks (своя реализация).
 * Все значения нейтральны при 0 (тинты — серый), шейдер LookEffect и превью-миниатюры считают одно и то же.
 * Общий тип: им пользуются «Луки» на весь ролик и корректирующие слои на таймлайне.
 */
data class LookParams(
    /** Экспозиция в стопах, -2..2. */
    val exposure: Float = 0f,
    /** Контраст -1..1 (S-кривая вокруг серого). */
    val contrast: Float = 0f,
    /** Насыщенность -1..1 (-1 — ч/б). */
    val saturation: Float = 0f,
    /** Температура -1..1: минус — холоднее (синее), плюс — теплее (оранжевее). */
    val temperature: Float = 0f,
    /** Оттенок -1..1: минус — зеленее, плюс — пурпурнее. */
    val tint: Float = 0f,
    /** Сплит-тонинг: цвет теней и светов (ARGB) и сила 0..1. */
    val shadowColor: Int = 0xFF808080.toInt(),
    val highlightColor: Int = 0xFF808080.toInt(),
    val split: Float = 0f,
    /** Матовость: поднятые чёрные 0..1. */
    val fade: Float = 0f,
    /** Блич-байпас 0..1: меньше цвета, больше контраста, «серебро». */
    val bleach: Float = 0f,
    /** Дымка (как фильтр Pro-Mist) 0..1: светлое расплывается мягким свечением. */
    val diffusion: Float = 0f,
    /** Ореол плёнки (halation) 0..1: красноватое свечение вокруг ярких краёв. */
    val halation: Float = 0f,
    /** Зерно 0..1. */
    val grain: Float = 0f,
    /** Виньетка 0..1. */
    val vignette: Float = 0f,
    /** Хроматическая аберрация 0..1 (разъезд цвета к краям, как в объективе). */
    val chroma: Float = 0f,
    /** Своя таблица .cube (id в LutLibrary) или null; применяется первой, до остальных настроек. */
    val lut: String? = null,
    /** Сила таблицы 0..1. */
    val lutAmount: Float = 1f,
) {
    val isNeutral: Boolean get() = this == NEUTRAL

    companion object {
        val NEUTRAL = LookParams()
    }
}

/** Выбранный лук: id пресета (или «custom»), параметры и сила 0..1 (смешение с нейтральным). */
data class LookState(val presetId: String = "none", val params: LookParams = LookParams.NEUTRAL, val amount: Float = 1f) {
    val isOff: Boolean get() = params.isNeutral || amount <= 0f
}

/** Корректирующий слой: на отрезке проекта [atMs, endMs) поверх всего видео ложится свой лук. */
data class AdjustLayer(
    val id: Long = Clip.nextId(),
    val atMs: Long,
    val endMs: Long,
    val look: LookState = LookState(),
    /** Плавное появление и исчезновение слоя, мс (0 — резко). */
    val fadeMs: Long = 0L,
) {
    val lengthMs: Long get() = endMs - atMs
    fun activeAt(ms: Long): Boolean = ms >= atMs && ms < endMs
}

/**
 * Формат кадра проекта — размер холста в пикселях (по нему считается пропорция превью и экспорта).
 * Экспорт берёт пропорцию отсюда, а «разрешение» (720p…4K) задаёт короткую сторону.
 */
data class FrameFormat(val width: Int = 1080, val height: Int = 1920) {
    val aspect: Float get() = width.toFloat() / height

    companion object {
        val VERTICAL = FrameFormat(1080, 1920)      // 9:16 — TikTok, Reels, Shorts
        val HORIZONTAL = FrameFormat(1920, 1080)    // 16:9 — YouTube
        val SQUARE = FrameFormat(1080, 1080)        // 1:1
        val PORTRAIT = FrameFormat(1080, 1350)      // 4:5 — лента Instagram
        val CLASSIC = FrameFormat(1080, 1440)       // 3:4
        val CINEMA = FrameFormat(2560, 1080)        // 21:9 — «киношный»
    }
}
