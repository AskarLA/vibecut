package com.vibecut.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Простой ромб ◆ — значок ключевого кадра, как в Alight Motion и After Effects.
 * Значок «бриллиант» из Material пользователи не узнавали как ключ.
 */
object VcIcons {
    val Rhombus: ImageVector by lazy {
        ImageVector.Builder("Rhombus", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 3f); lineTo(21f, 12f); lineTo(12f, 21f); lineTo(3f, 12f); close()
            }
        }.build()
    }

    val RhombusOutline: ImageVector by lazy {
        ImageVector.Builder("RhombusOutline", 24.dp, 24.dp, 24f, 24f).apply {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 4f); lineTo(20f, 12f); lineTo(12f, 20f); lineTo(4f, 12f); close()
            }
        }.build()
    }
}
