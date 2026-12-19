package com.gursoft.vidcat

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.gursoft.vidcat.platform.AudioSource
import com.gursoft.vidcat.platform.MediaInfo
import com.gursoft.vidcat.platform.MediaKind
import com.gursoft.vidcat.platform.PickKind
import com.gursoft.vidcat.platform.Platform
import com.gursoft.vidcat.platform.PreviewAudioPlayer
import com.gursoft.vidcat.platform.SAMPLE_RATE
import com.gursoft.vidcat.platform.VideoEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val imageExt = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
private val audioExt = setOf("mp3", "m4a", "aac", "wav", "ogg", "oga", "flac", "opus", "amr", "3ga", "weba")

internal fun kindOf(path: String): MediaKind {
    val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        in imageExt -> MediaKind.Image
        in audioExt -> MediaKind.Audio
        else -> MediaKind.Video
    }
}

/**
 * Android side of the editor: Photo Picker, MediaMetadataRetriever frames, MediaCodec audio
 * decode and video encode, MediaStore export. Must be created in Activity.onCreate before
 * setContent, because it registers activity result launchers.
 */
class AndroidPlatform(private val activity: ComponentActivity) : Platform {
    private val context = activity.applicationContext
    private val scope = MainScope()

    override val languageCode: String = Locale.getDefault().language
    override val store: Store by lazy { PlayStore(activity) }
    override val storeName: String = "Google Play"

    override val forcePro: Boolean get() = BuildConfig.FORCE_PRO

    override fun setExporting(active: Boolean) {
        activity.runOnUiThread {
            // The screen stays on while exporting; the export itself keeps running in the background.
            if (active) activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun openUrl(url: String) {
        runCatching {
            activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }
    }
    override val appDir: String = context.filesDir.absolutePath
    override val cacheDir: String = context.cacheDir.absolutePath

    private var pickCallback: ((List<String>) -> Unit)? = null

    private val visualLauncher = activity.registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { onPicked(it) }
    private val audioLauncher = activity.registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { onPicked(it) }

    override fun pickMedia(kind: PickKind, onResult: (List<String>) -> Unit) {
        pickCallback = onResult
        when (kind) {
            PickKind.Visual -> visualLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            PickKind.Audio -> audioLauncher.launch("audio/*")
        }
    }

    private fun onPicked(uris: List<Uri>) {
        val callback = pickCallback ?: return
        pickCallback = null
        if (uris.isEmpty()) { callback(emptyList()); return }
        scope.launch {
            val paths = withContext(Dispatchers.IO) {
                val dir = File(appDir, "media").apply { mkdirs() }
                uris.mapIndexedNotNull { i, uri ->
                    runCatching {
                        val mime = context.contentResolver.getType(uri)
                        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                            ?: uri.lastPathSegment?.substringAfterLast('.', "mp4") ?: "mp4"
                        val file = File(dir, "${System.currentTimeMillis()}_$i.$ext")
                        context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it, 1 shl 16) } }
                        file.absolutePath
                    }.getOrNull()
                }
            }
            callback(paths)
        }
    }

    // region probing and decoding

    private class VideoHandle(val retriever: MediaMetadataRetriever, val width: Int, val height: Int)
    private val handles = HashMap<String, VideoHandle>()

    private fun handle(path: String): VideoHandle = synchronized(handles) {
        handles.getOrPut(path) {
            val r = MediaMetadataRetriever().apply { setDataSource(path) }
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (handles.size > 12) handles.remove(handles.keys.first())?.retriever?.release()
            VideoHandle(r, w, h)
        }
    }

    override suspend fun probe(path: String): MediaInfo? = withContext(Dispatchers.IO) {
        runCatching {
            when (kindOf(path)) {
                MediaKind.Image -> {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(path, o)
                    val orientation = runCatching {
                        ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                    val swap = orientation == ExifInterface.ORIENTATION_ROTATE_90 || orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                        orientation == ExifInterface.ORIENTATION_TRANSPOSE || orientation == ExifInterface.ORIENTATION_TRANSVERSE
                    MediaInfo(MediaKind.Image, 0, if (swap) o.outHeight else o.outWidth, if (swap) o.outWidth else o.outHeight, false)
                }
                else -> {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(path)
                        val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        val hasVideo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
                        val hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                        var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        if (rot == 90 || rot == 270) { val tmp = w; w = h; h = tmp }
                        if (duration <= 0) null
                        else MediaInfo(if (hasVideo) MediaKind.Video else MediaKind.Audio, duration, w, h, hasAudio)
                    } finally {
                        r.release()
                    }
                }
            }
        }.getOrNull()
    }

    override suspend fun videoFrame(path: String, timeMs: Long, maxSide: Int, mode: com.gursoft.vidcat.platform.FrameMode): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val h = handle(path)
            val s = min(1f, maxSide.toFloat() / max(1, max(h.width, h.height)))
            val dw = max(2, (h.width * s).roundToInt())
            val dh = max(2, (h.height * s).roundToInt())
            val option = if (mode != com.gursoft.vidcat.platform.FrameMode.Thumb) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            val bmp = synchronized(h) { h.retriever.getScaledFrameAtTime(timeMs * 1000, option, dw, dh) }
            bmp?.let { ensureSoftware(it).asImageBitmap() }
        }.getOrNull()
    }

    private fun ensureSoftware(b: Bitmap): Bitmap =
        if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)

    override suspend fun image(path: String, maxSide: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val source = ImageDecoder.createSource(File(path))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val s = min(1f, maxSide.toFloat() / max(info.size.width, info.size.height))
                decoder.setTargetSize(max(1, (info.size.width * s).roundToInt()), max(1, (info.size.height * s).roundToInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }.let { ensureSoftware(it).asImageBitmap() }
        }.getOrNull()
    }

    override suspend fun decodeAudio(path: String): ShortArray? = withContext(Dispatchers.IO) {
        runCatching { decodeAudioFile(path) }.getOrNull()
    }

    private fun decodeAudioFile(path: String): ShortArray? {
        val ex = MediaExtractor()
        ex.setDataSource(path)
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        if (track == null) { ex.release(); return null }
        ex.selectTrack(track)
        val format = ex.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var isFloat = false
        var buf = ShortArray(1 shl 20)
        var n = 0
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        try {
            while (!outputDone) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)!!
                        val size = ex.readSampleData(ib, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    }
                    oi >= 0 -> {
                        val ob = codec.getOutputBuffer(oi)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.nativeOrder())
                        val count = if (isFloat) info.size / 4 else info.size / 2
                        if (n + count > buf.size) buf = buf.copyOf(max(buf.size * 2, n + count))
                        if (isFloat) {
                            val fb = ob.asFloatBuffer()
                            for (k in 0 until count) buf[n + k] = (fb.get(k).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                        } else {
                            ob.asShortBuffer().get(buf, n, count)
                        }
                        n += count
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            ex.release()
        }
        return toStereo44k(buf, n, rate, channels)
    }

    // endregion

    override fun pixelsToImage(argb: IntArray, width: Int, height: Int): ImageBitmap =
        Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()

    override fun createEncoder(path: String, width: Int, height: Int, fps: Int, bitrate: Int, audio: AudioSource?): VideoEncoder =
        AndroidEncoder(path, width, height, fps, bitrate, audio, cacheDir)

    override suspend fun saveToGallery(path: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(path)
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VidCat")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)!!
            resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            file.delete()
            true
        }.getOrDefault(false)
    }

    override fun readText(path: String): String? = runCatching { File(path).takeIf { it.exists() }?.readText() }.getOrNull()
    override fun writeText(path: String, text: String) { File(path).apply { parentFile?.mkdirs() }.writeText(text) }
    override fun writeBytes(path: String, bytes: ByteArray) { File(path).apply { parentFile?.mkdirs() }.writeBytes(bytes) }
    override fun listFiles(dir: String): List<String> = File(dir).list()?.toList() ?: emptyList()
    override fun deleteFile(path: String) { File(path).delete() }

    override val audioPlayer: PreviewAudioPlayer = object : PreviewAudioPlayer {
        private var player: MediaPlayer? = null
        override fun load(path: String) {
            player?.release()
            player = runCatching { MediaPlayer().apply { setDataSource(path); prepare() } }.getOrNull()
        }
        override fun play(fromMs: Long) {
            val p = player ?: return
            p.seekTo(fromMs, MediaPlayer.SEEK_CLOSEST)
            p.start()
        }
        override fun pause() { player?.takeIf { it.isPlaying }?.pause() }
        override fun release() { player?.release(); player = null }
    }
}

/** Converts interleaved PCM at any rate and channel count to 44.1 kHz stereo. */
internal fun toStereo44k(src: ShortArray, n: Int, rate: Int, channels: Int): ShortArray {
    val ch = max(1, channels)
    val frames = n / ch
    if (frames == 0) return ShortArray(0)
    val outFrames = (frames.toLong() * SAMPLE_RATE / rate).toInt()
    val out = ShortArray(outFrames * 2)
    val step = rate.toDouble() / SAMPLE_RATE
    for (i in 0 until outFrames) {
        val pos = i * step
        val a = pos.toInt().coerceAtMost(frames - 1)
        val b = (a + 1).coerceAtMost(frames - 1)
        val f = (pos - a).toFloat()
        val l = src[a * ch] * (1 - f) + src[b * ch] * f
        val r = if (ch > 1) src[a * ch + 1] * (1 - f) + src[b * ch + 1] * f else l
        out[i * 2] = l.toInt().toShort()
        out[i * 2 + 1] = r.toInt().toShort()
    }
    return out
}
