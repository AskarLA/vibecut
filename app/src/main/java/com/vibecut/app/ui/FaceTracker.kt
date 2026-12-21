package com.vibecut.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.ai.TrackPoint
import com.vibecut.app.ai.Tracking
import com.vibecut.app.model.Clip
import kotlin.math.min

/**
 * «Автокадр»: насколько приблизить человека. Без приближения камере некуда ехать в вертикальном
 * видео — оно и так совпадает с кадром, поэтому «Ближе» и «Крупно» нужны, чтобы трекер был виден.
 */
@Composable
fun ReframePick(onPick: (Float) -> Unit, onDismiss: () -> Unit) {
    BackHandler { onDismiss() }
    Box(
        Modifier.fillMaxSize().background(Color(0xE60E0F0C))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(24.dp).clip(RoundedCornerShape(24.dp)).background(VC.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Автокадр", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 20.sp, textAlign = TextAlign.Center)
            Text(
                "Нейросеть найдёт лицо, и камера будет плавно следовать за ним. Насколько приблизить?",
                color = VC.Mute, fontSize = 13.sp, textAlign = TextAlign.Center,
            )
            PickRow("Как есть", "Только следовать за лицом, без приближения", primary = false) { onPick(1f) }
            PickRow("Ближе", "Средний план — подходит почти всегда", primary = true) { onPick(1.35f) }
            PickRow("Крупно", "Лицо на весь кадр, как в шортсах", primary = false) { onPick(1.8f) }
            Box(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).clickable { onDismiss() },
                contentAlignment = Alignment.Center,
            ) { Text("Отмена", color = VC.Mute, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        }
    }
}

@Composable
private fun PickRow(title: String, hint: String, primary: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp))
            .background(if (primary) VC.Lime else VC.Card)
            .border(1.dp, if (primary) VC.Lime else VC.Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(title, color = if (primary) VC.Ink else VC.Fg, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(hint, color = if (primary) VC.Ink.copy(alpha = 0.7f) else VC.Mute, fontSize = 12.sp)
    }
}

/**
 * Рамка трекера на лице в превью. Рисуется в координатах кадра видео ([fit] — тот же размер, что у плеера),
 * поэтому сама повторяет приближение и сдвиг клипа. Только в превью — в экспорт не попадает.
 */
@Composable
fun FaceBox(clip: Clip?, track: List<TrackPoint>?, srcMs: Long?, fit: Modifier) {
    if (clip == null || track.isNullOrEmpty() || srcMs == null) return
    // Нейросеть не нашла лица ни разу — рамку не показываем.
    if (track.none { it.conf > 0f }) return
    val p = Tracking.faceAt(track, srcMs)
    Canvas(fit) {
        val h = p.size * size.height
        val w = h * 0.8f
        val left = p.cx * size.width - w / 2f
        val top = p.cy * size.height - h / 2f
        val stroke = 2.5.dp.toPx()
        val arm = min(w, h) * 0.28f
        val lime = Color(0xFFB6FF3C)
        // Уголки, как у видоискателя: видно лицо, и рамка не закрывает его.
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            drawLine(lime, Offset(x, y), Offset(x + dx * arm, y), stroke, StrokeCap.Round)
            drawLine(lime, Offset(x, y), Offset(x, y + dy * arm), stroke, StrokeCap.Round)
        }
        corner(left, top, 1f, 1f)
        corner(left + w, top, -1f, 1f)
        corner(left, top + h, 1f, -1f)
        corner(left + w, top + h, -1f, -1f)
        drawCircle(lime.copy(alpha = 0.9f), radius = 3.dp.toPx(), center = Offset(p.cx * size.width, p.cy * size.height))
        drawRect(lime.copy(alpha = 0.10f), Offset(left, top), androidx.compose.ui.geometry.Size(w, h), style = Stroke(1.dp.toPx()))
    }
}
