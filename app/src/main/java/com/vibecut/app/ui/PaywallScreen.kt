package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.PlanOffer
import com.vibecut.app.model.ProPlan

/** Экран подписки VibeCut PRO: таблица Free/PRO, тарифы, большая кнопка. */
@Composable
fun PaywallScreen(
    offers: List<PlanOffer>,
    isPro: Boolean,
    onBuy: (ProPlan) -> Unit,
    onRestore: () -> Unit,
    onWatchAd: (() -> Unit)?,
    onClose: () -> Unit,
    onDebugTogglePro: (() -> Unit)?,
) {
    // По умолчанию выбран годовой тариф.
    var selectedName by rememberSaveable { mutableStateOf(ProPlan.YEAR.name) }
    val selected = offers.firstOrNull { it.plan.name == selectedName }
        ?: offers.firstOrNull { it.plan == ProPlan.YEAR }
        ?: offers.firstOrNull()

    Column(
        Modifier
            .background(VC.Bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .fillMaxWidth()
    ) {
        // Верхняя строка
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Close, "Закрыть", tint = VC.Fg) }
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onRestore).padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text("Восстановить", color = VC.Mute, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
        }

        Hero()
        Spacer(Modifier.size(16.dp))
        Comparison()

        // Тарифы
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (offers.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(VC.Panel)
                        .border(1.5.dp, VC.Line, RoundedCornerShape(18.dp)).padding(18.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("Цены загружаются из Google Play…", color = VC.Mute, fontSize = 14.sp) }
            } else {
                offers.forEach { o ->
                    PlanCard(o, selected = o.plan == selected?.plan) { selectedName = o.plan.name }
                }
            }
        }

        // Подвал
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val trial = selected?.trialDays ?: 0
            val canBuy = !isPro && selected != null
            Box(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(50))
                    .background(if (canBuy || isPro) VC.Lime.copy(alpha = if (canBuy) 1f else 0.35f) else VC.Line)
                    .clickable(enabled = canBuy) { selected?.let { onBuy(it.plan) } },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when {
                        isPro -> "PRO уже активен"
                        trial > 0 -> "Попробовать ${daysText(trial)} бесплатно"
                        else -> "Оформить PRO"
                    },
                    color = if (canBuy || isPro) VC.Ink else VC.Mute,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            val legal = buildString {
                append("Подписка продлевается автоматически. Отменить можно в Google Play в любой момент.")
                if (!isPro && selected != null && trial > 0) {
                    append(" После пробного периода спишется ${selected.priceText} ${selected.periodText}.")
                }
            }
            Text(legal, color = VC.Mute, fontSize = 11.5.sp, lineHeight = 16.sp, textAlign = TextAlign.Center)

            if (onWatchAd != null && !isPro) {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onWatchAd),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Или посмотреть рекламу — убрать водяной знак с одного видео",
                        color = VC.Lime, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }

            if (onDebugTogglePro != null) {
                Box(
                    Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onDebugTogglePro).padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Тест: переключить PRO (только debug)", color = VC.Mute.copy(alpha = 0.55f), fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun Hero() {
    val shape = RoundedCornerShape(26.dp)
    Column(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(VC.Lime.copy(alpha = 0.28f), VC.Panel), end = androidx.compose.ui.geometry.Offset(500f, 500f)))
            .border(1.dp, VC.Lime.copy(alpha = 0.35f), shape)
            .padding(20.dp),
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(VC.Lime).padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.WorkspacePremium, null, tint = VC.Ink, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text("VibeCut PRO", color = VC.Ink, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
        }
        Text(
            buildAnnotatedString {
                append("Монтируй\n")
                withStyle(SpanStyle(color = VC.Lime)) { append("без ограничений") }
            },
            color = VC.Fg, fontSize = 30.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
        )
        Text(
            "Без водяного знака и рекламы. Все эффекты и пресеты. ИИ работает на телефоне — офлайн и без лимитов.",
            color = VC.Mute, fontSize = 13.5.sp, lineHeight = 20.sp,
        )
    }
}

@Composable
private fun Comparison() {
    val shape = RoundedCornerShape(18.dp)
    val rows = listOf(
        Triple("Водяной знак", "есть", "нет"),
        Triple("Реклама", "есть", "нет"),
        Triple("Эффекты и пресеты", "базовые", "все"),
        Triple("Кривые скорости", "все", "все"),
        Triple("ИИ на телефоне", "✓", "✓"),
    )
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(shape).border(1.dp, VC.Line, shape)) {
        CmpRow("ФУНКЦИЯ", "FREE", "PRO", header = true)
        rows.forEach { (a, b, c) -> CmpRow(a, b, c, header = false) }
    }
}

@Composable
private fun CmpRow(label: String, free: String, pro: String, header: Boolean) {
    if (!header) Box(Modifier.fillMaxWidth().height(1.dp).background(VC.Line))
    Row(
        Modifier.fillMaxWidth().background(if (header) VC.Panel else Color.Transparent)
            .heightIn(min = 44.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val size = if (header) 11.sp else 13.sp
        Text(
            label, Modifier.weight(1f), color = if (header) VC.Mute else VC.Fg, fontSize = size,
            fontWeight = if (header) FontWeight.Bold else FontWeight.Normal,
        )
        Text(free, Modifier.width(70.dp), color = VC.Mute, fontSize = if (header) 11.sp else 12.sp,
            textAlign = TextAlign.Center, fontWeight = if (header) FontWeight.Bold else FontWeight.Normal)
        Text(pro, Modifier.width(70.dp), color = VC.Lime, fontSize = if (header) 11.sp else 12.sp,
            textAlign = TextAlign.Center, fontWeight = if (header) FontWeight.Bold else FontWeight.SemiBold)
    }
}

@Composable
private fun PlanCard(o: PlanOffer, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(shape).background(VC.Panel)
                .border(1.5.dp, if (selected) VC.Lime else VC.Line, shape)
                .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Радио-кнопка
            Box(
                Modifier.size(22.dp).clip(CircleShape)
                    .border(if (selected) 6.dp else 2.dp, if (selected) VC.Lime else VC.Mute.copy(alpha = 0.5f), CircleShape)
            )
            Column(Modifier.weight(1f)) {
                Text(o.plan.title, color = VC.Fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (o.trialDays > 0) {
                    Text("${daysText(o.trialDays)} бесплатно", color = VC.Lime, fontSize = 12.sp)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(o.priceText, color = VC.Fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                Text(o.periodText, color = VC.Mute, fontSize = 10.5.sp)
            }
        }
        if (o.plan == ProPlan.YEAR) {
            Text(
                "Выгодно",
                color = VC.Ink, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 14.dp)
                    .offset(y = (-9).dp)
                    .clip(RoundedCornerShape(50)).background(VC.Lime).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

/** «7 дней», «1 день», «21 день» — с правильным склонением. */
private fun daysText(n: Int): String {
    val m100 = n % 100
    val m10 = n % 10
    val word = when {
        m100 in 11..14 -> "дней"
        m10 == 1 -> "день"
        m10 in 2..4 -> "дня"
        else -> "дней"
    }
    return "$n $word"
}
