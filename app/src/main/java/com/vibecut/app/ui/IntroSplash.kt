package com.vibecut.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.vibecut.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Заставка при запуске: сначала кнопка ▶ (тот же кадр, что на системной заставке Android 12+, — переход
 * незаметен), потом молния прорезает её со вспышкой, и заставка растворяется в приложение. ~1 с.
 * Картинки и размер (288dp по центру экрана) совпадают с системной заставкой (windowSplashScreenAnimatedIcon).
 */
@Composable
fun IntroSplash(onFinished: () -> Unit) {
    val strike = remember { Animatable(0f) }   // 0 — ещё треугольник, 1 — молния ударила
    val punch = remember { Animatable(1f) }    // «удар»: знак чуть увеличивается и возвращается
    val flash = remember { Animatable(0f) }    // вспышка света в момент удара
    val fade = remember { Animatable(1f) }     // растворение всей заставки в конце
    LaunchedEffect(Unit) {
        delay(320)
        launch { strike.animateTo(1f, tween(90, easing = LinearEasing)) }
        launch {
            flash.snapTo(0.55f)
            flash.animateTo(0f, tween(380, easing = FastOutSlowInEasing))
        }
        punch.animateTo(1.09f, tween(90, easing = FastOutSlowInEasing))
        punch.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
        delay(260)
        fade.animateTo(0f, tween(260, easing = LinearEasing))
        onFinished()
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }.background(VC.Bg),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(288.dp).scale(punch.value), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.splash_triangle), null, Modifier.size(288.dp).alpha(1f - strike.value))
            Image(painterResource(R.drawable.splash_logo), "VibeCut", Modifier.size(288.dp).alpha(strike.value))
        }
        // Вспышка — лаймовый свет на весь экран, гаснет за треть секунды.
        Box(Modifier.fillMaxSize().background(Color(0xFFB6FF3C).copy(alpha = flash.value * 0.35f)))
    }
}
