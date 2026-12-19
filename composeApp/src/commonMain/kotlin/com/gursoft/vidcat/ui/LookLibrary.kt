package com.gursoft.vidcat.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gursoft.vidcat.Pro
import com.gursoft.vidcat.engine.Compositor
import com.gursoft.vidcat.model.Anim
import com.gursoft.vidcat.model.AnimType
import com.gursoft.vidcat.model.Clip
import com.gursoft.vidcat.model.ClipType
import com.gursoft.vidcat.model.ColorAdjust
import com.gursoft.vidcat.model.FilterPreset
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.model.TextLook
import com.gursoft.vidcat.model.Track
import com.gursoft.vidcat.model.TrackKind
import com.gursoft.vidcat.t

/**
 * A window listing effects as cards: a moving or still preview, a name and what it does.
 * Tapping a card applies it; Remove takes it off. Pro cards open the Pro offer for free users.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> LookLibrary(
    title: String,
    items: List<T>,
    current: T,
    none: T,
    label: (T) -> String,
    description: (T) -> String,
    isPro: (T) -> Boolean,
    /** Project to preview [T] with, and the time to show at loop progress 0..1. */
    preview: (T) -> Project,
    timeAt: (Float) -> Long,
    onPick: (T) -> Unit,
    onClose: () -> Unit,
    /** Extra controls under the title, such as the In / Out tabs. */
    header: @Composable () -> Unit = {},
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val measurer = rememberTextMeasurer()
    val frames = remember { SampleFrames(sampleScene(true), sampleScene(false)) }
    val compositor = remember { Compositor(frames, measurer, preview = true) }
    val loop by rememberInfiniteTransition(label = "previews").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "t",
    )
    val tMs = timeAt(loop)

    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet, containerColor = Palette.Panel) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, color = Palette.TextHi)
                    Text(t("Şu an: ", "Now: ") + label(current), style = MaterialTheme.typography.bodyMedium, color = Palette.TextLo)
                }
                SmallAction(Icons.Rounded.Check, t("Tamam", "Done"), onClose)
            }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp)) { header() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                SmallAction(Icons.Rounded.DeleteOutline, t("Kaldır", "Remove"), { onPick(none) })
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items, key = { label(it) }) { item ->
                    val locked = isPro(item) && !Pro.isPro
                    val selected = item == current
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp))
                            .background(Palette.Raised)
                            .border(if (selected) 2.dp else 0.dp, if (selected) Palette.Safelight else Color.Transparent, RoundedCornerShape(12.dp))
                            .clickable { if (locked) Pro.openPaywall() else onPick(item) }
                            .padding(8.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                            val project = remember(item) { preview(item) }
                            Canvas(Modifier.fillMaxSize()) { compositor.draw(this, project, tMs) }
                            if (locked) Text("👑", modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
                            if (selected) Icon(
                                Icons.Rounded.Check, null, tint = Color.White,
                                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).clip(RoundedCornerShape(50)).background(Palette.Safelight).padding(2.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            label(item) + if (locked) " · Pro" else "",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Palette.TextHi, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(description(item), style = MaterialTheme.typography.bodySmall, color = Palette.TextLo, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

// region filters

private fun FilterPreset.description(): String = when (this) {
    FilterPreset.None -> t("Filtre yok; görüntü çekildiği gibi kalır.", "No filter; the picture stays as shot.")
    FilterPreset.Vivid -> t("Renkleri ve kontrastı canlandırır. Doğa, yemek ve seyahat çekimleri için.", "Boosts color and contrast. For nature, food and travel.")
    FilterPreset.Cinematic -> t("Biraz koyu, kontrastlı ve hafif soluk renkler; film havası verir.", "A little darker, punchy and slightly muted, like a film.")
    FilterPreset.Warm -> t("Sarı-turuncuya kaydırır; sıcak ve samimi bir his verir.", "Shifts toward yellow and orange for a cozy, friendly feel.")
    FilterPreset.Cool -> t("Maviye kaydırır; serin, temiz ve modern bir görünüm.", "Shifts toward blue for a cool, clean, modern look.")
    FilterPreset.Vintage -> t("Soluk, sıcak tonlarla eski fotoğraf havası.", "Faded, warm tones like an old photo.")
    FilterPreset.Fade -> t("Kontrastı düşürür, siyahları açar; yumuşak ve hafif bir görünüm.", "Lifts the blacks and lowers contrast for a soft, airy look.")
    FilterPreset.Mono -> t("Siyah beyaz; dikkati biçim ve ışığa çeker.", "Black and white; draws attention to shape and light.")
    FilterPreset.Noir -> t("Sert kontrastlı siyah beyaz; gerilim ve gizem havası.", "High-contrast black and white for suspense and mystery.")
    FilterPreset.Golden -> t("Gün batımı ışığı gibi altın sarısı tonlar.", "Golden tones like sunset light.")
    FilterPreset.TealOrange -> t("Ten tonları sıcak, gölgeler mavi-yeşil; Hollywood filmi görünümü.", "Warm skin, teal shadows: the blockbuster look.")
    FilterPreset.Pastel -> t("Açık, yumuşak ve tatlı renkler; moda ve yaşam tarzı videoları için.", "Light, soft, sweet colors for fashion and lifestyle.")
    FilterPreset.Drama -> t("Çok yüksek kontrast; güçlü ve etkileyici bir görüntü.", "Very high contrast for a bold, dramatic picture.")
    FilterPreset.Sepia -> t("Kahverengi tonlu, nostaljik eski fotoğraf.", "Brown-toned, nostalgic old photograph.")
    FilterPreset.Bright -> t("Görüntüyü aydınlatır ve renkleri hafifçe canlandırır.", "Brightens the picture and lifts colors a little.")
    FilterPreset.Moody -> t("Koyu ve soluk; duygusal, düşünceli sahneler için.", "Dark and muted for emotional, thoughtful scenes.")
    FilterPreset.Night -> t("Koyu mavi tonlar; gündüz çekimini geceye benzetir.", "Deep blue tones that make daytime look like night.")
}

/** The filter library for the clip [clip]. */
@Composable
fun FilterLibrary(clip: Clip, onPick: (FilterPreset) -> Unit, onClose: () -> Unit) {
    LookLibrary(
        title = t("Filtreler", "Filters"),
        items = FilterPreset.entries,
        current = clip.adjust.filter,
        none = FilterPreset.None,
        label = { it.label },
        description = { it.description() },
        isPro = { it.isPro },
        preview = { f ->
            Project(
                id = 0, name = "", updatedAt = 0, width = 320, height = 180,
                tracks = listOf(Track(1, TrackKind.Visual, main = true, clips = listOf(
                    Clip(1, ClipType.Image, 0, 3000, path = "sample:a", mediaW = 320, mediaH = 180, adjust = ColorAdjust(filter = f)),
                ))),
            )
        },
        timeAt = { 500L },
        onPick = onPick,
        onClose = onClose,
    )
}

// endregion

// region animations

private fun AnimType.description(): String = when (this) {
    AnimType.None -> t("Animasyon yok; öğe birden görünür ya da kaybolur.", "No animation; the item simply appears or disappears.")
    AnimType.Fade -> t("Yavaşça belirir ya da kaybolur. Her yere uyar.", "Fades in or out gently. Fits anywhere.")
    AnimType.Pop -> t("Küçükten büyüyüp hafifçe sekerek gelir. Eğlenceli ve dikkat çekici.", "Grows from small with a little bounce. Fun and eye-catching.")
    AnimType.SlideUp -> t("Aşağıdan kayarak gelir ya da yukarı kayarak çıkar. Alt yazı ve başlıklar için.", "Slides in from below or out upward. For captions and titles.")
    AnimType.SlideDown -> t("Yukarıdan kayarak gelir.", "Slides in from above.")
    AnimType.SlideLeft -> t("Sağdan kayarak gelir; haber bandı gibi akışlar için.", "Slides in from the right, like a news ticker.")
    AnimType.SlideRight -> t("Soldan kayarak gelir.", "Slides in from the left.")
    AnimType.Zoom -> t("Uzaktan büyüyerek yaklaşır.", "Zooms in from far away.")
    AnimType.Shrink -> t("Çok büyükten küçülerek yerine oturur; güçlü bir giriş.", "Shrinks down from huge into place. A strong entrance.")
    AnimType.Typewriter -> t("Yazı harf harf daktilo gibi yazılır. Sadece yazılarda.", "Text types itself letter by letter. Text only.")
    AnimType.Spin -> t("Dönerek büyür ve yerine oturur.", "Spins and grows into place.")
    AnimType.Bounce -> t("Yukarıdan düşüp top gibi sekerek yerine oturur.", "Drops from above and bounces into place like a ball.")
    AnimType.Wiggle -> t("Sağa sola sallanarak gelir; neşeli bir vurgu.", "Wiggles in for a playful touch.")
}

/**
 * The animation library for [clip]: how it comes in ([entering]) or goes out. The In / Out tabs
 * at the top switch between the two through [onSwitch].
 */
@Composable
fun AnimationLibrary(clip: Clip, entering: Boolean, onSwitch: (Boolean) -> Unit, onPick: (AnimType) -> Unit, onClose: () -> Unit) {
    val textLike = clip.type == ClipType.Text || clip.type == ClipType.Ticker
    val items = AnimType.entries.filter { it != AnimType.Typewriter || (entering && textLike) }
    LookLibrary(
        title = if (entering) t("Giriş animasyonu", "In animation") else t("Çıkış animasyonu", "Out animation"),
        items = items,
        current = if (entering) clip.anim.inType else clip.anim.outType,
        none = AnimType.None,
        label = { it.label },
        description = { it.description() },
        isPro = { it.isPro },
        preview = { a ->
            val anim = if (entering) Anim(inType = a, inMs = 900, outType = AnimType.Fade, outMs = 200)
            else Anim(inType = AnimType.Fade, inMs = 200, outType = a, outMs = 900)
            Project(
                id = 0, name = "", updatedAt = 0, width = 320, height = 180,
                tracks = listOf(
                    Track(2, TrackKind.Visual, clips = listOf(
                        Clip(
                            2, ClipType.Text, 300, 2200, text = "VidCat", anim = anim,
                            look = TextLook(color = 0xFFFFFFFF, backgroundOn = true, background = 0xCCF26B1D, size = 1.4f),
                        ),
                    )),
                    Track(1, TrackKind.Visual, main = true, clips = listOf(
                        Clip(1, ClipType.Image, 0, 3000, path = "sample:b", mediaW = 320, mediaH = 180),
                    )),
                ),
            )
        },
        timeAt = { p -> (p * 2900).toLong() },
        onPick = onPick,
        onClose = onClose,
        header = {
            ChoiceRow(
                listOf(true, false), entering,
                { if (it) t("Giriş: ", "In: ") + clip.anim.inType.label else t("Çıkış: ", "Out: ") + clip.anim.outType.label },
                onSwitch,
            )
        },
    )
}

// endregion
