package com.gursoft.vidcat.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.gursoft.vidcat.model.ChromaKey
import com.gursoft.vidcat.platform.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Where the compositor gets pictures from. Returns null when a frame isn't available (yet). */
interface FrameSource {
    fun video(path: String, srcMs: Long, maxSide: Int, chroma: ChromaKey?, exact: Boolean): ImageBitmap?
    fun image(path: String, maxSide: Int, chroma: ChromaKey?): ImageBitmap?
}

internal data class FrameRequest(val path: String, val frameMs: Long, val maxSide: Int, val chroma: ChromaKey?, val exact: Boolean, val isImage: Boolean) {
    val key: String = "$path|$frameMs|$maxSide|${chroma?.takeIf { it.enabled }?.hashCode() ?: 0}|$isImage"
}

internal suspend fun loadFrame(platform: Platform, r: FrameRequest): ImageBitmap? {
    val bmp = if (r.isImage) platform.image(r.path, r.maxSide) else platform.videoFrame(r.path, r.frameMs, r.maxSide, r.exact)
    bmp ?: return null
    val key = r.chroma?.takeIf { it.enabled } ?: return bmp
    return withContext(Dispatchers.Default) { Chroma.apply(platform, bmp, key) }
}

/**
 * Asynchronous frame cache for the preview and timeline thumbnails. Lookups never block:
 * a miss schedules a decode and returns the closest frame already cached for that source,
 * so playback degrades to a lower frame rate instead of flickering. [version] bumps whenever
 * a decode lands, which redraws any canvas that read it.
 */
class FrameProvider(private val platform: Platform, private val scope: CoroutineScope) : FrameSource {
    var version by mutableIntStateOf(0)
        private set

    /** Insertion-ordered map used as an LRU: hits are moved to the end, the oldest entries are dropped. */
    private val cache = LinkedHashMap<String, ImageBitmap>()
    private var cacheBytes = 0L
    private val lastFor = HashMap<String, ImageBitmap>()
    private val pending = HashSet<String>()
    private var pendingLarge = 0
    private val decoders = Semaphore(2)

    override fun video(path: String, srcMs: Long, maxSide: Int, chroma: ChromaKey?, exact: Boolean): ImageBitmap? {
        val frameMs = srcMs / 40 * 40
        return lookup(FrameRequest(path, frameMs, maxSide, chroma, exact, isImage = false))
    }

    override fun image(path: String, maxSide: Int, chroma: ChromaKey?): ImageBitmap? =
        lookup(FrameRequest(path, 0, maxSide, chroma, exact = true, isImage = true))

    /** Warms the cache, e.g. for frames just ahead of the playhead. */
    fun prefetch(path: String, srcMs: Long, maxSide: Int, chroma: ChromaKey?) {
        video(path, srcMs, maxSide, chroma, exact = true)
    }

    private fun bytesOf(b: ImageBitmap) = b.width.toLong() * b.height * 4

    private fun lookup(r: FrameRequest): ImageBitmap? {
        cache.remove(r.key)?.let { hit ->
            cache[r.key] = hit
            return hit
        }
        val streamKey = "${r.path}|${r.maxSide}|${r.chroma?.takeIf { it.enabled }?.hashCode() ?: 0}"
        val large = r.maxSide > 200
        // While scrubbing, every position asks for a new full-size frame. Only a few large decodes
        // may be queued at once; later requests are retried on the next redraw, so the newest
        // position wins and memory stays bounded.
        if (large && pendingLarge >= 2) return lastFor[streamKey]
        if (pending.add(r.key)) {
            if (large) pendingLarge++
            scope.launch {
                val bmp = try {
                    decoders.withPermit { runCatching { loadFrame(platform, r) }.getOrNull() }
                } finally {
                    pending.remove(r.key)
                    if (large) pendingLarge--
                }
                if (bmp != null) {
                    cache.remove(r.key)?.let { cacheBytes -= bytesOf(it) }
                    cache[r.key] = bmp
                    cacheBytes += bytesOf(bmp)
                    while (cache.size > 1 && (cacheBytes > MAX_CACHE_BYTES || cache.size > 240)) {
                        val oldest = cache.keys.first()
                        cache.remove(oldest)?.let { cacheBytes -= bytesOf(it) }
                    }
                    lastFor[streamKey] = bmp
                    version++
                }
            }
        }
        return lastFor[streamKey]
    }

    private companion object {
        const val MAX_CACHE_BYTES = 80L * 1024 * 1024
    }

    fun clear() {
        cache.clear()
        cacheBytes = 0
        lastFor.clear()
    }
}

/**
 * Frame source for export: misses are recorded, loaded, and the frame is drawn again,
 * so every exported frame uses exact, full-size pictures.
 */
class ExportFrames(private val platform: Platform) : FrameSource {
    private val ready = HashMap<String, ImageBitmap>()
    private val missing = LinkedHashMap<String, FrameRequest>()
    private val used = HashSet<String>()

    override fun video(path: String, srcMs: Long, maxSide: Int, chroma: ChromaKey?, exact: Boolean): ImageBitmap? =
        get(FrameRequest(path, srcMs, maxSide, chroma, exact = true, isImage = false))

    override fun image(path: String, maxSide: Int, chroma: ChromaKey?): ImageBitmap? =
        get(FrameRequest(path, 0, maxSide, chroma, exact = true, isImage = true))

    private fun get(r: FrameRequest): ImageBitmap? {
        used += r.key
        return ready[r.key] ?: run { missing[r.key] = r; null }
    }

    val hasMissing get() = missing.isNotEmpty()

    suspend fun loadMissing() {
        val list = missing.values.toList()
        missing.clear()
        for (r in list) loadFrame(platform, r)?.let { ready[r.key] = it }
    }

    /** Drops pictures the last frame didn't use; images stay since they never change. */
    fun endFrame() {
        val keep = used.toSet()
        ready.keys.retainAll { it in keep || it.endsWith("|true") }
        used.clear()
    }
}
