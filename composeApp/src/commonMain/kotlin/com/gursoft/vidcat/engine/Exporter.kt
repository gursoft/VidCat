package com.gursoft.vidcat.engine

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.platform.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ExportSettings(val shortSide: Int, val fps: Int, val quality: Quality) {
    enum class Quality(val bitsPerPixel: Float) { Low(0.07f), Medium(0.11f), High(0.17f) }

    fun size(project: Project): Pair<Int, Int> {
        val pw = project.width
        val ph = project.height
        val s = shortSide.toFloat() / min(pw, ph)
        var w = (pw * s).roundToInt()
        var h = (ph * s).roundToInt()
        // Hardware encoders want even sizes and rarely accept more than 4096 on a side.
        val cap = 3840f / max(w, h)
        if (cap < 1f) { w = (w * cap).roundToInt(); h = (h * cap).roundToInt() }
        return (w / 2 * 2) to (h / 2 * 2)
    }

    fun bitrate(w: Int, h: Int) = (w * h * fps * quality.bitsPerPixel).toInt().coerceIn(1_000_000, 80_000_000)
}

sealed interface ExportResult {
    data object Saved : ExportResult
    data class SavedNotInGallery(val path: String) : ExportResult
    data class Failed(val reason: String) : ExportResult
}

/**
 * Renders the project frame by frame with the same [Compositor] as the preview and hands
 * frames plus the audio mix to the platform encoder.
 */
class Exporter(
    private val platform: Platform,
    private val audioCache: AudioCache,
    private val fontFamilyResolver: FontFamily.Resolver,
) {
    /** [watermark], when given, is drawn small and translucent in the bottom-right corner (free version). */
    suspend fun export(project: Project, settings: ExportSettings, watermark: ImageBitmap? = null, onProgress: (Float) -> Unit): ExportResult = withContext(Dispatchers.Default) {
        val (w, h) = settings.size(project)
        val fps = settings.fps
        val total = (project.durationMs * fps / 1000).toInt().coerceAtLeast(1)
        val safeName = project.name.filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }.trim().ifEmpty { "VidCat" }
        val out = "${platform.cacheDir}/$safeName ${kotlinx.datetime.Clock.System.now().toEpochMilliseconds() % 100000}.mp4"

        for (s in Mixer.sources(project)) audioCache.load(s)
        val mixer = Mixer(project, audioCache).takeIf { Mixer.sources(project).isNotEmpty() }

        val encoder = try {
            platform.createEncoder(out, w, h, fps, settings.bitrate(w, h), mixer)
        } catch (e: Throwable) {
            return@withContext ExportResult.Failed(e.message ?: "encoder")
        }

        val density = Density(1f)
        val measurer = TextMeasurer(fontFamilyResolver, density, LayoutDirection.Ltr)
        val frames = ExportFrames(platform)
        val compositor = Compositor(frames, measurer, preview = false)
        val bitmap = ImageBitmap(w, h)
        val canvas = Canvas(bitmap)
        val drawScope = CanvasDrawScope()
        val pixels = IntArray(w * h)
        val size = Size(w.toFloat(), h.toFloat())

        try {
            for (i in 0 until total) {
                ensureActive()
                val t = i * 1000L / fps
                var attempts = 0
                do {
                    drawScope.draw(density, LayoutDirection.Ltr, canvas, size) {
                        compositor.draw(this, project, t)
                        if (watermark != null) drawWatermark(watermark)
                    }
                    if (!frames.hasMissing) break
                    frames.loadMissing()
                    attempts++
                } while (attempts < 2)
                frames.endFrame()
                bitmap.readPixels(pixels, 0, 0, w, h)
                encoder.writeFrame(pixels, t * 1000)
                onProgress((i + 1f) / total * 0.97f)
            }
            if (!encoder.finish()) return@withContext ExportResult.Failed("encoder")
        } catch (e: Throwable) {
            encoder.cancel()
            throw e
        }
        onProgress(0.99f)
        val saved = platform.saveToGallery(out)
        onProgress(1f)
        if (saved) ExportResult.Saved else ExportResult.SavedNotInGallery(out)
    }
}

/** The free version's mark: about a fifth of the frame wide, in the bottom-right corner. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWatermark(mark: ImageBitmap) {
    val short = min(size.width, size.height)
    val w = max(short * 0.26f, 60f)
    val h = w * mark.height / mark.width
    val margin = short * 0.035f
    val x = size.width - w - margin
    val y = size.height - h - margin
    drawImage(
        mark,
        dstOffset = androidx.compose.ui.unit.IntOffset(x.roundToInt(), y.roundToInt()),
        dstSize = androidx.compose.ui.unit.IntSize(w.roundToInt(), h.roundToInt()),
        alpha = 0.6f,
        filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
    )
}
