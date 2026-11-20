package com.vibecut.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vibecut.app.model.FrameFormat
import com.vibecut.app.model.FrameFormats

/** Панель выбора формата кадра в редакторе. */
@Composable
fun FormatPanel(current: FrameFormat, onChange: (FrameFormat) -> Unit, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        VcPanelHeader("Формат кадра", onDone)
        FormatPicker(current, onChange)
        VcHint("Клипы вписываются в кадр целиком. Чтобы заполнить кадр без полей — растяните клип пальцами на превью")
    }
}

/** Плитки пресетов + «Свой размер» + подпись текущего размера. Общий для панели и «Нового проекта». */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FormatPicker(current: FrameFormat, onChange: (FrameFormat) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    val isPreset = FrameFormats.PRESETS.any { it.second == current }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FrameFormats.PRESETS.forEachIndexed { i, (label, f) ->
            FormatTile(label, FrameFormats.PURPOSES[i], f.aspect, f == current) { onChange(f) }
        }
        FormatTile("Свой", "размер", current.aspect, !isPreset) { custom = true }
    }
    VcHint("${current.width}×${current.height} · ${FrameFormats.label(current)}")
    if (custom) {
        CustomSizeDialog(current, onApply = { onChange(it); custom = false }, onCancel = { custom = false })
    }
}

/** Плитка формата: рамка нужной пропорции, подпись и назначение. Зона нажатия ≥ 44dp. */
@Composable
internal fun FormatTile(label: String, purpose: String, aspect: Float, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.width(100.dp).heightIn(min = 44.dp).clip(shape).background(VC.Card)
            .border(1.dp, if (selected) VC.Lime else VC.Line, shape)
            .clickable(role = Role.Button, onClickLabel = label) { onClick() }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Область 44dp: внутри прямоугольник нужной пропорции, вписанный по большей стороне.
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            val a = aspect.coerceIn(0.2f, 5f)
            val m = if (a >= 1f) Modifier.width(44.dp).aspectRatio(a) else Modifier.height(44.dp).aspectRatio(a)
            Box(
                m.clip(RoundedCornerShape(3.dp)).background(if (selected) VC.Lime else VC.Card)
                    .border(BorderStroke(1.5.dp, if (selected) VC.Lime else VC.Mute), RoundedCornerShape(3.dp))
            )
        }
        Text(label, color = if (selected) VC.Lime else VC.Fg, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(purpose, color = VC.Mute, fontSize = 11.sp, lineHeight = 13.sp, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** Окно со своим размером. Окно, а не поле в панели: клавиатура иначе закрыла бы панель (как в TextEditDialog). */
@Composable
private fun CustomSizeDialog(current: FrameFormat, onApply: (FrameFormat) -> Unit, onCancel: () -> Unit) {
    var w by remember { mutableStateOf(current.width.toString()) }
    var h by remember { mutableStateOf(current.height.toString()) }
    val colors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = VC.Fg, unfocusedTextColor = VC.Fg,
        focusedContainerColor = VC.Card, unfocusedContainerColor = VC.Card,
        focusedBorderColor = VC.Lime, unfocusedBorderColor = VC.Line, cursorColor = VC.Lime,
        focusedLabelColor = VC.Lime, unfocusedLabelColor = VC.Mute,
    )
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(20.dp)).background(VC.Panel).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Свой размер", color = VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = w, onValueChange = { v -> if (v.length <= 4 && v.all { it.isDigit() }) w = v },
                    modifier = Modifier.weight(1f),
                    label = { Text("Ширина") }, singleLine = true, colors = colors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = h, onValueChange = { v -> if (v.length <= 4 && v.all { it.isDigit() }) h = v },
                    modifier = Modifier.weight(1f),
                    label = { Text("Высота") }, singleLine = true, colors = colors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            VcHint("От ${FrameFormats.MIN_SIDE} до ${FrameFormats.MAX_SIDE} пикселей, значения округляются до чётных")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VcButton("Отмена", Modifier.weight(1f).height(48.dp), primary = false, onClick = onCancel)
                VcButton("Готово", Modifier.weight(1f).height(48.dp)) {
                    onApply(FrameFormats.sanitize(w.toIntOrNull() ?: current.width, h.toIntOrNull() ?: current.height))
                }
            }
        }
    }
}
