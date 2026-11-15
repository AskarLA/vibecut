package com.vibecut.app.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.util.fastAny
import com.vibecut.app.model.Transform
import kotlin.math.abs

/**
 * Жесты по превью для анимации клипа: один палец — сдвиг, два — масштаб и поворот.
 * onGesture получает НОВЫЙ Transform (start + изменение жеста), onEnd — конец жеста.
 */
fun Modifier.transformGestures(
    enabled: Boolean,
    current: () -> Transform,
    onGesture: (Transform) -> Unit,
    onEnd: () -> Unit,
): Modifier {
    if (!enabled) return this
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            val start = current()
            // Копим «сырые» значения, а прилипание применяем только к выдаваемому результату,
            // иначе палец не смог бы выйти из зоны прилипания
            var x = start.x
            var y = start.y
            var scale = start.scale
            var rot = start.rotation
            var moved = false
            val w = size.width.toFloat().coerceAtLeast(1f)
            val h = size.height.toFloat().coerceAtLeast(1f)
            do {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.changes.fastAny { it.isConsumed }) break
                val pan = event.calculatePan()
                val zoom = event.calculateZoom()
                // Compose считает поворот по часовой стрелке на экране положительным
                // (угол -atan2(dx, dy) при оси y вниз) — совпадает с Transform.rotation
                val rotation = event.calculateRotation()
                if (pan.x != 0f || pan.y != 0f || zoom != 1f || rotation != 0f) {
                    x += pan.x / w
                    y += pan.y / h
                    scale = (scale * zoom).coerceIn(0.1f, 8f)
                    rot += rotation
                    moved = true
                    onGesture(
                        Transform(
                            x = if (abs(x) < 0.01f) 0f else x,
                            y = if (abs(y) < 0.01f) 0f else y,
                            scale = scale,
                            rotation = if (abs(rot) < 2f) 0f else rot,
                        )
                    )
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (event.changes.fastAny { it.pressed })
            if (moved) onEnd()
        }
    }
}
