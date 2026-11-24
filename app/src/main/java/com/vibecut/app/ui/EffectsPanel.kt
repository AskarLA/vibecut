package com.vibecut.app.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.Fx
import com.vibecut.app.model.FxParam
import com.vibecut.app.model.FxSpec
import com.vibecut.app.model.FxType
import com.vibecut.app.model.BeatSync
import com.vibecut.app.model.EffectPreset
import com.vibecut.app.model.EffectPresets
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val EfRed = Color(0xFFFF5252)

/**
 * Панель «Эффекты»: список эффектов клипа, добавление и правка параметров с ключами.
 * Вертикальную прокрутку даёт родитель, своей прокрутки здесь нет.
 */
@Composable
fun EffectsPanel(
    effects: List<ClipEffect>,
    clipLengthMs: Long,
    /** Плейхед от начала клипа, мс. */
    playheadMs: Long,
    shakeName: String?,
    onOpenShake: () -> Unit,
    onChange: (List<ClipEffect>) -> Unit,
    onSeek: (clipMs: Long) -> Unit,
    onDone: () -> Unit,
    /** Кадр клипа для живых превью на плитках (null — условная картинка). */
    frame: ImageBitmap? = null,
    /** Скорость клипа для «Плавного замедления»: подпись («0.5×», null — обычная) и смена скорости. */
    speedLabel: String? = null,
    onSlowTo: (Float?) -> Unit = {},
    /** Биты музыки во времени клипа (выходное, от начала клипа) — для «На бит» и «Ключи на биты». */
    beatsMs: List<Long> = emptyList(),
    /** Пресет на клип (эффекты, ключи, тряска, скорость) — применяет редактор; null — без пресетов. */
    onApplyPreset: ((EffectPreset) -> Unit)? = null,
    /** Свой пресет из текущего клипа с этим именем. */
    makePreset: ((String) -> EffectPreset)? = null,
) {
    // id эффекта в режиме правки; null — список.
    var editId by remember { mutableStateOf<Long?>(null) }
    val editing = effects.firstOrNull { it.id == editId }
    val ctx = LocalContext.current
    var userPresets by remember { mutableStateOf(EffectPresets.loadUser(ctx)) }

    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Кнопка сверху: графики ниже могут перехватывать свайпы.
        VcPanelHeader(if (editing == null) "Эффекты (${effects.size})" else "Эффекты", onDone)

        if (editing == null) {
            EfList(
                effects = effects, shakeName = shakeName, onOpenShake = onOpenShake, frame = frame,
                onToggle = { e -> onChange(effects.map { if (it.id == e.id) it.copy(enabled = !it.enabled) else it }) },
                onEdit = { editId = it.id },
                onAdd = { type ->
                    // Зум-удар сразу «на бит», если в клипе есть биты: так он работает без ключей.
                    val e = ClipEffect(type = type, beat = if (type.beatByDefault && beatsMs.isNotEmpty()) BeatSync() else null)
                    onChange(effects + e)
                    editId = e.id
                },
                presets = if (onApplyPreset == null) null else {
                    {
                        VcSectionTitle("Пресеты", Modifier.padding(top = 4.dp))
                        FxPresetRow(
                            presets = EffectPresets.BUILT_IN + userPresets,
                            onApply = { onApplyPreset(it) },
                            onSave = {
                                val mp = makePreset ?: return@FxPresetRow
                                val p = mp("Мой пресет ${userPresets.size + 1}")
                                userPresets = userPresets + p
                                EffectPresets.saveUser(ctx, userPresets)
                            },
                            onDelete = { p ->
                                userPresets = userPresets.filter { it.id != p.id }
                                EffectPresets.saveUser(ctx, userPresets)
                            },
                        )
                        VcHint("Касание — применить к клипу. «♪» — срабатывает на биты сам. Свой пресет: долгое нажатие — удалить.")
                    }
                },
            )
        } else {
            EfEdit(
                effect = editing, clipLengthMs = clipLengthMs, playheadMs = playheadMs,
                speedLabel = speedLabel, onSlowTo = onSlowTo, beatsMs = beatsMs,
                onBack = { editId = null },
                onUpdate = { ne -> onChange(effects.map { if (it.id == ne.id) ne else it }) },
                onDelete = { onChange(effects.filter { it.id != editing.id }); editId = null },
                onSeek = onSeek,
            )
        }
    }
}

@Composable
private fun EfList(
    effects: List<ClipEffect>,
    frame: ImageBitmap?,
    shakeName: String?,
    onOpenShake: () -> Unit,
    onToggle: (ClipEffect) -> Unit,
    onEdit: (ClipEffect) -> Unit,
    onAdd: (FxType) -> Unit,
    presets: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
            .clickable { onOpenShake() }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Тряска", color = VC.Fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(shakeName ?: "Нет", color = if (shakeName != null) VC.Lime else VC.Mute, fontSize = 13.sp)
        Text("  ›", color = VC.Mute, fontSize = 16.sp)
    }

    if (effects.isEmpty()) VcHint("Добавьте первый эффект — выберите его в списке ниже")

    effects.forEach { e ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                .clickable { onEdit(e) }.padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                e.type.title, color = if (e.enabled) VC.Fg else VC.Mute, fontSize = 14.sp,
                modifier = Modifier.weight(1f)
            )
            if (e.hasKeys) Text("◆ ", color = VC.Lime, fontSize = 13.sp)
            Switch(
                checked = e.enabled, onCheckedChange = { onToggle(e) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = VC.Ink, checkedTrackColor = VC.Lime,
                    uncheckedThumbColor = VC.Mute, uncheckedTrackColor = VC.Line, uncheckedBorderColor = VC.Line
                )
            )
        }
    }

    presets?.invoke()
    VcSectionTitle("Добавить эффект", Modifier.padding(top = 4.dp))
    FxBrowser(frame, onAdd)
}

@Composable
private fun EfEdit(
    effect: ClipEffect,
    clipLengthMs: Long,
    playheadMs: Long,
    speedLabel: String?,
    onSlowTo: (Float?) -> Unit,
    beatsMs: List<Long>,
    onBack: () -> Unit,
    onUpdate: (ClipEffect) -> Unit,
    onDelete: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    Row(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable { onBack() }.padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) { Text("‹ Эффекты", color = VC.Lime, fontSize = 14.sp, fontWeight = FontWeight.Bold) }

    Column {
        Text(effect.type.title, color = VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        VcHint(effect.type.hint)
    }
    // Что нужно, чтобы эффект было видно: без этого кажется, что он «не работает».
    when (effect.type) {
        FxType.SMOOTH_SLOWMO -> {
            Text("Скорость клипа: ${speedLabel ?: "обычная (1×)"}", color = VC.Fg, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.5f to "0.5×", 0.33f to "0.33×", 0.25f to "0.25×", 0.1f to "0.1×").forEach { (v, l) ->
                    VcChip(l, speedLabel?.replace(',', '.') == l) { onSlowTo(v) }
                }
            }
            VcHint("Кадры дорисовываются, когда клип замедлен, — сразу в готовом видео. В превью клип просто идёт медленнее.")
        }
        FxType.MOTION_BLUR -> VcHint("Смаз видно при воспроизведении и в готовом видео: он смазывает движение — тряску, зум, ключи и то, что движется в кадре. На паузе и на неподвижной картинке смазывать нечего.")
        FxType.ECHO, FxType.POSTERIZE_TIME, FxType.DOUBLE_EXPOSURE, FxType.PERSON_TRAIL -> VcHint("Эффект во времени: видно при воспроизведении и в готовом видео.")
        FxType.SPLIT_SCREEN -> VcHint("Клетки с задержкой берут прошлые кадры — задержку видно при воспроизведении и в готовом видео.")
        FxType.ZOOM_PUNCH -> VcHint("Зум-удар срабатывает на биты музыки (переключатель «На бит» ниже). Без музыки — выключите его и поставьте ключи на «Силу».")
        FxType.SHAKE_3D, FxType.TILT_3D -> VcHint("За краями наклонённого кадра — зеркальные копии, чёрных углов нет. Для движения ставьте ключи на углы.")
        FxType.MOTION_TILE -> VcHint("Плитка всегда срабатывает раньше движения: сначала кадр повторяется вокруг себя, потом его двигают ключи, тряска и переходы — поэтому при отъезде, тряске и повороте не видно чёрных краёв. Зеркальные края — без швов между копиями.")
        else -> Unit
    }

    // Время в клипе прямо в панели: таймлайн под панелью закрыт, а без перемотки второй ключ не поставить.
    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(VC.Card).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Время в клипе", color = VC.Fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text("%.2f с".format(playheadMs / 1000f), color = VC.Lime, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        }
        Slider(
            value = playheadMs.coerceIn(0L, clipLengthMs).toFloat(),
            onValueChange = { onSeek(it.toLong()) },
            valueRange = 0f..clipLengthMs.coerceAtLeast(1L).toFloat(),
            colors = SliderDefaults.colors(thumbColor = VC.Fg, activeTrackColor = VC.Fg, inactiveTrackColor = VC.Line),
            modifier = Modifier.height(36.dp)
        )
        Text(
            "Как анимировать: перемотайте сюда → поменяйте ползунок → нажмите ◆. Повторите в другом месте — эффект плавно перейдёт между ключами.",
            color = VC.Mute, fontSize = 11.sp, lineHeight = 15.sp
        )
    }

    FxBeatCard(effect, beatsMs, clipLengthMs, onUpdate)

    effect.type.specs.forEach { spec ->
        if (spec.choices != null) FxChoiceRow(spec, effect, playheadMs, onUpdate)
        else EfParamRow(spec, effect, clipLengthMs, playheadMs, onUpdate, onSeek)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                .border(1.dp, EfRed.copy(alpha = .5f), RoundedCornerShape(12.dp))
                .clickable { onDelete() },
            contentAlignment = Alignment.Center
        ) { Text("Удалить эффект", color = EfRed, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        Box(
            Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card)
                .clickable {
                    // Ключи убираем, значение фиксируем таким, каким оно сейчас под плейхедом.
                    onUpdate(effect.copy(params = effect.params.mapValues { (_, p) ->
                        if (p.keys.isEmpty()) p else FxParam(Fx.eval(p, playheadMs))
                    }))
                },
            contentAlignment = Alignment.Center
        ) { Text("Сбросить ключи", color = VC.Fg, fontSize = 13.sp) }
    }
}

@Composable
private fun EfParamRow(
    spec: FxSpec,
    effect: ClipEffect,
    clipLengthMs: Long,
    playheadMs: Long,
    onUpdate: (ClipEffect) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val param = effect.params[spec.id] ?: FxParam(spec.default)
    val v = effect.valueAt(spec.id, playheadMs)
    val keyHere = Fx.keyNear(param, playheadMs) >= 0
    val animated = param.keys.isNotEmpty()
    val text = when {
        spec.max - spec.min >= 20f -> v.roundToInt().toString()
        else -> "%.1f".format(v)
    } + spec.unit

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(spec.title, color = VC.Mute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(text, color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.width(6.dp))
            // Ромб-ключ: залит — ключ под плейхедом, контур — ключи есть в другом месте, серый — нет ключей.
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (keyHere) VC.Lime else Color.Transparent)
                    .then(if (animated && !keyHere) Modifier.border(1.5.dp, VC.Lime, RoundedCornerShape(12.dp)) else Modifier)
                    .clickable { onUpdate(Fx.toggleKey(effect, spec.id, playheadMs)) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (keyHere) VcIcons.Rhombus else VcIcons.RhombusOutline, if (keyHere) "Убрать ключ" else "Поставить ключ",
                    tint = when { keyHere -> VC.Ink; animated -> VC.Lime; else -> VC.Mute },
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Slider(
            value = v.coerceIn(spec.min, spec.max),
            onValueChange = { onUpdate(Fx.setValue(effect, spec.id, playheadMs, it)) },
            valueRange = spec.min..spec.max,
            colors = SliderDefaults.colors(thumbColor = VC.Lime, activeTrackColor = VC.Lime, inactiveTrackColor = VC.Line),
            modifier = Modifier.height(44.dp)
        )
        if (animated) {
            EfKeyStrip(param, clipLengthMs, playheadMs, onSeek) { ms -> effect.valueAt(spec.id, ms) to (spec.min to spec.max) }
            EfCurveTools(spec.id, effect, param, playheadMs, onUpdate, onSeek)
        }
    }
}

/**
 * Кривые ключей параметра эффекта — те же, что у ключей движения: ◀ ▶ по ключам,
 * Easy Ease в одно касание и редактор кривой участка под плейхедом.
 */
@Composable
private fun EfCurveTools(
    id: String, effect: ClipEffect, param: FxParam, playheadMs: Long,
    onUpdate: (ClipEffect) -> Unit, onSeek: (Long) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val keys = param.keys
    // Участок под плейхедом: от последнего ключа не позже плейхеда до следующего.
    val seg = keys.indexOfLast { it.timeMs <= playheadMs }.takeIf { it in 0 until keys.size - 1 } ?: -1
    fun setEasing(e: com.vibecut.app.model.Easing) {
        if (seg < 0) return
        val nk = keys.mapIndexed { i, k -> if (i == seg) k.copy(easing = e) else k }
        onUpdate(effect.copy(params = effect.params + (id to param.copy(keys = nk))))
    }
    val prev = keys.map { it.timeMs }.filter { it < playheadMs - 1 }.maxOrNull()
    val next = keys.map { it.timeMs }.filter { it > playheadMs + 1 }.minOrNull()
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        VcChip("◀ ключ", false, enabled = prev != null) { prev?.let(onSeek) }
        VcChip("ключ ▶", false, enabled = next != null) { next?.let(onSeek) }
        VcChip("Кривая", open, enabled = seg >= 0) { open = !open }
        VcChip("Easy Ease", false, enabled = seg >= 0) { setEasing(com.vibecut.app.model.Easing.EASY_EASE) }
        VcChip("Ступенька", false, enabled = seg >= 0) { setEasing(com.vibecut.app.model.Easing.HOLD) }
        VcChip("Линейно", false, enabled = seg >= 0) { setEasing(com.vibecut.app.model.Easing.LINEAR) }
    }
    if (open && seg >= 0) KgEasingEditor(keys[seg].easing) { setEasing(it) }
}

/** Тонкая лента 24dp: ключи параметра по длине клипа и линия плейхеда; тап по ромбу — перемотка. */
@Composable
private fun EfKeyStrip(
    param: FxParam, clipLengthMs: Long, playheadMs: Long, onSeek: (Long) -> Unit,
    /** Значение и диапазон параметра в момент ms — для графика по времени. */
    valueAt: (Long) -> Pair<Float, Pair<Float, Float>>,
) {
    val len = clipLengthMs.coerceAtLeast(1L).toFloat()
    Canvas(
        Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(6.dp)).background(VC.Card)
            .pointerInput(param.keys, clipLengthMs) {
                detectTapGestures { pos ->
                    val pad = 12.dp.toPx()
                    val w = (size.width - 2 * pad).coerceAtLeast(1f)
                    val hit = param.keys.minByOrNull { abs(pad + w * it.timeMs / len - pos.x) }
                    if (hit != null && abs(pad + w * hit.timeMs / len - pos.x) <= 22.dp.toPx()) onSeek(hit.timeMs)
                }
            }
    ) {
        val pad = 12.dp.toPx()
        val w = (size.width - 2 * pad).coerceAtLeast(1f)
        val cy = size.height / 2
        val px = pad + w * (playheadMs / len).coerceIn(0f, 1f)
        drawLine(VC.Line, Offset(pad, cy), Offset(pad + w, cy), strokeWidth = 2.dp.toPx())
        // График значения по времени: видно, как эффект нарастает и спадает между ключами.
        val top = 4.dp.toPx()
        val bottom = size.height - 4.dp.toPx()
        val graph = Path()
        for (i in 0..60) {
            val ms = (len * i / 60f).toLong()
            val (v, range) = valueAt(ms)
            val k = ((v - range.first) / (range.second - range.first).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
            val x = pad + w * i / 60f
            val y = bottom - (bottom - top) * k
            if (i == 0) graph.moveTo(x, y) else graph.lineTo(x, y)
        }
        drawPath(graph, VC.Lime.copy(alpha = 0.6f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
        drawLine(VC.Fg, Offset(px, 0f), Offset(px, size.height), strokeWidth = 1.5.dp.toPx())
        val r = 6.dp.toPx()
        param.keys.forEach { k ->
            val x = pad + w * (k.timeMs / len).coerceIn(0f, 1f)
            val d = Path().apply {
                moveTo(x, cy - r); lineTo(x + r, cy); lineTo(x, cy + r); lineTo(x - r, cy); close()
            }
            drawPath(d, VC.Lime)
        }
    }
}
