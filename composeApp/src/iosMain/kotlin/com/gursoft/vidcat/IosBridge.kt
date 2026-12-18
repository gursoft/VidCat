package com.gursoft.vidcat

import platform.Foundation.NSData

/**
 * Implemented in Swift by PlatformBridge. Methods are synchronous and are always called from a
 * background thread, except pickMedia and the audio* methods, which are called on the main thread.
 */
interface IosBridge {
    fun languageCode(): String
    fun appDirectory(): String
    fun cacheDirectory(): String

    /** kind 0 = photos and videos, 1 = audio files. Files are copied into app storage. */
    fun pickMedia(kind: Int, callback: PickCallback)

    fun probe(path: String): IosMediaInfo?
    /**
     * The frame as premultiplied BGRA pixels, orientation applied, scaled so its longer side is at most
     * maxSide. mode: 0 = thumbnail (nearest fast frame), 1 = preview, 2 = export (exact frame).
     */
    fun videoFrame(path: String, timeMs: Long, maxSide: Int, mode: Int): IosFrame?
    /** PNG data, orientation applied, scaled to maxSide. */
    fun loadImage(path: String, maxSide: Int): NSData?
    /** 44.1 kHz stereo interleaved signed 16-bit little-endian PCM. */
    fun decodeAudio(path: String): NSData?

    fun startWriter(path: String, width: Int, height: Int, fps: Int, bitrate: Int, withAudio: Boolean): Boolean
    /** BGRA pixels, width*height*4 bytes. */
    fun appendVideoFrame(bgra: NSData, ptsUs: Long): Boolean
    /** Returns false when the writer can't take audio right now; the caller retries later. */
    fun appendAudio(pcm: NSData, startFrame: Long): Boolean
    fun markVideoFinished()
    fun finishWriter(): Boolean
    fun cancelWriter()
    /** Why the last writer call failed, for the export error message. */
    fun lastWriterError(): String?
    fun saveToPhotos(path: String): Boolean

    fun readText(path: String): String?
    fun writeText(path: String, text: String)
    fun writeData(path: String, data: NSData)
    fun listFiles(dir: String): List<String>
    fun deleteFile(path: String)

    /** StoreKit 2. Results come back on the main thread through [listener]. */
    fun storeStart(productIds: List<String>, listener: IosStoreListener)
    fun storeBuy(productId: String)
    fun storeRestore()

    fun audioLoad(path: String)
    fun audioPlay(fromMs: Long)
    fun audioPause()
}

interface PickCallback {
    fun onPicked(paths: List<String>)
}

class IosMediaInfo(
    val kind: Int, // 0 video, 1 image, 2 audio
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
)

class IosFrame(val width: Int, val height: Int, val pixels: NSData)

/** Called by Swift on the main thread. Prices arrive as two parallel lists. */
interface IosStoreListener {
    fun onProducts(ids: List<String>, prices: List<String>)
    fun onEntitlement(pro: Boolean)
    fun onFinished(outcome: String)
}
