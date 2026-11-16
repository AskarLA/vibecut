package com.vibecut.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.BeatMode
import com.vibecut.app.model.Music

/** Блок «Автобит» внутри панели музыки: режим меток, ручная метка, пересчёт. */
@Composable
fun BeatPanel(music: Music, playheadMusicMs: Long, onChange: (Music) -> Unit, onReanalyze: () -> Unit, onBeatsToMarkers: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        VcSectionTitle("Автобит")
        VcHint("Выберите, какие доли песни считать битами", Modifier.padding(top = 4.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BeatMode.entries.forEach { m -> VcChip(m.title, music.beatMode == m) { onChange(music.withMode(m)) } }
        }
        Text("Битов: ${music.beatsMs.size} · ${music.bpm.toInt()} BPM", color = VC.Mute, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VcButton("◆ Метка у плейхеда", Modifier.weight(1f)) { onChange(music.toggleBeatAt(playheadMusicMs)) }
            VcButton("Пересчитать", Modifier.weight(1f), primary = false) { onReanalyze() }
        }
        VcButton("Биты → маркеры", Modifier.fillMaxWidth().padding(top = 8.dp), primary = false) { onBeatsToMarkers() }
        VcHint("Каждый бит станет отдельным маркером — их можно править и удалять", Modifier.padding(top = 4.dp))
        VcHint("Разрезы и края клипов прилипают к битам", Modifier.padding(top = 4.dp))
    }
}
