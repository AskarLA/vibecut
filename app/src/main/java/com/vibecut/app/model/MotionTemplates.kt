package com.vibecut.app.model

import com.vibecut.app.model.MgEase.IN_CUBIC
import com.vibecut.app.model.MgEase.IN_OUT
import com.vibecut.app.model.MgEase.LINEAR
import com.vibecut.app.model.MgEase.OUT_BACK
import com.vibecut.app.model.MgEase.OUT_CUBIC
import com.vibecut.app.model.MgMove.BLINK
import com.vibecut.app.model.MgMove.COUNT
import com.vibecut.app.model.MgMove.DRAW
import com.vibecut.app.model.MgMove.FADE
import com.vibecut.app.model.MgMove.FLICKER
import com.vibecut.app.model.MgMove.GROW
import com.vibecut.app.model.MgMove.POP
import com.vibecut.app.model.MgMove.PULSE
import com.vibecut.app.model.MgMove.SLIDE
import com.vibecut.app.model.MgMove.SPIN
import com.vibecut.app.model.MgMove.TYPE
import com.vibecut.app.model.MgMove.WIGGLE
import com.vibecut.app.model.MgMove.WIPE

/**
 * Встроенный шаблон: build(длина слоя) строит анимацию под эту длину — выход всегда в конце слоя.
 * keywords — основы слов для подбора шаблона по описанию (ai/MotionPrompt).
 */
class MotionTemplate(
    val id: String,
    val title: String,
    val category: String,
    val defaultMs: Long,
    val keywords: List<String>,
    val defaultY: Float = 0f,
    val build: (lenMs: Long) -> MgDoc,
)

/** Подписи ключей текста и цвета в панели правки. */
val MOTION_TEXT_LABELS = mapOf(
    "title" to "Заголовок", "line1" to "Строка 1", "line2" to "Строка 2", "name" to "Имя", "role" to "Подпись",
    "count" to "Число", "label" to "Подпись", "note" to "Текст заметки", "btn" to "Кнопка", "done" to "После нажатия",
    "badge" to "Бейдж", "head" to "Заголовок", "item1" to "Пункт 1", "item2" to "Пункт 2", "item3" to "Пункт 3",
    "quote" to "Цитата", "author" to "Автор",
)
val MOTION_COLOR_LABELS = mapOf("primary" to "Основной", "accent" to "Акцент", "text" to "Текст", "bg" to "Фон")

/** Палитра для быстрых правок цвета. */
val MOTION_SWATCHES: List<Int> = listOf(
    0xFFFFFFFF, 0xFF0B0C08, 0xFFB6FF3C, 0xFFFFD60A, 0xFFFF9F1C, 0xFFFF3B30,
    0xFFFF2D95, 0xFFB26BFF, 0xFF3D5AFE, 0xFF22C7C7, 0xFF2ECC71, 0xFF8B8F86,
).map { it.toInt() }

// Короткие конструкторы движений: вход с at, выход — за out мс до конца слоя.
private fun inn(m: MgMove, at: Long, dur: Long, ease: MgEase = OUT_CUBIC, dx: Float = 0f, dy: Float = 0f, amount: Float = 1f) =
    MgAnim(m, at, dur, ease, false, dx, dy, amount)

private fun outA(m: MgMove, len: Long, dur: Long, ease: MgEase = IN_CUBIC, dx: Float = 0f, dy: Float = 0f, amount: Float = 1f, lead: Long = 0L) =
    MgAnim(m, (len - dur - lead).coerceAtLeast(0L), dur, ease, true, dx, dy, amount)

private fun loop(m: MgMove, at: Long, period: Long, amount: Float = 1f) = MgAnim(m, at, period, LINEAR, false, 0f, 0f, amount)

private fun c(v: Long) = v.toInt()

object MotionTemplates {

    val all: List<MotionTemplate> = listOf(
        MotionTemplate("title_pop", "Выскок", "Заголовки", 3000, listOf("заголов", "титр", "выскок", "поп", "назван", "крупн")) { len ->
            MgDoc(
                listOf(
                    MgEl(MgKind.BOX, y = 0.1f, h = 0.025f, fitText = "title", pad = 0f, radius = 0.0125f, color = "primary",
                        anims = listOf(inn(WIPE, 250, 400), outA(WIPE, len, 250, dx = -1f))),
                    MgEl(MgKind.TEXT, text = "title", size = 1.3f, upper = true, color = "text", shadow = true,
                        anims = listOf(inn(POP, 0, 450, OUT_BACK), outA(POP, len, 300))),
                ),
                mapOf("primary" to c(0xFFB6FF3C), "text" to c(0xFFFFFFFF)),
                mapOf("title" to "Вау эффект"),
            )
        },
        MotionTemplate("title_slide", "Две строки", "Заголовки", 3000, listOf("две строк", "выезд", "выезжа", "слайд", "строк")) { len ->
            MgDoc(
                listOf(
                    MgEl(MgKind.TEXT, y = -0.07f, text = "line1", size = 1.1f, upper = true, color = "text", shadow = true,
                        anims = listOf(inn(SLIDE, 0, 500, dx = -0.7f), outA(SLIDE, len, 350, dx = 0.7f))),
                    MgEl(MgKind.TEXT, y = 0.07f, text = "line2", size = 1.1f, upper = true, color = "primary", shadow = true,
                        anims = listOf(inn(SLIDE, 120, 500, dx = 0.7f), outA(SLIDE, len, 350, dx = -0.7f))),
                ),
                mapOf("primary" to c(0xFFFFD60A), "text" to c(0xFFFFFFFF)),
                mapOf("line1" to "Смотри", "line2" to "до конца"),
            )
        },
        MotionTemplate("title_type", "Печать", "Заголовки", 3500, listOf("печат", "машинк", "набор", "по букв")) { len ->
            val typeMs = (len * 0.45f).toLong().coerceIn(400L, 1500L)
            MgDoc(
                listOf(
                    MgEl(MgKind.BOX, h = 0.15f, fitText = "title", pad = 0.04f, radius = 0.02f, color = "bg",
                        anims = listOf(inn(FADE, 0, 250), outA(FADE, len, 300))),
                    MgEl(MgKind.TEXT, text = "title", size = 0.9f, font = "mono", color = "text",
                        anims = listOf(inn(TYPE, 150, typeMs, LINEAR), outA(FADE, len, 300))),
                    MgEl(MgKind.BOX, x = 0f, y = 0.09f, w = 0.06f, h = 0.012f, color = "primary",
                        anims = listOf(loop(BLINK, 0, 700), outA(FADE, len, 300))),
                ),
                mapOf("primary" to c(0xFFB6FF3C), "text" to c(0xFFFFFFFF), "bg" to c(0xCC0B0C08)),
                mapOf("title" to "Сейчас покажу"),
            )
        },
        MotionTemplate("title_neon", "Неон", "Заголовки", 3000, listOf("неон", "неонов", "свечен", "светящ", "ночн")) { len ->
            MgDoc(
                listOf(
                    MgEl(MgKind.BOX, h = 0.2f, fitText = "title", pad = 0.06f, radius = 0.03f, stroke = 0.01f, glow = true, color = "accent",
                        anims = listOf(inn(WIPE, 0, 500), loop(FLICKER, 0, 70, 0.6f), outA(FADE, len, 250))),
                    MgEl(MgKind.TEXT, text = "title", size = 1.1f, upper = true, glow = true, color = "primary",
                        anims = listOf(inn(FADE, 100, 300), loop(FLICKER, 0, 70), outA(FADE, len, 250))),
                ),
                mapOf("primary" to c(0xFFFF2D95), "accent" to c(0xFF22C7C7)),
                mapOf("title" to "Ночной вайб"),
            )
        },
        MotionTemplate("title_box", "На плашке", "Заголовки", 3000, listOf("плашк", "фон под", "на фоне", "блок")) { len ->
            MgDoc(
                listOf(
                    MgEl(MgKind.BOX, h = 0.16f, fitText = "title", pad = 0.05f, radius = 0.03f, color = "primary",
                        anims = listOf(inn(WIPE, 0, 400, IN_OUT), outA(WIPE, len, 300, IN_OUT, dx = -1f))),
                    MgEl(MgKind.TEXT, text = "title", size = 0.95f, upper = true, color = "text",
                        anims = listOf(inn(SLIDE, 250, 350, dy = 0.05f), outA(FADE, len, 200, lead = 100))),
                ),
                mapOf("primary" to c(0xFFFFD60A), "text" to c(0xFF0B0C08)),
                mapOf("title" to "Главное за минуту"),
            )
        },
        MotionTemplate("lower_bar", "Плашка с именем", "Подписи", 4000, listOf("имя", "имен", "с имен", "подпис", "нижн", "должност", "спикер", "гост"), defaultY = 0.3f) { len ->
            MgDoc(
                listOf(
                    MgEl(MgKind.BOX, x = -0.4f, y = 0.02f, w = 0.018f, h = 0.2f, anchor = 0f, color = "accent",
                        anims = listOf(inn(GROW, 0, 300, OUT_BACK), outA(FADE, len, 250))),
                    MgEl(MgKind.BOX, x = -0.37f, y = -0.035f, h = 0.11f, fitText = "name", pad = 0.03f, anchor = 0f, color = "primary",
                        anims = listOf(inn(WIPE, 120, 400, IN_OUT), outA(WIPE, len, 300, IN_OUT, dx = -1f))),
                    MgEl(MgKind.TEXT, x = -0.34f, y = -0.035f, text = "name", size = 0.65f, anchor = 0f, color = "bg",
                        anims = listOf(inn(FADE, 380, 250), outA(FADE, len, 150, lead = 120))),
                    MgEl(MgKind.BOX, x = -0.37f, y = 0.075f, h = 0.08f, fitText = "role", pad = 0.03f, anchor = 0f, color = "bg",
                        anims = listOf(inn(WIPE, 260, 400, IN_OUT), outA(WIPE, len, 300, IN_OUT, dx = -1f))),
                    MgEl(MgKind.TEXT, x = -0.34f, y = 0.075f, text = "role", size = 0.42f, font = "sans", anchor = 0f, color = "text",
                        anims = listOf(inn(FADE, 520, 250), outA(FADE, len, 150, lead = 120))),
                ),
                mapOf("primary" to c(0xFFB6FF3C), "accent" to c(0xFFFF2D95), "bg" to c(0xFF0B0C08), "text" to c(0xFFFFFFFF)),
                mapOf("name" to "Анна Смирнова", "role" to "дизайнер"),
            )
        },
        MotionTemplate("lower_line", "Подпись с линией", "Подписи", 4000, listOf("линия", "линией", "минимал", "строг"), defaultY = 0.3f) { len ->
            MgDoc(
                listOf(
                    MgEl(MgKind.LINE, x = -0.38f, w = 0.55f, h = 0.008f, anchor = 0f, color = "primary",
                        anims = listOf(inn(DRAW, 0, 500, IN_OUT), outA(DRAW, len, 350, IN_OUT))),
                    MgEl(MgKind.TEXT, x = -0.38f, y = -0.065f, text = "name", size = 0.7f, anchor = 0f, color = "text", shadow = true,
                        anims = listOf(inn(SLIDE, 200, 400, dy = 0.05f), outA(FADE, len, 250))),
                    MgEl(MgKind.TEXT, x = -0.38f, y = 0.05f, text = "role", size = 0.42f, font = "sans", anchor = 0f, color = "accent", shadow = true,
                        anims = listOf(inn(SLIDE, 380, 400, dy = -0.04f), outA(FADE, len, 250))),
                ),
                mapOf("primary" to c(0xFFFFFFFF), "accent" to c(0xFFFFD60A), "text" to c(0xFFFFFFFF)),
                mapOf("name" to "Иван Петров", "role" to "основатель студии"),
            )
        },
        MotionTemplate("counter_subs", "Подписчики", "Счётчики", 3500, listOf("подписчик", "кольц", "прогресс", "процент")) { len ->
            val run = (len * 0.5f).toLong().coerceIn(600L, 1800L)
            MgDoc(
                listOf(
                    MgEl(MgKind.CIRCLE, w = 0.5f, color = "bg", anims = listOf(inn(POP, 0, 400, OUT_BACK), outA(POP, len, 300))),
                    MgEl(MgKind.RING, w = 0.5f, stroke = 0.03f, color = "primary",
                        anims = listOf(inn(POP, 0, 400, OUT_BACK), inn(DRAW, 150, run, IN_OUT), outA(POP, len, 300))),
                    MgEl(MgKind.TEXT, y = -0.02f, text = "count", size = 0.75f, counter = true, color = "text",
                        anims = listOf(inn(FADE, 150, 200), inn(MgMove.COUNT, 150, run, OUT_CUBIC), outA(FADE, len, 250))),
                    MgEl(MgKind.TEXT, y = 0.07f, text = "label", size = 0.3f, font = "sans", color = "accent",
                        anims = listOf(inn(FADE, 300, 300), outA(FADE, len, 250))),
                ),
                mapOf("primary" to c(0xFFFF3B30), "accent" to c(0xFFB0B3AA), "text" to c(0xFFFFFFFF), "bg" to c(0xE60B0C08)),
                mapOf("count" to "10 000", "label" to "подписчиков"),
            )
        },
        MotionTemplate("counter_big", "Большое число", "Счётчики", 3000, listOf("счётчик", "счетчик", "число", "цифр", "сумм", "рост", "денег", "рубл", "доллар")) { len ->
            val run = (len * 0.45f).toLong().coerceIn(500L, 1600L)
            MgDoc(
                listOf(
                    MgEl(MgKind.TEXT, y = -0.03f, text = "count", size = 1.6f, counter = true, color = "primary", shadow = true,
                        anims = listOf(inn(POP, 0, 400, OUT_BACK), inn(COUNT, 0, run), loop(PULSE, run, 900), outA(POP, len, 300))),
                    MgEl(MgKind.TEXT, y = 0.11f, text = "label", size = 0.45f, upper = true, color = "text", shadow = true,
                        anims = listOf(inn(SLIDE, 250, 400, dy = 0.04f), outA(FADE, len, 250))),
                ),
                mapOf("primary" to c(0xFFB6FF3C), "text" to c(0xFFFFFFFF)),
                mapOf("count" to "1 000 000 ₽", "label" to "за один месяц"),
            )
        },
        MotionTemplate("note_sticky", "Стикер-заметка", "Заметки", 4000, listOf("заметк", "стикер", "записк", "совет", "лайфхак")) { len ->
            MgDoc(
                listOf(
                    MgEl(MgKind.BOX, w = 0.62f, h = 0.42f, radius = 0.015f, rotation = -4f, shadow = true, color = "primary",
                        anims = listOf(inn(POP, 0, 450, OUT_BACK), loop(WIGGLE, 450, 2400, 0.5f), outA(POP, len, 300))),
                    MgEl(MgKind.TEXT, w = 0.52f, text = "note", size = 0.48f, font = "sans", rotation = -4f, color = "text",
                        anims = listOf(inn(POP, 0, 450, OUT_BACK), loop(WIGGLE, 450, 2400, 0.5f), outA(POP, len, 300))),
                ),
                mapOf("primary" to c(0xFFFFD60A), "text" to c(0xFF0B0C08)),
                mapOf("note" to "Не забудь сохранить, чтобы не потерять"),
            )
        },
        MotionTemplate("callout_circle", "Выделить кругом", "Заметки", 3000, listOf("обвед", "кругом", "выдел", "внимани", "смотри сюда", "обрат")) { len ->
            MgDoc(
                listOf(
                    MgEl(MgKind.RING, w = 0.36f, stroke = 0.014f, color = "primary",
                        anims = listOf(inn(DRAW, 0, 600, IN_OUT), loop(PULSE, 600, 1000), outA(FADE, len, 250))),
                    MgEl(MgKind.BOX, y = 0.27f, h = 0.1f, fitText = "label", pad = 0.03f, radius = 0.05f, color = "primary",
                        anims = listOf(inn(POP, 350, 400, OUT_BACK), outA(POP, len, 250))),
                    MgEl(MgKind.TEXT, y = 0.27f, text = "label", size = 0.5f, upper = true, color = "text",
                        anims = listOf(inn(POP, 350, 400, OUT_BACK), outA(POP, len, 250))),
                ),
                mapOf("primary" to c(0xFFFF3B30), "text" to c(0xFFFFFFFF)),
                mapOf("label" to "Смотри сюда"),
            )
        },
        MotionTemplate("subscribe", "Подписаться", "Призывы", 3000, listOf("подпиш", "подписат", "кнопк", "subscribe", "призыв")) { len ->
            val click = (len * 0.5f).toLong().coerceIn(700L, 1500L)
            MgDoc(
                listOf(
                    MgEl(MgKind.BOX, h = 0.14f, fitText = "btn", pad = 0.06f, radius = 0.07f, shadow = true, color = "primary",
                        anims = listOf(inn(POP, 0, 450, OUT_BACK), MgAnim(FADE, click, 200, out = true), outA(POP, len, 300))),
                    MgEl(MgKind.TEXT, text = "btn", size = 0.55f, upper = true, color = "text",
                        anims = listOf(inn(POP, 0, 450, OUT_BACK), MgAnim(FADE, click, 150, out = true), outA(POP, len, 300))),
                    MgEl(MgKind.BOX, h = 0.14f, fitText = "done", pad = 0.06f, radius = 0.07f, shadow = true, color = "accent",
                        anims = listOf(inn(POP, click, 350, OUT_BACK), outA(POP, len, 300))),
                    MgEl(MgKind.TEXT, text = "done", size = 0.5f, upper = true, color = "text",
                        anims = listOf(inn(POP, click, 350, OUT_BACK), outA(POP, len, 300))),
                ),
                mapOf("primary" to c(0xFFFF3B30), "accent" to c(0xFF3A3D40), "text" to c(0xFFFFFFFF)),
                mapOf("btn" to "Подписаться", "done" to "✓ Вы подписаны"),
            )
        },
        MotionTemplate("badge", "Бейдж", "Призывы", 2500, listOf("бейдж", "значок", "новое", "новинк", "скидк", "sale", "акци", "хит")) { len ->
            MgDoc(
                listOf(
                    MgEl(MgKind.CIRCLE, w = 0.34f, shadow = true, color = "primary",
                        anims = listOf(inn(SPIN, 0, 600, OUT_BACK, amount = 0.5f), inn(GROW, 0, 600, OUT_BACK), loop(PULSE, 600, 800), outA(GROW, len, 300))),
                    MgEl(MgKind.TEXT, text = "badge", size = 0.5f, upper = true, rotation = -12f, color = "text",
                        anims = listOf(inn(SPIN, 0, 600, OUT_BACK, amount = 0.5f), inn(GROW, 0, 600, OUT_BACK), loop(PULSE, 600, 800), outA(GROW, len, 300))),
                ),
                mapOf("primary" to c(0xFFFF2D95), "text" to c(0xFFFFFFFF)),
                mapOf("badge" to "−50%"),
            )
        },
        MotionTemplate("list3", "Список", "Списки", 5000, listOf("список", "пункт", "шаг", "топ", "три", "перечисл")) { len ->
            fun item(i: Int): List<MgEl> {
                val y = -0.04f + i * 0.13f
                val at = 350L + i * 250L
                return listOf(
                    MgEl(MgKind.CIRCLE, x = -0.38f, y = y, w = 0.05f, color = "primary",
                        anims = listOf(inn(POP, at, 350, OUT_BACK), outA(FADE, len, 250))),
                    MgEl(MgKind.TEXT, x = -0.32f, y = y, text = "item${i + 1}", size = 0.5f, anchor = 0f, color = "text", shadow = true,
                        anims = listOf(inn(SLIDE, at, 400, dx = -0.25f), outA(FADE, len, 250))),
                )
            }
            MgDoc(
                listOf(
                    MgEl(MgKind.TEXT, x = -0.4f, y = -0.2f, text = "head", size = 0.75f, upper = true, anchor = 0f, color = "primary", shadow = true,
                        anims = listOf(inn(POP, 0, 400, OUT_BACK), outA(FADE, len, 250))),
                ) + item(0) + item(1) + item(2),
                mapOf("primary" to c(0xFFB6FF3C), "text" to c(0xFFFFFFFF)),
                mapOf("head" to "3 правила", "item1" to "Сильный хук", "item2" to "Быстрый ритм", "item3" to "Призыв в конце"),
            )
        },
        MotionTemplate("quote", "Цитата", "Списки", 5000, listOf("цитат", "цитир", "сказал", "слова", "фраз")) { len ->
            val typeEnd = (len * 0.55f).toLong().coerceIn(600L, 2200L)
            MgDoc(
                listOf(
                    MgEl(MgKind.TEXT, y = -0.2f, literal = "“", size = 2.4f, font = "serif", color = "primary",
                        anims = listOf(inn(POP, 0, 400, OUT_BACK), outA(FADE, len, 250))),
                    MgEl(MgKind.TEXT, w = 0.8f, text = "quote", size = 0.55f, font = "serif", color = "text", shadow = true,
                        anims = listOf(inn(TYPE, 250, typeEnd - 250, LINEAR), outA(FADE, len, 250))),
                    MgEl(MgKind.TEXT, y = 0.2f, text = "author", size = 0.4f, font = "sans", color = "primary",
                        anims = listOf(inn(FADE, typeEnd, 400), outA(FADE, len, 250))),
                ),
                mapOf("primary" to c(0xFFFFD60A), "text" to c(0xFFFFFFFF)),
                mapOf("quote" to "Простота — высшая форма сложности", "author" to "— Леонардо да Винчи"),
            )
        },
        MotionTemplate("tr_wipe", "Шторка", "Переходы", 1000, listOf("шторк", "переход", "смена")) { len ->
            val half = len / 2
            MgDoc(
                listOf(
                    MgEl(MgKind.BOX, w = 1.05f, h = 1.05f, frame = true, color = "accent",
                        anims = listOf(inn(SLIDE, 0, half - half / 10, IN_OUT, dx = -1.1f, amount = 0f),
                            MgAnim(SLIDE, half + half / 10, len - half - half / 10, IN_OUT, true, 1.1f, 0f, 0f))),
                    MgEl(MgKind.BOX, w = 1.05f, h = 1.05f, frame = true, color = "primary",
                        anims = listOf(inn(SLIDE, half / 10, half - half / 10, IN_OUT, dx = -1.1f, amount = 0f),
                            MgAnim(SLIDE, half, len - half - half / 10, IN_OUT, true, 1.1f, 0f, 0f))),
                ),
                mapOf("primary" to c(0xFF0B0C08), "accent" to c(0xFFB6FF3C)),
                emptyMap(),
            )
        },
        MotionTemplate("tr_circle", "Круг", "Переходы", 1000, listOf("круг", "кругл")) { len ->
            val half = len / 2
            MgDoc(
                listOf(
                    MgEl(MgKind.CIRCLE, w = 2.4f, h = 2.4f, frame = true, color = "accent",
                        anims = listOf(inn(GROW, 0, half, IN_OUT), MgAnim(GROW, half + len / 10, len - half - len / 10, IN_OUT, true))),
                    MgEl(MgKind.CIRCLE, w = 2.4f, h = 2.4f, frame = true, color = "primary",
                        anims = listOf(inn(GROW, len / 10, half - len / 10, IN_OUT), MgAnim(GROW, half, len - half - len / 10, IN_OUT, true))),
                ),
                mapOf("primary" to c(0xFFFFFFFF), "accent" to c(0xFFFF2D95)),
                emptyMap(),
            )
        },
        MotionTemplate("tr_bars", "Полосы", "Переходы", 1000, listOf("полос", "линии переход")) { len ->
            val half = len / 2
            val step = (len / 25).coerceAtLeast(10L)
            MgDoc(
                (0 until 5).map { i ->
                    MgEl(MgKind.BOX, y = -0.4f + i * 0.2f, w = 1.05f, h = 0.205f, frame = true, color = if (i % 2 == 0) "primary" else "accent",
                        anims = listOf(
                            inn(SLIDE, i * step, half - 4 * step, IN_OUT, dx = if (i % 2 == 0) -1.1f else 1.1f, amount = 0f),
                            MgAnim(SLIDE, half + i * step, half - 5 * step, IN_OUT, true, if (i % 2 == 0) 1.1f else -1.1f, 0f, 0f),
                        ))
                },
                mapOf("primary" to c(0xFFFFD60A), "accent" to c(0xFF0B0C08)),
                emptyMap(),
            )
        },
    )

    private val byIdMap = all.associateBy { it.id }

    fun find(id: String): MotionTemplate? = byIdMap[id]

    fun byId(id: String): MotionTemplate = byIdMap[id] ?: all.first()

    val categories: List<String> = all.map { it.category }.distinct()
}
