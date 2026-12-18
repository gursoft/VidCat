package com.gursoft.vidcat.model

import kotlinx.serialization.Serializable

@Serializable
enum class ClipType { Video, Image, Audio, Text, Sticker, Ticker }

@Serializable
enum class TrackKind { Visual, Audio }

/** Position is the element's center in canvas fractions (0..1). Scale 1 = default size. */
@Serializable
data class Transform(
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val flipH: Boolean = false,
    val opacity: Float = 1f,
)

@Serializable
data class ColorAdjust(
    val filter: FilterPreset = FilterPreset.None,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
) {
    val isIdentity get() = filter == FilterPreset.None && brightness == 0f && contrast == 0f && saturation == 0f && warmth == 0f
}

@Serializable
data class ChromaKey(
    val enabled: Boolean = false,
    val color: Long = 0xFF00B140,
    val similarity: Float = 0.30f,
    val smoothness: Float = 0.10f,
    val spill: Float = 0.6f,
)

@Serializable
data class AudioFx(
    val volume: Float = 1f,
    val muted: Boolean = false,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    val bassDb: Float = 0f,
    val midDb: Float = 0f,
    val trebleDb: Float = 0f,
    val voice: VoiceEffect = VoiceEffect.None,
)

@Serializable
data class Transition(
    val type: TransitionType = TransitionType.None,
    val durationMs: Long = 600,
    /** For "dip to color": the color the picture passes through. */
    val color: Long = 0xFFF26B1D,
)

@Serializable
data class Anim(
    val inType: AnimType = AnimType.None,
    val outType: AnimType = AnimType.None,
    val inMs: Long = 400,
    val outMs: Long = 400,
)

@Serializable
data class TextLook(
    val font: FontChoice = FontChoice.Sans,
    val bold: Boolean = true,
    val color: Long = 0xFFFFFFFF,
    val background: Long = 0xCC000000,
    val backgroundOn: Boolean = false,
    val outline: Boolean = false,
    val shadow: Boolean = true,
    val size: Float = 1f,
)

@Serializable
data class Clip(
    val id: Long,
    val type: ClipType,
    /** Position on the timeline. */
    val startMs: Long,
    /** Length on the timeline (already divided by speed). */
    val durationMs: Long,
    val label: String = "",

    // media
    val path: String? = null,
    val sourceInMs: Long = 0,
    /** Full length of the source file; 0 for images. */
    val mediaLengthMs: Long = 0,
    val mediaW: Int = 0,
    val mediaH: Int = 0,
    val hasAudio: Boolean = false,
    val speed: Float = 1f,
    val reversed: Boolean = false,

    // overlays
    val text: String = "",
    val subText: String = "",
    val sticker: StickerKind? = null,
    val ticker: TickerTemplate? = null,
    val accent: Long = 0xFFE53935,
    val style: Int = 0,

    val transform: Transform = Transform(),
    val adjust: ColorAdjust = ColorAdjust(),
    val chroma: ChromaKey = ChromaKey(),
    val audio: AudioFx = AudioFx(),
    /** Main track only: transition into the next clip. */
    val transition: Transition = Transition(),
    val anim: Anim = Anim(),
    val look: TextLook = TextLook(),
    /** Audio separated from a video: follows that clip when it moves, keeping this offset. */
    val linkedId: Long? = null,
    val linkOffsetMs: Long = 0,
) {
    val endMs: Long get() = startMs + durationMs
    val isMedia: Boolean get() = type == ClipType.Video || type == ClipType.Image || type == ClipType.Audio
    val isVisual: Boolean get() = type != ClipType.Audio
    val hasSound: Boolean get() = type == ClipType.Audio || (type == ClipType.Video && hasAudio)
    /** Length of source media consumed. */
    val sourceSpanMs: Long get() = (durationMs * speed).toLong()

    /** Maps timeline time to source time, honoring speed and reverse. */
    fun sourceAt(t: Long): Long {
        val local = ((t - startMs).coerceIn(0, durationMs) * speed).toLong()
        val src = if (reversed) sourceInMs + sourceSpanMs - local else sourceInMs + local
        return src.coerceIn(0, if (mediaLengthMs > 0) mediaLengthMs - 1 else Long.MAX_VALUE)
    }

    fun contains(t: Long) = t >= startMs && t < endMs
}

@Serializable
data class Track(
    val id: Long,
    val kind: TrackKind,
    val main: Boolean = false,
    val clips: List<Clip> = emptyList(),
    val hidden: Boolean = false,
    val muted: Boolean = false,
)

@Serializable
enum class CanvasFit { Fit, Fill }

@Serializable
enum class BackgroundMode { Blur, Color }

/**
 * Tracks are ordered as shown: index 0 is the top row and renders on top of everything below it.
 * The main track is the lowest visual track; audio tracks come after it.
 */
@Serializable
data class Project(
    val id: Long,
    val name: String,
    val updatedAt: Long,
    val format: FormatPreset = FormatPreset.YouTube,
    val width: Int = format.width,
    val height: Int = format.height,
    val fps: Int = 30,
    val fit: CanvasFit = CanvasFit.Fit,
    val background: BackgroundMode = BackgroundMode.Blur,
    val backgroundColor: Long = 0xFF000000,
    val tracks: List<Track> = emptyList(),
) {
    val aspect: Float get() = width.toFloat() / height
    val durationMs: Long get() = tracks.maxOfOrNull { t -> t.clips.maxOfOrNull { it.endMs } ?: 0L } ?: 0L
    val mainTrack: Track? get() = tracks.firstOrNull { it.main }
    fun allClips(): Sequence<Clip> = tracks.asSequence().flatMap { it.clips.asSequence() }
    fun find(id: Long): Pair<Int, Clip>? {
        tracks.forEachIndexed { i, tr -> tr.clips.firstOrNull { it.id == id }?.let { return i to it } }
        return null
    }
    fun trackOf(clipId: Long): Track? = tracks.firstOrNull { tr -> tr.clips.any { it.id == clipId } }
}

/** mm:ss.ff */
fun formatTimecode(ms: Long, fps: Int = 30): String {
    val safe = ms.coerceAtLeast(0)
    val frames = (safe % 1000) * fps / 1000
    return "${pad(safe / 60_000)}:${pad((safe / 1000) % 60)}.${pad(frames)}"
}

fun formatShort(ms: Long): String {
    val safe = ms.coerceAtLeast(0)
    return "${safe / 60_000}:${pad((safe / 1000) % 60)}"
}

fun formatSeconds(ms: Long): String {
    val tenths = (ms.coerceAtLeast(0) + 50) / 100
    return "${tenths / 10}.${tenths % 10}s"
}

private fun pad(v: Long) = v.toString().padStart(2, '0')
