package com.vibecut.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.app.Activity
import androidx.compose.ui.platform.LocalContext
import com.vibecut.app.BuildConfig

@Composable
fun ProfileScreen(projectsCount: Int, onOpenDiagnostics: () -> Unit, onClearCache: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().background(VC.Bg).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Профиль", color = VC.Fg, fontSize = 24.sp, fontWeight = FontWeight.Bold)

        // Шапка: имя, версия, счётчик проектов
        ProfCard {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(VC.Lime), contentAlignment = Alignment.Center) {
                    Text("V", color = VC.Ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                }
                Column(Modifier.padding(start = 14.dp)) {
                    Text("VibeCut", color = VC.Fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Версия ${BuildConfig.VERSION_NAME}", color = VC.Mute, fontSize = 13.sp)
                }
            }
            ProfDivider()
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Проектов", color = VC.Mute, fontSize = 14.sp)
                Text("$projectsCount", color = VC.Fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // Тема и язык: экран пересоздаётся, чтобы новые цвета и тексты применились везде сразу.
        val ctx = LocalContext.current
        ProfTitle("Оформление")
        ProfCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Тема", color = VC.Fg, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    I18n.Theme.entries.forEach { t ->
                        VcChip(t.label, selected = I18n.theme == t) {
                            if (I18n.theme != t) { I18n.setTheme(ctx, t); (ctx as? Activity)?.recreate() }
                        }
                    }
                }
                Text("Язык", color = VC.Fg, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    I18n.Lang.entries.forEach { l ->
                        VcChip(l.label, selected = I18n.lang == l) {
                            if (I18n.lang != l) { I18n.setLang(ctx, l); (ctx as? Activity)?.recreate() }
                        }
                    }
                }
            }
        }

        ProfTitle("Настройки экспорта")
        ProfCard {
            ProfRow("Качество", "1080p · скоро", null, null)
            ProfDivider()
            ProfRow("Частота кадров", "30 к/с · скоро", null, null)
        }

        ProfTitle("Сервис")
        ProfCard {
            ProfRow("Диагностика", null, Icons.Rounded.BugReport, onOpenDiagnostics)
            ProfDivider()
            ProfRow("Очистить кэш миниатюр", null, Icons.Rounded.DeleteSweep, onClearCache)
        }

        ProfTitle("О приложении")
        ProfCard {
            Text(
                "VibeCut — редактор для эдитов. Всё, включая анализ звука и ИИ, работает прямо на телефоне: " +
                    "без серверов, без рекламы, видео никуда не отправляются.",
                color = VC.Mute, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(16.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ProfTitle(text: String) =
    Text(text, color = VC.Mute, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))

@Composable
private fun ProfCard(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(VC.Card)) { content() }

@Composable
private fun ProfDivider() = Box(Modifier.fillMaxWidth().height(1.dp).background(VC.Line))

@Composable
private fun ProfRow(title: String, value: String?, icon: ImageVector?, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, tint = VC.LimeFg, modifier = Modifier.padding(end = 12.dp).size(22.dp))
        Text(title, color = VC.Fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (value != null) Text(value, color = VC.Mute, fontSize = 13.sp)
        if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = VC.Mute)
    }
}
