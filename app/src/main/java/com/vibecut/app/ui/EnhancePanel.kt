package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

private val EN_PRESETS = listOf("Выкл" to 0f, "Мягко" to 0.5f, "Средне" to 0.8f, "Сильно" to 1.2f)
private const val EN_MAX = 1.5f

/** Панель «ИИ-улучшение»: сила нейросетевого улучшения и удерживаемое «Сравнить» с оригиналом. */
@Composable
fun EnhancePanel(
    strength: Float,
    onStrength: (Float) -> Unit,
    onCompare: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val on = strength > 0f
    // Выбран ближайший пресет; при 0 — «Выкл»
    val selected = if (!on) 0 else EN_PRESETS.indices.minByOrNull { abs(EN_PRESETS[it].second - strength) } ?: 0
    val compareState = rememberUpdatedState(onCompare)
    var pressed by remember { mutableStateOf(false) }
    // Если панель закрыли или улучшение выключили при зажатой кнопке — вернуть улучшенное превью
    DisposableEffect(Unit) { onDispose { compareState.value(false) } }

    Column(Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp)) {
        VcPanelHeader("ИИ-улучшение", onClose)
        VcHint("Нейросеть на телефоне убирает мыло и квадраты сжатия, подчёркивает детали. Работает и в превью, и при экспорте")
        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EN_PRESETS.forEachIndexed { i, (label, v) ->
                VcChip(label, selected == i, Modifier.weight(1f)) { onStrength(v) }
            }
        }
        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Сила", color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("${(strength * 100).roundToInt()}%", color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = strength.coerceIn(0f, EN_MAX), onValueChange = onStrength,
            valueRange = 0f..EN_MAX,
            colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line),
            modifier = Modifier.heightIn(min = 44.dp)
        )
        Spacer(Modifier.height(6.dp))

        // Удержание: пока палец на кнопке — показываем оригинал
        val shape = RoundedCornerShape(12.dp)
        Box(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).alpha(if (on) 1f else .4f).clip(shape)
                .background(if (pressed) VC.Lime else VC.Card)
                .border(1.dp, if (pressed) VC.Lime else VC.Line, shape)
                .pointerInput(on) {
                    if (on) detectTapGestures(onPress = {
                        pressed = true
                        compareState.value(true)
                        try { tryAwaitRelease() } finally {
                            pressed = false
                            compareState.value(false)
                        }
                    })
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (pressed) "Показан оригинал" else "Сравнить (удерживать)",
                color = if (pressed) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(8.dp))
        VcHint("Сильнее всего помогает старым и пережатым видео и приближенным кадрам (шортсы из горизонтального видео)")
    }
}
