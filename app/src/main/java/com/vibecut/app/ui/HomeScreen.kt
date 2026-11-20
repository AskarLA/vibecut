package com.vibecut.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.vibecut.app.model.ProjectSummary
import androidx.compose.ui.platform.LocalContext
import com.vibecut.app.util.keepReadAccess

@Composable
fun HomeScreen(
    isPro: Boolean,
    projects: List<ProjectSummary>,
    onOpenPro: () -> Unit,
    /** Выбранные видео и формат кадра нового проекта. */
    onClipsPicked: (List<Uri>, com.vibecut.app.model.FrameFormat) -> Unit,
    onOpenProject: (String) -> Unit,
    onRenameProject: (String, String) -> Unit,
    onDuplicateProject: (String) -> Unit,
    onDeleteProject: (String) -> Unit,
) {
    // Системный выбор фото и видео: без разрешений на доступ ко всей галерее.
    val context = LocalContext.current
    // Перед выбором видео — формат кадра (9:16, 16:9, свой размер…); запоминается для следующего раза.
    var showNewSheet by remember { mutableStateOf(false) }
    var newFormat by remember { mutableStateOf(com.vibecut.app.model.FrameFormats.load(context)) }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 30)
    ) { uris ->
        // Постоянный доступ, чтобы проект открывался и после перезапуска телефона.
        uris.forEach { context.keepReadAccess(it) }
        if (uris.isNotEmpty()) onClipsPicked(uris, newFormat)
    }
    if (showNewSheet) {
        // Окно поверх всего экрана: главный экран — прокручиваемая колонка, внутри неё панель не легла бы сверху.
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showNewSheet = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            NewProjectSheet(
                initial = newFormat,
                onPickVideos = { f ->
                    newFormat = f
                    showNewSheet = false
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                },
                onDismiss = { showNewSheet = false },
            )
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(VC.Bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Знак VibeCut — тот же, что на иконке и заставке.
            androidx.compose.foundation.Image(
                androidx.compose.ui.res.painterResource(com.vibecut.app.R.drawable.logo_mark), "VibeCut",
                Modifier.size(34.dp),
            )
            Spacer(Modifier.width(9.dp))
            Text("Vibe", color = VC.Fg, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Text("Cut", color = VC.Lime, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            // PRO: у бесплатных — вход на экран подписки, у подписчиков — значок. Пока PRO выключен — кнопки нет.
            if (com.vibecut.app.Features.PRO_ENABLED) Row(
                Modifier.height(36.dp).clip(RoundedCornerShape(50))
                    .border(1.dp, VC.Lime.copy(alpha = .6f), RoundedCornerShape(50))
                    .clickable { onOpenPro() }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.WorkspacePremium, null, tint = VC.Lime, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (isPro) "PRO ✓" else "PRO", color = VC.Lime, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(16.dp))

        Row(
            Modifier
                .fillMaxWidth()
                .height(92.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(VC.Lime)
                .clickable { showNewSheet = true }
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(17.dp)).background(VC.Ink),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.Add, "Новый проект", tint = VC.Lime, modifier = Modifier.size(28.dp)) }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("Новый проект", color = VC.Ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Text("Выберите видео из галереи", color = VC.Ink.copy(alpha = .65f), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }

        Spacer(Modifier.height(28.dp))
        Text("Мои проекты", color = VC.Fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        ProjectsGrid(
            projects = projects,
            onOpen = onOpenProject,
            onRename = onRenameProject,
            onDuplicate = onDuplicateProject,
            onDelete = onDeleteProject,
            onNew = { showNewSheet = true },
        )
        Spacer(Modifier.height(24.dp))
    }
}
