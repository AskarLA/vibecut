package com.vibecut.app.model

/** Готовая анимация на весь клип: build получает длину клипа (выходное время, мс). */
data class MotionPreset(val name: String, val build: (lengthMs: Long) -> List<Keyframe>)

private fun two(
    from: Transform, to: Transform, easing: Easing = Easing.EASE_IN_OUT,
): (Long) -> List<Keyframe> = { len ->
    listOf(Keyframe(0L, from, easing), Keyframe(len.coerceAtLeast(2L), to, easing))
}

// Масштаб 1.2 в панорамах скрывает чёрные края при сдвиге.
val MOTION_PRESETS: List<MotionPreset> = listOf(
    MotionPreset("Наезд", two(Transform(), Transform(scale = 1.3f))),
    MotionPreset("Отъезд", two(Transform(scale = 1.3f), Transform())),
    MotionPreset("Панорама влево", two(Transform(x = 0.08f, scale = 1.2f), Transform(x = -0.08f, scale = 1.2f))),
    MotionPreset("Панорама вправо", two(Transform(x = -0.08f, scale = 1.2f), Transform(x = 0.08f, scale = 1.2f))),
    MotionPreset("Подъём", two(Transform(y = 0.06f, scale = 1.2f), Transform(y = -0.06f, scale = 1.2f))),
    MotionPreset("Вращение", two(Transform(rotation = -6f, scale = 1.15f), Transform(rotation = 6f, scale = 1.15f))),
    MotionPreset("Удар") { len ->
        val hit = 250L.coerceAtMost((len / 2).coerceAtLeast(1L))
        listOf(
            Keyframe(0L, Transform(scale = 1.25f), Easing.BACK),
            Keyframe(hit, Transform(), Easing.LINEAR),
            Keyframe(len.coerceAtLeast(hit + 1), Transform(), Easing.LINEAR),
        )
    },
    MotionPreset("Медленный наезд", two(Transform(), Transform(scale = 1.12f), Easing.LINEAR)),
)
