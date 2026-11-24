package com.vibecut.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.vibecut.app.model.FxType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Живые превью для плиток эффектов и переходов: настоящий кадр из клипа пользователя и анимация,
 * которая условно показывает, что делает эффект. Это иллюстрация, а не сам эффект: в видео он считается
 * шейдером (FxEffects), здесь — простыми слоями Compose, чтобы десяток плиток не грузил телефон.
 */
private object PreviewFrames {
    private const val W = 180
    private const val H = 320
    private val cache = LruCache<String, ImageBitmap>(16)

    fun cached(uri: Uri, ms: Long): ImageBitmap? = cache.get("$uri#${ms / 500}")

    suspend fun load(context: Context, uri: Uri, ms: Long): ImageBitmap? = withContext(Dispatchers.IO) {
        cached(uri, ms)?.let { return@withContext it }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context.applicationContext, uri)
            val bmp = if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, W, H)
            else r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            bmp?.asImageBitmap()?.also { cache.put("$uri#${ms / 500}", it) }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    /** Запасная картинка, если кадра нет: градиент и круг — движение видно и так. */
    val fallback: ImageBitmap by lazy {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), 0xFF3C8F2A.toInt(), 0xFF7C5CFF.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)
        p.shader = null
        p.color = 0xFFF4F5F0.toInt()
        c.drawCircle(W / 2f, H * 0.42f, W * 0.24f, p)
        c.drawRect(W * 0.12f, H * 0.78f, W * 0.88f, H * 0.84f, p)
        b.asImageBitmap()
    }
}

/** Кадр клипа для превью (null, пока грузится). */
@Composable
fun rememberClipFrame(uri: Uri?, srcMs: Long): ImageBitmap? {
    val context = LocalContext.current
    val v by produceState(uri?.let { PreviewFrames.cached(it, srcMs) }, uri, srcMs / 500) {
        if (uri != null && value == null) value = PreviewFrames.load(context, uri, srcMs)
    }
    return v
}

/** Рисует кадр в box «с обрезкой по краям» (как вписывание в 9:16 без полей). */
fun DrawScope.drawFrameCover(img: ImageBitmap, box: Rect, alpha: Float = 1f, tint: Color? = null, blend: BlendMode = BlendMode.SrcOver, filter: ColorFilter? = null) {
    val iw = img.width.toFloat()
    val ih = img.height.toFloat()
    val k = maxOf(box.width / iw, box.height / ih)
    val sw = (box.width / k).coerceAtMost(iw)
    val sh = (box.height / k).coerceAtMost(ih)
    drawImage(
        img,
        srcOffset = IntOffset(((iw - sw) / 2).roundToInt(), ((ih - sh) / 2).roundToInt()),
        srcSize = IntSize(sw.roundToInt().coerceAtLeast(1), sh.roundToInt().coerceAtLeast(1)),
        dstOffset = IntOffset(box.left.roundToInt(), box.top.roundToInt()),
        dstSize = IntSize(box.width.roundToInt().coerceAtLeast(1), box.height.roundToInt().coerceAtLeast(1)),
        alpha = alpha,
        colorFilter = filter ?: tint?.let { ColorFilter.tint(it, BlendMode.Modulate) },
        blendMode = blend,
    )
}

/** Холст 9:16 с анимированным примером эффекта. clock — 0..1 по кругу. */
@Composable
fun FxPreviewCanvas(type: FxType, frame: ImageBitmap?, clock: State<Float>, modifier: Modifier = Modifier) {
    val img = frame ?: PreviewFrames.fallback
    val ovalPath = remember { Path() }
    Canvas(modifier) {
        // Кадр на всю плитку (с обрезкой по краям): узкая полоса 9:16 в широкой плитке смотрелась мелко.
        val h = size.height
        val w = size.width
        val box = Rect(Offset.Zero, size)
        val t = clock.value
        val wave = (sin(2 * PI * t).toFloat() + 1f) / 2f // 0..1..0
        clipRect(box.left, box.top, box.right, box.bottom) {
            // «Человек» в центре кадра — для эффектов с маской и глубиной.
            val person = Rect(box.left + w * 0.2f, box.top + h * 0.18f, box.right - w * 0.2f, box.bottom - h * 0.05f)
            ovalPath.reset(); ovalPath.addOval(person)
            when (type) {
                FxType.MOTION_TILE -> {
                    // Отъезд в плитку: кадр уменьшается, вокруг — зеркальные копии без чёрных краёв.
                    val s = 1f - 0.55f * wave
                    scale(s, box.center) {
                        for (ty in -2..2) for (tx in -2..2) {
                            translate(tx * w, ty * h) {
                                scale(if (tx % 2 != 0) -1f else 1f, if (ty % 2 != 0) -1f else 1f, box.center) { drawFrameCover(img, box) }
                            }
                        }
                    }
                }
                FxType.MOTION_BLUR -> {
                    val dx = sin(2 * PI * t).toFloat() * w * 0.14f
                    for (k in 4 downTo 1) translate(dx - dx * 0.35f * k, 0f) { drawFrameCover(img, box, 0.22f) }
                    translate(dx, 0f) { drawFrameCover(img, box) }
                }
                FxType.ZOOM_BLUR -> {
                    val s = 1f + 0.12f * wave
                    for (k in 3 downTo 1) scale(s * (1f + 0.05f * k * wave), box.center) { drawFrameCover(img, box, 0.25f) }
                    scale(s, box.center) { drawFrameCover(img, box, 0.85f) }
                }
                FxType.BLUR -> softBlur(img, box, w * 0.05f * wave)
                FxType.GLOW -> {
                    drawFrameCover(img, box)
                    scale(1.04f, box.center) { drawFrameCover(img, box, 0.45f * wave, blend = BlendMode.Plus) }
                    scale(1.1f, box.center) { drawFrameCover(img, box, 0.25f * wave, blend = BlendMode.Plus) }
                }
                FxType.RGB_SPLIT -> {
                    val d = w * 0.06f * wave
                    drawFrameCover(img, box)
                    translate(-d, 0f) { drawFrameCover(img, box, 0.55f, Color(0xFFFF2A2A), BlendMode.Plus) }
                    translate(d, 0f) { drawFrameCover(img, box, 0.55f, Color(0xFF2A6BFF), BlendMode.Plus) }
                }
                FxType.FLASH -> {
                    drawFrameCover(img, box)
                    // Вспышка — резкий пик и быстрое затухание раз в цикл.
                    val f = exp(-((t * 4f) % 1f) * 6f)
                    drawRect(Color.White.copy(alpha = f.coerceIn(0f, 1f)), box.topLeft, box.size)
                }
                FxType.GRAIN -> {
                    drawFrameCover(img, box)
                    var seed = (t * 24).toInt() * 7919 + 13
                    repeat(260) {
                        seed = seed * 1103515245 + 12345
                        val x = box.left + abs(seed % 1000) / 1000f * w
                        seed = seed * 1103515245 + 12345
                        val y = box.top + abs(seed % 1000) / 1000f * h
                        drawRect(if (seed and 1 == 0) Color.White.copy(alpha = 0.35f) else Color.Black.copy(alpha = 0.35f), Offset(x, y), Size(1.6f, 1.6f))
                    }
                }
                FxType.SMOOTH_SLOWMO -> {
                    // Медленное плавное движение со шлейфом дорисованных кадров.
                    val dx = (t * 2f - 1f) * w * 0.18f
                    for (k in 3 downTo 1) translate(dx - k * w * 0.02f, 0f) { drawFrameCover(img, box, 0.2f) }
                    translate(dx, 0f) { drawFrameCover(img, box) }
                }
                FxType.BG_BLUR -> {
                    softBlur(img, box, w * 0.05f)
                    clipPath(ovalPath) { drawFrameCover(img, box) }
                }
                FxType.BG_REMOVE -> {
                    val cell = w / 8f
                    for (i in 0..8) for (j in 0..16) {
                        drawRect(if ((i + j) % 2 == 0) Color(0xFF3A3C40) else Color(0xFF26282B), Offset(box.left + i * cell, box.top + j * cell), Size(cell, cell))
                    }
                    clipPath(ovalPath) { drawFrameCover(img, box) }
                }
                FxType.PERSON_OUTLINE -> {
                    drawFrameCover(img, box)
                    drawOval(VC.Lime.copy(alpha = 0.35f + 0.5f * wave), person.topLeft, person.size, style = Stroke(w * (0.02f + 0.03f * wave)))
                }
                FxType.DEPTH_3D -> {
                    // Фон наезжает медленнее, «человек» — быстрее: объём, как при движении камеры.
                    scale(1f + 0.06f * t, box.center) { drawFrameCover(img, box) }
                    scale(1f + 0.16f * t, box.center) { clipPath(ovalPath) { drawFrameCover(img, box) } }
                }
                FxType.SHAKE -> {
                    val tt = t * 2 * PI
                    val dx = (sin(tt * 3) + 0.5 * sin(tt * 7)).toFloat() * w * 0.04f
                    val dy = (sin(tt * 4 + 1) + 0.5 * sin(tt * 9)).toFloat() * h * 0.025f
                    scale(1.12f, box.center) {
                        rotate((sin(tt * 5) * 3).toFloat(), box.center) { translate(dx, dy) { drawFrameCover(img, box) } }
                    }
                }
                FxType.TWITCH -> {
                    // Рывок держится 1/8 с: сдвиг, зум и разъезд цветов.
                    val slot = (t * 16).toInt()
                    val r = ((slot * 7919 + 13) % 97) / 97f
                    if (slot % 3 == 0) drawFrameCover(img, box)
                    else {
                        val dx = (r - 0.5f) * w * 0.12f
                        scale(1f + r * 0.2f, box.center) {
                            translate(dx, (0.5f - r) * h * 0.05f) {
                                drawFrameCover(img, box)
                                translate(w * 0.03f, 0f) { drawFrameCover(img, box, 0.5f, Color(0xFFFF2A2A), BlendMode.Plus) }
                                translate(-w * 0.03f, 0f) { drawFrameCover(img, box, 0.5f, Color(0xFF2A6BFF), BlendMode.Plus) }
                            }
                        }
                    }
                }
                FxType.WAVE_WARP -> {
                    // Полосы кадра сдвигаются по синусу — видно, как идёт волна.
                    val bands = 14
                    for (i in 0 until bands) {
                        val top = box.top + h * i / bands
                        val dx = sin(2 * PI * (i / 5.0 + t)).toFloat() * w * 0.05f
                        clipRect(box.left, top, box.right, top + h / bands + 1f) { translate(dx, 0f) { drawFrameCover(img, box) } }
                    }
                }
                FxType.TURBULENT -> {
                    val bands = 18
                    for (i in 0 until bands) {
                        val top = box.top + h * i / bands
                        val dx = (sin(2 * PI * (i * 0.37 + t * 1.3)) * 0.6 + sin(2 * PI * (i * 0.13 - t))).toFloat() * w * 0.03f
                        clipRect(box.left, top, box.right, top + h / bands + 1f) { translate(dx, 0f) { drawFrameCover(img, box) } }
                    }
                }
                FxType.FISHEYE -> {
                    // Выпуклость: центр крупнее краёв.
                    drawFrameCover(img, box)
                    val oval = Rect(box.center.x - w * 0.36f, box.center.y - h * 0.3f, box.center.x + w * 0.36f, box.center.y + h * 0.3f)
                    ovalPath.reset(); ovalPath.addOval(oval)
                    clipPath(ovalPath) { scale(1.15f + 0.15f * wave, box.center) { drawFrameCover(img, box) } }
                }
                FxType.KALEIDA -> {
                    // Четыре отражённые четверти — узор, медленно вращается.
                    rotate(t * 90f, box.center) {
                        for (sx in listOf(1f, -1f)) for (sy in listOf(1f, -1f)) {
                            clipRect(
                                if (sx > 0) box.left else box.center.x, if (sy > 0) box.top else box.center.y,
                                if (sx > 0) box.center.x else box.right, if (sy > 0) box.center.y else box.bottom,
                            ) { scale(sx, sy, box.center) { drawFrameCover(img, box) } }
                        }
                    }
                }
                FxType.MIRROR -> {
                    clipRect(box.left, box.top, box.center.x, box.bottom) { drawFrameCover(img, box) }
                    clipRect(box.center.x, box.top, box.right, box.bottom) { scale(-1f, 1f, box.center) { drawFrameCover(img, box) } }
                }
                FxType.DEEP_GLOW -> {
                    drawFrameCover(img, box)
                    scale(1.03f, box.center) { drawFrameCover(img, box, 0.5f * wave + 0.2f, Color(0xFFFFC27A), BlendMode.Plus) }
                    scale(1.12f, box.center) { drawFrameCover(img, box, 0.35f * wave + 0.1f, Color(0xFFFF8A3A), BlendMode.Plus) }
                    scale(1.3f, box.center) { drawFrameCover(img, box, 0.2f * wave, Color(0xFFFF5C3A), BlendMode.Plus) }
                }
                FxType.LIGHT_RAYS -> {
                    drawFrameCover(img, box)
                    val c = Offset(box.center.x, box.top + h * 0.35f)
                    for (k in 1..5) scale(1f + 0.06f * k * (0.5f + wave), c) { drawFrameCover(img, box, 0.12f, Color(0xFFFFF2B0), BlendMode.Plus) }
                }
                FxType.STROBE -> {
                    drawFrameCover(img, box)
                    if ((t * 6f) % 1f < 0.35f) drawRect(Color.White.copy(alpha = 0.8f), box.topLeft, box.size)
                }
                FxType.ECHO -> {
                    val dx = sin(2 * PI * t).toFloat() * w * 0.16f
                    for (k in 3 downTo 1) translate(dx - k * w * 0.06f * kotlin.math.cos(2 * PI * t).toFloat(), 0f) { drawFrameCover(img, box, 0.25f) }
                    translate(dx, 0f) { drawFrameCover(img, box) }
                }
                FxType.POSTERIZE_TIME -> {
                    // Движение ступеньками: 6 положений за цикл вместо плавного хода.
                    val step = (t * 6f).toInt() / 6f
                    translate((step * 2f - 1f) * w * 0.15f, 0f) { drawFrameCover(img, box) }
                }
                FxType.ZOOM_PUNCH -> {
                    // Удар раз в полцикла: резкий наезд и быстрый спад, со смазом.
                    val f = exp(-((t * 2f) % 1f) * 7f)
                    val s = 1f + 0.25f * f
                    for (k in 3 downTo 1) scale(s * (1f + 0.04f * k * f), box.center) { drawFrameCover(img, box, 0.25f) }
                    scale(s, box.center) { drawFrameCover(img, box, 0.85f) }
                }
                FxType.SHAKE_3D, FxType.TILT_3D -> {
                    // Наклон в глубину: кадр сжимается по одной оси и чуть поворачивается, вокруг — зеркальные копии.
                    val tt = t * 2 * PI
                    val k = if (type == FxType.TILT_3D) 0.25f * wave else (0.12f * sin(tt * 3)).toFloat()
                    scale(1.08f, box.center) {
                        rotate(k * 12f, box.center) {
                            scale(1f - abs(k) * 0.5f, 1f - abs(k) * 0.15f, box.center) {
                                for (tx in -1..1) translate(tx * w, 0f) { scale(if (tx != 0) -1f else 1f, 1f, box.center) { drawFrameCover(img, box) } }
                            }
                        }
                    }
                }
                FxType.GLITCH -> {
                    // Полосы со сдвигом и разъезд цветов, рисунок меняется 8 раз за цикл.
                    val slot = (t * 8).toInt()
                    drawFrameCover(img, box)
                    for (i in 0 until 6) {
                        val r = abs((slot * 31 + i * 17) * 7919 % 100) / 100f
                        val top = box.top + h * ((i / 6f + r * 0.08f).coerceIn(0f, 0.95f))
                        val band = h * (0.03f + 0.07f * r)
                        val dx = (if ((slot + i) % 2 == 0) 1f else -1f) * w * (0.05f + 0.2f * r)
                        clipRect(box.left, top, box.right, top + band) {
                            translate(dx, 0f) { drawFrameCover(img, box) }
                            translate(dx + w * 0.03f, 0f) { drawFrameCover(img, box, 0.5f, Color(0xFFFF2A2A), BlendMode.Plus) }
                        }
                    }
                    var y = box.top
                    while (y < box.bottom) { drawRect(Color.Black.copy(alpha = 0.18f), Offset(box.left, y), Size(w, 1.2f)); y += 3.5f }
                }
                FxType.TWIRL, FxType.DIR_BLUR, FxType.TILT_SHIFT, FxType.EXPOSURE, FxType.CONTRAST, FxType.BW, FxType.COLOR_POP,
                FxType.DUOTONE, FxType.HUE_CYCLE, FxType.INVERT, FxType.POSTERIZE, FxType.PIXELATE, FxType.HALFTONE, FxType.SHARPEN,
                FxType.NEON_EDGES, FxType.SPLIT_SCREEN, FxType.DOUBLE_EXPOSURE, FxType.VHS, FxType.CRT, FxType.FILM_DUST,
                FxType.LENS_FLARE, FxType.LIGHT_LEAKS, FxType.VIGNETTE -> fxPreviewStyle(type, img, box, t, wave)
                FxType.BG_BW -> {
                    drawFrameCover(img, box, filter = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1f - wave) }))
                    clipPath(ovalPath) { drawFrameCover(img, box) }
                }
                FxType.BG_REPLACE -> {
                    drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF7C5CFF), Color(0xFFFF8A3A)), box.top, box.bottom), box.topLeft, box.size)
                    clipPath(ovalPath) { drawFrameCover(img, box) }
                }
                FxType.PERSON_TRAIL -> {
                    drawFrameCover(img, box)
                    for (k in 3 downTo 1) translate(-w * 0.08f * k * wave, 0f) { clipPath(ovalPath) { drawFrameCover(img, box, 0.25f * (4 - k)) } }
                }
                FxType.FACE_ZOOM -> {
                    // Наезд на «лицо» в верхней трети и обратно.
                    scale(1f + 0.6f * wave, Offset(box.center.x, box.top + h * 0.33f)) { drawFrameCover(img, box) }
                }
                FxType.DEPTH_BLUR -> {
                    softBlur(img, box, w * 0.045f)
                    // Резкость на среднем плане, плавно «переезжает» сверху вниз.
                    val band = h * 0.34f
                    val top = box.top + (h - band) * wave
                    clipRect(box.left, top, box.right, top + band) { drawFrameCover(img, box) }
                }
            }
        }
    }
}

/** Условное размытие: кадр и его копии со сдвигом во все стороны. */
private fun DrawScope.softBlur(img: ImageBitmap, box: Rect, d: Float) {
    drawFrameCover(img, box, if (d < 0.5f) 1f else 0.35f)
    if (d < 0.5f) return
    for ((dx, dy) in listOf(-d to 0f, d to 0f, 0f to -d, 0f to d, -d to -d, d to d, -d to d, d to -d)) {
        translate(dx, dy) { drawFrameCover(img, box, 0.14f) }
    }
}

/** Матрица цвета 4×5 для превью-плиток (строки R, G, B, A). */
private fun cm(vararg v: Float) = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(v))

/** Условные превью эффектов стиля и цвета (фаза 3): матрицы цвета, сетки и наложения на кадре клипа. */
private fun DrawScope.fxPreviewStyle(type: FxType, img: ImageBitmap, box: Rect, t: Float, wave: Float) {
    val w = box.width
    val h = box.height
    when (type) {
        FxType.EXPOSURE -> { val k = 0.6f + 0.9f * wave; drawFrameCover(img, box, filter = cm(k, 0f, 0f, 0f, 0f, 0f, k, 0f, 0f, 0f, 0f, 0f, k, 0f, 0f, 0f, 0f, 0f, 1f, 0f)) }
        FxType.CONTRAST -> { val k = 1f + 1.2f * wave; val o = 128f * (1f - k); drawFrameCover(img, box, filter = cm(k, 0f, 0f, 0f, o, 0f, k, 0f, 0f, o, 0f, 0f, k, 0f, o, 0f, 0f, 0f, 1f, 0f)) }
        FxType.BW -> drawFrameCover(img, box, filter = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1f - wave) }))
        FxType.INVERT -> { val k = 1f - 2f * wave; val o = 255f * wave; drawFrameCover(img, box, filter = cm(k, 0f, 0f, 0f, o, 0f, k, 0f, 0f, o, 0f, 0f, k, 0f, o, 0f, 0f, 0f, 1f, 0f)) }
        FxType.DUOTONE -> {
            drawFrameCover(img, box, filter = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) }))
            drawRect(Color(0xFF7B2CFF), box.topLeft, box.size, blendMode = BlendMode.Multiply)
            drawRect(Color(0xFFFFB020).copy(alpha = 0.35f), box.topLeft, box.size, blendMode = BlendMode.Screen)
        }
        FxType.HUE_CYCLE -> {
            val a = (t * 2 * PI).toFloat()
            val c = kotlin.math.cos(a); val s = kotlin.math.sin(a)
            // Поворот оттенка вокруг серой оси (приближение).
            val k1 = 0.333f * (1 - c); val k2 = 0.577f * s
            drawFrameCover(img, box, filter = cm(c + k1, k1 - k2, k1 + k2, 0f, 0f, k1 + k2, c + k1, k1 - k2, 0f, 0f, k1 - k2, k1 + k2, c + k1, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
        }
        FxType.COLOR_POP -> {
            drawFrameCover(img, box, filter = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) }))
            drawCircle(Color(0xFFFF2D55).copy(alpha = 0.55f), w * 0.18f, box.center, blendMode = BlendMode.Multiply)
        }
        FxType.TWIRL -> {
            drawFrameCover(img, box)
            for (k in 1..4) rotate(wave * 40f * k / 4f, box.center) {
                val r = w * (0.5f - k * 0.09f)
                val p = Path().apply { addOval(Rect(box.center, r)) }
                clipPath(p) { drawFrameCover(img, box) }
            }
        }
        FxType.DIR_BLUR -> for (k in -3..3) translate(k * w * 0.02f * wave, 0f) { drawFrameCover(img, box, 0.2f) }
        FxType.TILT_SHIFT -> {
            softBlur(img, box, w * 0.04f)
            val top = box.top + h * (0.3f + 0.2f * wave)
            clipRect(box.left, top, box.right, top + h * 0.22f) { drawFrameCover(img, box) }
        }
        FxType.POSTERIZE, FxType.PIXELATE, FxType.HALFTONE -> {
            drawFrameCover(img, box)
            val cell = if (type == FxType.HALFTONE) w / 14f else w / (6f + 8f * (1f - wave))
            var y = box.top
            while (y < box.bottom) {
                var x = box.left
                while (x < box.right) {
                    if (type == FxType.HALFTONE) drawCircle(Color.Black.copy(alpha = 0.5f), cell * 0.32f, Offset(x + cell / 2, y + cell / 2))
                    else drawRect(Color.Black.copy(alpha = 0.18f), Offset(x, y), Size(cell, cell), style = Stroke(1f))
                    x += cell
                }
                y += cell
            }
        }
        FxType.SHARPEN -> {
            drawFrameCover(img, box)
            drawFrameCover(img, box, 0.25f * wave, blend = BlendMode.Overlay)
        }
        FxType.NEON_EDGES -> {
            drawFrameCover(img, box, 0.35f)
            translate(1.5f, 0f) { drawFrameCover(img, box, 0.5f, Color(0xFFFF3CF0), BlendMode.Difference) }
        }
        FxType.SPLIT_SCREEN -> {
            val n = 3
            for (i in 0 until n) {
                val top = box.top + h * i / n
                clipRect(box.left, top + 2f, box.right, top + h / n - 2f) {
                    translate(0f, (i - 1) * h / n + (i * 0.02f * wave) * h) { scale(1f / n * 2f, box.center) { drawFrameCover(img, box) } }
                }
            }
        }
        FxType.DOUBLE_EXPOSURE -> {
            drawFrameCover(img, box)
            scale(1.35f + 0.1f * wave, box.center) { drawFrameCover(img, box, 0.45f, blend = BlendMode.Screen) }
        }
        FxType.VHS, FxType.CRT -> {
            drawFrameCover(img, box)
            translate(w * 0.015f, 0f) { drawFrameCover(img, box, 0.35f, Color(0xFFFF2A2A), BlendMode.Plus) }
            var y = box.top
            while (y < box.bottom) { drawRect(Color.Black.copy(alpha = 0.22f), Offset(box.left, y), Size(w, 1.2f)); y += 3f }
            val band = box.top + h * ((t * 1.3f) % 1f)
            drawRect(Color.White.copy(alpha = 0.18f), Offset(box.left, band), Size(w, h * 0.04f))
        }
        FxType.FILM_DUST -> {
            drawFrameCover(img, box, filter = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0.6f) }))
            var seed = (t * 24).toInt() * 7919 + 7
            repeat(14) {
                seed = seed * 1103515245 + 12345
                val x = box.left + abs(seed % 1000) / 1000f * w
                seed = seed * 1103515245 + 12345
                val y = box.top + abs(seed % 1000) / 1000f * h
                drawCircle(Color.Black.copy(alpha = 0.7f), 1.5f + abs(seed % 3), Offset(x, y))
            }
            val sx = box.left + w * (0.3f + 0.4f * abs(((t * 24).toInt() * 37) % 10) / 10f)
            drawLine(Color.White.copy(alpha = 0.5f), Offset(sx, box.top), Offset(sx + 3f, box.bottom), 1f)
        }
        FxType.LENS_FLARE, FxType.LIGHT_LEAKS -> {
            drawFrameCover(img, box)
            val c = if (type == FxType.LENS_FLARE) Offset(box.left + w * 0.25f, box.top + h * 0.2f)
            else Offset(box.left + w * (0.2f + 0.6f * wave), box.top + h * 0.35f)
            drawRect(
                androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0xFFFFC27A).copy(alpha = 0.9f), Color(0xFFFF6A3A).copy(alpha = 0.3f), Color.Transparent), center = c, radius = h * 0.45f),
                box.topLeft, box.size, blendMode = BlendMode.Screen
            )
            if (type == FxType.LENS_FLARE) {
                drawLine(Color.White.copy(alpha = 0.7f), Offset(box.left, c.y), Offset(box.right, c.y), 2f)
                for (k in 1..3) drawCircle(Color(0xFF7FC8FF).copy(alpha = 0.25f), w * 0.04f * k, Offset(box.center.x * 2 - c.x * (k * 0.5f), box.center.y * 2 - c.y * (k * 0.5f)))
            }
        }
        FxType.VIGNETTE -> {
            drawFrameCover(img, box)
            drawRect(
                androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.4f + 0.5f * wave)), center = box.center, radius = h * 0.6f),
                box.topLeft, box.size
            )
        }
        else -> drawFrameCover(img, box)
    }
}
