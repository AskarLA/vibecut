package com.vibecut.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.EditTemplate
import com.vibecut.app.model.TEMPLATES
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Вкладка «Шаблоны»: сетка анимированных обложек; по нажатию — карточка с кнопкой «Использовать шаблон». */
@Composable
fun TemplatesScreen(onUse: (EditTemplate) -> Unit, modifier: Modifier = Modifier, onRepeatEdit: () -> Unit = {}) {
    var open by remember { mutableStateOf<EditTemplate?>(null) }
    Box(modifier.fillMaxSize().background(VC.Bg)) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { GridItemSpan(2) }) {
                Column {
                    Text("Шаблоны", color = VC.Fg, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("Готовые стили: выберите, добавьте видео и музыку", color = VC.Mute, fontSize = 13.sp)
                }
            }
            // «Повторить эдит»: шаблон из чужого ролика.
            item(span = { GridItemSpan(2) }) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(VC.Card)
                        .clickable { onRepeatEdit() }.padding(16.dp),
                ) {
                    Text("Повторить эдит", color = VC.Lime, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Разберу чужой ролик по кадрам — склейки, переходы, зумы, тряску, биты — и сделаю из него шаблон", color = VC.Mute, fontSize = 13.sp)
                }
            }
            items(TEMPLATES, key = { it.id }) { t -> TplCard(t) { open = t } }
        }

        open?.let { t ->
            // Затемнение + панель снизу; нажатие мимо панели закрывает.
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable { open = null },
                contentAlignment = Alignment.BottomCenter,
            ) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .background(VC.Panel).clickable(enabled = false) {}
                        .navigationBarsPadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TplCover(t, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)))
                    Text(t.title, color = VC.Fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(t.description, color = VC.Mute, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TplChip(t.pace.title)
                        if (t.transitions.isNotEmpty()) TplChip("Переходы: ${t.transitions.map { it.title }.distinct().size}")
                        if (t.effects.isNotEmpty()) TplChip(t.effects.joinToString(", ") { it.type.title })
                        if (t.shakePreset != null) TplChip("Тряска")
                    }
                    if (t.lookName != null) Text("Цветокор: ${t.lookName}", color = VC.Mute, fontSize = 12.sp)
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).background(VC.Lime)
                            .clickable { open = null; onUse(t) },
                        contentAlignment = Alignment.Center,
                    ) { Text("Использовать шаблон", color = VC.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { open = null },
                        contentAlignment = Alignment.Center,
                    ) { Text("Закрыть", color = VC.Mute, fontSize = 14.sp) }
                }
            }
        }
    }
}

@Composable
private fun TplCard(t: EditTemplate, onClick: () -> Unit) {
    Column(Modifier.clickable { onClick() }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TplCover(t, Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(16.dp)))
        Text(t.title, color = VC.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(t.description, color = VC.Mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row { TplChip(t.pace.title) }
    }
}

@Composable
private fun TplChip(text: String) {
    Text(
        text, color = VC.Fg, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(VC.Card).padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

/** Обложка: градиент цвета шаблона + зацикленная мини-анимация, намекающая на стиль. */
@Composable
private fun TplCover(t: EditTemplate, modifier: Modifier) {
    // Период зависит от темпа: быстрые стили «дёргаются» чаще.
    val period = when (t.pace.beatsPerCut) { 1 -> 900; 2 -> 1500; else -> 3200 }
    val phase by rememberInfiniteTransition(label = "cover").animateFloat(
        0f, 1f, infiniteRepeatable(tween(period, easing = LinearEasing), RepeatMode.Restart), label = "p",
    )
    val accent = Color(t.accent)
    Canvas(modifier) {
        drawRect(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.35f).compositeOver(Color.Black))))
        when (t.id) {
            "phonk" -> glitchBars(phase)
            "cinema" -> cinema(phase)
            "sport" -> speedLines(phase)
            "amv" -> flashes(phase)
            "vlog" -> softBlobs(phase)
            "vhs" -> vhs(phase)
            "night" -> neon(phase)
            "bass" -> pulse(phase)
            else -> hardCuts(phase)
        }
    }
}

private fun Color.compositeOver(bg: Color): Color {
    val a = alpha
    return Color(red * a + bg.red * (1 - a), green * a + bg.green * (1 - a), blue * a + bg.blue * (1 - a), 1f)
}

// Рваные горизонтальные полосы, прыгающие по кадру.
private fun DrawScope.glitchBars(p: Float) {
    val step = (p * 6).toInt()
    for (i in 0 until 5) {
        val seed = (step * 7 + i * 13) % 11
        val y = size.height * ((seed * 37 % 100) / 100f)
        val h = size.height * (0.03f + (seed % 3) * 0.02f)
        val dx = size.width * ((seed % 5) - 2) * 0.05f
        drawRect(Color.White.copy(alpha = 0.28f), Offset(dx, y), Size(size.width * 0.8f, h))
        drawRect(Color(0xFF00E5FF).copy(alpha = 0.3f), Offset(-dx, y + h), Size(size.width * 0.5f, h * 0.6f))
    }
}

// Медленное затухание и чёрные полосы letterbox.
private fun DrawScope.cinema(p: Float) {
    val a = 0.5f - 0.5f * kotlin.math.cos(p * 2 * PI.toFloat())
    drawRect(Color.Black.copy(alpha = 0.55f * a))
    val bar = size.height * 0.12f
    drawRect(Color.Black, Offset.Zero, Size(size.width, bar))
    drawRect(Color.Black, Offset(0f, size.height - bar), Size(size.width, bar))
}

// Линии скорости, летящие вбок.
private fun DrawScope.speedLines(p: Float) {
    for (i in 0 until 7) {
        val y = size.height * (0.1f + i * 0.13f)
        val x = ((p * 1.6f + i * 0.23f) % 1.3f - 0.3f) * size.width
        drawRect(Color.White.copy(alpha = 0.35f), Offset(x, y), Size(size.width * 0.35f, 3.dp.toPx()))
    }
}

// Белые вспышки на бит и мягкое свечение.
private fun DrawScope.flashes(p: Float) {
    val f = (1f - p * 2.5f).coerceAtLeast(0f)
    drawCircle(
        Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent), center = center, radius = size.minDimension * 0.7f),
        radius = size.minDimension * 0.7f, center = center,
    )
    drawRect(Color.White.copy(alpha = 0.7f * f * f))
}

// Мягко плывущие светлые пятна.
private fun DrawScope.softBlobs(p: Float) {
    for (i in 0 until 3) {
        val a = (p + i / 3f) * 2 * PI.toFloat()
        val c = Offset(size.width * (0.5f + 0.3f * sin(a)), size.height * (0.3f + 0.2f * i))
        drawCircle(Color.White.copy(alpha = 0.18f), size.minDimension * 0.22f, c)
    }
}

// Строки развёртки, дрожание и цветной сдвиг.
private fun DrawScope.vhs(p: Float) {
    var y = 0f
    while (y < size.height) { drawRect(Color.Black.copy(alpha = 0.18f), Offset(0f, y), Size(size.width, 2f)); y += 8f }
    val ty = size.height * ((p * 1.3f) % 1f)
    drawRect(Color.White.copy(alpha = 0.22f), Offset(size.width * 0.03f * sin(p * 40f), ty), Size(size.width, size.height * 0.05f))
    drawRect(Color.Red.copy(alpha = 0.12f), Offset(-3.dp.toPx(), 0f), Size(size.width, size.height))
    drawRect(Color.Cyan.copy(alpha = 0.10f), Offset(3.dp.toPx(), 0f), Size(size.width, size.height))
}

// Мерцающие неоновые огни.
private fun DrawScope.neon(p: Float) {
    for (i in 0 until 6) {
        val a = 0.5f + 0.5f * sin((p + i * 0.17f) * 2 * PI.toFloat())
        val c = Offset(size.width * (0.12f + i * 0.15f), size.height * (0.55f + 0.25f * ((i * 5) % 3) / 2f))
        drawCircle(
            Brush.radialGradient(listOf(Color(0xFF7DF9FF).copy(alpha = 0.8f * a), Color.Transparent), center = c, radius = size.width * 0.18f),
            radius = size.width * 0.18f, center = c,
        )
    }
}

// Кольцо, расходящееся от центра на каждый бит.
private fun DrawScope.pulse(p: Float) {
    val r = size.minDimension * (0.1f + 0.7f * p)
    drawCircle(Color.White.copy(alpha = 0.6f * (1f - p)), r, center, style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx()))
}

// Резкая смена половин кадра без переходов.
private fun DrawScope.hardCuts(p: Float) {
    val on = (p * 4).toInt() % 2 == 0
    val x = if (on) 0f else size.width / 2
    drawRect(Color.White.copy(alpha = 0.15f), Offset(x, 0f), Size(size.width / 2, size.height))
    if (abs(p - 0.5f) < 0.02f) drawRect(Color.White.copy(alpha = 0.1f))
}
