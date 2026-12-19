package com.gursoft.vidcat.platform

import androidx.compose.ui.graphics.ImageBitmap
import com.gursoft.vidcat.Store

enum class PickKind { Visual, Audio }

enum class MediaKind { Video, Image, Audio }

data class MediaInfo(
    val kind: MediaKind,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
)

/** Pull-based PCM source: 44.1 kHz, stereo, interleaved 16-bit. Reads are sequential. */
interface AudioSource {
    val totalFrames: Long
    /** Returns up to [frames] stereo frames (2 shorts each); an empty array means the end. */
    fun read(frames: Int): ShortArray
}

interface VideoEncoder {
    /** [argb] is width*height opaque ARGB pixels. Frames arrive in order. */
    suspend fun writeFrame(argb: IntArray, ptsUs: Long)
    /** Completes the file. Returns false if the encoder failed. */
    suspend fun finish(): Boolean
    fun cancel()
}

interface PreviewAudioPlayer {
    fun load(path: String)
    fun play(fromMs: Long)
    fun pause()
    fun release()
}

/**
 * Everything the shared editor needs from the operating system.
 * Android: AndroidPlatform (MediaCodec, MediaMetadataRetriever, MediaStore).
 * iOS: IosPlatform, backed by the Swift PlatformBridge (AVFoundation, Photos).
 */
interface Platform {
    val languageCode: String
    /** True when video frames decode fastest in time order; jumping ahead to prefetch would only slow it down. */
    val sequentialFrames: Boolean get() = false
    val appDir: String
    val cacheDir: String

    /** Opens the system picker. Picked files are copied into app storage; [onResult] gets their paths on the main thread. */
    fun pickMedia(kind: PickKind, onResult: (List<String>) -> Unit)

    suspend fun probe(path: String): MediaInfo?
    suspend fun videoFrame(path: String, timeMs: Long, maxSide: Int, mode: FrameMode): ImageBitmap?
    suspend fun image(path: String, maxSide: Int): ImageBitmap?
    /** Whole audio track decoded to 44.1 kHz stereo interleaved 16-bit PCM. */
    suspend fun decodeAudio(path: String): ShortArray?
    fun pixelsToImage(argb: IntArray, width: Int, height: Int): ImageBitmap

    fun createEncoder(path: String, width: Int, height: Int, fps: Int, bitrate: Int, audio: AudioSource?): VideoEncoder
    suspend fun saveToGallery(path: String): Boolean

    fun readText(path: String): String?
    fun writeText(path: String, text: String)
    fun writeBytes(path: String, bytes: ByteArray)
    fun listFiles(dir: String): List<String>
    fun deleteFile(path: String)

    val audioPlayer: PreviewAudioPlayer

    /** In-app purchases: App Store on iOS, Google Play on Android. */
    val store: Store
    /** Where purchases are billed, for the paywall's subscription terms. */
    val storeName: String
    fun openUrl(url: String)

    /**
     * While an export runs: keeps the screen from turning off and asks the system for time to
     * keep working if the app goes to the background.
     */
    fun setExporting(active: Boolean)

    /** Test builds only: Pro is on without a purchase. */
    val forcePro: Boolean get() = false
}

const val SAMPLE_RATE = 44_100

/** How a video frame is used, which decides how it is decoded. */
enum class FrameMode {
    /** Timeline and project thumbnails: any nearby frame will do, found fast. */
    Thumb,
    /** Editor preview: frames come in playback order, a frame a few ms off is fine. */
    Preview,
    /** Export: the exact frame, in order. */
    Export,
}
