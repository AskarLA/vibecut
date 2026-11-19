package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Правка текста в отдельном окне. Почему не прямо в панели: панель прибита к низу экрана, и клавиатура
 * её закрывает целиком — не видно, что печатаешь. Окно система сама ставит над клавиатурой.
 * Каждое изменение сразу уходит в onChange (превью обновляется), «Готово» и «Назад» закрывают окно.
 */
@Composable
fun TextEditDialog(title: String, text: String, maxLen: Int = 120, onChange: (String) -> Unit, onDone: () -> Unit) {
    // Курсор в конце: обычно дописывают или правят последнее слово.
    var value by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(20.dp)).background(VC.Panel).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = value,
                onValueChange = { v ->
                    if (v.text.length <= maxLen) {
                        value = v
                        if (v.text != text) onChange(v.text)
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                maxLines = 4,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = VC.Fg, unfocusedTextColor = VC.Fg,
                    focusedContainerColor = VC.Card, unfocusedContainerColor = VC.Card,
                    focusedBorderColor = VC.Lime, unfocusedBorderColor = VC.Line, cursorColor = VC.Lime,
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VcButton("Готово", Modifier.weight(1f).height(48.dp), onClick = onDone)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
