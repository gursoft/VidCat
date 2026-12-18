package com.gursoft.vidcat.engine

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.gursoft.vidcat.model.AnimType
import com.gursoft.vidcat.model.BackgroundMode
import com.gursoft.vidcat.model.CanvasFit
import com.gursoft.vidcat.model.Clip
import com.gursoft.vidcat.model.ClipType
import com.gursoft.vidcat.model.FontChoice
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.model.StickerKind
import com.gursoft.vidcat.model.TickerTemplate
import com.gursoft.vidcat.model.Track
import com.gursoft.vidcat.model.TransitionType
import com.gursoft.vidcat.t
import kotlin.math.PI
import kotlin.math.abs
import androidx.compose.ui.graphics.BlendMode
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Extra motion applied while a transition or animation runs. */
private data class Fx(
    val alpha: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val reveal: Float = 1f,
    /** Circle reveal radius as a fraction of the canvas diagonal; NaN when unused. */
    val circle: Float = Float.NaN,
    /** Wipe: visible fraction from the left; NaN when unused. */
    val wipe: Float = Float.NaN,
    /** Any other shape the element is visible through, in canvas coordinates. */
    val mask: Path? = null,
    /** Extra horizontal squeeze, for flips and the cube. */
    val scaleX: Float = 1f,
)

/**
 * Draws one frame of a project. The same code renders the preview and every exported frame,
 * so what you see is what you export. Layers draw bottom-up: the main track first, then each
 * track above it, so the top row of the timeline is always in front.
 */
class Compositor(
    private val frames: FrameSource,
    private val measurer: TextMeasurer,
    private val preview: Boolean,
) {
    /** Screen bounds of each visible element from the last drawn frame, back to front. Used for taps. */
    val bounds = LinkedHashMap<Long, Rect>()
    private var maxSide = 720

    fun draw(scope: DrawScope, project: Project, t: Long, selectedId: Long? = null) = with(scope) {
        bounds.clear()
        maxSide = (max(size.width, size.height)).toInt().coerceIn(64, if (preview) 720 else 4096)
        val visual = project.tracks.filter { it.kind == com.gursoft.vidcat.model.TrackKind.Visual && !it.hidden }

        drawBackground(project, t)
        for (track in visual.asReversed()) {
            if (track.main) drawMainTrack(project, track, t, selectedId)
            else track.clips.filter { it.contains(t) }.forEach { drawElement(project, it, t, main = false, Fx(), selectedId) }
        }
    }

    /** Topmost element under [point], or null. */
    fun hitTest(point: Offset): Long? = bounds.entries.reversed().firstOrNull { it.value.inflate(12f).contains(point) }?.key

    // region background and main track

    private fun DrawScope.drawBackground(project: Project, t: Long) {
        drawRect(Color(project.backgroundColor))
        if (project.background != BackgroundMode.Blur || project.fit == CanvasFit.Fill) return
        val main = project.mainTrack ?: return
        val clip = main.clips.firstOrNull { it.contains(t) } ?: return
        val img = frameOf(clip, t, side = 24) ?: return
        val scale = max(size.width / img.width, size.height / img.height)
        val w = img.width * scale
        val h = img.height * scale
        drawImage(
            img,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(img.width, img.height),
            dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
            dstSize = IntSize(w.toInt() + 1, h.toInt() + 1),
            filterQuality = FilterQuality.Low,
        )
        drawRect(Color.Black.copy(alpha = 0.28f))
    }

    private fun DrawScope.drawMainTrack(project: Project, track: Track, t: Long, selectedId: Long?) {
        val clips = track.clips
        val i = clips.indexOfFirst { it.contains(t) }
        if (i < 0) return
        // Is t inside a transition window around the cut before or after this clip?
        for (k in listOf(i - 1, i)) {
            val a = clips.getOrNull(k) ?: continue
            val b = clips.getOrNull(k + 1) ?: continue
            val tr = a.transition
            if (tr.type == TransitionType.None) continue
            val cut = a.endMs
            val half = tr.durationMs / 2
            if (t >= cut - half && t < cut + half) {
                val q = ((t - (cut - half)).toFloat() / tr.durationMs).coerceIn(0f, 1f)
                drawTransition(project, a, b, t, tr, q, selectedId)
                return
            }
        }
        drawElement(project, clips[i], t, main = true, Fx(), selectedId)
    }

    private fun DrawScope.drawTransition(project: Project, a: Clip, b: Clip, t: Long, tr: com.gursoft.vidcat.model.Transition, q: Float, selectedId: Long?) {
        val type = tr.type
        val ta = min(t, a.endMs - 1)
        val tb = max(t, b.startMs)
        val e = ease(q)
        val w = size.width
        val h = size.height
        when (type) {
            TransitionType.None, TransitionType.Fade -> {
                drawElement(project, a, ta, true, Fx(), selectedId)
                drawElement(project, b, tb, true, Fx(alpha = q), selectedId)
            }
            TransitionType.DipBlack, TransitionType.DipWhite, TransitionType.Flash -> {
                val color = if (type == TransitionType.DipBlack) Color.Black else Color.White
                if (q < 0.5f) drawElement(project, a, ta, true, Fx(), selectedId) else drawElement(project, b, tb, true, Fx(), selectedId)
                val k = if (type == TransitionType.Flash) (1f - abs(q - 0.5f) * 2f).let { it * it } else 1f - abs(q - 0.5f) * 2f
                drawRect(color.copy(alpha = k.coerceIn(0f, 1f)))
            }
            TransitionType.SlideLeft -> {
                drawElement(project, a, ta, true, Fx(dx = -e * w), selectedId)
                drawElement(project, b, tb, true, Fx(dx = (1 - e) * w), selectedId)
            }
            TransitionType.SlideRight -> {
                drawElement(project, a, ta, true, Fx(dx = e * w), selectedId)
                drawElement(project, b, tb, true, Fx(dx = -(1 - e) * w), selectedId)
            }
            TransitionType.SlideUp -> {
                drawElement(project, a, ta, true, Fx(dy = -e * h), selectedId)
                drawElement(project, b, tb, true, Fx(dy = (1 - e) * h), selectedId)
            }
            TransitionType.Wipe -> {
                drawElement(project, a, ta, true, Fx(), selectedId)
                drawElement(project, b, tb, true, Fx(wipe = e), selectedId)
            }
            TransitionType.ZoomIn -> {
                drawElement(project, a, ta, true, Fx(scale = 1f + e * 0.6f, alpha = 1f - e), selectedId)
                drawElement(project, b, tb, true, Fx(scale = 0.85f + 0.15f * e, alpha = e), selectedId)
            }
            TransitionType.ZoomOut -> {
                drawElement(project, a, ta, true, Fx(scale = 1f - e * 0.4f, alpha = 1f - e), selectedId)
                drawElement(project, b, tb, true, Fx(scale = 1.3f - 0.3f * e, alpha = e), selectedId)
            }
            TransitionType.Spin -> {
                drawElement(project, a, ta, true, Fx(rotation = e * 120f, scale = 1f - e * 0.5f, alpha = 1f - e), selectedId)
                drawElement(project, b, tb, true, Fx(rotation = -(1 - e) * 120f, scale = 0.5f + 0.5f * e, alpha = e), selectedId)
            }
            TransitionType.Circle -> {
                drawElement(project, a, ta, true, Fx(), selectedId)
                drawElement(project, b, tb, true, Fx(circle = e), selectedId)
            }
            TransitionType.SlideDown -> {
                drawElement(project, a, ta, true, Fx(dy = e * h), selectedId)
                drawElement(project, b, tb, true, Fx(dy = -(1 - e) * h), selectedId)
            }
            TransitionType.Pull -> {
                // The new clip slides in over the old one, which stays put and darkens.
                drawElement(project, a, ta, true, Fx(scale = 1f - 0.08f * e), selectedId)
                drawRect(Color.Black.copy(alpha = 0.45f * e))
                drawElement(project, b, tb, true, Fx(dx = (1 - e) * w), selectedId)
            }
            TransitionType.Bounce -> {
                // Slides in from the right and overshoots a little before settling.
                val s = 1.70158f * 1.2f
                val p1 = e - 1f
                val back = 1f + (s + 1f) * p1 * p1 * p1 + s * p1 * p1
                drawElement(project, a, ta, true, Fx(dx = -back * w * 0.35f, alpha = 1f - e), selectedId)
                drawElement(project, b, tb, true, Fx(dx = (1f - back) * w), selectedId)
            }
            TransitionType.ZoomSpin -> {
                drawElement(project, a, ta, true, Fx(rotation = e * 180f, scale = 1f + e * 1.2f, alpha = 1f - e), selectedId)
                drawElement(project, b, tb, true, Fx(rotation = -(1 - e) * 180f, scale = 0.2f + 0.8f * e, alpha = e), selectedId)
            }
            TransitionType.Swirl -> {
                drawElement(project, a, ta, true, Fx(rotation = e * 360f, scale = 1f - e * 0.9f), selectedId)
                drawElement(project, b, tb, true, Fx(rotation = -(1 - e) * 360f, scale = 0.1f + 0.9f * e, alpha = e), selectedId)
            }
            TransitionType.Shake -> {
                val amp = (1f - abs(q - 0.5f) * 2f) * w * 0.06f
                val jx = sin(q * 70f) * amp
                val jy = cos(q * 53f) * amp * 0.6f
                if (q < 0.5f) drawElement(project, a, ta, true, Fx(dx = jx, dy = jy, scale = 1.08f), selectedId)
                else drawElement(project, b, tb, true, Fx(dx = jx, dy = jy, scale = 1.08f), selectedId)
            }
            TransitionType.Glitch -> {
                // Flickers between the two clips with sideways jumps and colored bands.
                val step = (q * 14f).toInt()
                val showB = q > 0.5f == (step % 3 != 0)
                val k = 1f - abs(q - 0.5f) * 2f
                val jump = (if (step % 2 == 0) 1f else -1f) * w * 0.05f * k
                if (showB) drawElement(project, b, tb, true, Fx(dx = jump), selectedId) else drawElement(project, a, ta, true, Fx(dx = jump), selectedId)
                for (n in 0 until 4) {
                    val y = ((step * 37 + n * 53) % 100) / 100f * h
                    val bandColor = if (n % 2 == 0) Color(0xFFFF2D55) else Color(0xFF00E5FF)
                    drawRect(bandColor.copy(alpha = 0.35f * k), Offset(0f, y), Size(w, h * 0.025f * (1 + n % 3)))
                }
            }
            TransitionType.Burn -> {
                // Old clip burns out to a hot orange, the new one fades up from it.
                drawElement(project, a, ta, true, Fx(), selectedId)
                drawElement(project, b, tb, true, Fx(alpha = e), selectedId)
                val heat = 1f - abs(q - 0.5f) * 2f
                drawRect(Brush.radialGradient(listOf(Color(0xFFFFE082), Color(0xFFFF6D00), Color(0x00FF3D00)), center = Offset(w / 2, h / 2), radius = hypot(w, h) / 2), alpha = heat * 0.85f)
            }
            TransitionType.DipColor -> {
                if (q < 0.5f) drawElement(project, a, ta, true, Fx(), selectedId) else drawElement(project, b, tb, true, Fx(), selectedId)
                drawRect(Color(tr.color).copy(alpha = (1f - abs(q - 0.5f) * 2f).coerceIn(0f, 1f)))
            }
            TransitionType.FilmDissolve -> {
                // Light adds up like two exposures on film, so the middle runs brighter.
                drawElement(project, a, ta, true, Fx(alpha = 1f - e), selectedId)
                withBlend(BlendMode.Plus, e) { drawElement(project, b, tb, true, Fx(), selectedId) }
            }
            TransitionType.LumaFade -> {
                // The bright parts of the new clip come through first, the dark parts last.
                drawElement(project, a, ta, true, Fx(), selectedId)
                withBlend(BlendMode.Lighten, (e * 1.6f).coerceAtMost(1f)) { drawElement(project, b, tb, true, Fx(), selectedId) }
                if (e > 0.5f) drawElement(project, b, tb, true, Fx(alpha = (e - 0.5f) * 2f), selectedId)
            }
            TransitionType.LightLeak -> {
                drawElement(project, a, ta, true, Fx(), selectedId)
                drawElement(project, b, tb, true, Fx(alpha = e), selectedId)
                val glow = 1f - abs(q - 0.5f) * 2f
                val cx = w * (-0.2f + 1.4f * q)
                drawRect(
                    Brush.radialGradient(listOf(Color(0xFFFFD180), Color(0xFFFF8A65), Color(0x00FF5252)), center = Offset(cx, h * 0.35f), radius = hypot(w, h) * 0.55f),
                    alpha = glow * 0.9f, blendMode = BlendMode.Plus,
                )
                drawRect(
                    Brush.radialGradient(listOf(Color(0xFFFFF59D), Color(0x00FFAB40)), center = Offset(w - cx, h * 0.8f), radius = hypot(w, h) * 0.35f),
                    alpha = glow * 0.6f, blendMode = BlendMode.Plus,
                )
            }
            TransitionType.WhipPan -> {
                // A fast pan: the old clip whips off to the left, the new one whips in, smeared by motion.
                if (q < 0.5f) {
                    val p = q * 2f
                    ghosts(project, a, ta, dx = -p * p * w * 0.7f, spread = p * w * 0.06f, selectedId = selectedId)
                } else {
                    val p = (1f - q) * 2f
                    ghosts(project, b, tb, dx = p * p * w * 0.7f, spread = p * w * 0.06f, selectedId = selectedId)
                }
            }
            TransitionType.BlurFade -> {
                val r = (1f - abs(q - 0.5f) * 2f) * min(w, h) * 0.025f
                val clip = if (q < 0.5f) a else b
                ghosts(project, clip, if (q < 0.5f) ta else tb, dx = 0f, spread = r, selectedId = selectedId, around = true)
            }
            TransitionType.Flip -> {
                // A card turning over: the old clip narrows to an edge, the new one opens from it.
                drawRect(Color.Black)
                val sx = abs(cos(e * PI.toFloat()))
                if (e < 0.5f) drawElement(project, a, ta, true, Fx(scaleX = sx.coerceAtLeast(0.01f)), selectedId)
                else drawElement(project, b, tb, true, Fx(scaleX = sx.coerceAtLeast(0.01f)), selectedId)
            }
            TransitionType.Cube -> {
                // Two faces of a turning cube: the old face folds away to the left as the new one swings in.
                drawRect(Color.Black)
                drawElement(project, a, ta, true, Fx(scaleX = (1f - e).coerceAtLeast(0.01f), dx = -w / 2f * e), selectedId)
                drawRect(Color.Black.copy(alpha = 0.35f * e), Offset.Zero, Size(w * (1f - e), h))
                drawElement(project, b, tb, true, Fx(scaleX = e.coerceAtLeast(0.01f), dx = w / 2f * (1f - e)), selectedId)
                drawRect(Color.Black.copy(alpha = 0.35f * (1f - e)), Offset(w * (1f - e), 0f), Size(w * e, h))
            }
            TransitionType.PagePeel -> {
                // The old clip curls away from the bottom-right corner like a page.
                val total = w + h
                val line = total * (1f - e)
                drawElement(project, b, tb, true, Fx(), selectedId)
                val kept = halfPlane(w, h, line, keepBelow = true)
                drawElement(project, a, ta, true, Fx(mask = kept.toPath()), selectedId)
                val flap = halfPlane(w, h, line, keepBelow = false).map { (x, y) -> Offset(line - y, line - x) }
                if (flap.size >= 3) {
                    val path = flap.toPath()
                    drawPath(path, Color.Black.copy(alpha = 0.25f), style = androidx.compose.ui.graphics.drawscope.Fill)
                    drawPath(path, Brush.linearGradient(listOf(Color(0xFFF5F5F5), Color(0xFFBDBDBD)), start = flap.first(), end = Offset(line - h, line - w)))
                }
            }
            else -> {
                // Shape reveals: the new clip shows through a growing shape over the old one.
                drawElement(project, a, ta, true, Fx(), selectedId)
                drawElement(project, b, tb, true, Fx(mask = revealMask(type, e, w, h)), selectedId)
            }
        }
    }

    /** Draws inside a layer that is composited with [mode] at [alpha]. */
    private fun DrawScope.withBlend(mode: BlendMode, alpha: Float, block: DrawScope.() -> Unit) {
        val paint = androidx.compose.ui.graphics.Paint().apply { blendMode = mode; this.alpha = alpha.coerceIn(0f, 1f) }
        drawContext.canvas.saveLayer(Rect(Offset.Zero, size), paint)
        block()
        drawContext.canvas.restore()
    }

    /** A soft smear: the clip drawn several times, slightly shifted, for motion and focus blur. */
    private fun DrawScope.ghosts(project: Project, c: Clip, t: Long, dx: Float, spread: Float, selectedId: Long?, around: Boolean = false) {
        drawElement(project, c, t, true, Fx(dx = dx), selectedId)
        if (spread < 0.5f) return
        val offsets = if (around) listOf(Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f), Offset(-0.7f, -0.7f), Offset(0.7f, 0.7f))
        else listOf(Offset(-1f, 0f), Offset(-2f, 0f), Offset(1f, 0f), Offset(2f, 0f))
        for (o in offsets) drawElement(project, c, t, true, Fx(dx = dx + o.x * spread, dy = o.y * spread, alpha = 0.3f), selectedId)
    }

    /** The corners of the canvas on one side of the line x + y = [line]. */
    private fun halfPlane(w: Float, h: Float, line: Float, keepBelow: Boolean): List<Offset> {
        val corners = listOf(Offset(0f, 0f), Offset(w, 0f), Offset(w, h), Offset(0f, h))
        fun inside(p: Offset) = if (keepBelow) p.x + p.y <= line else p.x + p.y > line
        val out = ArrayList<Offset>()
        for (i in corners.indices) {
            val p = corners[i]
            val n = corners[(i + 1) % corners.size]
            if (inside(p)) out += p
            if (inside(p) != inside(n)) {
                val dp = p.x + p.y - line
                val dn = n.x + n.y - line
                val k = dp / (dp - dn)
                out += Offset(p.x + (n.x - p.x) * k, p.y + (n.y - p.y) * k)
            }
        }
        return out
    }

    private fun List<Offset>.toPath() = Path().apply {
        if (isEmpty()) return@apply
        moveTo(first().x, first().y)
        drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }

    /** The area of the incoming clip that is visible at progress [e] of a shape transition. */
    private fun revealMask(type: TransitionType, e: Float, w: Float, h: Float): Path = Path().apply {
        when (type) {
            TransitionType.WipeLeft -> addRect(Rect(w * (1 - e), 0f, w, h))
            TransitionType.IrisSquare -> {
                val s = max(w, h) / 2f * e
                addRect(Rect(w / 2 - s, h / 2 - s, w / 2 + s, h / 2 + s))
            }
            TransitionType.DoorsVertical -> {
                val half = h / 2 * e
                addRect(Rect(0f, h / 2 - half, w, h / 2 + half))
            }
            TransitionType.WipeUp -> addRect(Rect(0f, h * (1 - e), w, h))
            TransitionType.WipeDown -> addRect(Rect(0f, 0f, w, h * e))
            TransitionType.Diamond -> {
                val r = (w + h) / 2f * e
                moveTo(w / 2, h / 2 - r); lineTo(w / 2 + r, h / 2); lineTo(w / 2, h / 2 + r); lineTo(w / 2 - r, h / 2); close()
            }
            TransitionType.Clock -> {
                // A hand sweeps clockwise from 12 o'clock.
                val r = hypot(w, h)
                if (e >= 0.999f) addRect(Rect(0f, 0f, w, h))
                else arcTo(Rect(Offset(w / 2, h / 2), r), -90f, 360f * e, forceMoveTo = true).also { lineTo(w / 2, h / 2); close() }
            }
            TransitionType.Blinds -> {
                val n = 8
                val band = h / n
                for (i in 0 until n) addRect(Rect(0f, i * band, w, i * band + band * e))
            }
            TransitionType.Bars -> {
                val n = 10
                val band = w / n
                for (i in 0 until n) {
                    // Stripes arrive one after another from the left.
                    val local = ((e * 1.6f) - i * 0.06f).coerceIn(0f, 1f)
                    addRect(Rect(i * band, 0f, i * band + band, h * local))
                }
            }
            TransitionType.DoorOpen -> {
                val half = w / 2 * e
                addRect(Rect(w / 2 - half, 0f, w / 2 + half, h))
            }
            TransitionType.DoorClose -> {
                val half = w / 2 * e
                addRect(Rect(0f, 0f, half, h)); addRect(Rect(w - half, 0f, w, h))
            }
            TransitionType.Squares -> {
                val cols = 8
                val cell = w / cols
                val rows = (h / cell).toInt() + 1
                for (r in 0 until rows) for (c in 0 until cols) {
                    // Each square grows in at its own moment, in a fixed scattered order.
                    val start = ((r * 7 + c * 13) % 17) / 17f * 0.6f
                    val k = ((e - start) / 0.4f).coerceIn(0f, 1f)
                    if (k > 0f) {
                        val cx = c * cell + cell / 2
                        val cy = r * cell + cell / 2
                        val s = cell / 2 * k + 0.5f
                        addRect(Rect(cx - s, cy - s, cx + s, cy + s))
                    }
                }
            }
            TransitionType.Heart -> {
                val s = hypot(w, h) * 1.3f * e
                val cx = w / 2
                val cy = h / 2 - s * 0.1f
                moveTo(cx, cy + s * 0.45f)
                cubicTo(cx - s * 0.9f, cy - s * 0.05f, cx - s * 0.45f, cy - s * 0.6f, cx, cy - s * 0.2f)
                cubicTo(cx + s * 0.45f, cy - s * 0.6f, cx + s * 0.9f, cy - s * 0.05f, cx, cy + s * 0.45f)
                close()
            }
            else -> addRect(Rect(0f, 0f, w * e, h))
        }
    }

    // endregion

    // region elements

    private fun DrawScope.drawElement(project: Project, c: Clip, t: Long, main: Boolean, fx0: Fx, selectedId: Long?) {
        val anim = if (main) Fx() else animFx(c, t)
        val fx = fx0.copy(
            alpha = fx0.alpha * anim.alpha,
            dx = fx0.dx + anim.dx,
            dy = fx0.dy + anim.dy,
            scale = fx0.scale * anim.scale,
            reveal = anim.reveal,
            scaleX = fx0.scaleX,
        )
        if (fx.alpha <= 0.003f) return
        val tf = c.transform
        val center = Offset(tf.x * size.width + fx.dx, tf.y * size.height + fx.dy)
        val scale = tf.scale * fx.scale
        val rotation = tf.rotation + fx.rotation
        val alpha = (fx.alpha * tf.opacity).coerceIn(0f, 1f)

        val draw: DrawScope.() -> Unit = {
            withTransform({
                translate(center.x, center.y)
                rotate(rotation, pivot = Offset.Zero)
                scale((if (tf.flipH) -scale else scale) * fx.scaleX, scale, pivot = Offset.Zero)
            }) {
                val local = when (c.type) {
                    ClipType.Video, ClipType.Image -> drawMedia(project, c, t, main, alpha)
                    ClipType.Text -> drawTextElement(c, alpha, fx.reveal)
                    ClipType.Sticker -> drawSticker(c, t, alpha)
                    ClipType.Ticker -> drawTicker(c, t, alpha, fx.reveal)
                    ClipType.Audio -> null
                }
                if (local != null) {
                    if (preview && c.id == selectedId) {
                        drawRect(
                            Color.White,
                            local.topLeft,
                            local.size,
                            style = Stroke(width = 2f / max(scale, 0.05f), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))),
                        )
                    }
                    bounds[c.id] = Rect(
                        center.x + local.left * scale, center.y + local.top * scale,
                        center.x + local.right * scale, center.y + local.bottom * scale,
                    )
                }
            }
        }

        when {
            fx.mask != null -> clipPath(fx.mask) { draw() }
            !fx.wipe.isNaN() -> clipRect(right = size.width * fx.wipe) { draw() }
            !fx.circle.isNaN() -> {
                val r = fx.circle * hypot(size.width, size.height) / 2f
                val path = Path().apply { addOval(Rect(Offset(size.width / 2, size.height / 2), r)) }
                clipPath(path) { draw() }
            }
            else -> draw()
        }
    }

    private fun frameOf(c: Clip, t: Long, side: Int = maxSide): ImageBitmap? {
        val path = c.path ?: return null
        val chroma = c.chroma.takeIf { it.enabled }
        return if (c.type == ClipType.Image) frames.image(path, min(side, 1600), chroma)
        else frames.video(path, c.sourceAt(t), side, chroma, exact = true)
    }

    /** Draws media centered on the origin. Returns its local rectangle. */
    private fun DrawScope.drawMedia(project: Project, c: Clip, t: Long, main: Boolean, alpha: Float): Rect? {
        val img = frameOf(c, t)
        val iw = (img?.width ?: c.mediaW).toFloat().takeIf { it > 0 } ?: 16f
        val ih = (img?.height ?: c.mediaH).toFloat().takeIf { it > 0 } ?: 9f
        val (w, h) = if (main) {
            val s = if (project.fit == CanvasFit.Fill) max(size.width / iw, size.height / ih) else min(size.width / iw, size.height / ih)
            iw * s to ih * s
        } else {
            var bw = size.width * 0.5f
            var bh = bw * ih / iw
            if (bh > size.height * 0.6f) { bh = size.height * 0.6f; bw = bh * iw / ih }
            bw to bh
        }
        val rect = Rect(-w / 2, -h / 2, w / 2, h / 2)
        if (img != null) {
            drawImage(
                img,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(img.width, img.height),
                dstOffset = IntOffset(rect.left.toInt(), rect.top.toInt()),
                dstSize = IntSize(w.toInt(), h.toInt()),
                alpha = alpha,
                colorFilter = Looks.colorFilter(c.adjust),
                filterQuality = FilterQuality.Medium,
            )
        } else if (!preview) {
            drawRect(Color.Black, rect.topLeft, rect.size, alpha = alpha)
        }
        return rect
    }

    private fun fontFamily(f: FontChoice) = when (f) {
        FontChoice.Sans -> FontFamily.SansSerif
        FontChoice.Serif -> FontFamily.Serif
        FontChoice.Mono -> FontFamily.Monospace
        FontChoice.Script -> FontFamily.Cursive
    }

    private fun DrawScope.measure(text: String, px: Float, color: Color, weight: FontWeight, maxWidth: Float, family: FontFamily = FontFamily.SansSerif, align: TextAlign = TextAlign.Center, maxLines: Int = 6): TextLayoutResult =
        measurer.measure(
            text,
            TextStyle(color = color, fontSize = px.toSp(), fontWeight = weight, fontFamily = family, textAlign = align, lineHeight = (px * 1.18f).toSp()),
            overflow = TextOverflow.Ellipsis,
            maxLines = maxLines,
            constraints = if (maxWidth >= 60_000f) Constraints() else Constraints(maxWidth = max(1f, maxWidth).toInt()),
            density = this,
        )

    private fun DrawScope.drawTextElement(c: Clip, alpha: Float, reveal: Float): Rect {
        val look = c.look
        val px = size.width / 14f * look.size
        val full = c.text.ifEmpty { " " }
        val shown = if (reveal < 1f) full.take((full.length * reveal).toInt()).ifEmpty { " " } else full
        val color = Color(look.color)
        val layoutFull = measure(full, px, color, if (look.bold) FontWeight.Bold else FontWeight.Normal, size.width * 0.9f, fontFamily(look.font))
        val layout = if (shown === full) layoutFull else measure(shown, px, color, if (look.bold) FontWeight.Bold else FontWeight.Normal, size.width * 0.9f, fontFamily(look.font))
        val w = layoutFull.size.width.toFloat()
        val h = layoutFull.size.height.toFloat()
        val pad = px * 0.3f
        val box = Rect(-w / 2 - pad, -h / 2 - pad * 0.6f, w / 2 + pad, h / 2 + pad * 0.6f)
        if (look.backgroundOn) {
            drawRoundRect(Color(look.background), box.topLeft, box.size, CornerRadius(px * 0.25f), alpha = alpha)
        }
        val topLeft = Offset(-w / 2, -h / 2)
        if (look.outline) {
            drawText(layout, color = Color.Black, topLeft = topLeft, alpha = alpha, drawStyle = Stroke(width = px * 0.14f))
        }
        drawText(
            layout, topLeft = topLeft, alpha = alpha,
            shadow = if (look.shadow && !look.backgroundOn) Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, px * 0.06f), px * 0.25f) else null,
        )
        return box
    }

    // endregion

    // region stickers

    private fun DrawScope.drawSticker(c: Clip, t: Long, alpha: Float): Rect {
        val u = min(size.width, size.height) / 10f
        val local = (t - c.startMs).toFloat()
        return when (c.sticker ?: StickerKind.Emoji) {
            StickerKind.Emoji -> {
                val l = measure(c.text, u * 1.6f, Color.White, FontWeight.Normal, size.width)
                drawText(l, topLeft = Offset(-l.size.width / 2f, -l.size.height / 2f), alpha = alpha)
                Rect(-l.size.width / 2f, -l.size.height / 2f, l.size.width / 2f, l.size.height / 2f)
            }
            StickerKind.Location -> pill(c, u, alpha, icon = { cx, cy, s -> pin(cx, cy, s, alpha) })
            StickerKind.Date -> pill(c, u, alpha, icon = { cx, cy, s -> calendar(cx, cy, s, alpha) })
            StickerKind.Time -> {
                val dark = c.style % 2 == 0
                val l = measure(c.text, u * 1.25f, if (dark) Color.White else Color(0xFF111111), FontWeight.Black, size.width, FontFamily.Monospace)
                val w = l.size.width + u * 0.8f
                val h = l.size.height + u * 0.3f
                val r = Rect(-w / 2, -h / 2, w / 2, h / 2)
                drawRoundRect(if (dark) Color.Black.copy(alpha = 0.72f) else Color.White, r.topLeft, r.size, CornerRadius(u * 0.3f), alpha = alpha)
                drawText(l, topLeft = Offset(-l.size.width / 2f, -l.size.height / 2f), alpha = alpha)
                r
            }
            StickerKind.Heart -> {
                val pulse = 1f + 0.14f * sin(local / 700f * 2 * PI).toFloat()
                val s = u * 1.2f
                drawPath(heart(s * pulse), Color(0xFFFF2D55), alpha = alpha)
                for (k in 0 until 3) {
                    val p = ((local / 1600f) + k / 3f) % 1f
                    val hp = heart(s * 0.28f)
                    withTransform({ translate(s * (0.9f + 0.25f * k), -p * s * 1.6f) }) { drawPath(hp, Color(0xFFFF6B8A), alpha = alpha * (1f - p)) }
                }
                Rect(-s, -s, s, s)
            }
            StickerKind.Sparkle -> {
                val s = u * 1.4f
                val spots = listOf(0f to 0f, -0.7f to -0.5f, 0.75f to -0.35f, -0.45f to 0.65f, 0.55f to 0.6f, 0.05f to -0.85f)
                spots.forEachIndexed { i, (x, y) ->
                    val tw = (0.5f + 0.5f * sin(local / 380f + i * 1.7f)).coerceIn(0f, 1f)
                    star(Offset(x * s, y * s), s * (if (i == 0) 0.45f else 0.2f) * (0.6f + 0.4f * tw), Color(0xFFFFE680), alpha * (0.35f + 0.65f * tw))
                }
                Rect(-s, -s, s, s)
            }
            StickerKind.Confetti -> {
                val s = u * 2.4f
                val colors = listOf(0xFFFF5252, 0xFFFFD740, 0xFF69F0AE, 0xFF40C4FF, 0xFFE040FB)
                for (k in 0 until 36) {
                    val seed = (k * 7919) % 997 / 997f
                    val seed2 = (k * 104729) % 991 / 991f
                    val fall = ((local / 2200f) + seed) % 1f
                    val x = (seed2 - 0.5f) * 2f * s + sin(local / 300f + k) * u * 0.15f
                    val y = (fall - 0.5f) * 2f * s
                    withTransform({ translate(x, y); rotate(local / 4f + k * 40f, Offset.Zero) }) {
                        drawRect(Color(colors[k % colors.size]), Offset(-u * 0.09f, -u * 0.05f), Size(u * 0.18f, u * 0.1f), alpha = alpha)
                    }
                }
                Rect(-s, -s, s, s)
            }
            StickerKind.Rec -> {
                val secs = (local / 1000).toLong()
                val label = "REC  ${(secs / 3600).toString().padStart(2, '0')}:${((secs / 60) % 60).toString().padStart(2, '0')}:${(secs % 60).toString().padStart(2, '0')}"
                val l = measure(label, u * 0.6f, Color.White, FontWeight.Bold, size.width, FontFamily.Monospace)
                val dot = u * 0.22f
                val w = l.size.width + dot * 2 + u * 0.7f
                val h = l.size.height + u * 0.3f
                val r = Rect(-w / 2, -h / 2, w / 2, h / 2)
                drawRoundRect(Color.Black.copy(alpha = 0.55f), r.topLeft, r.size, CornerRadius(h / 2), alpha = alpha)
                if ((local / 500).toInt() % 2 == 0) drawCircle(Color(0xFFFF1744), dot, Offset(r.left + u * 0.3f + dot, 0f), alpha = alpha)
                drawText(l, topLeft = Offset(r.left + u * 0.5f + dot * 2, -l.size.height / 2f), alpha = alpha)
                r
            }
            StickerKind.Subscribe -> {
                val done = local > 1400
                val press = if (local in 1100f..1400f) 0.9f else 1f
                val label = if (done) t("✓ ABONE OLUNDU", "✓ SUBSCRIBED") else c.text
                val l = measure(label, u * 0.62f, Color.White, FontWeight.Bold, size.width)
                val w = l.size.width + u * 1.2f
                val h = l.size.height + u * 0.55f
                val r = Rect(-w / 2, -h / 2, w / 2, h / 2)
                withTransform({ scale(press, press, Offset.Zero) }) {
                    drawRoundRect(if (done) Color(0xFF606060) else Color(0xFFFF0000), r.topLeft, r.size, CornerRadius(u * 0.18f), alpha = alpha)
                    drawText(l, topLeft = Offset(-l.size.width / 2f, -l.size.height / 2f), alpha = alpha)
                }
                if (local < 1400) {
                    val p = (local / 1100f).coerceIn(0f, 1f)
                    val cursor = Offset(r.right + u * (1.2f - p * 1.6f), r.bottom + u * (1.0f - p * 1.2f))
                    drawCircle(Color.White, u * 0.22f, cursor, alpha = alpha * 0.95f)
                    drawCircle(Color.Black, u * 0.22f, cursor, alpha = alpha * 0.6f, style = Stroke(u * 0.05f))
                }
                r
            }
            StickerKind.Like -> {
                val p = (local / 500f).coerceIn(0f, 1f)
                val pop = if (p < 1f) 0.4f + 0.75f * ease(p) - 0.15f * p else 1f
                val l = measure("👍", u * 1.6f, Color.White, FontWeight.Normal, size.width)
                withTransform({ scale(pop, pop, Offset.Zero) }) {
                    drawText(l, topLeft = Offset(-l.size.width / 2f, -l.size.height / 2f), alpha = alpha)
                }
                val burst = ((local - 250f) / 500f).coerceIn(0f, 1f)
                if (burst in 0.01f..0.99f) {
                    for (k in 0 until 8) {
                        val a = k / 8f * 2 * PI.toFloat()
                        val r1 = u * (0.9f + burst * 0.6f)
                        val r2 = r1 + u * 0.3f
                        drawLine(Color(0xFFFFD740), Offset(cos(a) * r1, sin(a) * r1), Offset(cos(a) * r2, sin(a) * r2), u * 0.08f, alpha = alpha * (1 - burst))
                    }
                }
                Rect(-u * 1.3f, -u * 1.3f, u * 1.3f, u * 1.3f)
            }
            StickerKind.Arrow -> {
                val bounce = abs(sin(local / 420f)) * u * 0.5f
                val s = u * 0.9f
                val path = Path().apply {
                    moveTo(-s * 0.35f, -s); lineTo(s * 0.35f, -s); lineTo(s * 0.35f, 0f); lineTo(s * 0.8f, 0f)
                    lineTo(0f, s); lineTo(-s * 0.8f, 0f); lineTo(-s * 0.35f, 0f); close()
                }
                withTransform({ translate(0f, bounce - u * 0.25f) }) {
                    drawPath(path, Color(c.accent), alpha = alpha)
                    drawPath(path, Color.White, alpha = alpha, style = Stroke(u * 0.07f))
                }
                Rect(-s, -s - u * 0.3f, s, s + u * 0.4f)
            }
        }
    }

    private fun DrawScope.pill(c: Clip, u: Float, alpha: Float, icon: DrawScope.(Float, Float, Float) -> Unit): Rect {
        val styles = listOf(
            Triple(Color.White, Color(0xFFB0249B), true),
            Triple(Color.Black.copy(alpha = 0.7f), Color.White, false),
            Triple(Color(0xFFFFD740), Color(0xFF1A1A1A), false),
        )
        val (bg, fg, gradient) = styles[c.style.mod(styles.size)]
        val l = measure(c.text.uppercase(), u * 0.62f, fg, FontWeight.Bold, size.width * 0.8f, maxLines = 1)
        val iconSize = u * 0.62f
        val w = l.size.width + iconSize + u * 0.9f
        val h = l.size.height + u * 0.45f
        val r = Rect(-w / 2, -h / 2, w / 2, h / 2)
        drawRoundRect(bg, r.topLeft, r.size, CornerRadius(u * 0.2f), alpha = alpha)
        icon(r.left + u * 0.35f + iconSize / 2, 0f, iconSize)
        val textTopLeft = Offset(r.left + u * 0.55f + iconSize, -l.size.height / 2f)
        if (gradient) {
            drawText(l, topLeft = textTopLeft, alpha = alpha, brush = Brush.horizontalGradient(listOf(Color(0xFFFEDA75), Color(0xFFFA7E1E), Color(0xFFD62976), Color(0xFF962FBF))))
        } else drawText(l, topLeft = textTopLeft, alpha = alpha)
        return r
    }

    private fun DrawScope.pin(cx: Float, cy: Float, s: Float, alpha: Float) {
        val r = s * 0.36f
        val path = Path().apply {
            moveTo(cx, cy + s * 0.5f)
            lineTo(cx - r * 0.85f, cy - s * 0.05f)
            lineTo(cx + r * 0.85f, cy - s * 0.05f)
            close()
        }
        val brush = Brush.verticalGradient(listOf(Color(0xFFFA7E1E), Color(0xFFD62976)), startY = cy - s / 2, endY = cy + s / 2)
        drawCircle(brush, r, Offset(cx, cy - s * 0.12f), alpha = alpha)
        drawPath(path, brush, alpha = alpha)
        drawCircle(Color.White, r * 0.4f, Offset(cx, cy - s * 0.12f), alpha = alpha)
    }

    private fun DrawScope.calendar(cx: Float, cy: Float, s: Float, alpha: Float) {
        val r = Rect(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2)
        drawRoundRect(Color(0xFFFF3B30), r.topLeft, Size(s, s * 0.32f), CornerRadius(s * 0.12f), alpha = alpha)
        drawRoundRect(Color(0xFFDDDDDD), Offset(r.left, r.top + s * 0.28f), Size(s, s * 0.72f), CornerRadius(s * 0.12f), alpha = alpha)
        for (k in 0 until 3) for (j in 0 until 2) {
            drawRect(Color(0xFF888888), Offset(r.left + s * (0.15f + k * 0.27f), r.top + s * (0.45f + j * 0.24f)), Size(s * 0.16f, s * 0.14f), alpha = alpha)
        }
    }

    private fun heart(s: Float) = Path().apply {
        moveTo(0f, s * 0.75f)
        cubicTo(-s * 1.15f, -s * 0.05f, -s * 0.55f, -s * 0.95f, 0f, -s * 0.38f)
        cubicTo(s * 0.55f, -s * 0.95f, s * 1.15f, -s * 0.05f, 0f, s * 0.75f)
        close()
    }

    private fun DrawScope.star(c: Offset, r: Float, color: Color, alpha: Float) {
        val path = Path().apply {
            moveTo(c.x, c.y - r)
            quadraticTo(c.x, c.y, c.x + r, c.y)
            quadraticTo(c.x, c.y, c.x, c.y + r)
            quadraticTo(c.x, c.y, c.x - r, c.y)
            quadraticTo(c.x, c.y, c.x, c.y - r)
            close()
        }
        drawPath(path, color, alpha = alpha)
    }

    // endregion

    // region news bands

    private fun DrawScope.drawTicker(c: Clip, t: Long, alpha: Float, reveal: Float): Rect {
        val w = size.width
        val u = min(size.width, size.height) / 18f
        val accent = Color(c.accent)
        val local = (t - c.startMs).toFloat()
        val left = -w / 2
        return when (c.ticker ?: TickerTemplate.Breaking) {
            TickerTemplate.Breaking -> {
                val bandW = w * 0.92f
                val x0 = -bandW / 2
                val label = measure(c.subText, u * 0.62f, Color.White, FontWeight.Black, bandW, maxLines = 1)
                val head = measure(c.text, u * 0.85f, Color(0xFF111111), FontWeight.Bold, bandW - u, align = TextAlign.Start, maxLines = 1)
                val labelH = label.size.height + u * 0.25f
                val headH = head.size.height + u * 0.4f
                val top = -(labelH + headH) / 2
                drawRect(accent, Offset(x0, top), Size(label.size.width + u * 0.8f, labelH), alpha = alpha)
                drawText(label, topLeft = Offset(x0 + u * 0.4f, top + u * 0.12f), alpha = alpha)
                drawRect(Color.White, Offset(x0, top + labelH), Size(bandW * reveal.coerceAtLeast(0.02f), headH), alpha = alpha)
                clipRect(x0, top + labelH, x0 + bandW * reveal, top + labelH + headH) {
                    drawText(head, topLeft = Offset(x0 + u * 0.5f, top + labelH + u * 0.2f), alpha = alpha)
                }
                drawRect(accent, Offset(x0, top + labelH + headH - u * 0.1f), Size(bandW * reveal, u * 0.1f), alpha = alpha)
                Rect(x0, top, x0 + bandW, top + labelH + headH)
            }
            TickerTemplate.Scrolling -> {
                val bandH = u * 1.3f
                val top = -bandH / 2
                val label = measure(c.subText, u * 0.6f, Color.White, FontWeight.Black, w, maxLines = 1)
                val labelW = label.size.width + u * 0.9f
                val text = measure(c.text, u * 0.68f, Color.White, FontWeight.Medium, Float.MAX_VALUE / 4, align = TextAlign.Start, maxLines = 1)
                drawRect(Color(0xFF101114).copy(alpha = 0.9f), Offset(left, top), Size(w, bandH), alpha = alpha)
                val scrollW = w - labelW
                val travel = text.size.width + scrollW
                val offset = ((local / 1000f) * w * 0.14f) % travel
                clipRect(left + labelW, top, left + w, top + bandH) {
                    drawText(text, topLeft = Offset(left + w - offset, -text.size.height / 2f), alpha = alpha)
                }
                drawRect(accent, Offset(left, top), Size(labelW, bandH), alpha = alpha)
                drawText(label, topLeft = Offset(left + u * 0.45f, -label.size.height / 2f), alpha = alpha)
                Rect(left, top, left + w, top + bandH)
            }
            TickerTemplate.LowerThird -> {
                val name = measure(c.text, u * 0.95f, Color.White, FontWeight.Bold, w * 0.7f, align = TextAlign.Start, maxLines = 1)
                val title = measure(c.subText, u * 0.55f, Color.White, FontWeight.Medium, w * 0.7f, align = TextAlign.Start, maxLines = 1)
                val x0 = left + w * 0.06f
                val nameH = name.size.height + u * 0.3f
                val titleH = title.size.height + u * 0.22f
                val top = -(nameH + titleH) / 2
                val nameW = (name.size.width + u * 1.0f) * reveal
                val titleW = (title.size.width + u * 1.0f) * reveal
                drawRect(accent, Offset(x0, top), Size(u * 0.2f, nameH + titleH), alpha = alpha)
                drawRect(Color(0xFF141414).copy(alpha = 0.85f), Offset(x0 + u * 0.2f, top), Size(nameW, nameH), alpha = alpha)
                drawRect(accent, Offset(x0 + u * 0.2f, top + nameH), Size(titleW, titleH), alpha = alpha)
                clipRect(x0, top, x0 + u * 0.2f + max(nameW, titleW), top + nameH + titleH) {
                    drawText(name, topLeft = Offset(x0 + u * 0.65f, top + u * 0.15f), alpha = alpha)
                    drawText(title, topLeft = Offset(x0 + u * 0.65f, top + nameH + u * 0.11f), alpha = alpha)
                }
                Rect(x0, top, x0 + u * 0.2f + max(name.size.width, title.size.width) + u, top + nameH + titleH)
            }
            TickerTemplate.Live -> {
                val label = measure(c.subText, u * 0.58f, Color.White, FontWeight.Black, w, maxLines = 1)
                val place = measure(c.text, u * 0.58f, Color.White, FontWeight.Medium, w * 0.6f, align = TextAlign.Start, maxLines = 1)
                val h = max(label.size.height, place.size.height) + u * 0.35f
                val x0 = left + w * 0.04f
                val dot = u * 0.16f
                val labelW = label.size.width + dot * 2 + u * 0.9f
                drawRect(accent, Offset(x0, -h / 2), Size(labelW, h), alpha = alpha)
                if ((local / 600).toInt() % 2 == 0) drawCircle(Color.White, dot, Offset(x0 + u * 0.3f + dot, 0f), alpha = alpha)
                drawText(label, topLeft = Offset(x0 + u * 0.5f + dot * 2, -label.size.height / 2f), alpha = alpha)
                val placeW = place.size.width + u * 0.8f
                drawRect(Color.Black.copy(alpha = 0.7f), Offset(x0 + labelW, -h / 2), Size(placeW, h), alpha = alpha)
                drawText(place, topLeft = Offset(x0 + labelW + u * 0.4f, -place.size.height / 2f), alpha = alpha)
                Rect(x0, -h / 2, x0 + labelW + placeW, h / 2)
            }
            TickerTemplate.Score -> {
                val score = measure(c.text, u * 0.7f, Color.White, FontWeight.Black, w * 0.6f, align = TextAlign.Start, maxLines = 1)
                val minute = measure(c.subText, u * 0.6f, Color(0xFF111111), FontWeight.Bold, w, maxLines = 1)
                val h = score.size.height + u * 0.4f
                val x0 = left + w * 0.04f
                val sw = score.size.width + u * 0.9f
                val mw = minute.size.width + u * 0.7f
                drawRoundRect(Color(0xFF15171C).copy(alpha = 0.9f), Offset(x0, -h / 2), Size(sw, h), CornerRadius(u * 0.15f), alpha = alpha)
                drawRect(accent, Offset(x0, h / 2 - u * 0.1f), Size(sw, u * 0.1f), alpha = alpha)
                drawText(score, topLeft = Offset(x0 + u * 0.45f, -score.size.height / 2f), alpha = alpha)
                drawRoundRect(Color.White, Offset(x0 + sw + u * 0.15f, -h / 2), Size(mw, h), CornerRadius(u * 0.15f), alpha = alpha)
                drawText(minute, topLeft = Offset(x0 + sw + u * 0.5f, -minute.size.height / 2f), alpha = alpha)
                Rect(x0, -h / 2, x0 + sw + u * 0.15f + mw, h / 2)
            }
            TickerTemplate.Headline -> {
                val label = measure(c.subText, u * 0.55f, Color.White, FontWeight.Black, w * 0.85f, maxLines = 1)
                val head = measure(c.text, u * 1.25f, Color.White, FontWeight.Black, w * 0.85f, maxLines = 3)
                val padX = u * 0.6f
                val headW = head.size.width + padX * 2
                val headH = head.size.height + u * 0.5f
                val labelH = label.size.height + u * 0.25f
                val top = -(labelH + headH) / 2
                drawRect(accent, Offset(-label.size.width / 2f - u * 0.4f, top), Size(label.size.width + u * 0.8f, labelH), alpha = alpha)
                drawText(label, topLeft = Offset(-label.size.width / 2f, top + u * 0.12f), alpha = alpha)
                drawRect(Color(0xFF0E0F12).copy(alpha = 0.85f), Offset(-headW / 2, top + labelH), Size(headW, headH), alpha = alpha)
                drawText(head, topLeft = Offset(-head.size.width / 2f, top + labelH + u * 0.25f), alpha = alpha)
                Rect(-headW / 2, top, headW / 2, top + labelH + headH)
            }
        }
    }

    // endregion

    // region animation

    private fun DrawScope.animFx(c: Clip, t: Long): Fx {
        val a = c.anim
        val local = t - c.startMs
        val remaining = c.endMs - t
        var fx = Fx()
        if (a.inType != AnimType.None && a.inMs > 0 && local < a.inMs) fx = applyAnim(fx, a.inType, local.toFloat() / a.inMs, entering = true)
        if (a.outType != AnimType.None && a.outMs > 0 && remaining < a.outMs) fx = applyAnim(fx, a.outType, remaining.toFloat() / a.outMs, entering = false)
        return fx
    }

    private fun DrawScope.applyAnim(fx: Fx, type: AnimType, p0: Float, entering: Boolean): Fx {
        val p = p0.coerceIn(0f, 1f)
        val e = ease(p)
        return when (type) {
            AnimType.None -> fx
            AnimType.Fade -> fx.copy(alpha = fx.alpha * p)
            AnimType.Pop -> fx.copy(scale = fx.scale * backOut(p), alpha = fx.alpha * min(1f, p * 3f))
            AnimType.SlideUp -> fx.copy(dy = fx.dy + (1 - e) * size.height * 0.12f * (if (entering) 1 else -1), alpha = fx.alpha * p)
            AnimType.SlideLeft -> fx.copy(dx = fx.dx + (1 - e) * size.width * 0.5f * (if (entering) 1 else -1), alpha = fx.alpha * min(1f, p * 2f))
            AnimType.Zoom -> fx.copy(scale = fx.scale * (0.2f + 0.8f * e), alpha = fx.alpha * p)
            AnimType.Typewriter -> fx.copy(reveal = min(fx.reveal, p))
            AnimType.SlideDown -> fx.copy(dy = fx.dy - (1 - e) * size.height * 0.12f * (if (entering) 1 else -1), alpha = fx.alpha * p)
            AnimType.SlideRight -> fx.copy(dx = fx.dx - (1 - e) * size.width * 0.5f * (if (entering) 1 else -1), alpha = fx.alpha * min(1f, p * 2f))
            AnimType.Spin -> fx.copy(rotation = fx.rotation + (1 - e) * 300f * (if (entering) -1 else 1), scale = fx.scale * (0.3f + 0.7f * e), alpha = fx.alpha * p)
            AnimType.Shrink -> fx.copy(scale = fx.scale * (1f + (1 - e) * 1.6f), alpha = fx.alpha * p)
            AnimType.Bounce -> fx.copy(dy = fx.dy - (1f - bounceOut(p)) * size.height * 0.35f, alpha = fx.alpha * min(1f, p * 4f))
            AnimType.Wiggle -> fx.copy(rotation = fx.rotation + sin(p * 26f) * (1 - p) * 14f, scale = fx.scale * (0.85f + 0.15f * e), alpha = fx.alpha * min(1f, p * 3f))
        }
    }

    // endregion
}

internal fun ease(p: Float): Float = 1f - (1f - p) * (1f - p) * (1f - p)

/** Falls and bounces to rest, like a dropped ball. */
private fun bounceOut(p: Float): Float {
    val n = 7.5625f
    val d = 2.75f
    return when {
        p < 1f / d -> n * p * p
        p < 2f / d -> (p - 1.5f / d).let { n * it * it + 0.75f }
        p < 2.5f / d -> (p - 2.25f / d).let { n * it * it + 0.9375f }
        else -> (p - 2.625f / d).let { n * it * it + 0.984375f }
    }
}

private fun backOut(p: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1f
    val x = p - 1f
    return 1f + c3 * x * x * x + c1 * x * x
}
