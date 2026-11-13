package com.vibecut.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object VC {
    val Bg = Color(0xFF0E0F0C)
    val Panel = Color(0xFF17181A)
    val Card = Color(0xFF1F2123)
    val Line = Color(0xFF2A2C2F)
    val Fg = Color(0xFFF4F5F0)
    val Mute = Color(0xFF8B8F86)
    val Lime = Color(0xFFB6FF3C)
    val Ink = Color(0xFF0B0C08)
    val Aud = Color(0xFF7C5CFF)
    val Text = Color(0xFF22C7C7)
    val Fx = Color(0xFFFF5C8A)
    val Sticker = Color(0xFFFFB020)
}

@Composable
fun VibeCutTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = VC.Lime,
            onPrimary = VC.Ink,
            background = VC.Bg,
            onBackground = VC.Fg,
            surface = VC.Panel,
            onSurface = VC.Fg,
        ),
        content = content,
    )
}
