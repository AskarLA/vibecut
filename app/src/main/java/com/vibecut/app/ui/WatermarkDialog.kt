package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Выбор перед экспортом: PRO, реклама на один раз или экспорт с водяным знаком. */
@Composable
fun WatermarkDialog(
    adReady: Boolean,
    onPro: () -> Unit,
    onWatchAd: () -> Unit,
    onKeepWatermark: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier.fillMaxSize().background(Color(0xE60E0F0C))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(24.dp).clip(RoundedCornerShape(24.dp)).background(VC.Panel)
                // Клики по карточке не должны доходить до скрима
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Убрать водяной знак?", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(
                "В бесплатной версии в углу видео стоит «VibeCut».",
                color = VC.Mute, fontSize = 13.sp, textAlign = TextAlign.Center
            )
            OptionRow(
                icon = Icons.Rounded.WorkspacePremium,
                title = "VibeCut PRO",
                subtitle = "Без водяного знака навсегда",
                accent = true,
                enabled = true,
                onClick = onPro
            )
            OptionRow(
                icon = Icons.Rounded.PlayCircle,
                title = "Посмотреть рекламу",
                subtitle = if (adReady) "Бесплатно, для этого видео" else "Реклама загружается…",
                accent = false,
                enabled = adReady,
                onClick = onWatchAd
            )
            Box(
                Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(16.dp))
                    .clickable { onKeepWatermark() },
                contentAlignment = Alignment.Center
            ) {
                Text("Экспортировать с водяным знаком", color = VC.Mute, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun OptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val bg = if (accent) VC.Lime else VC.Card
    val fg = if (accent) VC.Ink else VC.Fg
    val sub = if (accent) VC.Ink.copy(alpha = .7f) else VC.Mute
    val alpha = if (enabled) 1f else .45f
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(shape).background(bg.copy(alpha = alpha))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = (if (accent) VC.Ink else VC.Lime).copy(alpha = alpha), modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, color = fg.copy(alpha = alpha), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(subtitle, color = sub.copy(alpha = alpha), fontSize = 12.sp)
        }
    }
}
