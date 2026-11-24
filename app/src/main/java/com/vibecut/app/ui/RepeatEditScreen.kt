package com.vibecut.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.ai.EditAnalyzer
import com.vibecut.app.model.RefEvent
import com.vibecut.app.model.RefMotion
import com.vibecut.app.model.RefTemplate
import com.vibecut.app.model.RefTemplates
import com.vibecut.app.util.Diagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val RefStatic = Color(0xFF3A3D44)
private val RefMedium = Color(0xFF6E9B2A)
private val RefHigh = Color(0xFFFF5C8A)
private val RefBeat = Color(0xFF8B6CFF)
private val RefTr = Color(0xFF22C7C7)

/**
 * «Повторить эдит»: выбор чужого ролика, анализ на телефоне (прогресс, отмена), шаблон с превью-таймлайном
 * и сводкой; библиотека сохранённых шаблонов. Заполнение своими клипами — следующая фаза.
 */
@Composable
fun RepeatEditScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var library by remember { mutableStateOf(emptyList<RefTemplate>()) }
    var open by remember { mutableStateOf<RefTemplate?>(null) }
    var stage by remember { mutableStateOf<Pair<String, Float>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { library = withContext(Dispatchers.IO) { RefTemplates.list(ctx) } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Доступ к файлу сохраняем — шаблон понадобится сравнить с оригиналом.
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        error = null
        job = scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "Референс"
                }.substringBeforeLast('.')
                val t = EditAnalyzer.analyze(ctx, uri, name) { s, p -> scope.launch { stage = s to p } }
                withContext(Dispatchers.IO) { RefTemplates.save(ctx, t) }
                library = listOf(t) + library
                open = t
            } catch (e: kotlinx.coroutines.CancellationException) {
                error = "Анализ отменён"
            } catch (e: Throwable) {
                Diagnostics.log("Повторить эдит", "анализ: ${e.message}", e)
                error = "Не получилось разобрать ролик: ${e.message}"
            } finally {
                stage = null
                job = null
            }
        }
    }

    Column(modifier.fillMaxSize().background(VC.Bg).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).clickable { if (open != null) open = null else onBack() }, contentAlignment = Alignment.Center) {
                Text("‹", color = VC.Fg, fontSize = 26.sp)
            }
            Text(if (open != null) open!!.name else "Повторить эдит", color = VC.Fg, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }
        val t = open
        if (t == null) {
            VcHint("Выберите чужой ролик (TikTok, Reels, Shorts). Телефон сам измерит по кадрам склейки, переходы, вспышки, движение камеры, тряску и биты — и соберёт шаблон. Без интернета.")
            val st = stage
            if (st != null) {
                Column(Modifier.clip(RoundedCornerShape(14.dp)).background(VC.Card).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${st.first}… ${(st.second * 100).toInt()}%", color = VC.Fg, fontSize = 14.sp)
                    LinearProgressIndicator(progress = { st.second }, color = VC.Lime, trackColor = VC.Line, modifier = Modifier.fillMaxWidth())
                    VcButton("Отменить", primary = false) { job?.cancel() }
                }
            } else {
                VcButton("Выбрать ролик для разбора", Modifier.fillMaxWidth()) { picker.launch(arrayOf("video/*")) }
            }
            error?.let { Text(it, color = Color(0xFFFF5252), fontSize = 13.sp) }
            if (library.isNotEmpty()) {
                VcSectionTitle("Мои шаблоны", Modifier.padding(top = 8.dp))
                library.forEach { lt ->
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(14.dp)).background(VC.Card)
                            .clickable { open = lt }.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(lt.name, color = VC.Fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        RefTimeline(lt, Modifier.fillMaxWidth().height(28.dp))
                        Text(lt.summary(), color = VC.Mute, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2)
                    }
                }
            }
        } else {
            RefTemplateView(t) {
                RefTemplates.delete(ctx, t.id)
                library = library.filter { it.id != t.id }
                open = null
            }
        }
    }
}

/** Подробно: сводка, таймлайн с легендой и список шотов. */
@Composable
private fun RefTemplateView(t: RefTemplate, onDelete: () -> Unit) {
    Text(t.summary(), color = VC.Fg, fontSize = 15.sp, lineHeight = 20.sp)
    RefTimeline(t, Modifier.fillMaxWidth().height(72.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RefLegend(RefStatic, "статика"); RefLegend(RefMedium, "движение"); RefLegend(RefHigh, "сильное")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RefLegend(RefBeat, "бит"); RefLegend(RefTr, "переход"); RefLegend(Color.White, "вспышка"); RefLegend(VC.Lime, "зум-удар")
    }
    val secs = { f: Int -> "%.2f".format(t.frameMs(f) / 1000f).replace('.', ',') }
    Text(
        "${t.width}×${t.height}, ${"%.1f".format(t.fps).replace('.', ',')} к/с, ${secs(t.slots.lastOrNull()?.endFrame ?: 0)} с · разбор занял ${"%.1f".format(t.analysisMs / 1000f).replace('.', ',')} с",
        color = VC.Mute, fontSize = 12.sp
    )
    VcSectionTitle("Шоты")
    t.slots.forEachIndexed { i, s ->
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(VC.Card).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", color = VC.Lime, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                Text("${secs(s.startFrame)}–${secs(s.endFrame)} с · кадры ${s.startFrame}–${s.endFrame - 1}", color = VC.Fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (s.cutOnBeat) Text("♪", color = RefBeat, fontSize = 14.sp)
            }
            val bits = buildList {
                add(s.motion.title.lowercase())
                if (s.shot.name != "ANY") add("план: ${s.shot.title.lowercase()}")
                if (s.keyframes.isNotEmpty()) add("ключей: ${s.keyframes.size}")
                if (s.shake != null) add("тряска")
                if (s.effects.isNotEmpty()) add(s.effects.joinToString { it.type.title.lowercase() })
                s.transitionOut?.let { add("→ ${it.type.title.lowercase()}" + if (s.transitionApprox) " (приблизительно)" else "") }
            }
            Text(bits.joinToString(" · "), color = VC.Mute, fontSize = 12.sp, lineHeight = 15.sp, modifier = Modifier.padding(start = 28.dp))
        }
    }
    VcHint("Следующий шаг — «Заполнить своими клипами»: шоты подберутся по движению и крупности и подстроятся под вашу музыку.")
    Box(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, Color(0xFFFF5252).copy(alpha = .5f), RoundedCornerShape(12.dp))
            .clickable { onDelete() },
        contentAlignment = Alignment.Center
    ) { Text("Удалить шаблон", color = Color(0xFFFF5252), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun RefLegend(c: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(c))
        Spacer(Modifier.width(4.dp))
        Text(label, color = VC.Mute, fontSize = 11.sp)
    }
}

/** Таймлайн шаблона: слоты цветом движения, линии битов, ромбы переходов, значки вспышек и зум-ударов. */
@Composable
fun RefTimeline(t: RefTemplate, modifier: Modifier = Modifier) {
    val total = (t.slots.lastOrNull()?.endFrame ?: 1).coerceAtLeast(1).toFloat()
    Canvas(modifier.clip(RoundedCornerShape(8.dp)).background(VC.Panel)) {
        val w = size.width
        val h = size.height
        fun x(frame: Int) = w * frame / total
        t.slots.forEach { s ->
            val c = when (s.motion) { RefMotion.STATIC -> RefStatic; RefMotion.MEDIUM -> RefMedium; RefMotion.HIGH -> RefHigh }
            drawRect(c, Offset(x(s.startFrame) + 1f, h * 0.2f), Size((x(s.endFrame) - x(s.startFrame) - 2f).coerceAtLeast(1f), h * 0.6f))
        }
        t.beatsMs.forEach { b ->
            val f = (b * t.fps / 1000f).toInt()
            drawLine(RefBeat.copy(alpha = 0.7f), Offset(x(f), 0f), Offset(x(f), h), 1.dp.toPx())
        }
        val r = (h * 0.12f).coerceAtMost(6.dp.toPx())
        t.slots.forEach { s ->
            if (s.transitionOut != null) {
                val cx = x(s.endFrame)
                val cy = h * 0.5f
                drawPath(Path().apply { moveTo(cx, cy - r * 1.4f); lineTo(cx + r, cy); lineTo(cx, cy + r * 1.4f); lineTo(cx - r, cy); close() }, RefTr)
            }
        }
        t.events.forEach { e ->
            when (e.type) {
                RefEvent.FLASH -> drawCircle(Color.White, r * 0.8f, Offset(x(e.startFrame), h * 0.12f))
                RefEvent.ZOOM_PUNCH -> drawCircle(VC.Lime, r * 0.8f, Offset(x(e.startFrame), h * 0.88f))
                RefEvent.BLACKOUT -> drawCircle(Color.Black, r * 0.8f, Offset(x(e.startFrame), h * 0.12f))
            }
        }
    }
}
