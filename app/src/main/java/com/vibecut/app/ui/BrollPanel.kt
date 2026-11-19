package com.vibecut.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.ai.Broll
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * «Вставки»: поиск бесплатных вертикальных видео Pexels и вставка выбранного слоем над видео (звук слоя
 * выключен — голос продолжает идти). [phrase] — фраза под плейхедом: из неё подсказываются слова для поиска.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrollPanel(phrase: String?, onInsert: (File, Broll.Video) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hints = remember(phrase) { phrase?.let { Broll.keywords(it) }.orEmpty() }
    var query by remember { mutableStateOf(hints.firstOrNull().orEmpty()) }
    var editQuery by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Broll.Video>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val thumbs = remember { mutableStateMapOf<Long, Bitmap>() }
    var downloading by remember { mutableStateOf<Long?>(null) }
    var dlProgress by remember { mutableStateOf(0f) }
    var dlJob by remember { mutableStateOf<Job?>(null) }

    fun search() {
        if (query.isBlank()) return
        error = null; loading = true; results = emptyList()
        scope.launch {
            try {
                results = Broll.search(query)
                if (results.isEmpty()) error = "Ничего не нашлось — попробуйте другое слово"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Нет интернета?"
            } finally {
                loading = false
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().background(VC.Panel).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VcPanelHeader("Вставки", onDone)
        if (!Broll.hasKey) {
            VcHint(
                "Нужен бесплатный ключ Pixabay: зарегистрируйтесь на pixabay.com, откройте pixabay.com/api/docs — " +
                    "ключ будет в разделе «Parameters». Добавьте строку PIXABAY_KEY=ваш_ключ в файл local.properties " +
                    "проекта и пересоберите приложение."
            )
            return@Column
        }
        VcHint("Видео поверх речи, как в шортсах: нашли подходящее — нажмите, и оно встанет слоем под плейхедом.")

        // Поле запроса — в окне над клавиатурой, как и другие тексты.
        Box(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                .border(1.dp, VC.Line, RoundedCornerShape(12.dp)).clickable { editQuery = true }.padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(query.ifBlank { "Что показать: телефон, деньги, город…" }, color = if (query.isBlank()) VC.Mute else VC.Fg, fontSize = 15.sp)
        }
        if (editQuery) TextEditDialog("Что найти", query, maxLen = 60, onChange = { query = it }, onDone = { editQuery = false; search() })
        if (hints.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                hints.forEach { h -> VcChip(h, h == query) { query = h; search() } }
            }
        }
        VcButton(if (loading) "Ищу…" else "Найти", Modifier.fillMaxWidth().height(48.dp), enabled = !loading && query.isNotBlank()) { search() }
        error?.let { Text(it, color = Color(0xFFFF5C5C), fontSize = 13.sp) }

        results.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { v ->
                    LaunchedEffect(v.id) { if (thumbs[v.id] == null) Broll.thumb(v.thumbUrl)?.let { thumbs[v.id] = it } }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(VC.Card)
                            .clickable(enabled = downloading == null) {
                                downloading = v.id; dlProgress = 0f
                                dlJob = scope.launch {
                                    try {
                                        val f = Broll.download(context, v) { dlProgress = it }
                                        onInsert(f, v)
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = "Не скачалось: ${e.message ?: "нет интернета?"}"
                                    } finally {
                                        downloading = null
                                    }
                                }
                            }.padding(6.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(8.dp)).background(VC.Bg), contentAlignment = Alignment.Center) {
                            thumbs[v.id]?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            if (downloading == v.id) {
                                Box(Modifier.fillMaxSize().background(Color(0x990E0F0C)), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(progress = { dlProgress }, color = VC.Lime, trackColor = VC.Line)
                                }
                            }
                            Text(
                                "${v.durationSec} с", color = VC.Fg, fontSize = 11.sp,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(6.dp))
                                    .background(Color(0x990E0F0C)).padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Text(v.author.ifBlank { Broll.sourceName }, color = VC.Mute, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (downloading != null) VcButton("Отменить скачивание", Modifier.fillMaxWidth(), primary = false) { dlJob?.cancel(); downloading = null }
        // Условие API стоков: показывать, откуда видео.
        Text("Видео предоставлены ${Broll.sourceName} · бесплатно, можно в коммерческих роликах", color = VC.Mute, fontSize = 11.sp)
    }
}
