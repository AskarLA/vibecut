package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.export.EncoderSupport
import com.vibecut.app.export.ExportCodec
import com.vibecut.app.export.ExportQuality
import com.vibecut.app.export.ExportRes
import com.vibecut.app.export.ExportSettings
import java.util.Locale

/**
 * Окно перед экспортом: разрешение, частота кадров, качество, кодек и примерный размер файла.
 * Что кодировщик телефона не потянет — серое. Выбор запоминается до следующего экспорта.
 * [aiNote] — предупреждение, если в проекте есть тяжёлая нейросеть (экспорт будет дольше).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportSheet(
    /** Формат проекта: размер в подсказке и в итоге — по нему. */
    format: com.vibecut.app.model.FrameFormat = com.vibecut.app.model.FrameFormat.VERTICAL,
    durationMs: Long,
    aiNote: String?,
    onExport: (ExportSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val support = remember { EncoderSupport(context) }
    var s by remember { mutableStateOf(support.fit(ExportSettings.load(context))) }

    Box(
        Modifier.fillMaxSize().background(Color(0xB30E0F0C))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(VC.Panel)
                // Нажатия по самой панели не закрывают её.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Параметры экспорта", color = VC.Fg, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(50)).clickable(onClickLabel = "Закрыть") { onDismiss() },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Rounded.Close, "Закрыть", tint = VC.Mute) }
            }

            VcSectionTitle("Разрешение")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (r in ExportRes.entries) {
                    VcChip(r.label, s.res == r, enabled = support.supports(s.codec, r, 30)) {
                        s = s.copy(res = r).let { n -> if (support.supports(n.codec, r, n.fps)) n else n.copy(fps = 30) }
                    }
                }
            }
            val (ow, oh) = com.vibecut.app.model.FrameFormats.exportSize(format, s.res.w)
            VcHint(if (s.res.ordinal >= ExportRes.K2.ordinal) "$ow×$oh — чётче, но экспорт дольше и файл заметно больше" else "$ow×$oh · ${com.vibecut.app.model.FrameFormats.label(format)}")

            VcSectionTitle("Частота кадров")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in ExportSettings.FPS) {
                    VcChip("$f", s.fps == f, enabled = support.supports(s.codec, s.res, f)) { s = s.copy(fps = f) }
                }
            }
            VcHint(if (s.fps >= 50) "Плавнее, если видео снято в 60 к/с; из 30 к/с больше кадров не станет" else "30 — как в TikTok и Reels, 24 — «киношно»")

            VcSectionTitle("Качество")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (q in ExportQuality.entries) VcChip(q.label, s.quality == q) { s = s.copy(quality = q) }
            }

            VcSectionTitle("Кодек")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in ExportCodec.entries) {
                    VcChip(c.label, s.codec == c, enabled = support.supports(c)) { s = support.fit(s.copy(codec = c)) }
                }
            }
            VcHint(s.codec.hint)

            // Итог: размер файла и битрейт — чтобы было видно, что меняет каждый выбор.
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(VC.Card).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.summary, color = VC.Fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(String.format(Locale.US, "%.1f Мбит/с", s.videoBitrate / 1_000_000f), color = VC.Mute, fontSize = 12.sp)
                }
                Text("≈ ${sizeLabel(s.estimateBytes(durationMs))}", color = VC.Lime, fontFamily = FontFamily.Monospace, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            if (aiNote != null) {
                // Слоумо нейросетью — самое долгое при экспорте: даём выбрать скорость или чёткость.
                VcSectionTitle("Нейросеть RIFE")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VcChip("Быстро", s.aiFast) { s = s.copy(aiFast = true) }
                    VcChip("Качественно", !s.aiFast) { s = s.copy(aiFast = false) }
                }
                VcHint(aiNote + if (s.aiFast) " «Быстро» — примерно вдвое быстрее, кадры чуть мягче." else " «Качественно» — чётче, но примерно вдвое дольше.")
            }

            VcButton(
                "Экспортировать",
                Modifier.fillMaxWidth().height(52.dp),
            ) {
                ExportSettings.save(context, s)
                onExport(s)
            }
        }
    }
}

private fun sizeLabel(bytes: Long): String {
    val mb = bytes / 1_048_576f
    return if (mb >= 1024f) String.format(Locale.US, "%.1f ГБ", mb / 1024f) else "${mb.toInt().coerceAtLeast(1)} МБ"
}
