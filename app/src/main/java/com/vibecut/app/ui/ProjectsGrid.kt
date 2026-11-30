package com.vibecut.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.ProjectSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val PgDanger = Color(0xFFFF5C5C)

/** Сетка «Мои проекты»: по два в ряд без Lazy, чтобы жить внутри прокручиваемого Column. */
@Composable
fun ProjectsGrid(
    projects: List<ProjectSummary>,
    onOpen: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
    onNew: (() -> Unit)? = null,
) {
    if (projects.isEmpty()) {
        Box(
            modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(VC.Panel).padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Пока пусто", color = VC.Fg, fontWeight = FontWeight.SemiBold)
                Text("Создайте первый проект — он появится здесь", color = VC.Mute, fontSize = 13.sp)
                if (onNew != null) VcButton("Новый проект", Modifier.padding(top = 8.dp), onClick = onNew)
            }
        }
        return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        VcHint("Удерживайте проект, чтобы переименовать, дублировать или удалить")
        projects.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { p ->
                    PgCard(p, Modifier.weight(1f), onOpen, onRename, onDuplicate, onDelete)
                }
                // Пустая ячейка, чтобы одинокая карточка не растягивалась на всю ширину.
                if (row.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PgCard(
    p: ProjectSummary,
    modifier: Modifier,
    onOpen: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    val haptic = LocalHapticFeedback.current

    Column(
        modifier.clip(shape).background(VC.Panel).border(1.dp, VC.Line, shape).combinedClickable(onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); menu = true }) { onOpen(p.id) }
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 5f)) {
            val thumb by produceState<ImageBitmap?>(null, p.thumbPath) {
                val path = p.thumbPath
                value = if (path == null) null else withContext(Dispatchers.IO) {
                    runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
                }
            }
            val bmp = thumb
            if (bmp != null) {
                Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Box(Modifier.fillMaxSize().background(VC.Card), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Movie, null, tint = VC.Mute, modifier = Modifier.size(32.dp))
                }
            }
            Text(
                pgDuration(p.durationMs),
                color = VC.OnDark, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                    .clip(RoundedCornerShape(7.dp)).background(Color.Black.copy(alpha = .6f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
            Box(Modifier.align(Alignment.TopEnd).padding(2.dp)) {
                Box(
                    Modifier.size(44.dp).clickable { menu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = .45f)),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Rounded.MoreHoriz, "Меню проекта", tint = VC.OnDark, modifier = Modifier.size(20.dp)) }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = VC.Card) {
                    DropdownMenuItem(
                        text = { Text("Переименовать", color = VC.Fg) },
                        onClick = { menu = false; renaming = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Дублировать", color = VC.Fg) },
                        onClick = { menu = false; onDuplicate(p.id) }
                    )
                    DropdownMenuItem(
                        text = { Text("Удалить", color = PgDanger) },
                        onClick = { menu = false; deleting = true }
                    )
                }
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.name, color = VC.Fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(pgDate(p.updatedAt), color = VC.Mute, fontSize = 12.sp, maxLines = 1)
            Text(pgClips(p.clipCount), color = VC.Mute, fontSize = 12.sp, maxLines = 1)
        }
    }

    if (renaming) {
        var text by remember { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            containerColor = VC.Panel,
            title = { Text("Переименовать", color = VC.Fg) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 40) text = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = VC.Fg, unfocusedTextColor = VC.Fg,
                        focusedBorderColor = VC.Lime, unfocusedBorderColor = VC.Line,
                        cursorColor = VC.Lime,
                    ),
                )
            },
            dismissButton = { TextButton({ renaming = false }) { Text("Отмена", color = VC.Mute) } },
            confirmButton = {
                TextButton(
                    onClick = { renaming = false; onRename(p.id, text.trim()) },
                    enabled = text.isNotBlank()
                ) { Text("Сохранить", color = if (text.isNotBlank()) VC.LimeFg else VC.Mute, fontWeight = FontWeight.Bold) }
            },
        )
    }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            containerColor = VC.Panel,
            title = { Text("Удалить проект?", color = VC.Fg) },
            text = { Text("“${p.name}” будет удалён с телефона. Это нельзя отменить.", color = VC.Fg) },
            dismissButton = { TextButton({ deleting = false }) { Text("Отмена", color = VC.Mute) } },
            confirmButton = {
                TextButton({ deleting = false; onDelete(p.id) }) {
                    Text("Удалить", color = PgDanger, fontWeight = FontWeight.Bold)
                }
            },
        )
    }
}

/** Длительность в формате m:ss. */
private fun pgDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** Русское склонение: 1 клип, 2–4 клипа, 5+ клипов, 11–14 клипов. */
private fun pgClips(n: Int): String {
    val m100 = n % 100
    val m10 = n % 10
    val word = when {
        m100 in 11..14 -> "клипов"
        m10 == 1 -> "клип"
        m10 in 2..4 -> "клипа"
        else -> "клипов"
    }
    return "$n $word"
}

private fun pgDate(t: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - t
    if (diff < 60_000) return "Только что"
    if (diff < 3_600_000) return "${diff / 60_000} мин назад"
    if (diff < 86_400_000L * 7 && diff >= 86_400_000L * 2) return "${diff / 86_400_000L} дн назад"
    val ru = if (I18n.lang == I18n.Lang.EN) Locale.ENGLISH else Locale.forLanguageTag("ru")
    val d = Date(t)
    val today = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val time = SimpleDateFormat("HH:mm", ru).format(d)
    return when {
        t >= today -> "Сегодня, $time"
        t >= today - 86_400_000L -> "Вчера, $time"
        else -> SimpleDateFormat("d MMM", ru).format(d)
    }
}
