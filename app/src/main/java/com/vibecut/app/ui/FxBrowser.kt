package com.vibecut.app.ui

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.BeatSync
import com.vibecut.app.model.ClipEffect
import com.vibecut.app.model.EffectPreset
import com.vibecut.app.model.Fx
import com.vibecut.app.model.FxCategory
import com.vibecut.app.model.FxSpec
import com.vibecut.app.model.FxType
import kotlin.math.roundToInt

/** Избранные эффекты — в SharedPreferences, по имени типа. */
object FxFavorites {
    private const val PREFS = "fx_favs"
    fun load(c: Context): Set<String> = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("set", emptySet())!!.toSet()
    fun save(c: Context, s: Set<String>) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet("set", s).apply()
}

/** Подходит ли эффект под поиск: по названию, подсказке и группе, без учёта регистра. */
fun fxMatches(t: FxType, query: String): Boolean {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return true
    return q.split(' ').filter { it.isNotBlank() }.all { w ->
        t.title.lowercase().contains(w) || t.hint.lowercase().contains(w) || t.category.title.lowercase().contains(w)
    }
}

/**
 * Браузер эффектов: поиск по-русски, группы, избранное (☆ на плитке) и живые плитки на кадре клипа.
 */
@Composable
fun FxBrowser(frame: ImageBitmap?, onAdd: (FxType) -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf<FxCategory?>(null) }
    var favOnly by remember { mutableStateOf(false) }
    var favs by remember { mutableStateOf(FxFavorites.load(ctx)) }

    Box(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
            .border(1.dp, VC.Line, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (query.isEmpty()) Text("Поиск: свечение, тряска, глитч…", color = VC.Mute, fontSize = 13.sp)
        BasicTextField(
            query, { query = it }, singleLine = true,
            textStyle = TextStyle(color = VC.Fg, fontSize = 14.sp), cursorBrush = SolidColor(VC.Lime),
            modifier = Modifier.fillMaxWidth()
        )
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        VcChip("Все", cat == null && !favOnly) { cat = null; favOnly = false }
        VcChip("★ Избранное", favOnly) { favOnly = !favOnly; cat = null }
        FxCategory.entries.forEach { c -> VcChip(c.title, cat == c) { cat = c; favOnly = false } }
    }
    val list = FxType.entries.filter { (cat == null || it.category == cat) && (!favOnly || it.name in favs) && fxMatches(it, query) }
    if (list.isEmpty()) VcHint(if (favOnly) "В избранном пусто — нажмите ☆ на плитке эффекта" else "Ничего не нашлось — попробуйте другое слово")

    // Одни часы на все плитки: каждая показывает, что делает эффект, на кадре этого клипа.
    val clock = rememberInfiniteTransition(label = "fxClock").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Restart), label = "fxClockValue",
    )
    list.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { t ->
                Box(Modifier.weight(1f)) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                            .clickable { onAdd(t) }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        FxPreviewCanvas(t, frame, clock, Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(8.dp)))
                        Text(t.title, color = VC.Fg, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(t.hint, color = VC.Mute, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 2)
                    }
                    val fav = t.name in favs
                    Box(
                        Modifier.align(Alignment.TopEnd).size(44.dp).clickable {
                            favs = if (fav) favs - t.name else favs + t.name
                            FxFavorites.save(ctx, favs)
                        },
                        contentAlignment = Alignment.Center
                    ) { Text(if (fav) "★" else "☆", color = if (fav) VC.Lime else VC.Fg, fontSize = 20.sp) }
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/**
 * Пресеты: встроенные и свои (долгое нажатие на свой — удалить). Касание применяет пресет к клипу.
 * «♪» — пресет сам срабатывает на биты музыки.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FxPresetRow(
    presets: List<EffectPreset>,
    onApply: (EffectPreset) -> Unit,
    onSave: () -> Unit,
    onDelete: (EffectPreset) -> Unit,
) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.width(132.dp).heightIn(min = 76.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                .border(1.dp, VC.Lime.copy(alpha = .6f), RoundedCornerShape(12.dp))
                .clickable { onSave() }.padding(10.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text("＋ Сохранить", color = VC.Lime, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("эффекты, ключи и скорость клипа", color = VC.Mute, fontSize = 11.sp, lineHeight = 13.sp)
        }
        presets.forEach { p ->
            Column(
                Modifier.width(150.dp).heightIn(min = 76.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                    .combinedClickable(onClick = { onApply(p) }, onLongClick = { if (!p.builtIn) onDelete(p) })
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, color = VC.Fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, lineHeight = 15.sp, modifier = Modifier.weight(1f))
                    if (p.onBeats) Text(" ♪", color = VC.Aud, fontSize = 13.sp)
                }
                Text(p.hint, color = VC.Mute, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 2)
            }
        }
    }
}

/**
 * «На бит»: главный параметр пульсирует по битам музыки. Нарастание и спад — в кадрах (30 к/с).
 * «Ключи на биты» превращает пульсацию в обычные ключи для правки в графике.
 */
@Composable
fun FxBeatCard(effect: ClipEffect, beatsInClip: List<Long>, clipLengthMs: Long, onUpdate: (ClipEffect) -> Unit) {
    val id = effect.type.intensityId ?: return
    val title = effect.type.specs.firstOrNull { it.id == id }?.title ?: id
    val b = effect.beat
    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(VC.Card).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("На бит ♪", color = VC.Fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("«$title» вспыхивает на каждом бите музыки", color = VC.Mute, fontSize = 11.sp, lineHeight = 13.sp)
            }
            Switch(
                checked = b != null,
                onCheckedChange = { on -> onUpdate(effect.copy(beat = if (on) BeatSync() else null)) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = VC.Ink, checkedTrackColor = VC.Aud,
                    uncheckedThumbColor = VC.Mute, uncheckedTrackColor = VC.Line, uncheckedBorderColor = VC.Line
                )
            )
        }
        if (beatsInClip.isEmpty()) {
            VcHint("В этом клипе нет битов: биты берутся из музыки проекта. Добавьте музыку — или ставьте ключи вручную.")
        }
        if (b != null) {
            FxIntSlider("Нарастание", b.attackFrames, 0..10, " кадр.") { onUpdate(effect.copy(beat = b.copy(attackFrames = it))) }
            FxIntSlider("Спад", b.decayFrames, 1..30, " кадр.") { onUpdate(effect.copy(beat = b.copy(decayFrames = it))) }
            FxIntSlider("Между битами", (b.floor * 100).roundToInt(), 0..100, "%") { onUpdate(effect.copy(beat = b.copy(floor = it / 100f))) }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1 to "Каждый бит", 2 to "Каждый 2-й", 4 to "Каждый 4-й").forEach { (n, l) ->
                    VcChip(l, b.every == n) { onUpdate(effect.copy(beat = b.copy(every = n))) }
                }
            }
            VcButton("Ключи на биты", primary = false, enabled = beatsInClip.isNotEmpty()) {
                onUpdate(Fx.keysOnBeats(effect, beatsInClip, clipLengthMs))
            }
            VcHint("«Ключи на биты» расставит обычные ключи на каждый бит — их можно двигать и менять кривые в графике.")
        }
    }
}

@Composable
private fun FxIntSlider(title: String, value: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = VC.Mute, fontSize = 12.sp, modifier = Modifier.width(104.dp))
        Slider(
            value = value.toFloat(), onValueChange = { onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            colors = SliderDefaults.colors(thumbColor = VC.Aud, activeTrackColor = VC.Aud, inactiveTrackColor = VC.Line),
            modifier = Modifier.weight(1f).height(44.dp)
        )
        Text("$value$unit", color = VC.Fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(64.dp))
    }
}

/** Параметр-выбор (направление, ось, вкл/выкл): кнопки вместо ползунка. Правка пишет значение как ползунок. */
@Composable
fun FxChoiceRow(spec: FxSpec, effect: ClipEffect, playheadMs: Long, onUpdate: (ClipEffect) -> Unit) {
    val choices = spec.choices ?: return
    val v = effect.valueAt(spec.id, playheadMs).roundToInt()
    Column {
        Text(spec.title, color = VC.Mute, fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEachIndexed { i, label ->
                val value = spec.min.roundToInt() + i
                VcChip(label, v == value) { onUpdate(Fx.setValue(effect, spec.id, playheadMs, value.toFloat())) }
            }
        }
    }
}
