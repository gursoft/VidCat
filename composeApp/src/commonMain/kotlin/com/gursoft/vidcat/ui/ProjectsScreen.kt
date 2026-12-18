package com.gursoft.vidcat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Row
import com.gursoft.vidcat.res.Res
import com.gursoft.vidcat.res.logo_dark
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.withStyle
import com.gursoft.vidcat.engine.FrameProvider
import com.gursoft.vidcat.model.ClipType
import com.gursoft.vidcat.model.FormatPreset
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.model.displayName
import com.gursoft.vidcat.model.formatShort
import com.gursoft.vidcat.t
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(
    projects: List<Project>,
    frames: FrameProvider,
    onOpen: (Project) -> Unit,
    onCreate: (FormatPreset) -> Unit,
    onDuplicate: (Project) -> Unit,
    onDelete: (Project) -> Unit,
) {
    var choosingFormat by remember { mutableStateOf(false) }
    var limitReached by remember { mutableStateOf(false) }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 156.dp),
        modifier = Modifier.fillMaxSize().background(Palette.Slate).windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 32.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(22.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Light-lettered logo with a transparent background, made for the dark screen.
                    androidx.compose.foundation.Image(
                        painter = painterResource(Res.drawable.logo_dark),
                        contentDescription = "VidCat",
                        modifier = Modifier.height(52.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (com.gursoft.vidcat.Pro.isPro) "👑 Pro" else t("👑 Pro'ya Geç", "👑 Go Pro"),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                        color = androidx.compose.ui.graphics.Color(0xFF1C6B4A),
                        modifier = Modifier
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(androidx.compose.ui.graphics.Color(0xFFF8D06E))
                            .clickable { com.gursoft.vidcat.Pro.openPaywall() }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(t("Projeler", "Projects"), style = MaterialTheme.typography.displaySmall, color = Palette.TextHi)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (projects.isEmpty()) t("Henüz proje yok. İlkini oluşturun.", "No projects yet. Create your first one.")
                    else t("Bu cihazda ${projects.size} proje", "${projects.size} projects on this device"),
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextLo,
                )
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) {
                if (com.gursoft.vidcat.Pro.canAddProject(projects.size)) choosingFormat = true else limitReached = true
            }) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f).drawBehind {
                        drawRoundRect(Palette.Rule, cornerRadius = CornerRadius(10.dp.toPx()), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))))
                    },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Add, null, tint = Palette.TextHi, modifier = Modifier.size(28.dp)) }
                Spacer(Modifier.height(8.dp))
                Text(t("Yeni proje", "New project"), style = MaterialTheme.typography.titleSmall, color = Palette.TextHi)
                Text(
                    if (com.gursoft.vidcat.Pro.isPro) t("Önce biçimi seçin", "Pick a format first")
                    else t("${projects.size.coerceAtMost(3)}/${com.gursoft.vidcat.Pro.FREE_PROJECT_LIMIT} ücretsiz proje", "${projects.size.coerceAtMost(3)}/${com.gursoft.vidcat.Pro.FREE_PROJECT_LIMIT} free projects"),
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextLo,
                )
            }
        }
        items(projects, key = { it.id }) { p ->
            ProjectTile(p, frames, onOpen, { if (com.gursoft.vidcat.Pro.canAddProject(projects.size)) onDuplicate(it) else limitReached = true }, onDelete)
        }
    }

    if (limitReached) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { limitReached = false },
            containerColor = Palette.Panel,
            title = { Text(t("Proje sınırına ulaştın", "Project limit reached"), color = Palette.TextHi) },
            text = {
                Text(
                    t(
                        "Ücretsiz sürümde en fazla ${com.gursoft.vidcat.Pro.FREE_PROJECT_LIMIT} proje tutabilirsin. Yeni proje için birini sil ya da sınırsız proje için Pro'ya geç.",
                        "The free version keeps up to ${com.gursoft.vidcat.Pro.FREE_PROJECT_LIMIT} projects. Delete one to start a new project, or go Pro for unlimited projects.",
                    ),
                    color = Palette.TextLo,
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { limitReached = false; com.gursoft.vidcat.Pro.openPaywall() }) {
                    Text(t("👑 Pro'ya Geç", "👑 Go Pro"), color = Palette.Safelight)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { limitReached = false }) { Text(t("Tamam", "OK"), color = Palette.TextHi) }
            },
        )
    }

    if (choosingFormat) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { choosingFormat = false }, sheetState = sheet, containerColor = Palette.Panel) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text(t("Nerede paylaşacaksınız?", "Where will you post it?"), style = MaterialTheme.typography.titleLarge, color = Palette.TextHi)
                Text(t("Biçimi daha sonra Format menüsünden değiştirebilirsiniz.", "You can change it later from Format."), style = MaterialTheme.typography.bodyMedium, color = Palette.TextLo)
                FormatGrid(selected = null) { preset ->
                    choosingFormat = false
                    onCreate(preset)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectTile(p: Project, frames: FrameProvider, onOpen: (Project) -> Unit, onDuplicate: (Project) -> Unit, onDelete: (Project) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(Modifier.clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = { onOpen(p) }, onLongClick = { menu = true })) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
                val first = p.mainTrack?.clips?.firstOrNull() ?: p.allClips().firstOrNull { it.type == ClipType.Video || it.type == ClipType.Image }
                Canvas(Modifier.fillMaxSize()) {
                    frames.version
                    val path = first?.path ?: return@Canvas
                    val img = if (first.type == ClipType.Image) frames.image(path, 320, null) else frames.video(path, first.sourceInMs, 320, null, exact = false)
                    img ?: return@Canvas
                    val s = max(size.width / img.width, size.height / img.height)
                    val w = img.width * s
                    val h = img.height * s
                    drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()), IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Medium)
                }
                if (first == null) Icon(Icons.Rounded.Movie, null, tint = Palette.Rule, modifier = Modifier.align(Alignment.Center).size(32.dp))
                Text(
                    formatShort(p.durationMs),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TabularNums),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(p.name, style = MaterialTheme.typography.titleSmall, color = Palette.TextHi, maxLines = 1)
            Text("${p.format.platform.displayName} ${p.format.label}", style = MaterialTheme.typography.bodySmall, color = Palette.TextLo, maxLines = 1)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Palette.Raised) {
            DropdownMenuItem(text = { Text(t("Aç", "Open")) }, onClick = { menu = false; onOpen(p) })
            DropdownMenuItem(text = { Text(t("Çoğalt", "Duplicate")) }, onClick = { menu = false; onDuplicate(p) })
            DropdownMenuItem(text = { Text(t("Sil", "Delete"), color = Palette.Safelight) }, onClick = { menu = false; onDelete(p) })
        }
    }
}
