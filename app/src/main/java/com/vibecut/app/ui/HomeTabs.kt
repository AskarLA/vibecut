package com.vibecut.app.ui

import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class HomeTab(val title: String) { HOME("Главная"), AI("ИИ"), TEMPLATES("Шаблоны"), PROFILE("Профиль") }

private fun HomeTab.tabIcon(): ImageVector = when (this) {
    HomeTab.HOME -> Icons.Rounded.Home
    HomeTab.AI -> Icons.Rounded.AutoFixHigh
    HomeTab.TEMPLATES -> Icons.Rounded.AutoAwesome
    HomeTab.PROFILE -> Icons.Rounded.Person
}

/** Нижняя панель вкладок: иконка + подпись, выбранная — лаймовая. Высота 64dp, с учётом системной полосы навигации. */
@Composable
fun HomeTabBar(selected: HomeTab, onSelect: (HomeTab) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().background(VC.Panel).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (tab in HomeTab.entries) {
                val on = tab == selected
                val color = if (on) VC.Lime else VC.Mute
                Column(
                    Modifier.weight(1f).height(64.dp).clickable { onSelect(tab) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(tab.tabIcon(), null, tint = color, modifier = Modifier.size(24.dp))
                    Text(tab.title, color = color, fontSize = 11.sp)
                }
            }
        }
    }
}
