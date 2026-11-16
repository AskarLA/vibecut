package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.BeatMode
import com.vibecut.app.model.Music

/** Блок «Автобит» внутри панели музыки: режим меток, ручная метка, пересчёт. */
@Composable
fun BeatPanel(music: Music, playheadMusicMs: Long, onChange: (Music) -> Unit, onReanalyze: () -> Unit, onBeatsToMarkers: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("Автобит", color = VC.Fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BeatMode.entries.forEach { m -> BeatChip(m.title, music.beatMode == m) { onChange(music.withMode(m)) } }
        }
        Text("Битов: ${music.beatsMs.size} · ${music.bpm.toInt()} BPM", color = VC.Mute, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BeatButton("◆ Метка у плейхеда", true, Modifier.weight(1f)) { onChange(music.toggleBeatAt(playheadMusicMs)) }
            BeatButton("Пересчитать", false, Modifier.weight(1f)) { onReanalyze() }
        }
        BeatButton("Биты → маркеры", false, Modifier.fillMaxWidth().padding(top = 8.dp)) { onBeatsToMarkers() }
        Text(
            "Каждый бит станет отдельным маркером — их можно править и удалять", color = VC.Mute, fontSize = 11.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
        Text(
            "Разрезы и края клипов прилипают к битам", color = VC.Mute, fontSize = 11.sp,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun BeatButton(label: String, accent: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
            .background(if (accent) VC.Lime else VC.Card)
            .border(1.dp, if (accent) VC.Lime else VC.Line, RoundedCornerShape(12.dp))
            .clickable { onClick() }.padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (accent) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun BeatChip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(50))
            .background(if (on) VC.Lime else VC.Card)
            .border(1.dp, if (on) VC.Lime else VC.Line, RoundedCornerShape(50))
            .clickable { onClick() }.padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (on) VC.Ink else VC.Fg, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}
