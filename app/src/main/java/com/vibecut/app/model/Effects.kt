package com.vibecut.app.model

import java.util.concurrent.atomic.AtomicLong

/** Ключ параметра эффекта: значение v в момент timeMs (выходное время от начала клипа). */
data class FxKey(val timeMs: Long, val v: Float, val easing: Easing = Easing.DEFAULT)

/** Параметр эффекта: постоянное значение, а если есть ключи — анимация по ключам (value тогда не используется). */
data class FxParam(val value: Float, val keys: List<FxKey> = emptyList())

/** Описание ползунка параметра. */
data class FxSpec(val id: String, val title: String, val min: Float, val max: Float, val default: Float, val unit: String = "")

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
        )
    ),
    MOTION_TILE(
        "Плитка", "Как Motion Tile: кадр повторяется вокруг себя — отъезд, тряска и поворот без чёрных краёв",
        listOf(
            FxSpec("width", "Ширина плитки", 10f, 100f, 100f, "%"),
            FxSpec("height", "Высота плитки", 10f, 100f, 100f, "%"),
            FxSpec("output", "Размер вывода", 100f, 500f, 300f, "%"),
            FxSpec("mirror", "Зеркальные края", 0f, 1f, 1f),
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
    KALEIDA(
        "Калейдоскоп", "Как CC Kaleida: кадр складывается в узор",
        listOf(FxSpec("segments", "Лучей", 2f, 16f, 6f), FxSpec("rotation", "Поворот", 0f, 360f, 0f, "°"))
    ),
    MIRROR(
        "Зеркало", "Отражение половины кадра: 0 — слева направо, 1 — сверху вниз, 2 — обе",
        listOf(FxSpec("axis", "Ось", 0f, 2f, 0f))
    ),
    ZOOM_BLUR(
        "Радиальное размытие", "Смаз от центра к краям — для ударов и переходов",
        listOf(FxSpec("amount", "Сила", 0f, 100f, 40f, "%"))
    ),
    BLUR(
        "Размытие", "Мягкое размытие всего кадра",
        listOf(FxSpec("radius", "Радиус", 0f, 100f, 30f))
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
            BG_BLUR, BG_REMOVE, PERSON_OUTLINE -> FxKind.PERSON
            DEPTH_3D, DEPTH_BLUR -> FxKind.DEPTH
            MOTION_TILE -> FxKind.TILE
            else -> FxKind.SHADER
        }

    /** Шейдерный ли эффект (SMOOTH_SLOWMO работает иначе — через дорисовку кадров в экспорте). */
    /** Обычный шейдер из FxEffects (без анализа кадра). */
    val isShader: Boolean get() = kind == FxKind.SHADER
}

/**
 * Движок эффекта: SHADER — FxEffects; PERSON — маска человека (MediaPipe); DEPTH — карта глубины; SLOWMO — дорисовка кадров;
 * TILE — «Плитка»: заменяет шаг вписывания и движения (TileTransformEffect), поэтому всегда раньше движения.
 */
enum class FxKind { SHADER, PERSON, DEPTH, SLOWMO, TILE }

/** Эффект на клипе. */
data class ClipEffect(
    val id: Long = Fx.nextId(),
    val type: FxType,
    val params: Map<String, FxParam> = type.specs.associate { it.id to FxParam(it.default) },
    val enabled: Boolean = true,
) {
    /** Значение параметра в момент clipMs (с учётом ключей и плавности). */
    fun valueAt(id: String, clipMs: Long): Float {
        val p = params[id] ?: return type.specs.firstOrNull { it.id == id }?.default ?: 0f
        return Fx.eval(p, clipMs)
    }

    /** Все параметры в момент clipMs. */
    fun valuesAt(clipMs: Long): Map<String, Float> = type.specs.associate { it.id to valueAt(it.id, clipMs) }

    val hasKeys: Boolean get() = params.values.any { it.keys.isNotEmpty() }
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
