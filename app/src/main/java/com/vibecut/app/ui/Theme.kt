package com.vibecut.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Цвета интерфейса. Тема выбирается в профиле (I18n.init ставит dark до первого кадра);
 * при смене темы экран пересоздаётся, поэтому здесь простые геттеры без отслеживания.
 */
object VC {
    @Volatile var dark = true

    val Bg get() = if (dark) Color(0xFF0E0F0C) else Color(0xFFF3F4EF)
    val Panel get() = if (dark) Color(0xFF17181A) else Color(0xFFFFFFFF)
    val Card get() = if (dark) Color(0xFF1F2123) else Color(0xFFE9EBE5)
    val Line get() = if (dark) Color(0xFF2A2C2F) else Color(0xFFD5D8D0)
    val Fg get() = if (dark) Color(0xFFF4F5F0) else Color(0xFF15170F)
    val Mute get() = if (dark) Color(0xFF8B8F86) else Color(0xFF686D63)
    /** Лайм для заливок (на нём текст цвета Ink). */
    val Lime = Color(0xFFB6FF3C)
    /** Лайм для текста и значков: на светлом фоне яркий лайм не читается — берём тёмно-зелёный. */
    val LimeFg get() = if (dark) Color(0xFFB6FF3C) else Color(0xFF4A8A00)
    val Ink = Color(0xFF0B0C08)
    /** Текст и значки поверх видео и тёмных подложек — светлые в любой теме. */
    val OnDark = Color(0xFFF4F5F0)
    val Aud get() = if (dark) Color(0xFF7C5CFF) else Color(0xFF6546F0)
    val Text get() = if (dark) Color(0xFF22C7C7) else Color(0xFF0E9E9E)
    val Fx get() = if (dark) Color(0xFFFF5C8A) else Color(0xFFE5386B)
    val Sticker get() = if (dark) Color(0xFFFFB020) else Color(0xFFE09200)
}

@Composable
fun VibeCutTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (VC.dark) darkColorScheme(
            primary = VC.Lime,
            onPrimary = VC.Ink,
            background = VC.Bg,
            onBackground = VC.Fg,
            surface = VC.Panel,
            onSurface = VC.Fg,
        ) else lightColorScheme(
            primary = VC.LimeFg,
            onPrimary = Color.White,
            background = VC.Bg,
            onBackground = VC.Fg,
            surface = VC.Panel,
            onSurface = VC.Fg,
            surfaceVariant = VC.Card,
            onSurfaceVariant = VC.Mute,
            outline = VC.Line,
        ),
        content = content,
    )
}

// ---- Общие элементы интерфейса: шаг отступов 4/8/12/16, зоны нажатия не меньше 44dp ----

/** Подсказка в одну строку приглушённым цветом. */
@Composable
fun VcHint(text: String, modifier: Modifier = Modifier) {
    Text(text, color = VC.Mute, fontSize = 12.sp, lineHeight = 16.sp, modifier = modifier)
}

/** Заголовок раздела внутри панели. */
@Composable
fun VcSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, color = VC.Fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = modifier)
}

/** Шапка панели: название слева, лаймовая «Готово» справа. */
@Composable
fun VcPanelHeader(title: String, onDone: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (onDone != null) {
            Box(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(50)).clickable(onClickLabel = "Готово") { onDone() }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) { Text("Готово", color = VC.LimeFg, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/** Чип-переключатель: цвет плавно меняется, при включении лёгкая вибрация. */
@Composable
fun VcChip(label: String, selected: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val bg by animateColorAsState(if (selected) VC.Lime else VC.Card, label = "chipBg")
    val border by animateColorAsState(if (selected) VC.Lime else VC.Line, label = "chipBorder")
    Box(
        modifier.heightIn(min = 44.dp).alpha(if (enabled) 1f else .4f)
            .clip(RoundedCornerShape(50)).background(bg).border(1.dp, border, RoundedCornerShape(50))
            .clickable(enabled = enabled, role = Role.Button) {
                if (!selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = if (selected) VC.Ink else VC.Fg, fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

/** Главная кнопка (лайм) или второстепенная (карточка). */
@Composable
fun VcButton(label: String, modifier: Modifier = Modifier, primary: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.heightIn(min = 44.dp).alpha(if (enabled) 1f else .4f).clip(shape)
            .background(if (primary) VC.Lime else VC.Card)
            .border(1.dp, if (primary) VC.Lime else VC.Line, shape)
            .clickable(enabled = enabled, role = Role.Button) { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (primary) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
}
