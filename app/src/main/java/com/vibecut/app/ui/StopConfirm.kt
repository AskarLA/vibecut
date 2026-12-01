package com.vibecut.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

/**
 * «Остановить?» перед отменой долгой работы (экспорт, поиск моментов, нейросеть). Случайное касание
 * или жест «назад» больше не обрывают рендер: главная (лаймовая) кнопка — «Продолжить».
 * Нажатие мимо карточки и «назад» тоже значат «продолжить».
 */
@Composable
fun StopConfirm(title: String, text: String, onKeep: () -> Unit, onStop: () -> Unit) {
    BackHandler { onKeep() }
    Box(
        Modifier.fillMaxSize().background(Color(0xE60E0F0C))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onKeep() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(24.dp).clip(RoundedCornerShape(24.dp)).background(VC.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 20.sp, textAlign = TextAlign.Center)
            Text(text, color = VC.Mute, fontSize = 13.sp, textAlign = TextAlign.Center)
            Box(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp)).background(VC.Lime).clickable { onKeep() },
                contentAlignment = Alignment.Center,
            ) { Text("Продолжить", color = VC.Ink, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            Box(
                Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(16.dp)).clickable { onStop() },
                contentAlignment = Alignment.Center,
            ) { Text("Остановить", color = VC.Fx, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        }
    }
}

/**
 * Разрешение на уведомления (Android 13+) — спрашиваем перед первой фоновой задачей, чтобы был виден
 * прогресс в шторке. Без него работа всё равно идёт, просто без уведомления.
 */
@Composable
fun rememberAskNotifications(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return remember(launcher) {
        {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
}
