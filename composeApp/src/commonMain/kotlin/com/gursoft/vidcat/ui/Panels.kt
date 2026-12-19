@file:OptIn(ExperimentalLayoutApi::class)

package com.gursoft.vidcat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gursoft.vidcat.editor.EditorState
import com.gursoft.vidcat.editor.Panel
import com.gursoft.vidcat.model.AccentColors
import com.gursoft.vidcat.model.AnimType
import com.gursoft.vidcat.model.AudioFx
import com.gursoft.vidcat.model.BackgroundMode
import com.gursoft.vidcat.model.CanvasFit
import com.gursoft.vidcat.model.ChromaKey
import com.gursoft.vidcat.model.Clip
import com.gursoft.vidcat.model.ColorAdjust
import com.gursoft.vidcat.model.EmojiSets
import com.gursoft.vidcat.model.FilterPreset
import com.gursoft.vidcat.model.FontChoice
import com.gursoft.vidcat.model.FormatPreset
import com.gursoft.vidcat.model.Network
import com.gursoft.vidcat.model.StickerKind
import com.gursoft.vidcat.model.TextColors
import androidx.compose.material.icons.rounded.GraphicEq
import com.gursoft.vidcat.model.TickerTemplate
import com.gursoft.vidcat.model.Transform
import com.gursoft.vidcat.model.TransitionType
import com.gursoft.vidcat.model.VoiceEffect
import com.gursoft.vidcat.model.displayName
import com.gursoft.vidcat.model.formatSeconds
import com.gursoft.vidcat.t
import kotlin.math.roundToInt

/** Content of the open panel above (portrait) or beside (landscape) the tool rail. */
@Composable
fun PanelContent(state: EditorState, panel: Panel) {
    val clip = state.selected
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        when (panel) {
            Panel.Format -> FormatPanel(state)
            Panel.Stickers -> StickersPanel(state)
            Panel.Tickers -> TickersPanel(state)
            Panel.Transition -> TransitionPanel(state)
            Panel.AddText -> {}
            else -> if (clip != null) ClipPanel(state, clip, panel)
        }
    }
}

@Composable
private fun ClipPanel(state: EditorState, clip: Clip, panel: Panel) {
    // One undo step per panel session for live edits (typing, sliders).
    var checkpointed by remember(clip.id, panel) { mutableStateOf(false) }
    val begin = { if (!checkpointed) { state.checkpoint(); checkpointed = true } }
    fun live(change: (Clip) -> Clip) = state.updateClip(clip.id, record = false, change = change)
    fun once(change: (Clip) -> Clip) = state.updateClip(clip.id, change = change)

    when (panel) {
        Panel.EditText -> {
            PanelField(clip.text, t("Metin", "Text"), singleLine = false) { v -> begin(); live { it.copy(text = v) } }
        }
        Panel.TextStyle -> {
            val look = clip.look
            SectionLabel(t("Yazı tipi", "Font"))
            ChoiceRow(FontChoice.entries, look.font, { it.label }, { f -> once { it.copy(look = it.look.copy(font = f)) } })
            SectionLabel(t("Renk", "Color"))
            ColorDots(TextColors, look.color) { c -> once { it.copy(look = it.look.copy(color = c)) } }
            LabeledSlider(t("Boyut", "Size"), look.size, 0.3f..3f, { "${(it * 100).roundToInt()}%" }, begin, { v -> live { it.copy(look = it.look.copy(size = v)) } })
            SwitchRow(t("Kalın", "Bold"), look.bold) { b -> once { it.copy(look = it.look.copy(bold = b)) } }
            SwitchRow(t("Kontur", "Outline"), look.outline) { b -> once { it.copy(look = it.look.copy(outline = b)) } }
            SwitchRow(t("Gölge", "Shadow"), look.shadow) { b -> once { it.copy(look = it.look.copy(shadow = b)) } }
            SwitchRow(t("Arka plan", "Background"), look.backgroundOn) { b -> once { it.copy(look = it.look.copy(backgroundOn = b)) } }
            if (look.backgroundOn) {
                ColorDots(listOf(0xCC000000, 0xE6FFFFFF) + AccentColors, look.background) { c -> once { it.copy(look = it.look.copy(background = c)) } }
                Spacer(Modifier.height(8.dp))
            }
        }
        Panel.Speed -> {
            SectionLabel(t("Hız", "Speed"))
            ChoiceRow(listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f), clip.speed, ::speedText, state::setSpeed)
            SwitchRow(t("Ters oynat", "Play in reverse") + if (com.gursoft.vidcat.Pro.isPro) "" else " 👑", clip.reversed) {
                // Turning reverse off stays free, so a project made earlier can always be undone.
                if (clip.reversed) state.toggleReverse() else com.gursoft.vidcat.Pro.gate { state.toggleReverse() }
            }
            Text(
                t("Süre: ${formatSeconds(clip.durationMs)}", "Length: ${formatSeconds(clip.durationMs)}"),
                style = MaterialTheme.typography.bodySmall, color = Palette.TextLo,
            )
        }
        Panel.Volume -> {
            val a = clip.audio
            LabeledSlider(t("Ses düzeyi", "Volume"), a.volume, 0f..2f, { "${(it * 100).roundToInt()}%" }, begin, { v -> live { it.copy(audio = it.audio.copy(volume = v)) } }, Palette.AudioLane)
            LabeledSlider(t("Açılış", "Fade in"), a.fadeInMs / 1000f, 0f..5f, { "${(it * 10).roundToInt() / 10f}s" }, begin, { v -> live { it.copy(audio = it.audio.copy(fadeInMs = (v * 1000).toLong())) } }, Palette.AudioLane)
            LabeledSlider(t("Kapanış", "Fade out"), a.fadeOutMs / 1000f, 0f..5f, { "${(it * 10).roundToInt() / 10f}s" }, begin, { v -> live { it.copy(audio = it.audio.copy(fadeOutMs = (v * 1000).toLong())) } }, Palette.AudioLane)
            SwitchRow(t("Sessiz", "Mute"), a.muted) { m -> once { it.copy(audio = it.audio.copy(muted = m)) } }
        }
        Panel.Equalizer -> {
            val a = clip.audio
            SectionLabel(t("Hazır ayar", "Preset"))
            val presets = listOf(
                t("Düz", "Flat") to Triple(0f, 0f, 0f),
                t("Bas", "Bass boost") to Triple(8f, 0f, -1f),
                t("Vokal", "Vocal") to Triple(-3f, 5f, 2f),
                t("Tiz", "Treble") to Triple(-2f, 0f, 7f),
                t("Sıcak", "Warm") to Triple(4f, 1f, -4f),
                t("Podcast", "Podcast") to Triple(-4f, 4f, 3f),
            )
            ChoiceRow(presets, presets.firstOrNull { it.second == Triple(a.bassDb, a.midDb, a.trebleDb) }, { it.first }, { p ->
                once { it.copy(audio = it.audio.copy(bassDb = p.second.first, midDb = p.second.second, trebleDb = p.second.third)) }
            })
            Spacer(Modifier.height(6.dp))
            LabeledSlider(t("Bas", "Bass"), a.bassDb, -12f..12f, ::db, begin, { v -> live { it.copy(audio = it.audio.copy(bassDb = v.roundToInt().toFloat())) } }, Palette.AudioLane)
            LabeledSlider(t("Orta", "Mid"), a.midDb, -12f..12f, ::db, begin, { v -> live { it.copy(audio = it.audio.copy(midDb = v.roundToInt().toFloat())) } }, Palette.AudioLane)
            LabeledSlider(t("Tiz", "Treble"), a.trebleDb, -12f..12f, ::db, begin, { v -> live { it.copy(audio = it.audio.copy(trebleDb = v.roundToInt().toFloat())) } }, Palette.AudioLane)
            SectionLabel(t("Ses efekti", "Voice effect"))
            ChoiceRow(VoiceEffect.entries, a.voice, { it.label }, { v -> once { it.copy(audio = it.audio.copy(voice = v)) } }, pro = { it.isPro })
            Spacer(Modifier.height(8.dp))
        }
        Panel.Filter -> {
            val adj = clip.adjust
            // The library opens as soon as the Filter tool is picked, like the transition window.
            var library by remember(clip.id) { mutableStateOf(true) }
            if (library) FilterLibrary(clip, { f -> once { it.copy(adjust = it.adjust.copy(filter = f)) } }) { library = false }
            SectionLabel(t("Filtre", "Filter"))
            LibraryRow(adj.filter.label, t("Filtreleri aç", "Open filters"), { library = true },
                onRemove = if (adj.filter != FilterPreset.None) ({ once { it.copy(adjust = it.adjust.copy(filter = FilterPreset.None)) } }) else null)
            Spacer(Modifier.height(6.dp))
            LabeledSlider(t("Parlaklık", "Brightness"), adj.brightness, -1f..1f, ::pct, begin, { v -> live { it.copy(adjust = it.adjust.copy(brightness = v)) } })
            LabeledSlider(t("Kontrast", "Contrast"), adj.contrast, -1f..1f, ::pct, begin, { v -> live { it.copy(adjust = it.adjust.copy(contrast = v)) } })
            LabeledSlider(t("Doygunluk", "Saturation"), adj.saturation, -1f..1f, ::pct, begin, { v -> live { it.copy(adjust = it.adjust.copy(saturation = v)) } })
            LabeledSlider(t("Sıcaklık", "Warmth"), adj.warmth, -1f..1f, ::pct, begin, { v -> live { it.copy(adjust = it.adjust.copy(warmth = v)) } })
            SmallAction(Icons.Rounded.RestartAlt, t("Sıfırla", "Reset"), { once { it.copy(adjust = ColorAdjust()) } })
            Spacer(Modifier.height(8.dp))
        }
        Panel.Chroma -> {
            val k = clip.chroma
            SwitchRow(t("Yeşil ekranı kaldır", "Remove green screen"), k.enabled) { e -> once { it.copy(chroma = it.chroma.copy(enabled = e)) } }
            SectionLabel(t("Silinecek renk", "Color to remove"))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ColorDots(listOf(0xFF00B140, 0xFF00FF00, 0xFF0047BB, k.color).distinct(), k.color) { c -> once { it.copy(chroma = it.chroma.copy(enabled = true, color = c)) } }
                SmallAction(Icons.Rounded.Colorize, t("Görüntüden seç", "Pick from video"), { state.eyedropper = true })
            }
            Spacer(Modifier.height(6.dp))
            LabeledSlider(t("Benzerlik", "Similarity"), k.similarity, 0f..1f, ::pct0, begin, { v -> live { it.copy(chroma = it.chroma.copy(similarity = v)) } }, Palette.AudioLane)
            LabeledSlider(t("Yumuşaklık", "Smoothness"), k.smoothness, 0f..1f, ::pct0, begin, { v -> live { it.copy(chroma = it.chroma.copy(smoothness = v)) } }, Palette.AudioLane)
            LabeledSlider(t("Taşma", "Spill"), k.spill, 0f..1f, ::pct0, begin, { v -> live { it.copy(chroma = it.chroma.copy(spill = v)) } }, Palette.AudioLane)
            Text(
                t("İpucu: Yeşil ekranlı videoyu Katman olarak ekleyin, arkasına ana videoyu koyun.", "Tip: add the green-screen video as a Layer above your main video."),
                style = MaterialTheme.typography.bodySmall, color = Palette.TextLo, modifier = Modifier.padding(vertical = 6.dp),
            )
        }
        Panel.Transform -> {
            val tf = clip.transform
            LabeledSlider(t("Boyut", "Scale"), tf.scale, 0.05f..4f, { "${(it * 100).roundToInt()}%" }, begin, { v -> live { it.copy(transform = it.transform.copy(scale = v)) } })
            LabeledSlider(t("Döndür", "Rotate"), ((tf.rotation % 360f) + 540f) % 360f - 180f, -180f..180f, { "${it.roundToInt()}°" }, begin, { v -> live { it.copy(transform = it.transform.copy(rotation = v)) } })
            LabeledSlider(t("Opaklık", "Opacity"), tf.opacity, 0f..1f, ::pct0, begin, { v -> live { it.copy(transform = it.transform.copy(opacity = v)) } })
            SwitchRow(t("Yatay çevir", "Flip horizontally"), tf.flipH) { f -> once { it.copy(transform = it.transform.copy(flipH = f)) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                SmallAction(Icons.Rounded.CenterFocusStrong, t("Ortala", "Center"), { once { it.copy(transform = it.transform.copy(x = 0.5f, y = 0.5f)) } })
                SmallAction(Icons.Rounded.RestartAlt, t("Sıfırla", "Reset"), { once { it.copy(transform = Transform(y = it.ticker?.defaultY ?: 0.5f)) } })
            }
        }
        Panel.Animation -> {
            val a = clip.anim
            // Opens on the In animations as soon as the Animation tool is picked.
            var library by remember(clip.id) { mutableStateOf<Boolean?>(true) }
            library?.let { entering ->
                AnimationLibrary(clip, entering, { library = it }, { v ->
                    once { it.copy(anim = if (entering) it.anim.copy(inType = v) else it.anim.copy(outType = v)) }
                }) { library = null }
            }
            SectionLabel(t("Giriş", "In"))
            LibraryRow(a.inType.label, t("Animasyonları aç", "Open animations"), { library = true },
                onRemove = if (a.inType != AnimType.None) ({ once { it.copy(anim = it.anim.copy(inType = AnimType.None)) } }) else null)
            LabeledSlider(t("Süre", "Length"), a.inMs / 1000f, 0.1f..3f, ::secs, begin, { v -> live { it.copy(anim = it.anim.copy(inMs = (v * 1000).toLong())) } })
            SectionLabel(t("Çıkış", "Out"))
            LibraryRow(a.outType.label, t("Animasyonları aç", "Open animations"), { library = false },
                onRemove = if (a.outType != AnimType.None) ({ once { it.copy(anim = it.anim.copy(outType = AnimType.None)) } }) else null)
            LabeledSlider(t("Süre", "Length"), a.outMs / 1000f, 0.1f..3f, ::secs, begin, { v -> live { it.copy(anim = it.anim.copy(outMs = (v * 1000).toLong())) } })
        }
        Panel.TickerEdit -> {
            PanelField(clip.text, t("Başlık / metin", "Headline / text"), singleLine = false) { v -> begin(); live { it.copy(text = v) } }
            PanelField(clip.subText, t("Etiket", "Label")) { v -> begin(); live { it.copy(subText = v) } }
            SectionLabel(t("Renk", "Color"))
            ColorDots(AccentColors, clip.accent) { c -> once { it.copy(accent = c) } }
            SectionLabel(t("Şablon", "Template"))
            ChoiceRow(TickerTemplate.entries, clip.ticker, { it.label }, { tt -> once { it.copy(ticker = tt, label = tt.label) } })
            Spacer(Modifier.height(8.dp))
        }
        Panel.StickerEdit -> {
            val kind = clip.sticker
            if (kind == StickerKind.Location || kind == StickerKind.Date || kind == StickerKind.Time || kind == StickerKind.Subscribe) {
                PanelField(clip.text, t("Metin", "Text")) { v -> begin(); live { it.copy(text = v) } }
            }
            if (kind == StickerKind.Location || kind == StickerKind.Date || kind == StickerKind.Time) {
                SectionLabel(t("Stil", "Style"))
                ChoiceRow(listOf(0, 1, 2), clip.style % 3, { "${it + 1}" }, { s -> once { it.copy(style = s) } })
            }
            if (kind == StickerKind.Arrow) {
                SectionLabel(t("Renk", "Color"))
                ColorDots(AccentColors, clip.accent) { c -> once { it.copy(accent = c) } }
            }
            if (kind == StickerKind.Emoji) {
                SectionLabel(t("Emoji değiştir", "Change emoji"))
                EmojiGrid { e -> once { it.copy(text = e, label = e) } }
            }
        }
        else -> {}
    }
}

private fun db(v: Float) = "${if (v > 0) "+" else ""}${v.roundToInt()} dB"
private fun pct(v: Float) = "${if (v > 0) "+" else ""}${(v * 100).roundToInt()}"
private fun pct0(v: Float) = "${(v * 100).roundToInt()}%"
internal fun secs(v: Float) = "${(v * 10).roundToInt() / 10f}s"

@Composable
fun PanelField(value: String, label: String, singleLine: Boolean = true, keyboardType: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        maxLines = 4,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Palette.TextHi, unfocusedBorderColor = Palette.Rule,
            focusedLabelColor = Palette.TextHi, unfocusedLabelColor = Palette.TextLo, cursorColor = Palette.Safelight,
        ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

@Composable
private fun TransitionPanel(state: EditorState) {
    val id = state.selectedTransitionId ?: return
    val clip = state.project.mainTrack?.clips?.firstOrNull { it.id == id } ?: return
    val tr = clip.transition
    var dur by remember(id) { mutableStateOf(tr.durationMs / 1000f) }
    // The library opens by itself on a cut that has no transition yet.
    var library by remember(id) { mutableStateOf(tr.type == TransitionType.None) }
    if (library) TransitionPicker(state, id) { library = false }
    SectionLabel(t("Geçiş efekti", "Transition"))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
        Text(tr.type.label, style = MaterialTheme.typography.titleMedium, color = Palette.TextHi, modifier = Modifier.weight(1f))
        SmallAction(Icons.Rounded.SwapHoriz, t("Geçişleri aç", "Open transitions"), { library = true })
        if (tr.type != TransitionType.None) {
            SmallAction(Icons.Rounded.DeleteOutline, t("Kaldır", "Remove"), { state.setTransition(id, TransitionType.None, (dur * 1000).toLong()) })
        }
    }
    LabeledSlider(t("Süre", "Length"), dur, 0.2f..2f, ::secs, onStart = {}, onChange = { dur = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        SmallAction(Icons.Rounded.Add, t("Süreyi uygula", "Apply length"), { state.setTransition(id, tr.type, (dur * 1000).toLong()) })
        SmallAction(Icons.Rounded.DoneAll, t("Tümüne uygula", "Apply to all"), { state.setTransition(id, tr.type, (dur * 1000).toLong(), toAll = true) })
    }
    if (tr.type == TransitionType.DipColor) {
        SectionLabel(t("Geçiş rengi", "Color"))
        ColorDots((listOf(0xFFF26B1D, 0xFF000000, 0xFFFFFFFF) + AccentColors).distinct(), tr.color) { c -> state.setTransitionColor(id, c) }
    }
    SectionLabel(t("Ses geçişi", "Sound at the cut"))
    SmallAction(Icons.Rounded.GraphicEq, t("Sesleri yumuşak geçir", "Crossfade sound"), { state.crossfadeAudioAtCut(id, (dur * 1000).toLong()) })
    Text(
        t(
            "J-kesmesi için sonraki sahnenin ses klibini sola, L-kesmesi için önceki sahnenin sesini sağa uzat. Ses görüntüden ayrı olduğu için ikisi bağımsız kesilir.",
            "For a J-cut, drag the next scene's sound clip to start earlier; for an L-cut, let the previous scene's sound run longer. Sound is separate from the picture, so each is cut on its own.",
        ),
        style = MaterialTheme.typography.bodySmall, color = Palette.TextLo, modifier = Modifier.padding(vertical = 6.dp),
    )
}

@Composable
private fun FormatPanel(state: EditorState) {
    val p = state.project
    var w by remember { mutableStateOf(p.width.toString()) }
    var h by remember { mutableStateOf(p.height.toString()) }
    FormatGrid(selected = p.format) { preset -> state.setFormat(preset) }
    if (p.format == FormatPreset.Custom) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PanelField(w, t("Genişlik", "Width"), keyboardType = KeyboardType.Number) { w = it.filter(Char::isDigit).take(4) } }
            Box(Modifier.weight(1f)) { PanelField(h, t("Yükseklik", "Height"), keyboardType = KeyboardType.Number) { h = it.filter(Char::isDigit).take(4) } }
            SmallAction(Icons.Rounded.DoneAll, t("Uygula", "Apply"), { state.setFormat(FormatPreset.Custom, w.toIntOrNull() ?: p.width, h.toIntOrNull() ?: p.height) })
        }
    }
    SectionLabel(t("Yerleşim", "Fit"))
    ChoiceRow(CanvasFit.entries, p.fit, { if (it == CanvasFit.Fit) t("Sığdır", "Fit") else t("Doldur", "Fill") }, { f -> state.edit { it.copy(fit = f) } })
    SectionLabel(t("Arka plan", "Background"))
    ChoiceRow(BackgroundMode.entries, p.background, { if (it == BackgroundMode.Blur) t("Bulanık", "Blur") else t("Renk", "Color") }, { b -> state.edit { it.copy(background = b) } })
    if (p.background == BackgroundMode.Color) {
        Spacer(Modifier.height(8.dp))
        ColorDots(listOf(0xFF000000, 0xFFFFFFFF) + AccentColors, p.backgroundColor) { c -> state.edit { it.copy(backgroundColor = c) } }
    }
    SectionLabel(t("Kare hızı", "Frame rate"))
    ChoiceRow(listOf(24, 25, 30, 50, 60), p.fps, { "$it fps" }, { f -> state.edit { it.copy(fps = f) } })
    Spacer(Modifier.height(10.dp))
}

/** Social network formats grouped by network, each drawn at its true proportions. */
@Composable
fun FormatGrid(selected: FormatPreset?, onSelect: (FormatPreset) -> Unit) {
    Network.entries.forEach { network ->
        val presets = FormatPreset.entries.filter { it.platform == network }
        if (presets.isEmpty()) return@forEach
        SectionLabel(network.displayName)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { preset -> FormatCard(preset, preset == selected) { onSelect(preset) } }
        }
    }
}

@Composable
private fun FormatCard(preset: FormatPreset, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Palette.TextHi else Palette.Raised)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val fg = if (selected) Palette.Slate else Palette.TextHi
        Canvas(Modifier.size(26.dp)) {
            val r = preset.width.toFloat() / preset.height
            val w = if (r >= 1f) size.width else size.height * r
            val h = if (r >= 1f) size.width / r else size.height
            drawRect(fg, Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h), style = Stroke(1.5.dp.toPx()))
        }
        Column {
            Text(preset.label, style = MaterialTheme.typography.labelLarge, color = fg)
            Text(
                "${preset.ratioLabel}  ${preset.width}×${preset.height}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TabularNums),
                color = if (selected) Palette.Slate.copy(alpha = 0.7f) else Palette.TextLo,
            )
        }
    }
}

@Composable
private fun StickersPanel(state: EditorState) {
    var tab by remember { mutableStateOf(0) }
    var place by remember { mutableStateOf("") }
    ChoiceRow(
        listOf(0, 1, 2, 3), tab,
        { listOf("Emoji", t("Konum", "Location"), t("Tarih ve saat", "Date and time"), t("Hareketli", "Animated"))[it] },
        { tab = it },
    )
    Spacer(Modifier.height(8.dp))
    when (tab) {
        0 -> EmojiGrid { state.addSticker(StickerKind.Emoji, it) }
        1 -> {
            PanelField(place, t("Konum adı, ör. Kapadokya", "Place name, e.g. Cappadocia")) { place = it }
            SmallAction(Icons.Rounded.Add, t("Konum ekle", "Add location"), { state.addSticker(StickerKind.Location, place) })
        }
        2 -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallAction(Icons.Rounded.Add, t("Tarih ekle", "Add date"), { state.addSticker(StickerKind.Date) })
            SmallAction(Icons.Rounded.Add, t("Saat ekle", "Add time"), { state.addSticker(StickerKind.Time) })
        }
        else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StickerKind.entries.filter { it.animated }.forEach { k -> ChoicePill(k.label, false, { state.addSticker(k) }) }
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun EmojiGrid(onPick: (String) -> Unit) {
    var set by remember { mutableStateOf(0) }
    ChoiceRow(EmojiSets.indices.toList(), set, { EmojiSets[it].first }, { set = it })
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        EmojiSets[set].second.forEach { e ->
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onPick(e) },
                contentAlignment = Alignment.Center,
            ) { Text(e, fontSize = 26.sp) }
        }
    }
}

@Composable
private fun TickersPanel(state: EditorState) {
    SectionLabel(t("Haber bandı ekle", "Add a news band"))
    TickerTemplate.entries.forEach { tt ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Raised)
                .clickable(role = Role.Button) { state.addTicker(tt) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(6.dp).height(28.dp).background(Palette.TickerLane, RoundedCornerShape(3.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tt.label, style = MaterialTheme.typography.titleSmall, color = Palette.TextHi)
                Text(tt.defaultSub + "  " + tt.defaultText, style = MaterialTheme.typography.bodySmall, color = Palette.TextLo, maxLines = 1)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

/** The chosen effect's name, a button that opens its library window and, when one is set, Remove. */
@Composable
private fun LibraryRow(current: String, openLabel: String, onOpen: () -> Unit, onRemove: (() -> Unit)?) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
        Text(current, style = MaterialTheme.typography.titleMedium, color = Palette.TextHi, modifier = Modifier.weight(1f))
        SmallAction(Icons.Rounded.SwapHoriz, openLabel, onOpen)
        if (onRemove != null) SmallAction(Icons.Rounded.DeleteOutline, t("Kaldır", "Remove"), onRemove)
    }
}
