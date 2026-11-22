package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.Easing
import com.vibecut.app.model.KProp
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Keyframes
import com.vibecut.app.model.MOTION_PRESETS
import com.vibecut.app.model.Transform
import kotlin.math.roundToInt

/** Что открыто в графике: лента всех ключей, свойство или скорость клипа. */
private const val TARGET_ALL = -1
private const val TARGET_SPEED = -2

/**
 * Панель «Кадры»: значения под плейхедом, график (значение / скорость) с кривыми и готовые анимации.
 * Все правки приходят списком ключей целиком — редактор сам решает, как писать историю.
 * beatsMs, snapMs — биты и метки во времени клипа (для линий на графике и прилипания).
 * speedEditor — редактор кривой скорости клипа (velocity) внутри графика; null — свойства нет (слои, текст).
 * onDone = null — без кнопки «Готово» (панель встроена в другую).
 */
@Composable
fun KeyframePanel(
    keys: List<Keyframe>,
    clipLengthMs: Long,
    /** Плейхед от начала клипа, мс. */
    playheadMs: Long,
    onKeysChange: (List<Keyframe>) -> Unit,
    onSeek: ((clipMs: Long) -> Unit)?,
    onDone: (() -> Unit)?,
    beatsMs: List<Long> = emptyList(),
    snapMs: List<Long> = emptyList(),
    speedEditor: (@Composable () -> Unit)? = null,
    showPresets: Boolean = true,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var target by rememberSaveable { mutableIntStateOf(KProp.SCALE.ordinal) }
    var mode by remember { mutableStateOf(GraphMode.VALUE) }
    // Раздельные измерения включены сами, если в клипе уже есть ключи не на все свойства.
    var separate by remember { mutableStateOf(keys.any { it.mask != KProp.ALL }) }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var multi by remember { mutableStateOf(false) }
    var segment by remember { mutableIntStateOf(-1) }

    val prop: KProp? = KProp.entries.getOrNull(target)
    // Маска ◆: в раздельном режиме на графике свойства — только это свойство.
    val keyMask = if (separate && tab == 1 && prop != null) KProp.maskOf(prop) else KProp.ALL
    val hasKeyHere = Keyframes.hasKeyNear(keys, playheadMs, keyMask)
    // Участок под плейхедом — если не выбран свой.
    val propKeys = keys.indices.filter { prop == null || keys[it].has(prop) }
    val segUnder = propKeys.lastOrNull { keys[it].timeMs <= playheadMs }?.takeIf { i -> propKeys.any { keys[it].timeMs > keys[i].timeMs } }
    val seg = if (segment in propKeys && propKeys.any { keys[it].timeMs > keys.getOrNull(segment)?.timeMs ?: Long.MAX_VALUE }) segment else (segUnder ?: -1)
    val selIdx = keys.indices.filter { keys[it].timeMs in selected }.toSet()

    fun applyEasing(e: Easing) {
        val idx = if (selIdx.isNotEmpty()) selIdx else if (seg >= 0) setOf(seg) else emptySet()
        if (idx.isNotEmpty()) onKeysChange(Keyframes.setEasing(keys, idx, e))
    }

    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Кадры", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.width(10.dp))
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (if (showPresets) listOf("Значения", "График", "Анимации") else listOf("Значения", "График"))
                    .forEachIndexed { i, t -> KpTab(t, tab == i) { tab = i } }
            }
            Text("◆ ${keys.size}", color = VC.Mute, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }

        // Кнопки сверху: графики ловят свайпы, и до кнопок внизу было бы не долистать.
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            val prev = Keyframes.neighbor(keys, playheadMs, -1, keyMask)
            val next = Keyframes.neighbor(keys, playheadMs, 1, keyMask)
            KpIcon("◀", prev != null && onSeek != null, "Предыдущий ключ") { prev?.let { onSeek?.invoke(it) } }
            val tint = if (hasKeyHere) VC.Ink else VC.Fg
            Row(
                Modifier.weight(1.4f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (hasKeyHere) VC.Lime else VC.Card)
                    .clickable {
                        onKeysChange(
                            if (hasKeyHere) Keyframes.removeNear(keys, playheadMs, mask = keyMask)
                            else Keyframes.upsert(keys, playheadMs, Keyframes.at(keys, playheadMs), mask = keyMask)
                        )
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (hasKeyHere) VcIcons.Rhombus else VcIcons.RhombusOutline, if (hasKeyHere) "Убрать ключ" else "Поставить ключ", tint = tint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (hasKeyHere) "Убрать" else "Ключ", color = tint, fontSize = 13.sp)
            }
            KpIcon("▶", next != null && onSeek != null, "Следующий ключ") { next?.let { onSeek?.invoke(it) } }
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card)
                    .clickable { onKeysChange(emptyList()); segment = -1; selected = emptySet() },
                contentAlignment = Alignment.Center
            ) { Text("Сбросить", color = VC.Fg, fontSize = 13.sp) }
            if (onDone != null) VcButton("Готово", Modifier.weight(1f), onClick = onDone)
        }

        // Действия с ключами: копия между клипами, выделение нескольких, кривые на выделение.
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KgChip(if (multi) "Выбор: ${selected.size}" else "Выбрать несколько", multi) { multi = !multi; if (!multi) selected = emptySet() }
            KgChip("Копировать", false) {
                KeyClipboard.keys = Keyframes.copy(keys, selIdx.ifEmpty { keys.indices.toSet() })
            }
            KgChip("Вставить", false) {
                if (KeyClipboard.keys.isNotEmpty()) onKeysChange(Keyframes.paste(keys, KeyClipboard.keys, playheadMs, clipLengthMs))
            }
            if (selIdx.isNotEmpty()) KgChip("Удалить выбранные", false) {
                onKeysChange(keys.filterIndexed { i, _ -> i !in selIdx }); selected = emptySet()
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KgChip("Easy Ease", false) { applyEasing(Easing.EASY_EASE) }
            KgChip("Easy Ease In", false) { applyEasing(Easing.EASY_EASE_IN) }
            KgChip("Easy Ease Out", false) { applyEasing(Easing.EASY_EASE_OUT) }
            KgChip("Ступенька", false) { applyEasing(Easing.HOLD) }
            KgChip("Линейно", false) { applyEasing(Easing.LINEAR) }
        }
        Text(
            if (selIdx.isNotEmpty()) "Кривая ляжет на участки после выбранных ключей (${selIdx.size})"
            else "Кривая ляжет на участок под плейхедом. Выберите ключи на графике, чтобы задать её нескольким сразу",
            color = VC.Mute, fontSize = 11.sp, lineHeight = 15.sp,
        )

        when (tab) {
            0 -> {
                val t = Keyframes.at(keys, playheadMs)
                val colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line)
                // Обычный режим — ключ на все свойства сразу; раздельный — только на то, что двигают.
                fun set(p: KProp, v: Float) = onKeysChange(
                    Keyframes.upsert(keys, playheadMs, p.write(t, v), mask = if (separate) KProp.maskOf(p) else KProp.ALL)
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KgChip("Раздельно по свойствам", separate) { separate = !separate }
                    Text(
                        if (separate) "Ключ ставится только на то свойство, которое меняете" else "Ключ запоминает всё сразу",
                        color = VC.Mute, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.weight(1f),
                    )
                }
                if (onSeek != null) Text(
                    "Двигайте видео пальцем по превью: один палец — сдвиг, два — масштаб и поворот. Кадр ◆ запишется сам.",
                    color = VC.Mute, fontSize = 11.sp, lineHeight = 15.sp
                )
                @Composable
                fun row(p: KProp, label: String, value: String, v: Float, range: ClosedFloatingPointRange<Float>, toValue: (Float) -> Float) {
                    val keyed = separate && Keyframes.keysOf(keys, p).isNotEmpty()
                    KfSlider(if (keyed) "$label ◆" else label, value, v, range, colors) { set(p, toValue(it)) }
                }
                row(KProp.X, "Позиция X", "${(t.x * 100).roundToInt()}%", t.x * 100, -100f..100f) { it / 100f }
                row(KProp.Y, "Позиция Y", "${(t.y * 100).roundToInt()}%", t.y * 100, -100f..100f) { it / 100f }
                row(KProp.SCALE, "Масштаб", "${(t.scale * 100).roundToInt()}%", t.scale * 100, 10f..400f) { it / 100f }
                row(KProp.SY, "Растяжение по высоте", "${(t.sy * 100).roundToInt()}%", t.sy * 100, 25f..400f) { it / 100f }
                row(KProp.ROTATION, "Поворот", "${t.rotation.roundToInt()}°", t.rotation, -180f..180f) { it }
                row(KProp.OPACITY, "Прозрачность", "${(t.opacity * 100).roundToInt()}%", t.opacity * 100, 0f..100f) { it / 100f }
            }
            1 -> {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KgChip("Все ключи", target == TARGET_ALL) { target = TARGET_ALL; segment = -1 }
                    KProp.entries.forEach { p -> KgChip(p.title, target == p.ordinal) { target = p.ordinal; segment = -1 } }
                    if (speedEditor != null) KgChip("Скорость клипа", target == TARGET_SPEED, VC.Aud) { target = TARGET_SPEED }
                }
                if (target == TARGET_SPEED && speedEditor != null) {
                    speedEditor()
                } else {
                    if (prop != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GraphMode.entries.forEach { m -> KgChip(m.title, mode == m) { mode = m } }
                    }
                    KeyframeGraph(
                        keys = keys, clipLengthMs = clipLengthMs, playheadMs = playheadMs,
                        prop = prop, mode = mode, beatsMs = beatsMs, snapMs = snapMs,
                        selected = selected, multiSelect = multi, selectedSegment = seg,
                        onSelect = { selected = it }, onSelectSegment = { segment = it },
                        onKeysChange = onKeysChange, onSeek = onSeek,
                    )
                    Text(
                        when {
                            prop == null -> "Ромбик пальцем вбок — перенос ключа (с выбранными); прилипает к битам, меткам и плейхеду"
                            mode == GraphMode.SPEED -> "График скорости: где кривая выше — движение быстрее. Тяните ромбики вбок, кривую участка — ручками ниже"
                            else -> "Ромбик вверх-вниз — значение, вбок — время. Фиолетовые линии — биты"
                        },
                        color = VC.Mute, fontSize = 11.sp, lineHeight = 15.sp,
                    )
                    if (seg in keys.indices) {
                        KgEasingEditor(keys[seg].easing) { e -> onKeysChange(Keyframes.setEasing(keys, seg, e)) }
                    } else if (keys.size >= 2) {
                        Text("Нажмите на участок графика между ключами, чтобы настроить кривую", color = VC.Mute, fontSize = 12.sp)
                    } else {
                        Box(Modifier.fillMaxWidth().background(VC.Card, RoundedCornerShape(12.dp)).padding(16.dp)) {
                            Text(
                                "Поставьте два ключевых кадра ◆ в разных местах — между ними появится движение и его график",
                                color = VC.Mute, fontSize = 13.sp, lineHeight = 18.sp,
                            )
                        }
                    }
                }
            }
            else -> {
                Text(
                    "Готовое движение на весь клип. Старые ключи заменятся — потом их можно поправить.",
                    color = VC.Mute, fontSize = 11.sp, lineHeight = 15.sp
                )
                MOTION_PRESETS.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { p ->
                            Box(
                                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                                    .clickable { onKeysChange(p.build(clipLengthMs)); segment = -1 },
                                contentAlignment = Alignment.Center
                            ) { Text(p.name, color = VC.Fg, fontSize = 13.sp) }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun KpTab(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(50)).background(if (on) VC.Lime else VC.Card)
            .clickable { onClick() }.padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (on) VC.Ink else VC.Fg, fontSize = 12.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal) }
}

@Composable
private fun KpIcon(label: String, enabled: Boolean, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card)
            .clickable(enabled = enabled, onClickLabel = description) { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (enabled) VC.Fg else VC.Line, fontSize = 16.sp) }
}

@Composable
private fun KfSlider(
    label: String,
    value: String,
    v: Float,
    range: ClosedFloatingPointRange<Float>,
    colors: androidx.compose.material3.SliderColors,
    onChange: (Float) -> Unit,
) {
    Column {
        Row {
            Text(label, color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(value, color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        // 44dp: минимальная зона касания.
        Slider(
            value = v.coerceIn(range.start, range.endInclusive), onValueChange = onChange,
            valueRange = range, colors = colors, modifier = Modifier.height(44.dp)
        )
    }
}

/** Превью с тем же положением, что и в экспорте: сдвиг в долях размера слоя, поворот по часовой. */
fun Modifier.previewTransform(t: Transform): Modifier = graphicsLayer {
    translationX = t.x * size.width
    translationY = t.y * size.height
    scaleX = t.scale
    scaleY = t.scale * t.sy
    rotationZ = t.rotation
    alpha = t.opacity.coerceIn(0f, 1f)
}

/** То же, но положение читается в фазе отрисовки: смена кадра не перестраивает экран, только перерисовывает слой. */
fun Modifier.previewTransformLive(t: () -> Transform): Modifier = graphicsLayer {
    val v = t()
    translationX = v.x * size.width
    translationY = v.y * size.height
    scaleX = v.scale
    scaleY = v.scale * v.sy
    rotationZ = v.rotation
    // Прозрачность ключей: главная дорожка уходит в чёрный фон превью — как в экспорте.
    alpha = v.opacity.coerceIn(0f, 1f)
}
