package com.vibecut.app.model

/**
 * Виды переходов. Все переходы «на стыке»: конец левого клипа уходит, начало правого приходит —
 * клипы не накладываются, поэтому превью и экспорт считают их одной и той же математикой.
 */
enum class TransitionType(val title: String, val hint: String) {
    DIP_BLACK("Через чёрный", "Уход в чёрное и выход из него"),
    FLASH("Вспышка", "Белая вспышка на стыке"),
    PUNCH_IN("Рывок вперёд", "Резкий наезд со смазом — следующий клип вылетает из центра"),
    PULL_OUT("Рывок назад", "Резкий отъезд со смазом"),
    WHIP_LEFT("Хлыст влево", "Кадр улетает влево со смазом"),
    WHIP_RIGHT("Хлыст вправо", "Кадр улетает вправо со смазом"),
    WHIP_UP("Хлыст вверх", "Кадр улетает вверх со смазом"),
    WHIP_DOWN("Хлыст вниз", "Кадр улетает вниз со смазом"),
    TWIST("Скрутка", "Поворот с наездом и радиальным смазом"),
    GLITCH("Глитч", "Сдвиг каналов и рваные полосы"),
    BLUR("Расфокус", "Уход в размытие и обратно"),
    IMPACT("Удар", "Толчок кадра со вспышкой — под сильный бит"),
}

/** Переход ПОСЛЕ клипа (на стыке с следующим). durationMs — общая длина, по половине на каждый клип. */
data class Transition(val type: TransitionType, val durationMs: Long = DEFAULT_MS) {
    companion object {
        const val DEFAULT_MS = 400L
        const val MIN_MS = 150L
        const val MAX_MS = 1200L
    }
}

/**
 * Что переход делает с кадром в данный момент. Всё в долях, 0 — ничего.
 * move прибавляется к положению клипа (сдвиги и поворот складываются, масштаб умножается).
 */
data class TrFrame(
    val move: Transform = Transform.IDENTITY,
    /** Доля заливки цветом 0..1. */
    val fade: Float = 0f,
    /** Цвет заливки: true — белый, false — чёрный. */
    val fadeWhite: Boolean = false,
    /** Радиальный смаз 0..1. */
    val zoomBlur: Float = 0f,
    /** Смаз по направлению: вектор в долях высоты кадра (+x вправо, +y вниз). */
    val dirBlurX: Float = 0f,
    val dirBlurY: Float = 0f,
    /** Обычное размытие 0..1. */
    val blur: Float = 0f,
    /** Сдвиг каналов RGB 0..1. */
    val rgb: Float = 0f,
    /** Рваные горизонтальные полосы 0..1. */
    val glitch: Float = 0f,
    /** Зерно для глитча — меняется от кадра к кадру. */
    val seed: Int = 0,
) {
    /** Кадр не трогается шейдером (движение move применяется отдельно). */
    val shaderIdle: Boolean
        get() = fade <= 0f && zoomBlur <= 0f && dirBlurX == 0f && dirBlurY == 0f && blur <= 0f && rgb <= 0f && glitch <= 0f

    companion object {
        val NONE = TrFrame()
    }
}
