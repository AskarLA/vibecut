package com.vibecut.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibecut.app.model.AdjustLayer

/** Дорожка корректирующих слоёв над видео: блоки по времени, как у текста. */
@Composable
fun AdjustTrackRow(
    layers: List<AdjustLayer>,
    selectedId: Long?,
    dpPerMs: Dp,
    totalMs: Long,
    titleOf: (AdjustLayer) -> String,
    onTap: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.width(dpPerMs * totalMs.toFloat()).height(28.dp)) {
        layers.forEach { l ->
            val selected = l.id == selectedId
            val shape = RoundedCornerShape(8.dp)
            Row(
                Modifier
                    .offset(x = dpPerMs * l.atMs.toFloat())
                    .width(dpPerMs * (l.endMs - l.atMs).toFloat())
                    .height(28.dp)
                    .clip(shape)
                    .background(Brush.horizontalGradient(listOf(VC.Lime, VC.Aud)))
                    .then(if (selected) Modifier.border(2.dp, VC.Fg, shape) else Modifier)
                    .clickable { onTap(l.id) }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Palette, null, tint = VC.Ink, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    titleOf(l), color = VC.Ink, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
