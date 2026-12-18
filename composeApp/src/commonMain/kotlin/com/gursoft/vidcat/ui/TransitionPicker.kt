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
import androidx.compose.material.icons.rounded.DoneAll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.gursoft.vidcat.Pro
import com.gursoft.vidcat.editor.EditorState
import com.gursoft.vidcat.engine.Compositor
import com.gursoft.vidcat.engine.FrameSource
import com.gursoft.vidcat.model.ChromaKey
import com.gursoft.vidcat.model.Clip
import com.gursoft.vidcat.model.ClipType
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.model.Track
import com.gursoft.vidcat.model.TrackKind
import com.gursoft.vidcat.model.Transition
import com.gursoft.vidcat.model.TransitionType
import com.gursoft.vidcat.t

/** What each transition does, shown under its preview. */
private fun TransitionType.description(): String = when (this) {
    TransitionType.None -> t("Efekt yok: ilk klip biter, ikincisi hemen başlar. En doğal ve en yaygın geçiş.", "No effect: one clip ends and the next starts at once. The most natural cut.")
    TransitionType.Fade -> t("İlk klip şeffaflaşırken ikincisi belirir. Kısa zaman atlaması ve yumuşak duygu geçişi için.", "The first clip fades out as the second fades in. For short time jumps and gentle mood changes.")
    TransitionType.DipBlack -> t("Görüntü siyaha iner, yeni sahne siyahtan açılır. Bölüm sonu ya da uzun ara hissi verir.", "Fades down to black, then up into the next scene. Feels like the end of a chapter.")
    TransitionType.DipWhite -> t("Ekran beyaza açılıp yeni sahneye geçer. Anı, rüya ya da geçmişe dönüş sahneleri için.", "Fades up to white, then into the next scene. For memories, dreams and flashbacks.")
    TransitionType.SlideLeft -> t("Yeni klip sağdan gelip eskisini sola iter. Slayt gibi düzenli bir akış.", "The new clip comes in from the right and pushes the old one out left. A tidy slideshow feel.")
    TransitionType.SlideRight -> t("Yeni klip soldan gelip eskisini sağa iter.", "The new clip comes in from the left and pushes the old one out right.")
    TransitionType.SlideUp -> t("Yeni klip alttan gelip eskisini yukarı iter. Dikey videolarda doğal durur.", "The new clip pushes the old one up from below. Natural in vertical videos.")
    TransitionType.SlideDown -> t("Yeni klip üstten gelip eskisini aşağı iter.", "The new clip pushes the old one down from above.")
    TransitionType.Wipe -> t("Soldan sağa ilerleyen bir çizgi yeni görüntüyü açar. Öncesi-sonrası karşılaştırmalarında sık kullanılır.", "A line sweeps left to right and reveals the new shot. Popular for before-and-after.")
    TransitionType.WipeLeft -> t("Sağdan sola ilerleyen çizgiyle silme.", "A wipe that sweeps right to left.")
    TransitionType.WipeUp -> t("Alttan yukarı ilerleyen çizgiyle silme.", "A wipe that sweeps from the bottom up.")
    TransitionType.WipeDown -> t("Üstten aşağı ilerleyen çizgiyle silme.", "A wipe that sweeps from the top down.")
    TransitionType.ZoomIn -> t("İlk klibe hızla yaklaşıp ikinci klibe bağlanır. Vlog ve müzik videolarında tempoyu yükseltir.", "Rushes into the first clip and lands in the second. Lifts the pace of vlogs and music videos.")
    TransitionType.ZoomOut -> t("İlk klipten hızla uzaklaşarak yeni sahneye geçer.", "Pulls back fast from the first clip into the next scene.")
    TransitionType.Spin -> t("Görüntü kendi ekseninde dönerek yeni sahneye geçer. Enerjik sosyal medya videoları için.", "The picture spins into the next scene. For energetic social clips.")
    TransitionType.ZoomSpin -> t("Dönerek yaklaşma: dönüş ve zoom bir arada, çok hareketli bir geçiş.", "Spin and zoom together for a very lively change.")
    TransitionType.Swirl -> t("Görüntü girdap gibi dönerek küçülür, yeni sahne dönerek açılır.", "The picture swirls away and the next one swirls in.")
    TransitionType.Circle -> t("Ortadan büyüyen bir daire yeni sahneyi açar. Bir noktaya odaklanmak ya da eski film havası için.", "A circle grows from the center to reveal the next shot. Focuses attention, with a retro touch.")
    TransitionType.IrisSquare -> t("Ortadan büyüyen bir kareyle açılır.", "Opens with a square growing from the center.")
    TransitionType.Diamond -> t("Ortadan büyüyen bir elmas şekliyle açılır.", "Opens with a diamond growing from the center.")
    TransitionType.Heart -> t("Ortadan büyüyen bir kalple açılır. Düğün ve sevgi temalı videolar için.", "Opens with a growing heart. For weddings and love-themed videos.")
    TransitionType.Clock -> t("Saat yönünde dönen bir el yeni görüntüyü açar.", "A clock hand sweeps around to reveal the next shot.")
    TransitionType.Blinds -> t("Jaluzi gibi yatay şeritler açılarak yeni sahneyi gösterir.", "Horizontal slats open like blinds to show the next scene.")
    TransitionType.Bars -> t("Dikey şeritler sırayla inerek yeni sahneyi açar.", "Vertical stripes drop in one after another.")
    TransitionType.Squares -> t("Küçük kareler dağınık sırayla belirerek yeni sahneyi oluşturur.", "Small squares pop in, scattered, to build the next shot.")
    TransitionType.DoorOpen -> t("Ekran ortadan ikiye ayrılıp kapı gibi sağa-sola açılır.", "The frame splits down the middle and opens like barn doors.")
    TransitionType.DoorClose -> t("İki kapı kenarlardan kapanarak yeni sahneyi getirir.", "Two doors close in from the sides to bring in the next scene.")
    TransitionType.DoorsVertical -> t("Ekran ortadan ayrılıp yukarı-aşağı açılır.", "The frame splits and opens up and down.")
    TransitionType.Bounce -> t("Yeni klip kayarak gelir ve hafifçe sekerek yerine oturur.", "The new clip slides in and settles with a small bounce.")
    TransitionType.Pull -> t("Eski klip yerinde dururken yeni klip kenardan kayarak üstüne gelir. Katmanlı görünüm.", "The old clip stays put while the new one slides over it. A layered look.")
    TransitionType.Shake -> t("Kesme anına kısa bir kamera sarsıntısı ekler. Bas vuruşlarını ve aksiyonu vurgular.", "Adds a short camera shake at the cut. Punches up beats and action.")
    TransitionType.Glitch -> t("Renk kaymaları ve dijital bozulmalarla geçer. Teknoloji ve oyun içerikleri için.", "Flickers through color shifts and digital noise. For tech and gaming content.")
    TransitionType.Flash -> t("Anlık bir beyaz flaşla geçer. Kamera flaşı ya da ani vurgu etkisi.", "Changes with a quick white flash, like a camera flash.")
    TransitionType.Burn -> t("Görüntü sıcak bir parlamayla yanarak yeni sahneye açılır.", "The picture burns out in a hot glow into the next scene.")
    TransitionType.FilmDissolve -> t("İki klibin ışığını harmanlayarak erir; klasik film pozlaması gibi daha parlak ve yumuşak.", "Blends the light of both clips like film exposure; brighter and softer than a plain dissolve.")
    TransitionType.DipColor -> t("Siyah ya da beyaz yerine seçtiğin renge inip yeni sahneyi açar. Marka rengiyle uyum için.", "Dips to a color you pick instead of black or white. Matches your brand.")
    TransitionType.LumaFade -> t("Sahneler koyu tonlardan açık tonlara kademeli geçer. Sinematik derinlik hissi verir.", "Changes scenes from the dark tones to the light ones. A cinematic feel.")
    TransitionType.PagePeel -> t("İlk sahne kitap sayfası gibi kıvrılıp kalkar, alttaki klip görünür. Hikâye ve anı videoları için.", "The first scene curls away like a page to show the next. For stories and memories.")
    TransitionType.WhipPan -> t("Yönlü bulanıklık ve yüksek hızla, kamerayı hızla çevirmiş gibi enerjik bir geçiş.", "Directional blur and speed, as if the camera whipped around. Very energetic.")
    TransitionType.BlurFade -> t("İlk klip bulanıklaşır, ikinci klip bulanıklıktan netleşir. Mekân ya da odak değişimini yumuşatır.", "The first clip blurs out and the second comes into focus. Softens a change of place or focus.")
    TransitionType.LightLeak -> t("Ekranı sıcak bir ışık hüzmesi kaplarken yeni klibe geçer. Düğün, seyahat ve nostalji için.", "A warm light leak washes over the frame into the next clip. For weddings, travel and nostalgia.")
    TransitionType.Flip -> t("Görüntü kart gibi ters çevrilir, arka yüzünde yeni sahne çıkar.", "The picture flips over like a card to show the next scene.")
    TransitionType.Cube -> t("Görüntü üç boyutlu bir küpün yüzlerinde dönerek yeni sahneye geçer.", "The picture turns on the faces of a 3D cube into the next scene.")
}

/** Two sample scenes the previews play between: a warm sunset and a cool night sea. */
internal fun sampleScene(warm: Boolean): ImageBitmap {
    val w = 320f
    val h = 180f
    val img = ImageBitmap(w.toInt(), h.toInt())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(img), Size(w, h)) {
        if (warm) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFFFFC46B), Color(0xFFFF6A3D), Color(0xFFB8336A))))
            drawCircle(Color(0xFFFFF3B0), radius = 30f, center = Offset(220f, 92f))
            val hills = Path().apply {
                moveTo(0f, 130f); cubicTo(60f, 100f, 120f, 150f, 180f, 120f); cubicTo(240f, 95f, 290f, 140f, w, 118f)
                lineTo(w, h); lineTo(0f, h); close()
            }
            drawPath(hills, Color(0xFF4A1942))
        } else {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF0B1E4A), Color(0xFF1F6F8B), Color(0xFF7ED6C9))))
            drawCircle(Color(0xFFEFF6FF), radius = 16f, center = Offset(70f, 44f))
            for (i in 0 until 5) drawCircle(Color.White.copy(alpha = 0.8f), 1.6f, Offset(140f + i * 34f, 22f + (i % 2) * 18f))
            val waves = Path().apply {
                moveTo(0f, 140f); cubicTo(50f, 128f, 90f, 152f, 160f, 138f); cubicTo(220f, 126f, 270f, 150f, w, 136f)
                lineTo(w, h); lineTo(0f, h); close()
            }
            drawPath(waves, Color(0xFF0A3D62))
        }
    }
    return img
}

internal class SampleFrames(private val a: ImageBitmap, private val b: ImageBitmap) : FrameSource {
    override fun video(path: String, srcMs: Long, maxSide: Int, chroma: ChromaKey?, exact: Boolean): ImageBitmap? = null
    override fun image(path: String, maxSide: Int, chroma: ChromaKey?): ImageBitmap = if (path == "sample:a") a else b
}

/** A tiny two-clip project that shows [type] at its cut. */
private fun sampleProject(type: TransitionType, color: Long): Project {
    fun clip(id: Long, start: Long, path: String, tr: Transition = Transition()) = Clip(
        id = id, type = ClipType.Image, startMs = start, durationMs = 1500, path = path, mediaW = 320, mediaH = 180, transition = tr,
    )
    return Project(
        id = 0, name = "", updatedAt = 0, width = 320, height = 180,
        tracks = listOf(Track(1, TrackKind.Visual, main = true, clips = listOf(
            clip(1, 0, "sample:a", Transition(type, 900, color)),
            clip(2, 1500, "sample:b"),
        ))),
    )
}

/**
 * The transition library: a window with a moving preview and a short explanation of every
 * transition. Tapping one puts it on the cut; Remove takes it off.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransitionPicker(state: EditorState, clipId: Long, onClose: () -> Unit) {
    val clip = state.project.mainTrack?.clips?.firstOrNull { it.id == clipId } ?: return onClose()
    val current = clip.transition
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val measurer = rememberTextMeasurer()
    val frames = remember { SampleFrames(sampleScene(true), sampleScene(false)) }
    val compositor = remember { Compositor(frames, measurer, preview = true) }
    // One clock drives every preview: hold on A, play the change, hold on B.
    val loop by rememberInfiniteTransition(label = "previews").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "t",
    )
    val tMs = (700 + loop * 1600).toLong()
    var duration by remember { mutableStateOf(if (current.type == TransitionType.None) 600L else current.durationMs) }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet, containerColor = Palette.Panel) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("Geçişler", "Transitions"), style = MaterialTheme.typography.titleLarge, color = Palette.TextHi)
                    Text(
                        t("Şu an: ", "Now: ") + current.type.label,
                        style = MaterialTheme.typography.bodyMedium, color = Palette.TextLo,
                    )
                }
                SmallAction(Icons.Rounded.Check, t("Tamam", "Done"), onClose)
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallAction(Icons.Rounded.DeleteOutline, t("Kaldır", "Remove"), {
                    state.setTransition(clipId, TransitionType.None, duration)
                })
                SmallAction(Icons.Rounded.DoneAll, t("Tüm kesmelere uygula", "Apply to all cuts"), {
                    if (current.type != TransitionType.None) state.setTransition(clipId, current.type, duration, toAll = true)
                })
            }
            Box(Modifier.padding(horizontal = 20.dp)) {
                LabeledSlider(
                    t("Süre", "Length"), duration / 1000f, 0.2f..2f, ::secs,
                    // One undo step per drag of the slider.
                    onStart = { state.checkpoint() },
                    onChange = {
                        duration = (it * 1000).toLong()
                        if (current.type != TransitionType.None) state.setTransition(clipId, current.type, duration, record = false)
                    },
                )
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(TransitionType.entries, key = { it.name }) { type ->
                    val locked = type.isPro && !Pro.isPro
                    val selected = type == current.type
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp))
                            .background(Palette.Raised)
                            .border(if (selected) 2.dp else 0.dp, if (selected) Palette.Safelight else Color.Transparent, RoundedCornerShape(12.dp))
                            .clickable {
                                when {
                                    locked -> Pro.openPaywall()
                                    else -> state.setTransition(clipId, type, duration)
                                }
                            }
                            .padding(8.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                            val project = remember(type, current.color) { sampleProject(type, current.color) }
                            Canvas(Modifier.fillMaxSize()) { compositor.draw(this, project, tMs) }
                            if (locked) Text("👑", modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
                            if (selected) Icon(
                                Icons.Rounded.Check, null, tint = Color.White,
                                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).clip(RoundedCornerShape(50)).background(Palette.Safelight).padding(2.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            type.label + if (locked) " · Pro" else "",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Palette.TextHi, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            type.description(),
                            style = MaterialTheme.typography.bodySmall, color = Palette.TextLo,
                            maxLines = 4, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
