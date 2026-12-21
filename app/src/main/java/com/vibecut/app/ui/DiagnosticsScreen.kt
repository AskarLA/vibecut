package com.vibecut.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.Clip
import com.vibecut.app.util.Diagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private typealias DiagRows = List<Pair<String, String>>

private val DiagRed = Color(0xFFFF5A5A)

/** Экран диагностики: одним скриншотом (или кнопкой «Скопировать всё») показывает, что не так на этом телефоне. */
@Composable
fun DiagnosticsScreen(firstClipUri: Uri?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var device by remember { mutableStateOf<DiagRows?>(null) }
    var video by remember { mutableStateOf<DiagRows?>(null) }
    var tests by remember { mutableStateOf<DiagRows>(emptyList()) }
    var progress by remember { mutableStateOf<String?>(null) }
    var errors by remember { mutableStateOf(Diagnostics.entries) }
    var crash by remember { mutableStateOf(com.vibecut.app.util.CrashLog.report(context)) }
    var copied by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    LaunchedEffect(Unit) { device = Diagnostics.device(context) }
    LaunchedEffect(firstClipUri) {
        video = firstClipUri?.let { Diagnostics.video(context, it) }
    }

    val isHdr = video?.any { it.first == "isHdr" && it.second == "true" } == true

    Column(
        Modifier
            .fillMaxSize()
            .background(VC.Bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                    .clickable(onClick = onBack).padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text("Назад", color = VC.Fg, fontSize = 14.sp) }
            Spacer(Modifier.width(12.dp))
            Text("Диагностика", color = VC.Fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        DiagGroup("Телефон") { DiagRowsView(device, "Читаю сведения…") }

        DiagGroup("Видео проекта", badge = if (isHdr) "HDR" else null) {
            if (firstClipUri == null) DiagLine("Видео", "в проекте нет клипов") else DiagRowsView(video, "Читаю формат…")
        }

        DiagGroup("Проверка эффектов") {
            val running = progress != null
            if (firstClipUri == null) {
                DiagLine("Видео", "нужен хотя бы один клип")
            } else {
                DiagButton(if (running) "Идёт проверка…" else "Запустить проверку", enabled = !running) {
                    scope.launch {
                        tests = emptyList()
                        progress = "Читаю клип…"
                        val c = withContext(Dispatchers.IO) { Clip.load(context, firstClipUri) }
                        if (c == null) {
                            tests = listOf("Клип" to "ОШИБКА: не удалось прочитать файл")
                        } else {
                            tests = Diagnostics.selfTest(context, c) { progress = it }
                        }
                        progress = null
                        errors = Diagnostics.entries
                    }
                }
                progress?.let { Text(it, color = VC.LimeFg, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
            }
            tests.forEach { (k, v) -> DiagLine(k, v, status = true) }
        }

        DiagGroup("Последний вылет", badge = if (crash.isNotEmpty()) "есть" else null) {
            if (crash.isEmpty()) Text("Вылетов не было", color = VC.Mute, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            else {
                Text(crash.take(3_000), color = DiagRed, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                DiagButton("Очистить") { com.vibecut.app.util.CrashLog.clear(context); crash = com.vibecut.app.util.CrashLog.report(context) }
            }
        }

        DiagGroup("Последние ошибки") {
            if (errors.isEmpty()) Text("Ошибок нет — всё в порядке", color = VC.Mute, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            errors.asReversed().forEach { Text(it, color = DiagRed, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
            DiagButton("Обновить") { errors = Diagnostics.entries }
        }

        DiagButton(if (copied) "Скопировано" else "Скопировать всё", primary = true) {
            val text = buildReport(device, video, tests, Diagnostics.entries, crash)
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("VibeCut diagnostics", text))
            copied = true
        }
        Spacer(Modifier.padding(8.dp))
    }
}

private fun buildReport(device: DiagRows?, video: DiagRows?, tests: DiagRows, errors: List<String>, crash: String = ""): String = buildString {
    fun section(title: String, rows: DiagRows?) {
        appendLine("== $title ==")
        rows?.forEach { (k, v) -> appendLine("$k: $v") } ?: appendLine("(нет данных)")
        appendLine()
    }
    section("Телефон", device)
    section("Видео проекта", video)
    section("Проверка эффектов", tests.ifEmpty { null })
    appendLine("== Последний вылет ==")
    appendLine(crash.ifEmpty { "(не было)" })
    appendLine()
    appendLine("== Последние ошибки ==")
    if (errors.isEmpty()) appendLine("(пусто)") else errors.forEach { appendLine(it) }
}

@Composable
private fun DiagGroup(title: String, badge: String? = null, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(VC.Panel).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = VC.Fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (badge != null) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.clip(RoundedCornerShape(6.dp)).background(DiagRed).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text(badge, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        content()
    }
}

@Composable
private fun DiagRowsView(rows: DiagRows?, loading: String) {
    if (rows == null) Text(loading, color = VC.Mute, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    else rows.forEach { (k, v) -> DiagLine(k, v) }
}

/** Строка «ключ — значение». status: значение «OK…» красим лаймом, «ОШИБКА…» — красным. */
@Composable
private fun DiagLine(key: String, value: String, status: Boolean = false) {
    val color = when {
        status && value.startsWith("OK") -> VC.Lime
        value.startsWith("ОШИБКА") || value == "НЕТ" -> DiagRed
        else -> VC.Fg
    }
    Column {
        Text(key, color = VC.Mute, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        Text(value, color = color, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun DiagButton(text: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary) VC.Lime else VC.Card)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (primary) VC.Ink else if (enabled) VC.LimeFg else VC.Mute,
            fontSize = 14.sp, fontWeight = FontWeight.Bold,
        )
    }
}
