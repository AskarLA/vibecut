package com.vibecut.app.model

import java.util.concurrent.atomic.AtomicLong

/** Ключ параметра эффекта: значение v в момент timeMs (выходное время от начала клипа). */
data class FxKey(val timeMs: Long, val v: Float, val easing: Easing = Easing.DEFAULT)

/** Параметр эффекта: постоянное значение, а если есть ключи — анимация по ключам (value тогда не используется). */
data class FxParam(val value: Float, val keys: List<FxKey> = emptyList())

/** Описание ползунка параметра. choices — у целого параметра-выбора подписи вариантов (min, min+1, ...): кнопки вместо ползунка. */
data class FxSpec(
    val id: String, val title: String, val min: Float, val max: Float, val default: Float, val unit: String = "",
    val choices: List<String>? = null,
)

/** Группы эффектов в браузере. */
enum class FxCategory(val title: String) {
    CAMERA("Камера"), LIGHT("Свет"), COLOR("Цвет"), STYLE("Стиль"), DISTORT("Искажения"), TIME("Время"), AI("По человеку"),
}

/**
 * Эффект «на бит»: главный параметр (FxType.intensityId) умножается на огибающую — за attackFrames до бита
 * нарастает, на бите 1, за decayFrames спадает до floor. every — срабатывать на каждый N-й бит.
 * Кадры — при 30 к/с. Одна функция для превью и экспорта: время и биты — в шкале проекта.
 */
data class BeatSync(val attackFrames: Int = 1, val decayFrames: Int = 8, val every: Int = 1, val floor: Float = 0f) {
    fun envelope(projectMs: Long, beatsMs: List<Long>): Float {
        if (beatsMs.isEmpty()) return floor
        val step = every.coerceAtLeast(1)
        val att = attackFrames.coerceAtLeast(0) * FRAME_MS
        val dec = decayFrames.coerceAtLeast(1) * FRAME_MS
        // Последний бит не позже момента и первый после него (с учётом «каждый N-й»).
        var i = beatsMs.binarySearch(projectMs).let { if (it >= 0) it else -it - 2 }
        while (i >= 0 && i % step != 0) i--
        var j = (if (i >= 0) i + 1 else 0)
        while (j < beatsMs.size && j % step != 0) j++
        var env = 0f
        if (i >= 0) {
            val d = (projectMs - beatsMs[i]) / dec
            if (d < 1f) env = maxOf(env, (1f - d) * (1f - d))
        }
        if (j < beatsMs.size && att > 0f) {
            val d = (beatsMs[j] - projectMs) / att
            if (d < 1f) env = maxOf(env, 1f - d)
        }
        return floor + (1f - floor) * env.coerceIn(0f, 1f)
    }

    companion object {
        const val FRAME_MS = 1000f / 30f
    }
}

/**
 * Виды эффектов. Порядок в enum = порядок применения к кадру (сначала смаз движения, зерно — последним).
 * Все эффекты, кроме SMOOTH_SLOWMO, — шейдеры на GPU, одни и те же в превью и экспорте.
 */
enum class FxType(val title: String, val hint: String, val specs: List<FxSpec>) {
    SHAKE(
        "Тряска", "Камера трясётся: сила, частота и поворот — ставьте ключи на удары",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 40f, "%"),
            FxSpec("speed", "Частота", 1f, 30f, 10f, " в с"),
            FxSpec("rotation", "Поворот", 0f, 100f, 30f, "%"),
            FxSpec("zoom", "Запас по краям", 0f, 100f, 60f, "%"),
            FxSpec("axis", "Направление", 0f, 3f, 0f, choices = listOf("Во все стороны", "Вертикально", "Горизонтально", "Поворотом")),
        )
    ),
    ZOOM_PUNCH(
        "Зум-удар", "Резкий наезд с радиальным смазом — ставится на биты сам",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 100f, "%"),
            FxSpec("zoom", "Наезд", 0f, 100f, 25f, "%"),
            FxSpec("blur", "Радиальный смаз", 0f, 100f, 50f, "%"),
        )
    ),
    SHAKE_3D(
        "3D-тряска", "Камера трясётся с наклоном в глубину — края зеркалятся, чёрного нет",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 50f, "%"),
            FxSpec("speed", "Частота", 1f, 30f, 8f, " в с"),
            FxSpec("tilt", "Наклон в 3D", 0f, 100f, 60f, "%"),
            FxSpec("rotation", "Поворот", 0f, 100f, 30f, "%"),
        )
    ),
    TILT_3D(
        "3D-наклон", "Кадр наклоняется в перспективе, как лист бумаги; ставьте ключи на углы",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 100f, "%"),
            FxSpec("rx", "Наклон вперёд-назад", -60f, 60f, 20f, "°"),
            FxSpec("ry", "Поворот влево-вправо", -60f, 60f, -15f, "°"),
        )
    ),
    MOTION_TILE(
        "Плитка", "Как Motion Tile: кадр повторяется вокруг себя — отъезд, тряска и поворот без чёрных краёв",
        listOf(
            FxSpec("width", "Ширина плитки", 10f, 100f, 100f, "%"),
            FxSpec("height", "Высота плитки", 10f, 100f, 100f, "%"),
            FxSpec("output", "Размер вывода", 100f, 500f, 300f, "%"),
            FxSpec("mirror", "Зеркальные края", 0f, 1f, 1f, choices = listOf("Нет", "Да")),
            FxSpec("phase", "Сдвиг плиток", 0f, 100f, 0f, "%"),
        )
    ),
    MOTION_BLUR(
        "Смаз движения", "Как RSMB: смазывает движение — тряску, зум, ключи и то, что движется в кадре",
        listOf(
            FxSpec("amount", "Сила", 0f, 200f, 100f, "%"),
            FxSpec("quality", "Качество", 4f, 32f, 16f),
            // Смаз того, что движется в самом видео (по оптическому потоку), а не только тряски и ключей.
            FxSpec("flow", "Движение в кадре", 0f, 100f, 100f, "%"),
        )
    ),
    // ---- Искажения в духе AE (свои шейдеры): до размытий и свечения, чтобы те ложились на искажённый кадр ----
    TWITCH(
        "Дёрганье", "Как Twitch: кадр рывками прыгает, зумится и разъезжается по цветам",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 50f, "%"),
            FxSpec("rate", "Частота", 1f, 30f, 12f, " в с"),
            FxSpec("rgb", "Цветной сдвиг", 0f, 100f, 50f, "%"),
        )
    ),
    WAVE_WARP(
        "Волна", "Как Wave Warp: кадр идёт волнами",
        listOf(
            FxSpec("amount", "Высота волны", 0f, 100f, 30f, "%"),
            FxSpec("length", "Длина волны", 5f, 100f, 30f, "%"),
            FxSpec("speed", "Скорость", 0f, 100f, 30f, "%"),
            FxSpec("angle", "Направление", 0f, 360f, 0f, "°"),
        )
    ),
    TURBULENT(
        "Турбулентность", "Как Turbulent Displace: кадр плывёт и дрожит, как жидкость",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 35f, "%"),
            FxSpec("size", "Размер", 5f, 100f, 35f, "%"),
            FxSpec("speed", "Скорость", 0f, 100f, 40f, "%"),
        )
    ),
    FISHEYE(
        "Рыбий глаз", "Как Optics Compensation: выпуклость (плюс) или вогнутость (минус)",
        listOf(FxSpec("amount", "Сила", -100f, 100f, 50f, "%"))
    ),
    TWIRL(
        "Твирл", "Кадр закручивается воронкой вокруг центра",
        listOf(FxSpec("amount", "Закрутка", -360f, 360f, 180f, "°"), FxSpec("radius", "Радиус", 10f, 100f, 60f, "%"))
    ),
    KALEIDA(
        "Калейдоскоп", "Как CC Kaleida: кадр складывается в узор",
        listOf(FxSpec("segments", "Лучей", 2f, 16f, 6f), FxSpec("rotation", "Поворот", 0f, 360f, 0f, "°"))
    ),
    MIRROR(
        "Зеркало", "Отражение половины кадра: 0 — слева направо, 1 — сверху вниз, 2 — обе",
        listOf(FxSpec("axis", "Ось", 0f, 2f, 0f, choices = listOf("Слева направо", "Сверху вниз", "Обе")))
    ),
    ZOOM_BLUR(
        "Радиальное размытие", "Смаз от центра к краям — для ударов и переходов",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 40f, "%"))
    ),
    BLUR(
        "Размытие", "Мягкое размытие всего кадра",
        listOf(FxSpec("radius", "Радиус", 0f, 100f, 30f))
    ),
    DIR_BLUR(
        "Направленное размытие", "Смаз в одну сторону — как от быстрого движения камеры",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 40f, "%"), FxSpec("angle", "Направление", 0f, 360f, 0f, "°"))
    ),
    TILT_SHIFT(
        "Тилт-шифт", "Резкая полоса, верх и низ размыты — эффект миниатюры",
        listOf(
            FxSpec("amount", "Размытие", 0f, 100f, 70f, "%"),
            FxSpec("focus", "Положение полосы", 0f, 100f, 50f, "%"),
            FxSpec("width", "Ширина полосы", 5f, 80f, 25f, "%"),
            FxSpec("saturation", "Сочность", 0f, 100f, 30f, "%"),
        )
    ),
    GLOW(
        "Свечение", "Как Glow в AE: светлые места светятся",
        listOf(
            FxSpec("amount", "Сила", 0f, 200f, 80f, "%"),
            FxSpec("radius", "Радиус", 1f, 100f, 35f),
            FxSpec("threshold", "Порог", 0f, 100f, 60f, "%"),
        )
    ),
    DEEP_GLOW(
        "Глубокое свечение", "Как Deep Glow: сочное свечение в несколько слоёв с цветом",
        listOf(
            FxSpec("amount", "Сила", 0f, 300f, 120f, "%"),
            FxSpec("radius", "Радиус", 1f, 100f, 50f),
            FxSpec("threshold", "Порог", 0f, 100f, 55f, "%"),
            FxSpec("hue", "Цвет", 0f, 360f, 0f, "°"),
            FxSpec("tint", "Насыщенность цвета", 0f, 100f, 0f, "%"),
        )
    ),
    LIGHT_RAYS(
        "Лучи света", "Как CC Light Rays: яркое светит лучами из точки",
        listOf(
            FxSpec("amount", "Сила", 0f, 200f, 100f, "%"),
            FxSpec("length", "Длина лучей", 1f, 100f, 40f, "%"),
            FxSpec("x", "Центр X", 0f, 100f, 50f, "%"),
            FxSpec("y", "Центр Y", 0f, 100f, 35f, "%"),
        )
    ),
    RGB_SPLIT(
        "RGB-сдвиг", "Каналы цвета разъезжаются — глитч",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 30f), FxSpec("angle", "Угол", 0f, 360f, 0f, "°"))
    ),
    GLITCH(
        "Глитч", "Цифровой сбой: рваные блоки, разъезд цветов и строки развёртки",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 60f, "%"),
            FxSpec("rate", "Частота сбоев", 1f, 30f, 12f, " в с"),
            FxSpec("blocks", "Блоки", 0f, 100f, 60f, "%"),
            FxSpec("rgb", "Сдвиг цвета", 0f, 100f, 50f, "%"),
            FxSpec("lines", "Строки развёртки", 0f, 100f, 40f, "%"),
        )
    ),
    FLASH(
        "Вспышка", "Кадр заливается белым — ставьте ключи на бит",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 80f, "%"))
    ),
    STROBE(
        "Стробоскоп", "Кадр мигает белым с заданной частотой",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 70f, "%"), FxSpec("rate", "Частота", 1f, 20f, 8f, " в с"))
    ),
    ECHO(
        "Эхо", "Как Echo: за движением тянется шлейф из прошлых кадров",
        listOf(FxSpec("amount", "Сила шлейфа", 0f, 100f, 60f, "%"), FxSpec("echoes", "Повторов", 1f, 4f, 3f))
    ),
    POSTERIZE_TIME(
        "Дёрганость", "Как Posterize Time: видео идёт рывками, с меньшим числом кадров",
        listOf(FxSpec("fps", "Кадров в секунду", 2f, 24f, 8f))
    ),
    EXPOSURE(
        "Экспозиция", "Светлее или темнее; «на бит» — пульс яркости",
        listOf(FxSpec("amount", "Экспозиция", -2f, 2f, 1f, " ст"))
    ),
    CONTRAST(
        "Контраст-удар", "Резкий контраст; «на бит» — удар контраста",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 60f, "%"))
    ),
    BW(
        "Ч/б", "Чёрно-белое изображение с настройкой контраста",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 100f, "%"), FxSpec("contrast", "Контраст", 0f, 100f, 20f, "%"))
    ),
    COLOR_POP(
        "Цветовой акцент", "Остаётся один цвет, остальное — чёрно-белое",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 100f, "%"),
            FxSpec("hue", "Оставить цвет", 0f, 360f, 0f, "°"),
            FxSpec("range", "Ширина цвета", 5f, 90f, 30f, "°"),
        )
    ),
    DUOTONE(
        "Дуотон", "Два цвета: тени одним, света другим",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 100f, "%"),
            FxSpec("shadow", "Цвет теней", 0f, 360f, 260f, "°"),
            FxSpec("light", "Цвет светов", 0f, 360f, 40f, "°"),
        )
    ),
    HUE_CYCLE(
        "Смена оттенка", "Цвета плывут по кругу",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 100f, "%"),
            FxSpec("speed", "Скорость", 0f, 100f, 30f, "%"),
            FxSpec("shift", "Сдвиг", 0f, 360f, 0f, "°"),
        )
    ),
    INVERT(
        "Инверсия", "Негатив; «на бит» — вспышка-инверсия",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 100f, "%"))
    ),
    POSTERIZE(
        "Постеризация", "Мало оттенков — кадр как плакат",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 100f, "%"), FxSpec("levels", "Оттенков", 2f, 16f, 5f))
    ),
    PIXELATE(
        "Пикселизация", "Кадр из крупных пикселей",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 100f, "%"), FxSpec("size", "Размер пикселя", 2f, 100f, 25f, "%"))
    ),
    HALFTONE(
        "Полутон", "Точки, как в печати комиксов",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 100f, "%"),
            FxSpec("size", "Размер точек", 2f, 40f, 10f),
            FxSpec("angle", "Угол сетки", 0f, 90f, 45f, "°"),
            FxSpec("color", "Цвет", 0f, 1f, 1f, choices = listOf("Ч/б", "Цветные")),
        )
    ),
    SHARPEN(
        "Резкость", "Чётче мелкие детали",
        listOf(FxSpec("amount", "Сила", 0f, 200f, 80f, "%"), FxSpec("radius", "Радиус", 1f, 10f, 2f))
    ),
    NEON_EDGES(
        "Неоновые контуры", "Края светятся неоном, видео темнеет",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 100f, "%"),
            FxSpec("hue", "Цвет", 0f, 360f, 300f, "°"),
            FxSpec("glow", "Свечение", 0f, 100f, 60f, "%"),
            FxSpec("keep", "Видео под контуром", 0f, 100f, 20f, "%"),
        )
    ),
    SPLIT_SCREEN(
        "Сплит-скрин", "Кадр повторяется в клетках, каждая следующая — с задержкой",
        listOf(
            FxSpec("cells", "Клеток", 0f, 3f, 2f, choices = listOf("2", "3", "4", "9")),
            FxSpec("delay", "Задержка клеток", 0f, 3f, 1f, " кадр."),
            FxSpec("gap", "Рамка", 0f, 20f, 4f),
        )
    ),
    DOUBLE_EXPOSURE(
        "Двойная экспозиция", "Поверх кадра — он же чуть раньше и крупнее, как наложение плёнок",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 55f, "%"),
            FxSpec("delay", "Отставание", 1f, 12f, 8f, " кадр."),
            FxSpec("zoom", "Масштаб второго", 100f, 200f, 135f, "%"),
        )
    ),
    VHS(
        "VHS", "Кассета: растекание цвета, шум и полосы трекинга",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 70f, "%"),
            FxSpec("noise", "Шум", 0f, 100f, 50f, "%"),
            FxSpec("bleed", "Растекание цвета", 0f, 100f, 60f, "%"),
            FxSpec("tracking", "Полосы трекинга", 0f, 100f, 40f, "%"),
        )
    ),
    CRT(
        "Кинескоп", "Старый телевизор: строки, маска пикселей и выпуклый экран",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 70f, "%"),
            FxSpec("lines", "Строки", 0f, 100f, 60f, "%"),
            FxSpec("curve", "Выпуклость", 0f, 100f, 40f, "%"),
            FxSpec("mask", "Маска пикселей", 0f, 100f, 50f, "%"),
        )
    ),
    FILM_DUST(
        "Пыль и царапины", "Старая плёнка: пылинки, царапины и мерцание",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 70f, "%"),
            FxSpec("dust", "Пыль", 0f, 100f, 60f, "%"),
            FxSpec("scratches", "Царапины", 0f, 100f, 50f, "%"),
            FxSpec("flicker", "Мерцание", 0f, 100f, 30f, "%"),
        )
    ),
    LENS_FLARE(
        "Блик объектива", "Блик от источника света с бликами-призраками",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 80f, "%"),
            FxSpec("x", "Источник X", 0f, 100f, 25f, "%"),
            FxSpec("y", "Источник Y", 0f, 100f, 20f, "%"),
            FxSpec("hue", "Оттенок", 0f, 360f, 35f, "°"),
        )
    ),
    LIGHT_LEAKS(
        "Засветки", "Тёплые засветки плёнки плывут по кадру",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 70f, "%"),
            FxSpec("speed", "Скорость", 0f, 100f, 30f, "%"),
            FxSpec("hue", "Оттенок", 0f, 360f, 25f, "°"),
        )
    ),
    VIGNETTE(
        "Виньетка", "Края кадра темнее — внимание в центр",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 60f, "%"),
            FxSpec("size", "Размер", 0f, 100f, 50f, "%"),
            FxSpec("softness", "Мягкость", 0f, 100f, 50f, "%"),
        )
    ),
    GRAIN(
        "Зерно", "Плёночное зерно",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 35f, "%"), FxSpec("size", "Размер", 1f, 4f, 1.5f))
    ),
    SMOOTH_SLOWMO(
        "Плавное замедление", "Как Twixtor: замедляет клип и дорисовывает промежуточные кадры",
        listOf(FxSpec("blend", "Плавность", 0f, 100f, 100f, "%"), FxSpec("ai", "Нейросеть RIFE", 0f, 1f, 1f))
    ),

    // ---- Эффекты по анализу кадра нейросетью (маска человека, карта глубины): сначала анализ клипа, потом шейдер ----
    BG_BLUR(
        "Размытие фона", "Человек резкий, фон размыт — нейросеть находит человека",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 70f, "%"))
    ),
    BG_REMOVE(
        "Убрать фон", "Остаётся только человек: под ним видно нижние слои или цвет",
        listOf(FxSpec("feather", "Мягкость края", 0f, 100f, 30f, "%"))
    ),
    PERSON_OUTLINE(
        "Обводка человека", "Светящийся контур вокруг человека",
        listOf(
            FxSpec("width", "Толщина", 1f, 40f, 10f),
            FxSpec("glow", "Свечение", 0f, 100f, 60f, "%"),
            FxSpec("hue", "Цвет", 0f, 360f, 90f, "°"),
        )
    ),
    BG_BW(
        "Ч/б фон", "Человек в цвете, фон чёрно-белый — нейросеть находит человека",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 100f, "%"), FxSpec("darken", "Затемнить фон", 0f, 100f, 20f, "%"))
    ),
    BG_REPLACE(
        "Замена фона", "Фон за человеком — цвет, градиент или размытый кадр",
        listOf(
            FxSpec("mode", "Новый фон", 0f, 2f, 1f, choices = listOf("Цвет", "Градиент", "Размытый кадр")),
            FxSpec("hue", "Цвет", 0f, 360f, 280f, "°"),
            FxSpec("hue2", "Второй цвет", 0f, 360f, 30f, "°"),
            FxSpec("feather", "Мягкость края", 0f, 100f, 30f, "%"),
        )
    ),
    PERSON_TRAIL(
        "Шлейф и клоны", "За человеком тянутся его копии из прошлых кадров; без затухания — клоны",
        listOf(
            FxSpec("amount", "Сила", 0f, 100f, 100f, "%"),
            FxSpec("copies", "Копий", 1f, 5f, 3f),
            FxSpec("step", "Шаг", 1f, 10f, 3f, " кадр."),
            FxSpec("fade", "Затухание", 0f, 100f, 60f, "%"),
        )
    ),
    FACE_ZOOM(
        "Зум за лицом", "Кадр приближен к лицу и плавно следует за ним — нейросеть находит лицо",
        listOf(FxSpec("amount", "Наезд", 0f, 100f, 50f, "%"), FxSpec("headroom", "Лицо выше центра", 0f, 50f, 10f, "%"))
    ),
    DEPTH_3D(
        "3D-наезд", "Объём из обычного кадра: передний план движется сильнее фона",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 50f, "%"), FxSpec("angle", "Направление", 0f, 360f, 90f, "°"))
    ),
    DEPTH_BLUR(
        "Портретное размытие", "Как портретный режим: размыто всё дальше фокуса",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 60f, "%"), FxSpec("focus", "Фокус", 0f, 100f, 20f, "%"))
    );

    /** Какой движок рисует эффект. */
    val kind: FxKind
        get() = when (this) {
            SMOOTH_SLOWMO -> FxKind.SLOWMO
            BG_BLUR, BG_REMOVE, PERSON_OUTLINE, BG_BW, BG_REPLACE, PERSON_TRAIL -> FxKind.PERSON
            FACE_ZOOM -> FxKind.FACE
            DEPTH_3D, DEPTH_BLUR -> FxKind.DEPTH
            MOTION_TILE -> FxKind.TILE
            else -> FxKind.SHADER
        }

    /** Группа в браузере эффектов. */
    val category: FxCategory
        get() = when (this) {
            SHAKE, ZOOM_PUNCH, SHAKE_3D, TILT_3D, MOTION_TILE, MOTION_BLUR, ZOOM_BLUR -> FxCategory.CAMERA
            GLOW, DEEP_GLOW, LIGHT_RAYS, FLASH, STROBE -> FxCategory.LIGHT
            RGB_SPLIT, GLITCH, GRAIN, BLUR, TWITCH -> FxCategory.STYLE
            WAVE_WARP, TURBULENT, FISHEYE, KALEIDA, MIRROR, TWIRL -> FxCategory.DISTORT
            EXPOSURE, CONTRAST, BW, COLOR_POP, DUOTONE, HUE_CYCLE, INVERT, VIGNETTE -> FxCategory.COLOR
            NEON_EDGES, LENS_FLARE, LIGHT_LEAKS -> FxCategory.LIGHT
            DIR_BLUR, TILT_SHIFT, POSTERIZE, PIXELATE, HALFTONE, SHARPEN, SPLIT_SCREEN, DOUBLE_EXPOSURE,
            VHS, CRT, FILM_DUST -> FxCategory.STYLE
            ECHO, POSTERIZE_TIME, SMOOTH_SLOWMO -> FxCategory.TIME
            BG_BLUR, BG_REMOVE, PERSON_OUTLINE, DEPTH_3D, DEPTH_BLUR, BG_BW, BG_REPLACE, PERSON_TRAIL, FACE_ZOOM -> FxCategory.AI
        }

    /**
     * Главный параметр — его умножает «на бит» (BeatSync). null — у эффекта нет «силы», которую можно
     * пульсировать (зеркало, дёрганость, плитка, плавное замедление, «убрать фон»).
     */
    val intensityId: String?
        get() = when (this) {
            MIRROR, POSTERIZE_TIME, MOTION_TILE, SMOOTH_SLOWMO, BG_REMOVE, SPLIT_SCREEN, BG_REPLACE -> null
            KALEIDA -> "rotation"
            BLUR -> "radius"
            PERSON_OUTLINE -> "glow"
            else -> specs.firstOrNull { it.id == "amount" }?.id ?: specs.first().id
        }

    /** Эффект хорош «на бит» по умолчанию: при добавлении сразу включаем синхронизацию. */
    val beatByDefault: Boolean get() = this == ZOOM_PUNCH

    /** Шейдерный ли эффект (SMOOTH_SLOWMO работает иначе — через дорисовку кадров в экспорте). */
    /** Обычный шейдер из FxEffects (без анализа кадра). */
    val isShader: Boolean get() = kind == FxKind.SHADER
}

/**
 * Движок эффекта: SHADER — FxEffects; PERSON — маска человека (MediaPipe); DEPTH — карта глубины; SLOWMO — дорисовка кадров;
 * TILE — «Плитка»: заменяет шаг вписывания и движения (TileTransformEffect), поэтому всегда раньше движения.
 * FACE — по треку лица (Tracking): «Зум за лицом».
 */
enum class FxKind { SHADER, PERSON, DEPTH, SLOWMO, TILE, FACE }

/** Эффект на клипе. */
data class ClipEffect(
    val id: Long = Fx.nextId(),
    val type: FxType,
    val params: Map<String, FxParam> = type.specs.associate { it.id to FxParam(it.default) },
    val enabled: Boolean = true,
    /** «На бит»: главный параметр пульсирует по битам музыки; null — выкл. */
    val beat: BeatSync? = null,
) {
    /** Значение параметра в момент clipMs (с учётом ключей и плавности). */
    fun valueAt(id: String, clipMs: Long): Float {
        val p = params[id] ?: return type.specs.firstOrNull { it.id == id }?.default ?: 0f
        return Fx.eval(p, clipMs)
    }

    /** Все параметры в момент clipMs. */
    fun valuesAt(clipMs: Long): Map<String, Float> = type.specs.associate { it.id to valueAt(it.id, clipMs) }

    val hasKeys: Boolean get() = params.values.any { it.keys.isNotEmpty() }

    /**
     * Значения с учётом «на бит»: главный параметр умножается на огибающую в момент проекта projectMs.
     * Так считают и превью, и экспорт (fxFrameAt, маска человека, глубина).
     */
    fun valuesAt(clipMs: Long, projectMs: Long, beatsMs: List<Long>): Map<String, Float> {
        val v = valuesAt(clipMs)
        val b = beat ?: return v
        val id = type.intensityId ?: return v
        val k = b.envelope(projectMs, beatsMs)
        return v + (id to (v[id] ?: 0f) * k)
    }
}

/** Чистые функции над эффектами. */
object Fx {
    private val ids = AtomicLong(System.currentTimeMillis())
    fun nextId(): Long = ids.incrementAndGet()

    /** Допуск, в пределах которого ключ считается «под плейхедом». */
    const val NEAR_MS = 80L

    fun eval(p: FxParam, t: Long): Float {
        val k = p.keys
        if (k.isEmpty()) return p.value
        if (t <= k.first().timeMs) return k.first().v
        if (t >= k.last().timeMs) return k.last().v
        val i = k.indexOfLast { it.timeMs <= t }
        val a = k[i]
        val b = k[i + 1]
        val f = (t - a.timeMs).toFloat() / (b.timeMs - a.timeMs).coerceAtLeast(1L)
        return a.v + (b.v - a.v) * a.easing.apply(f)
    }

    fun keyNear(p: FxParam, t: Long): Int =
        p.keys.indices.minByOrNull { kotlin.math.abs(p.keys[it].timeMs - t) }
            ?.takeIf { kotlin.math.abs(p.keys[it].timeMs - t) <= NEAR_MS } ?: -1

    /**
     * Правка ползунка в момент t. Как в Alight Motion: если у параметра есть ключи,
     * правка пишет (или обновляет) ключ под плейхедом, иначе меняет постоянное значение.
     */
    fun setValue(e: ClipEffect, id: String, t: Long, v: Float): ClipEffect {
        val p = e.params[id] ?: FxParam(v)
        val np = if (p.keys.isEmpty()) p.copy(value = v) else upsert(p, t, v)
        return e.copy(params = e.params + (id to np))
    }

    /** Ставит ключ под плейхедом (с текущим значением) или убирает его, если он уже есть. */
    fun toggleKey(e: ClipEffect, id: String, t: Long): ClipEffect {
        val p = e.params[id] ?: FxParam(e.valueAt(id, t))
        val i = keyNear(p, t)
        val np = if (i >= 0) {
            val rest = p.keys.filterIndexed { j, _ -> j != i }
            // Последний ключ убран — значение остаётся тем, что было в этот момент.
            if (rest.isEmpty()) FxParam(eval(p, t)) else p.copy(keys = rest)
        } else upsert(p, t, eval(p, t))
        return e.copy(params = e.params + (id to np))
    }

    private fun upsert(p: FxParam, t: Long, v: Float): FxParam {
        val i = keyNear(p, t)
        val keys = if (i >= 0) p.keys.toMutableList().also { it[i] = it[i].copy(v = v) }
        else p.keys + FxKey(t, v, p.keys.lastOrNull { it.timeMs < t }?.easing ?: Easing.DEFAULT)
        return p.copy(keys = keys.sortedBy { it.timeMs })
    }

    /**
     * «Ключи на биты»: огибающая «на бит» превращается в обычные ключи главного параметра (их можно
     * править в графике). На каждом бите внутри клипа — пик со значением параметра сейчас, до него
     * нарастание, после — спад до floor. beatsInClipMs — биты в выходном времени клипа.
     */
    fun keysOnBeats(e: ClipEffect, beatsInClipMs: List<Long>, clipLengthMs: Long, atMs: Long = 0L): ClipEffect {
        val id = e.type.intensityId ?: return e
        val b = e.beat ?: BeatSync()
        val p = e.params[id] ?: FxParam(e.valueAt(id, atMs))
        val peak = if (p.keys.isEmpty()) p.value else p.keys.maxOf { it.v }
        val low = peak * b.floor
        val att = (b.attackFrames * BeatSync.FRAME_MS).toLong()
        val dec = (b.decayFrames.coerceAtLeast(1) * BeatSync.FRAME_MS).toLong()
        val beats = beatsInClipMs.filterIndexed { i, _ -> i % b.every.coerceAtLeast(1) == 0 }.filter { it in 0..clipLengthMs }
        if (beats.isEmpty()) return e
        val keys = ArrayList<FxKey>()
        for ((n, t) in beats.withIndex()) {
            val next = beats.getOrNull(n + 1)
            val before = (t - att).coerceAtLeast(keys.lastOrNull()?.timeMs?.plus(1) ?: 0L)
            if (att > 0 && before < t) keys += FxKey(before, low, Easing.LINEAR)
            keys += FxKey(t, peak, Easing.EASE_OUT)
            // Спад не заходит за нарастание следующего бита.
            val end = minOf(t + dec, (next ?: Long.MAX_VALUE) - att - 1, clipLengthMs)
            // После спада значение держится (ступенька) до нарастания или самого следующего бита.
            if (end > t) keys += FxKey(end, low, Easing.HOLD)
        }
        return e.copy(params = e.params + (id to FxParam(low, keys.distinctBy { it.timeMs }.sortedBy { it.timeMs })), beat = null)
    }

    /** Сдвиг всех ключей всех эффектов (обрезка начала клипа). Ключи вне [0, maxMs] отрезаются. */
    fun shift(list: List<ClipEffect>, deltaMs: Long, maxMs: Long): List<ClipEffect> =
        if (deltaMs == 0L) list else list.map { e ->
            e.copy(params = e.params.mapValues { (_, p) ->
                if (p.keys.isEmpty()) p
                else {
                    val moved = p.keys.map { it.copy(timeMs = it.timeMs + deltaMs) }.filter { it.timeMs in 0..maxMs }
                    if (moved.isEmpty()) FxParam(eval(p, -deltaMs)) else p.copy(keys = moved)
                }
            })
        }

    /**
     * Кусок [fromMs, toMs] при разрезе клипа: ключи внутри + значения на краях, чтобы анимация
     * не «прыгнула»; время сдвигается так, что fromMs становится 0.
     */
    fun slice(list: List<ClipEffect>, fromMs: Long, toMs: Long): List<ClipEffect> = list.map { e ->
        e.copy(id = nextId(), params = e.params.mapValues { (_, p) ->
            if (p.keys.isEmpty()) p
            else {
                val inside = p.keys.filter { it.timeMs in fromMs..toMs }.toMutableList()
                val ease = { t: Long -> p.keys.lastOrNull { it.timeMs < t }?.easing ?: Easing.DEFAULT }
                if (inside.none { it.timeMs == fromMs }) inside.add(FxKey(fromMs, eval(p, fromMs), ease(fromMs)))
                if (inside.none { it.timeMs == toMs }) inside.add(FxKey(toMs, eval(p, toMs), ease(toMs)))
                p.copy(keys = inside.sortedBy { it.timeMs }.map { it.copy(timeMs = it.timeMs - fromMs) })
            }
        })
    }
}
