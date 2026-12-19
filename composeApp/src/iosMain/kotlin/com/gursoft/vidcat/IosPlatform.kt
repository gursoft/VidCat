package com.gursoft.vidcat

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.gursoft.vidcat.platform.AudioSource
import com.gursoft.vidcat.platform.MediaInfo
import com.gursoft.vidcat.platform.MediaKind
import com.gursoft.vidcat.platform.PickKind
import com.gursoft.vidcat.platform.Platform
import com.gursoft.vidcat.platform.PreviewAudioPlayer
import com.gursoft.vidcat.platform.SAMPLE_RATE
import com.gursoft.vidcat.platform.VideoEncoder
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

internal fun ShortArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = (size * 2).toULong()) }

/** ARGB ints are B,G,R,A in little-endian memory, which is exactly BGRA. */
internal fun IntArray.toBgraNSData(): NSData =
    usePinned { NSData.create(bytes = it.addressOf(0), length = (size * 4).toULong()) }

internal fun NSData.toByteArray(): ByteArray {
    val n = length.toInt()
    val out = ByteArray(n)
    if (n > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

internal fun NSData.toShortArray(): ShortArray {
    val n = length.toInt() / 2
    val out = ShortArray(n)
    if (n > 0) out.usePinned { memcpy(it.addressOf(0), bytes, (n * 2).toULong()) }
    return out
}

class IosPlatform(private val bridge: IosBridge) : Platform {
    override val languageCode: String = bridge.languageCode()
    override val sequentialFrames: Boolean get() = true
    override val storeName: String = "Apple ID"

    override val store: Store = object : Store {
        override fun start(productIds: List<String>, listener: StoreListener) {
            bridge.storeStart(productIds, object : IosStoreListener {
                override fun onProducts(ids: List<String>, prices: List<String>) = listener.onProducts(ids.zip(prices).toMap())
                override fun onEntitlement(pro: Boolean) = listener.onEntitlement(pro)
                override fun onFinished(outcome: String) = listener.onFinished(outcome)
            })
        }
        override fun purchase(productId: String) = bridge.storeBuy(productId)
        override fun restore() = bridge.storeRestore()
    }

    private var backgroundTask: ULong = 0u

    override fun setExporting(active: Boolean) {
        val app = platform.UIKit.UIApplication.sharedApplication
        // No auto-lock while exporting.
        app.idleTimerDisabled = active
        if (active) {
            if (backgroundTask == 0uL) {
                // If the user switches away, iOS gives the app some more time to finish.
                backgroundTask = app.beginBackgroundTaskWithName("VidCat export") {
                    app.endBackgroundTask(backgroundTask)
                    backgroundTask = 0u
                }
            }
        } else if (backgroundTask != 0uL) {
            app.endBackgroundTask(backgroundTask)
            backgroundTask = 0u
        }
    }

    override fun openUrl(url: String) {
        val u = platform.Foundation.NSURL.URLWithString(url) ?: return
        platform.UIKit.UIApplication.sharedApplication.openURL(u, emptyMap<Any?, Any>(), null)
    }
    override val appDir: String = bridge.appDirectory()
    override val cacheDir: String = bridge.cacheDirectory()

    override fun pickMedia(kind: PickKind, onResult: (List<String>) -> Unit) {
        bridge.pickMedia(if (kind == PickKind.Visual) 0 else 1, object : PickCallback {
            override fun onPicked(paths: List<String>) = onResult(paths)
        })
    }

    override suspend fun probe(path: String): MediaInfo? = withContext(Dispatchers.Default) {
        bridge.probe(path)?.let {
            val kind = when (it.kind) { 1 -> MediaKind.Image; 2 -> MediaKind.Audio; else -> MediaKind.Video }
            MediaInfo(kind, it.durationMs, it.width, it.height, it.hasAudio)
        }
    }

    override suspend fun videoFrame(path: String, timeMs: Long, maxSide: Int, mode: com.gursoft.vidcat.platform.FrameMode): ImageBitmap? = withContext(Dispatchers.Default) {
        val f = autoreleasepool { bridge.videoFrame(path, timeMs, maxSide, mode.ordinal) } ?: return@withContext null
        if (f.width <= 0 || f.height <= 0 || f.pixels.length.toInt() < f.width * f.height * 4) return@withContext null
        // Raw pixels make a ready raster image; it draws the same on the screen and into export frames.
        val bmp = Bitmap()
        bmp.installPixels(ImageInfo(f.width, f.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL), f.pixels.toByteArray(), f.width * 4)
        bmp.setImmutable()
        bmp.asComposeImageBitmap()
    }

    override suspend fun image(path: String, maxSide: Int): ImageBitmap? = withContext(Dispatchers.Default) {
        bridge.loadImage(path, maxSide)?.let { decode(it) }
    }

    private fun decode(data: NSData): ImageBitmap? =
        runCatching {
            val image = Image.makeFromEncoded(data.toByteArray())
            // Decode now into a raster bitmap, so it draws the same into export frames as on screen.
            Bitmap.makeFromImage(image).apply { setImmutable() }.asComposeImageBitmap()
        }.getOrNull()

    override suspend fun decodeAudio(path: String): ShortArray? = withContext(Dispatchers.Default) {
        bridge.decodeAudio(path)?.toShortArray()
    }

    override fun pixelsToImage(argb: IntArray, width: Int, height: Int): ImageBitmap {
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
        val bytes = ByteArray(width * height * 4)
        for (i in argb.indices) {
            val c = argb[i]
            val o = i * 4
            bytes[o] = (c and 0xFF).toByte()
            bytes[o + 1] = ((c shr 8) and 0xFF).toByte()
            bytes[o + 2] = ((c shr 16) and 0xFF).toByte()
            bytes[o + 3] = ((c ushr 24) and 0xFF).toByte()
        }
        val bmp = Bitmap()
        bmp.installPixels(info, bytes, width * 4)
        return bmp.asComposeImageBitmap()
    }

    override fun createEncoder(path: String, width: Int, height: Int, fps: Int, bitrate: Int, audio: AudioSource?): VideoEncoder {
        check(bridge.startWriter(path, width, height, fps, bitrate, audio != null)) { "AVAssetWriter ${width}x$height: ${bridge.lastWriterError()}" }
        return IosEncoder(bridge, audio)
    }

    override suspend fun saveToGallery(path: String): Boolean = withContext(Dispatchers.Default) { bridge.saveToPhotos(path) }

    override fun readText(path: String): String? = bridge.readText(path)
    override fun writeText(path: String, text: String) = bridge.writeText(path, text)
    override fun writeBytes(path: String, bytes: ByteArray) = bridge.writeData(path, bytes.toNSData())
    override fun listFiles(dir: String): List<String> = bridge.listFiles(dir)
    override fun deleteFile(path: String) = bridge.deleteFile(path)

    override val audioPlayer: PreviewAudioPlayer = object : PreviewAudioPlayer {
        override fun load(path: String) = bridge.audioLoad(path)
        override fun play(fromMs: Long) = bridge.audioPlay(fromMs)
        override fun pause() = bridge.audioPause()
        override fun release() = bridge.audioPause()
    }
}

/** Feeds frames to AVAssetWriter and keeps the audio about half a second ahead so the writer can interleave. */
private class IosEncoder(private val bridge: IosBridge, private val audio: AudioSource?) : VideoEncoder {
    private var audioFrames = 0L
    private var pending: ShortArray? = null

    private var frameCount = 0

    @OptIn(kotlin.native.runtime.NativeRuntimeApi::class)
    override suspend fun writeFrame(argb: IntArray, ptsUs: Long) {
        withContext(Dispatchers.Default) {
            autoreleasepool {
                if (!bridge.appendVideoFrame(argb.toBgraNSData(), ptsUs)) error("video frame: ${bridge.lastWriterError() ?: "unknown"}")
                feedAudio(until = (ptsUs + 300_000) * SAMPLE_RATE / 1_000_000)
            }
            // Decoded frames hold native pixel memory the collector doesn't see; free it regularly
            // so a long export doesn't run out of memory.
            if (++frameCount % 30 == 0) kotlin.native.runtime.GC.collect()
        }
    }

    /** Sends audio up to [until]; a chunk the writer refuses is kept and retried next time. Returns false if it stopped early. */
    private fun feedAudio(until: Long): Boolean {
        val source = audio ?: return true
        while (audioFrames < until) {
            val chunk = pending ?: source.read(minOf(4096L, until - audioFrames).toInt())
            if (chunk.isEmpty()) return true
            if (!bridge.appendAudio(chunk.toNSData(), audioFrames)) {
                pending = chunk
                return false
            }
            pending = null
            audioFrames += chunk.size / 2
        }
        return true
    }

    override suspend fun finish(): Boolean = withContext(Dispatchers.Default) {
        bridge.markVideoFinished()
        var attempts = 0
        while (!feedAudio(until = Long.MAX_VALUE) && attempts < 400) {
            kotlinx.coroutines.delay(10)
            attempts++
        }
        if (!bridge.finishWriter()) error("finish: ${bridge.lastWriterError() ?: "unknown"}")
        true
    }

    override fun cancel() = bridge.cancelWriter()
}
