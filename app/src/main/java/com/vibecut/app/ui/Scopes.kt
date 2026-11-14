package com.vibecut.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.GradeLut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Режимы осциллографов. */
enum class ScopeMode(val title: String) {
    WAVEFORM("Waveform"),
    PARADE("RGB-парад"),
    VECTOR("Вектороскоп"),
    HISTOGRAM("Гистограмма"),
}

/** Данные для рисования: каналы пикселей (0..1) после цветокора и гистограммы. */
private class ScData(
    val w: Int,
    val r: FloatArray,
    val g: FloatArray,
    val b: FloatArray,
    val hist: Array<FloatArray>, // [канал][бин], уже в sqrt-шкале 0..1
)

private const val SC_BINS = 64
private val ScBg = Color(0xFF050605)
private val ScGrid = Color.White.copy(alpha = 0.09f)
private val ScRed = Color(0xFFFF4646)
private val ScGreen = Color(0xFF46FF6E)
private val ScBlue = Color(0xFF508CFF)

@Composable
fun ScopesView(
    frame: Bitmap?,
    lut: GradeLut?,
    mode: ScopeMode,
    onModeChange: (ScopeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Тяжёлая часть (пиксели + LUT) — не на главном потоке; режим на неё не влияет.
    val data by produceState<ScData?>(initialValue = null, frame, lut) {
        value = if (frame == null) null else withContext(Dispatchers.Default) { scCompute(frame, lut) }
    }

    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ScopeMode.entries.forEach { m ->
                val sel = m == mode
                Box(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clickable { onModeChange(m) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(30.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(if (sel) VC.Lime else VC.Card),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            m.title,
                            color = if (sel) VC.Ink else VC.Fg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Box(
            Modifier
                .padding(top = 2.dp)
                .fillMaxWidth()
                .height(110.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(ScBg),
            contentAlignment = Alignment.Center,
        ) {
            val d = data
            if (frame == null || d == null) {
                if (frame == null) Text("Нет кадра", color = VC.Mute, fontSize = 12.sp)
            } else {
                Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                    when (mode) {
                        ScopeMode.WAVEFORM -> scDrawWave(d, parade = false)
                        ScopeMode.PARADE -> scDrawWave(d, parade = true)
                        ScopeMode.VECTOR -> scDrawVector(d)
                        ScopeMode.HISTOGRAM -> scDrawHist(d)
                    }
                }
            }
        }
    }
}

/** Уменьшает кадр, применяет LUT к каждому пикселю и считает гистограммы. */
private fun scCompute(src: Bitmap, lut: GradeLut?): ScData? = try {
    var bmp = src
    if (src.width > 96 || src.height > 170) {
        val k = min(96f / src.width, 170f / src.height)
        bmp = Bitmap.createScaledBitmap(
            src, max(1, (src.width * k).toInt()), max(1, (src.height * k).toInt()), true,
        )
    }
    val w = bmp.width
    val n = w * bmp.height
    val px = IntArray(n)
    bmp.getPixels(px, 0, w, 0, 0, w, bmp.height)
    val r = FloatArray(n)
    val g = FloatArray(n)
    val b = FloatArray(n)
    val tmp = FloatArray(3)
    val counts = Array(3) { FloatArray(SC_BINS) }
    for (i in 0 until n) {
        val p = px[i]
        tmp[0] = ((p shr 16) and 0xFF) / 255f
        tmp[1] = ((p shr 8) and 0xFF) / 255f
        tmp[2] = (p and 0xFF) / 255f
        lut?.apply(tmp)
        val rr = tmp[0].coerceIn(0f, 1f)
        val gg = tmp[1].coerceIn(0f, 1f)
        val bb = tmp[2].coerceIn(0f, 1f)
        r[i] = rr; g[i] = gg; b[i] = bb
        counts[0][min(SC_BINS - 1, (rr * SC_BINS).toInt())]++
        counts[1][min(SC_BINS - 1, (gg * SC_BINS).toInt())]++
        counts[2][min(SC_BINS - 1, (bb * SC_BINS).toInt())]++
    }
    val mx = max(1f, counts.maxOf { it.max() })
    val hist = Array(3) { c -> FloatArray(SC_BINS) { sqrt(counts[c][it] / mx) } }
    ScData(w, r, g, b, hist)
} catch (e: Exception) {
    null
}

/** Горизонтальные линии 0/25/50/75/100 %. */
private fun DrawScope.scGrid(x0: Float, x1: Float) {
    for (v in listOf(0f, .25f, .5f, .75f, 1f)) {
        val y = size.height - 4f - v * (size.height - 8f)
        drawLine(ScGrid, Offset(x0, y), Offset(x1, y), 1f)
    }
}

private fun DrawScope.scDrawWave(d: ScData, parade: Boolean) {
    val h = size.height
    val n = d.r.size
    fun yv(v: Float) = h - 4f - v * (h - 8f)
    scGrid(0f, size.width)
    if (!parade) {
        val col = VC.Lime.copy(alpha = 0.28f)
        val dw = size.width / d.w + 0.5f
        for (i in 0 until n) {
            val l = 0.2126f * d.r[i] + 0.7152f * d.g[i] + 0.0722f * d.b[i]
            drawRect(col, Offset((i % d.w).toFloat() / d.w * size.width, yv(l)), Size(dw, 1.6f), blendMode = BlendMode.Plus)
        }
    } else {
        val cw = (size.width - 12f) / 3f
        val dw = cw / d.w + 0.5f
        val chans = listOf(d.r, d.g, d.b)
        val cols = listOf(ScRed, ScGreen, ScBlue).map { it.copy(alpha = 0.32f) }
        for (j in 0 until 3) {
            val x0 = j * (cw + 6f)
            for (i in 0 until n) {
                drawRect(cols[j], Offset(x0 + (i % d.w).toFloat() / d.w * cw, yv(chans[j][i])), Size(dw, 1.6f), blendMode = BlendMode.Plus)
            }
        }
    }
}

private fun DrawScope.scDrawVector(d: ScData) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val rad = size.height / 2f - 6.dp.toPx()
    val k = 2f * rad * 0.95f
    fun px(r: Float, g: Float, b: Float) = Offset(
        cx + (-0.1687f * r - 0.3313f * g + 0.5f * b) * k,
        cy - (0.5f * r - 0.4187f * g - 0.0813f * b) * k,
    )
    drawCircle(ScGrid, rad, Offset(cx, cy), style = Stroke(1f))
    drawLine(ScGrid, Offset(cx - rad, cy), Offset(cx + rad, cy), 1f)
    drawLine(ScGrid, Offset(cx, cy - rad), Offset(cx, cy + rad), 1f)
    // Линия тона кожи под углом 123°
    val a = (123.0 * PI / 180.0)
    val skin = Offset(cx + (cos(a) * rad).toFloat(), cy - (sin(a) * rad).toFloat())
    drawLine(Color(0xFFFFB020).copy(alpha = 0.6f), Offset(cx, cy), skin, 1.5f)

    // Точки сначала, подписи поверх
    for (i in d.r.indices) {
        val r = d.r[i]; val g = d.g[i]; val b = d.b[i]
        drawRect(Color(r, g, b, 0.5f), px(r, g, b), Size(2f, 2f), blendMode = BlendMode.Plus)
    }

    val paint = android.graphics.Paint().apply {
        isAntiAlias = true
        textSize = 9.sp.toPx()
        color = android.graphics.Color.argb(115, 255, 255, 255)
    }
    val targets = listOf(
        Triple("R", Triple(1f, 0f, 0f), 0), Triple("Y", Triple(1f, 1f, 0f), 0),
        Triple("G", Triple(0f, 1f, 0f), 0), Triple("C", Triple(0f, 1f, 1f), 0),
        Triple("B", Triple(0f, 0f, 1f), 0), Triple("M", Triple(1f, 0f, 1f), 0),
    )
    val nc = drawContext.canvas.nativeCanvas
    for ((name, c, _) in targets) {
        val p = px(c.first, c.second, c.third)
        drawRect(Color.White.copy(alpha = 0.45f), Offset(p.x - 3f, p.y - 3f), Size(6f, 6f), style = Stroke(1f))
        nc.drawText(name, p.x + 5f, p.y + 3f, paint)
    }
    nc.drawText("кожа", skin.x - 8f, skin.y - 3f, paint)
}

private fun DrawScope.scDrawHist(d: ScData) {
    val w = size.width
    val h = size.height
    for (i in 1..3) drawLine(ScGrid, Offset(w * i / 4f, 0f), Offset(w * i / 4f, h), 1f)
    val cols = listOf(ScRed, ScGreen, ScBlue).map { it.copy(alpha = 0.65f) }
    for (c in 0 until 3) {
        val path = Path().apply {
            moveTo(0f, h)
            for (j in 0 until SC_BINS) {
                lineTo(j / (SC_BINS - 1f) * w, h - d.hist[c][j] * h * 0.95f)
            }
            lineTo(w, h)
            close()
        }
        drawPath(path, cols[c], blendMode = BlendMode.Plus)
    }
}
