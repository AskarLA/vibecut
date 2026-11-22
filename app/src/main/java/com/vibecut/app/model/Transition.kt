package com.vibecut.app.model

/** Группы переходов в панели — чтобы в длинном списке быстро найти нужный. */
enum class TrCategory(val title: String) {
    MOTION("Движение"), LIGHT("Свет и цвет"), D3("3D"), WIPE("Шторки"), STYLE("Глитч и стиль"), BLEND("Наложение"),
}

/**
 * Виды переходов. Большинство — «на стыке»: конец левого клипа уходит, начало правого приходит,
 * клипы не накладываются, и превью и экспорт считают их одной математикой.
 * Виды с наложением (isDissolve) показывают оба клипа сразу: после стыка поверх нового клипа ещё идёт
 * продолжение старого (кадры исходника после точки склейки).
 */
enum class TransitionType(val title: String, val hint: String, val category: TrCategory) {
    DIP_BLACK("Через чёрный", "Уход в чёрное и выход из него", TrCategory.LIGHT),
    FLASH("Вспышка", "Белая вспышка на стыке", TrCategory.LIGHT),
    PUNCH_IN("Рывок вперёд", "Резкий наезд со смазом — следующий клип вылетает из центра", TrCategory.MOTION),
    PULL_OUT("Рывок назад", "Резкий отъезд со смазом", TrCategory.MOTION),
    WHIP_LEFT("Хлыст влево", "Кадр улетает влево со смазом", TrCategory.MOTION),
    WHIP_RIGHT("Хлыст вправо", "Кадр улетает вправо со смазом", TrCategory.MOTION),
    WHIP_UP("Хлыст вверх", "Кадр улетает вверх со смазом", TrCategory.MOTION),
    WHIP_DOWN("Хлыст вниз", "Кадр улетает вниз со смазом", TrCategory.MOTION),
    TWIST("Скрутка", "Поворот с наездом и радиальным смазом", TrCategory.MOTION),
    GLITCH("Глитч", "Сдвиг каналов и рваные полосы", TrCategory.STYLE),
    BLUR("Расфокус", "Уход в размытие и обратно", TrCategory.STYLE),
    IMPACT("Удар", "Толчок кадра со вспышкой — под сильный бит", TrCategory.MOTION),
    DISSOLVE("Растворение", "Клипы плавно перетекают друг в друга — оба движутся", TrCategory.BLEND),
    DISSOLVE_ZOOM("Растворение с наездом", "Перетекание, новый клип мягко наезжает", TrCategory.BLEND),

    // ---- Фаза 2 ----
    DIP_COLOR("Через цвет", "Уход в выбранный цвет и выход из него", TrCategory.LIGHT),
    STRETCH("Растяжение", "Кадр растягивается вширь со смазом и сменяется", TrCategory.MOTION),
    SHAKE("Тряска", "Кадр трясёт на стыке — под удар", TrCategory.MOTION),
    PIXELATE("Пикселизация", "Кадр рассыпается на крупные пиксели и собирается", TrCategory.STYLE),
    LIGHT_LEAK("Засветка", "Тёплая засветка плёнки накрывает стык", TrCategory.LIGHT),
    FILM_BURN("Прожиг плёнки", "Плёнка выгорает в оранжево-белое пятно", TrCategory.LIGHT),
    FLIP("3D-переворот", "Кадр переворачивается, как карточка", TrCategory.D3),
    CUBE("3D-куб", "Клипы — грани куба, куб поворачивается", TrCategory.D3),
    PUSH_LEFT("Сдвиг влево", "Новый клип выталкивает старый влево", TrCategory.MOTION),
    PUSH_RIGHT("Сдвиг вправо", "Новый клип выталкивает старый вправо", TrCategory.MOTION),
    PUSH_UP("Сдвиг вверх", "Новый клип выталкивает старый вверх", TrCategory.MOTION),
    PUSH_DOWN("Сдвиг вниз", "Новый клип выталкивает старый вниз", TrCategory.MOTION),
    WIPE_CIRCLE("Шторка: круг", "Новый клип раскрывается кругом из центра", TrCategory.WIPE),
    WIPE_LINE("Шторка: линия", "Новый клип открывается косой линией", TrCategory.WIPE),
    WIPE_STAR("Шторка: звезда", "Новый клип раскрывается звездой", TrCategory.WIPE),
    WIPE_HEART("Шторка: сердце", "Новый клип раскрывается сердцем", TrCategory.WIPE),
    LUMA("По яркости", "Сначала уходят тёмные места старого клипа, потом светлые", TrCategory.BLEND),
    ;

    /**
     * С наложением: после стыка поверх нового клипа идёт продолжение старого — растворение, сдвиг,
     * куб, шторки, «по яркости». Название историческое (раньше так умело только растворение).
     */
    val isDissolve: Boolean
        get() = when (this) {
            DISSOLVE, DISSOLVE_ZOOM, CUBE, PUSH_LEFT, PUSH_RIGHT, PUSH_UP, PUSH_DOWN,
            WIPE_CIRCLE, WIPE_LINE, WIPE_STAR, WIPE_HEART, LUMA -> true
            else -> false
        }

    /** Наложение тает целиком (прозрачность всего кадра), а не по маске шейдера. */
    val fadesOverlay: Boolean get() = this == DISSOLVE || this == DISSOLVE_ZOOM
}

/**
 * Переход ПОСЛЕ клипа (на стыке с следующим). durationMs — общая длина, по половине на каждый клип.
 * color — цвет для «Через цвет» (ARGB), остальные виды его не используют.
 */
data class Transition(val type: TransitionType, val durationMs: Long = DEFAULT_MS, val color: Int = DEFAULT_COLOR) {
    companion object {
        const val DEFAULT_MS = 400L
        const val MIN_MS = 150L
        const val MAX_MS = 1200L
        const val DEFAULT_COLOR = 0xFFFF2D55.toInt()

        /** Цвета на выбор для «Через цвет». */
        val COLORS = listOf(0xFFFF2D55.toInt(), 0xFFB6FF3C.toInt(), 0xFF7C5CFF.toInt(), 0xFF2AA8FF.toInt(), 0xFFFFB020.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt())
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
    /** Цвет заливки: true — белый, false — чёрный (если не задан fadeColor). */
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
    /** Цвет заливки ARGB; 0 — белый или чёрный по fadeWhite. */
    val fadeColor: Int = 0,
    /** Пикселизация 0..1. */
    val pixel: Float = 0f,
    /** Засветка плёнки 0..1. */
    val leak: Float = 0f,
    /** Прожиг плёнки 0..1. */
    val burn: Float = 0f,
    /** 3D-грань: 0 — нет, иначе Transitions.FACE_*; faceDeg — угол поворота. */
    val face: Int = 0,
    val faceDeg: Float = 0f,
) {
    /** Кадр не трогается шейдером (движение move применяется отдельно). */
    val shaderIdle: Boolean
        get() = fade <= 0f && zoomBlur <= 0f && dirBlurX == 0f && dirBlurY == 0f && blur <= 0f && rgb <= 0f && glitch <= 0f &&
            pixel <= 0f && leak <= 0f && burn <= 0f && face == 0

    companion object {
        val NONE = TrFrame()
    }
}

/**
 * Что делать с продолжением старого клипа в переходе с наложением, в доле e (0 — стык, 1 — конец).
 * Сдвиг — в долях кадра, как Transform (x вправо, y вниз). mask: 0 — нет, 1 круг, 2 линия, 3 звезда,
 * 4 сердце, 5 по яркости. face — 3D-грань (Transitions.FACE_*).
 */
data class OverlapFrame(
    val e: Float,
    val shiftX: Float = 0f,
    val shiftY: Float = 0f,
    val mask: Int = 0,
    val face: Int = 0,
    val faceDeg: Float = 0f,
)
