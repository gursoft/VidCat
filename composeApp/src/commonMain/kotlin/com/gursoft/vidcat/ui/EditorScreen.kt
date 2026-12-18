package com.gursoft.vidcat.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.gursoft.vidcat.editor.Edge
import com.gursoft.vidcat.editor.EditorState
import com.gursoft.vidcat.editor.Panel
import com.gursoft.vidcat.editor.PickedMedia
import com.gursoft.vidcat.engine.AudioCache
import com.gursoft.vidcat.engine.FrameProvider
import com.gursoft.vidcat.engine.PreviewAudio
import com.gursoft.vidcat.model.Clip
import com.gursoft.vidcat.model.ClipType
import com.gursoft.vidcat.model.TrackKind
import com.gursoft.vidcat.model.displayName
import com.gursoft.vidcat.model.formatTimecode
import com.gursoft.vidcat.platform.PickKind
import com.gursoft.vidcat.platform.Platform
import com.gursoft.vidcat.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class AddTarget { Main, Layer, Audio }

@Composable
fun EditorScreen(
    state: EditorState,
    platform: Platform,
    frames: FrameProvider,
    audio: AudioCache,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val previewAudio = remember { PreviewAudio(platform, audio, scope) }
    var showExport by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }

    fun pick(target: AddTarget) {
        state.playing = false
        platform.pickMedia(if (target == AddTarget.Audio) PickKind.Audio else PickKind.Visual) { paths ->
            if (paths.isEmpty()) return@pickMedia
            importing = true
            scope.launch {
                val items = paths.mapNotNull { p -> platform.probe(p)?.let { PickedMedia(p, it) } }
                when (target) {
                    AddTarget.Main -> state.addToMain(items)
                    AddTarget.Layer -> state.addOverlay(items)
                    AddTarget.Audio -> state.addAudio(items)
                }
                if (items.size < paths.size) state.message = t("Bazı dosyalar açılamadı", "Some files couldn't be opened")
                importing = false
            }
        }
    }

    LaunchedEffect(state.project) { previewAudio.update(state.project) }

    // Playback clock, audio and frame prefetch
    LaunchedEffect(state.playing) {
        if (!state.playing) {
            previewAudio.pause()
            return@LaunchedEffect
        }
        previewAudio.play(state.timeMs)
        var last = withFrameMillis { it }
        var prefetchAt = 0L
        while (state.playing) {
            val now = withFrameMillis { it }
            state.timeMs = (state.timeMs + (now - last)).coerceAtMost(state.durationMs)
            last = now
            if (!platform.sequentialFrames && now - prefetchAt > 120) {
                prefetchAt = now
                val ahead = state.timeMs + 250
                state.project.tracks.filter { it.kind == TrackKind.Visual && !it.hidden }.forEach { tr ->
                    tr.clips.filter { it.type == ClipType.Video && it.contains(ahead) }.forEach { c ->
                        frames.prefetch(c.path!!, c.sourceAt(ahead), 720, c.chroma.takeIf { k -> k.enabled })
                    }
                }
            }
            if (state.timeMs >= state.durationMs) state.playing = false
        }
        previewAudio.pause()
    }

    LaunchedEffect(state.message) {
        if (state.message != null) {
            delay(2400)
            state.message = null
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Palette.Slate)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        val landscape = maxWidth > maxHeight
        val availableHeight = maxHeight
        if (!landscape) {
            Column(Modifier.fillMaxSize()) {
                TopBar(state, onBack, { renaming = true }, { state.playing = false; showExport = true })
                PreviewView(state, frames, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp))
                Transport(state)
                Timeline(state, frames, audio, Modifier.fillMaxWidth().height(if (availableHeight < 700.dp) 170.dp else 210.dp))
                HorizontalDivider(color = Palette.Rule, thickness = 1.dp)
                ToolArea(state, landscape = false, onPick = ::pick)
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                TopBar(state, onBack, { renaming = true }, { state.playing = false; showExport = true })
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        PreviewView(state, frames, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp))
                        Transport(state)
                    }
                    Column(Modifier.width(340.dp).fillMaxHeight().background(Palette.Panel)) {
                        ToolArea(state, landscape = true, onPick = ::pick)
                    }
                }
                HorizontalDivider(color = Palette.Rule, thickness = 1.dp)
                Timeline(state, frames, audio, Modifier.fillMaxWidth().height((availableHeight * 0.34f).coerceIn(130.dp, 220.dp)))
            }
        }

        AnimatedVisibility(
            visible = state.message != null || importing,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp),
        ) {
            Row(
                Modifier.background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (importing) CircularProgressIndicator(Modifier.size(16.dp), color = Palette.TextHi, strokeWidth = 2.dp)
                Text(if (importing) t("İçe aktarılıyor…", "Importing…") else state.message.orEmpty(), color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    if (showExport) ExportSheet(state.project, platform, audio, onDismiss = { showExport = false })

    if (renaming) {
        var name by remember { mutableStateOf(state.project.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(t("Projeyi yeniden adlandır", "Rename project")) },
            text = { PanelField(name, t("Ad", "Name")) { name = it } },
            confirmButton = { TextButton(onClick = { state.rename(name); renaming = false }) { Text(t("Kaydet", "Save")) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(t("Vazgeç", "Cancel")) } },
            containerColor = Palette.Panel,
        )
    }
}

@Composable
private fun TopBar(state: EditorState, onBack: () -> Unit, onRename: () -> Unit, onExport: () -> Unit) {
    val p = state.project
    Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("Projelere dön", "Back to projects"), tint = Palette.TextHi) }
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            TextButton(onClick = onRename, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp), modifier = Modifier.height(24.dp)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, color = Palette.TextHi, maxLines = 1)
            }
            Text("${p.format.platform.displayName} ${p.format.label}, ${p.width}×${p.height}, ${p.fps} fps", style = MaterialTheme.typography.bodySmall, color = Palette.TextLo, maxLines = 1)
        }
        Button(
            onClick = onExport,
            enabled = p.durationMs > 0,
            colors = ButtonDefaults.buttonColors(containerColor = Palette.Safelight, contentColor = Color.White),
        ) { Text(t("Dışa aktar", "Export"), style = MaterialTheme.typography.labelLarge) }
    }
}

@Composable
private fun Transport(state: EditorState) {
    // Light on the dark background; disabled ones stay visible but clearly dimmer.
    val bright = IconButtonDefaults.iconButtonColors(contentColor = Palette.TextHi, disabledContentColor = Palette.TextLo.copy(alpha = 0.45f))
    Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp)) {
        Row(Modifier.align(Alignment.CenterStart)) {
            IconButton(onClick = state::undo, enabled = state.canUndo, colors = bright) { Icon(Icons.AutoMirrored.Rounded.Undo, t("Geri al", "Undo"), Modifier.size(26.dp)) }
            IconButton(onClick = state::redo, enabled = state.canRedo, colors = bright) { Icon(Icons.AutoMirrored.Rounded.Redo, t("Yinele", "Redo"), Modifier.size(26.dp)) }
        }
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { state.stepFrame(-1) }, colors = bright) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, t("Önceki kare", "Previous frame"), Modifier.size(30.dp)) }
            IconButton(
                onClick = state::togglePlay,
                modifier = Modifier.size(46.dp),
                colors = IconButtonDefaults.iconButtonColors(containerColor = Palette.TextHi, contentColor = Palette.Slate),
            ) {
                Icon(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.playing) t("Duraklat", "Pause") else t("Oynat", "Play"), Modifier.size(28.dp))
            }
            IconButton(onClick = { state.stepFrame(1) }, colors = bright) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, t("Sonraki kare", "Next frame"), Modifier.size(30.dp)) }
        }
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp), horizontalAlignment = Alignment.End) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Palette.TextHi)) { append(formatTimecode(state.timeMs, state.project.fps)) }
                    withStyle(SpanStyle(color = Palette.TextLo)) { append(" / ${formatTimecode(state.durationMs, state.project.fps)}") }
                },
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TabularNums),
            )
            Row {
                IconButton(onClick = { state.zoomDpPerSec = (state.zoomDpPerSec / 1.5f).coerceAtLeast(6f) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.ZoomOut, t("Uzaklaştır", "Zoom out"), tint = Palette.TextHi, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { state.zoomDpPerSec = (state.zoomDpPerSec * 1.5f).coerceAtMost(800f) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.ZoomIn, t("Yakınlaştır", "Zoom in"), tint = Palette.TextHi, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun ToolArea(state: EditorState, landscape: Boolean, onPick: (AddTarget) -> Unit) {
    val panel = state.panel
    val showPanel = panel != null && (panel == Panel.Transition || panel == Panel.Format || panel == Panel.Stickers || panel == Panel.Tickers || state.selected != null)
    Column(Modifier.fillMaxWidth().background(Palette.Panel)) {
        if (showPanel && panel != null) {
            Column(
                (if (landscape) Modifier.weight(1f) else Modifier.heightIn(max = 230.dp))
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) { PanelContent(state, panel) }
            HorizontalDivider(color = Palette.Rule, thickness = 1.dp)
        } else if (landscape) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
                Text(
                    state.selected?.let { t("Seçili: ${it.label.ifBlank { it.text }}", "Selected: ${it.label.ifBlank { it.text }}") }
                        ?: t("Bir klibe dokunun veya aşağıdan ekleyin", "Tap a clip or add something below"),
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextLo,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val clip = state.selected
            fun toggle(p: Panel) { state.panel = if (state.panel == p) null else p }
            when {
                state.selectedTransitionId != null -> {
                    ToolButton(Icons.Rounded.Close, t("Bitti", "Done"), { state.select(null) })
                }
                clip == null -> {
                    ToolButton(Icons.Rounded.VideoLibrary, t("Medya", "Media"), { onPick(AddTarget.Main) })
                    ToolButton(Icons.Rounded.Layers, t("Katman ekle", "Add layer"), { onPick(AddTarget.Layer) })
                    ToolButton(Icons.Rounded.MusicNote, t("Müzik", "Music"), { onPick(AddTarget.Audio) }, tint = Palette.AudioLane)
                    ToolButton(Icons.Rounded.TextFields, t("Metin", "Text"), { state.addText(); state.panel = Panel.EditText }, tint = Palette.TextLane)
                    ToolButton(Icons.Rounded.EmojiEmotions, t("Çıkartma", "Sticker"), { toggle(Panel.Stickers) }, tint = Palette.StickerLane, active = panel == Panel.Stickers)
                    ToolButton(Icons.Rounded.Subtitles, t("Band", "Band"), { toggle(Panel.Tickers) }, tint = Palette.TickerLane, active = panel == Panel.Tickers)
                    ToolButton(Icons.Rounded.AspectRatio, t("Format", "Format"), { toggle(Panel.Format) }, active = panel == Panel.Format)
                }
                else -> ClipTools(state, clip, ::toggle)
            }
        }
    }
}

@Composable
private fun ClipTools(state: EditorState, clip: Clip, toggle: (Panel) -> Unit) {
    val panel = state.panel
    val track = state.selectedTrack
    val main = track?.main == true
    val overlayVisual = !main && clip.isVisual
    val isMedia = clip.type == ClipType.Video || clip.type == ClipType.Image
    val sound = clip.type == ClipType.Audio || (clip.type == ClipType.Video && clip.hasAudio)

    ToolButton(Icons.Rounded.Close, t("Bitti", "Done"), { state.select(null) })
    Box(Modifier.width(1.dp).height(36.dp).background(Palette.Rule))
    when (clip.type) {
        ClipType.Text -> {
            ToolButton(Icons.Rounded.Edit, t("Düzenle", "Edit"), { toggle(Panel.EditText) }, active = panel == Panel.EditText)
            ToolButton(Icons.Rounded.Palette, t("Stil", "Style"), { toggle(Panel.TextStyle) }, active = panel == Panel.TextStyle)
        }
        ClipType.Ticker -> ToolButton(Icons.Rounded.Edit, t("Düzenle", "Edit"), { toggle(Panel.TickerEdit) }, active = panel == Panel.TickerEdit)
        ClipType.Sticker -> ToolButton(Icons.Rounded.Edit, t("Düzenle", "Edit"), { toggle(Panel.StickerEdit) }, active = panel == Panel.StickerEdit)
        else -> {}
    }
    ToolButton(Icons.Rounded.ContentCut, t("Böl", "Split"), state::split, enabled = state.canSplit)
    ToolButton(Icons.Rounded.Link, t("Birleştir", "Merge"), state::mergeWithNext)
    ToolButton(Icons.Rounded.SkipPrevious, t("Başını kırp", "Trim start"), { state.trimToPlayhead(Edge.Start) })
    ToolButton(Icons.Rounded.SkipNext, t("Sonunu kırp", "Trim end"), { state.trimToPlayhead(Edge.End) })
    if (clip.type == ClipType.Video || clip.type == ClipType.Audio) {
        ToolButton(Icons.Rounded.Speed, t("Hız", "Speed"), { toggle(Panel.Speed) }, active = panel == Panel.Speed)
    }
    if (sound) {
        ToolButton(Icons.AutoMirrored.Rounded.VolumeUp, t("Ses", "Volume"), { toggle(Panel.Volume) }, active = panel == Panel.Volume, tint = Palette.AudioLane)
        ToolButton(Icons.Rounded.Equalizer, t("Ekolayzır", "Equalizer"), { toggle(Panel.Equalizer) }, active = panel == Panel.Equalizer, tint = Palette.AudioLane)
    }
    if (clip.type == ClipType.Video && clip.hasAudio && !clip.audio.muted) {
        ToolButton(Icons.Rounded.Audiotrack, t("Sesi ayır", "Detach audio"), state::detachAudio, tint = Palette.AudioLane)
    }
    if (isMedia) {
        ToolButton(Icons.Rounded.AutoAwesome, t("Filtre", "Filter"), { toggle(Panel.Filter) }, active = panel == Panel.Filter)
        ToolButton(Icons.Rounded.Wallpaper, t("Yeşil ekran", "Green screen"), { toggle(Panel.Chroma) }, active = panel == Panel.Chroma, pro = true)
    }
    if (clip.isVisual) {
        ToolButton(Icons.Rounded.OpenWith, t("Dönüştür", "Transform"), { toggle(Panel.Transform) }, active = panel == Panel.Transform)
    }
    if (main && isMedia) {
        ToolButton(Icons.Rounded.Layers, t("Katmana taşı", "To a layer"), { state.moveMainToLayer() })
    }
    if (overlayVisual && isMedia) {
        ToolButton(Icons.Rounded.VideoLibrary, t("Ana videoya al", "To main video"), { state.moveLayerToMain() })
    }
    if (overlayVisual) {
        ToolButton(Icons.Rounded.Animation, t("Animasyon", "Animation"), { toggle(Panel.Animation) }, active = panel == Panel.Animation)
        ToolButton(Icons.Rounded.FlipToFront, t("Öne al", "Forward"), { state.moveLayer(up = true) })
        ToolButton(Icons.Rounded.FlipToBack, t("Geri al", "Backward"), { state.moveLayer(up = false) })
    }
    if (main && track != null && track.clips.lastOrNull()?.id != clip.id) {
        ToolButton(Icons.Rounded.SwapHoriz, t("Geçiş", "Transition"), {
            val id = clip.id
            state.select(null)
            state.selectedTransitionId = id
            state.panel = Panel.Transition
        })
    }
    ToolButton(Icons.Rounded.ContentCopy, t("Çoğalt", "Duplicate"), state::duplicate)
    ToolButton(Icons.Rounded.DeleteOutline, t("Sil", "Delete"), state::delete, tint = Palette.Safelight)
}
