package com.vibecut.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.LookParams
import com.vibecut.app.model.LookState
import com.vibecut.app.model.Looks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Высота миниатюры в пикселях: хватает плитке, а CPU-формула на таком растре считается мгновенно. */
private const val LK_THUMB_H = 180

/** Исходник для миниатюр: кадр клипа, а без него — градиент (чтобы разница лука была видна). */
private fun lkBase(frame: ImageBitmap?): Bitmap {
    if (frame != null) {
        var src = frame.asAndroidBitmap()
        if (src.config == Bitmap.Config.HARDWARE) src = src.copy(Bitmap.Config.ARGB_8888, false)
        val h = LK_THUMB_H.coerceAtMost(src.height)
        val w = (src.width * h / src.height.toFloat()).roundToInt().coerceIn(1, 360)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }
    val w = 100
    val h = 180
    val px = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val fx = x / (w - 1f)
        val fy = y / (h - 1f)
        val r = (60 + 170 * fx * (1f - 0.4f * fy)).toInt()
        val g = (90 + 100 * (1f - fy) * (1f - 0.5f * fx)).toInt()
        val b = (200 - 140 * fx + 30 * fy).toInt().coerceIn(0, 255)
        px[y * w + x] = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}

/** Панель «Луки»: плитки пресетов с живым превью, сила и ручная настройка. */
@Composable
fun LooksPanel(state: LookState, frame: ImageBitmap?, onChange: (LookState) -> Unit, onDone: () -> Unit) {
    // Миниатюры считаем один раз на кадр и держим по id пресета.
    val thumbs = remember(frame) { mutableStateMapOf<String, ImageBitmap>() }
    LaunchedEffect(frame) {
        withContext(Dispatchers.Default) {
            val base = lkBase(frame)
            for (preset in Looks.PRESETS) {
                val bmp = if (preset.params.isNeutral) base else Looks.applyCpu(base, preset.params)
                thumbs[preset.id] = bmp.asImageBitmap()
            }
        }
    }
    var open by remember { mutableStateOf(false) }
    val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
    val p = state.params
    // Любая ручная правка превращает лук в «свой».
    fun edit(np: LookParams) = onChange(LookState("custom", np, state.amount))

    Column(Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp)) {
        VcPanelHeader("Луки", onDone)
        VcHint("Цветовой стиль для всего ролика. Выберите плитку, силу можно ослабить.")
        Spacer(Modifier.height(8.dp))

        Looks.PRESETS.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { preset ->
                    val selected = state.presetId == preset.id
                    val shape = RoundedCornerShape(10.dp)
                    Column(
                        Modifier.weight(1f).heightIn(min = 44.dp).clip(shape)
                            .clickable { onChange(LookState(preset.id, preset.params, if (state.amount > 0f) state.amount else 1f)) },
                    ) {
                        Box(
                            Modifier.fillMaxWidth().height(96.dp).clip(shape).background(VC.Card)
                                .border(if (selected) 2.dp else 1.dp, if (selected) VC.Lime else VC.Line, shape),
                        ) {
                            val img = thumbs[preset.id]
                            if (img != null) Image(img, preset.title, Modifier.fillMaxWidth().height(96.dp), contentScale = ContentScale.Crop)
                        }
                        Text(
                            preset.title, color = if (selected) VC.Lime else VC.Fg, fontSize = 12.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                // Пустые места в последней строке, чтобы плитки не растягивались.
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        TxtSlider("Сила", "${(state.amount * 100).roundToInt()}%", state.amount * 100f, 0f..100f, colors) {
            onChange(state.copy(amount = it / 100f))
        }
        Spacer(Modifier.height(8.dp))

        // Сворачиваемый раздел ручной настройки.
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VcSectionTitle("Настроить", Modifier.weight(1f))
            Text(if (open) "▾" else "▸", color = VC.Mute, fontSize = 16.sp)
        }
        if (open) {
            LkSlider("Экспозиция", p.exposure, -2f..2f, colors, ev = true) { edit(p.copy(exposure = it)) }
            LkSlider("Контраст", p.contrast, -1f..1f, colors) { edit(p.copy(contrast = it)) }
            LkSlider("Насыщенность", p.saturation, -1f..1f, colors) { edit(p.copy(saturation = it)) }
            LkSlider("Температура", p.temperature, -1f..1f, colors) { edit(p.copy(temperature = it)) }
            LkSlider("Оттенок", p.tint, -1f..1f, colors) { edit(p.copy(tint = it)) }
            LkSlider("Сплит-тонинг", p.split, 0f..1f, colors) { edit(p.copy(split = it)) }
            Text("Цвет теней", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            TxtColorPicker(p.shadowColor) { edit(p.copy(shadowColor = it)) }
            Text("Цвет светов", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            TxtColorPicker(p.highlightColor) { edit(p.copy(highlightColor = it)) }
            LkSlider("Матовость", p.fade, 0f..1f, colors) { edit(p.copy(fade = it)) }
            LkSlider("Блич-байпас", p.bleach, 0f..1f, colors) { edit(p.copy(bleach = it)) }
            LkSlider("Дымка", p.diffusion, 0f..1f, colors) { edit(p.copy(diffusion = it)) }
            LkSlider("Ореол", p.halation, 0f..1f, colors) { edit(p.copy(halation = it)) }
            LkSlider("Зерно", p.grain, 0f..1f, colors) { edit(p.copy(grain = it)) }
            LkSlider("Виньетка", p.vignette, 0f..1f, colors) { edit(p.copy(vignette = it)) }
            LkSlider("Хром. аберрация", p.chroma, 0f..1f, colors) { edit(p.copy(chroma = it)) }
        }
        Spacer(Modifier.height(8.dp))
        VcButton("Сбросить", Modifier.fillMaxWidth(), primary = false) { onChange(LookState()) }
    }
}

/** Ползунок параметра: значение в процентах (экспозиция — в стопах). */
@Composable
private fun LkSlider(
    label: String,
    v: Float,
    range: ClosedFloatingPointRange<Float>,
    colors: androidx.compose.material3.SliderColors,
    ev: Boolean = false,
    onChange: (Float) -> Unit,
) {
    val text = if (ev) "%+.1f EV".format(v) else "${(v * 100).roundToInt()}%"
    TxtSlider(label, text, v, range, colors, onChange)
}
