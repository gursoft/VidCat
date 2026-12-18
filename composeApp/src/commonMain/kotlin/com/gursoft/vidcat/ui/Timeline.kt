package com.gursoft.vidcat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gursoft.vidcat.editor.Edge
import com.gursoft.vidcat.editor.EditorState
import com.gursoft.vidcat.editor.Panel
import com.gursoft.vidcat.engine.AudioCache
import com.gursoft.vidcat.engine.FrameProvider
import com.gursoft.vidcat.model.Clip
import com.gursoft.vidcat.model.ClipType
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.model.Track
import com.gursoft.vidcat.model.TrackKind
import com.gursoft.vidcat.model.TransitionType
import com.gursoft.vidcat.model.formatShort
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private class RowLayout(val track: Track, val index: Int, val top: Float, val height: Float) {
    val bottom get() = top + height
}

private class TimelineLayout(density: Density, val width: Float, val project: Project, scroll: Float, zoomDpPerSec: Float, now: Long) {
    val header = with(density) { 44.dp.toPx() }
    val ruler = with(density) { 24.dp.toPx() }
    val pps = with(density) { zoomDpPerSec.dp.toPx() }
    /**
     * Playhead x. Near the start the timeline stays flush with the left edge and the playhead
     * walks right from 0:00; once it reaches the middle it stays there and the tracks slide.
     */
    val cx = header + min((width - header) / 2f, now.coerceAtLeast(0) / 1000f * pps)
    val handleW = with(density) { 12.dp.toPx() }
    val rows: List<RowLayout>
    val contentHeight: Float

    init {
        val gap = with(density) { 4.dp.toPx() }
        var y = ruler + gap - scroll
        val list = ArrayList<RowLayout>()
        for (i in displayOrder(project)) {
            val tr = project.tracks[i]
            val h = with(density) { (if (tr.main) 58.dp else 40.dp).toPx() }
            list += RowLayout(tr, i, y, h)
            y += h + gap
        }
        rows = list
        contentHeight = y + scroll + gap
    }

    fun x(t: Long, now: Long) = cx + (t - now) / 1000f * pps
    fun time(x: Float, now: Long) = now + ((x - cx) / pps * 1000f).toLong()
    fun rowAt(y: Float) = rows.firstOrNull { y >= it.top && y <= it.bottom }
}

private enum class Gesture { Tap, Long, Pan }

/**
 * Track indexes in the order rows are shown. Each video layer is followed by the sound
 * separated from its videos, so a video and its sound sit one under the other; sound that
 * belongs to no video (music, voice-over) comes last.
 */
private fun displayOrder(project: Project): List<Int> {
    val tracks = project.tracks
    val videoTrackOfPath = HashMap<String, Int>()
    tracks.forEachIndexed { i, tr ->
        if (tr.kind == TrackKind.Visual) tr.clips.forEach { c -> if (c.type == ClipType.Video) c.path?.let { videoTrackOfPath.getOrPut(it) { i } } }
    }
    val owner = HashMap<Int, Int>()
    tracks.forEachIndexed { i, tr ->
        if (tr.kind != TrackKind.Audio) return@forEachIndexed
        val votes = tr.clips.mapNotNull { c -> c.path?.let { videoTrackOfPath[it] } }
        votes.groupingBy { it }.eachCount().maxByOrNull { it.value }?.let { owner[i] = it.key }
    }
    val order = ArrayList<Int>()
    tracks.forEachIndexed { i, tr ->
        if (tr.kind != TrackKind.Visual) return@forEachIndexed
        order += i
        owner.filterValues { it == i }.keys.sorted().forEach { order += it }
    }
    tracks.indices.filter { it !in order }.forEach { order += it }
    return order
}

/**
 * Multi-track timeline. The playhead stays centered and the tracks slide under it.
 * Drag to scrub (and scroll layers vertically), pinch to zoom, tap to select,
 * drag the white handles to trim, long-press a clip to move it (or reorder the main track).
 */
@Composable
fun Timeline(state: EditorState, frames: FrameProvider, audio: AudioCache, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    var scroll by remember { mutableFloatStateOf(0f) }
    var dragClipId by remember { mutableStateOf<Long?>(null) }
    var dragDx by remember { mutableFloatStateOf(0f) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    val eye = rememberVectorPainter(Icons.Rounded.Visibility)
    val eyeOff = rememberVectorPainter(Icons.Rounded.VisibilityOff)
    val vol = rememberVectorPainter(Icons.AutoMirrored.Rounded.VolumeUp)
    val volOff = rememberVectorPainter(Icons.AutoMirrored.Rounded.VolumeOff)
    val movie = rememberVectorPainter(Icons.Rounded.Movie)

    Canvas(
        modifier.pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val l = TimelineLayout(this, size.width.toFloat(), state.project, scroll, state.zoomDpPerSec, state.timeMs)
                val pos = down.position
                val now = state.timeMs

                // Track header buttons
                if (pos.x < l.header) {
                    val up = waitForUpOrCancel(down.id)
                    val row = l.rowAt(pos.y)
                    if (up && row != null) {
                        if (row.track.kind == TrackKind.Visual) state.toggleTrack(row.track.id, hidden = !row.track.hidden)
                        else state.toggleTrack(row.track.id, muted = !row.track.muted)
                    }
                    return@awaitEachGesture
                }

                // Trim handles of the selected clip
                val sel = state.selected
                val selRow = sel?.let { s -> l.rows.firstOrNull { r -> r.track.clips.any { it.id == s.id } } }
                if (sel != null && selRow != null && pos.y in selRow.top..selRow.bottom) {
                    val left = l.x(sel.startMs, now)
                    val right = l.x(sel.endMs, now)
                    val edge = when {
                        pos.x >= left - l.handleW * 0.6f && pos.x <= left + l.handleW * 1.5f -> Edge.Start
                        pos.x >= right - l.handleW * 1.5f && pos.x <= right + l.handleW * 0.6f -> Edge.End
                        else -> null
                    }
                    if (edge != null) {
                        state.playing = false
                        state.checkpoint()
                        var total = 0f
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            total += ch.positionChange().x
                            ch.consume()
                            var delta = (total / l.pps * 1000f).toLong()
                            val edgeTime = (if (edge == Edge.Start) sel.startMs else sel.endMs) + delta
                            val snapped = snap(state, edgeTime, sel.id, l.pps)
                            if (snapped != null) delta += snapped - edgeTime
                            state.snapGuideMs = snapped
                            state.trimLive(sel, edge, delta)
                        }
                        state.snapGuideMs = null
                        return@awaitEachGesture
                    }
                }

                val row = l.rowAt(pos.y)
                val hit = row?.let { r -> r.track.clips.lastOrNull { val t = l.time(pos.x, now); t >= it.startMs && t < it.endMs } }

                // Classify: tap, long press or drag. A finger resting on a clip wobbles a little, so it
                // may move a bit more than the usual slop and still count as a long press.
                var gesture: Gesture? = null
                var multiTouch = false
                val holdSlop = if (hit != null) viewConfiguration.touchSlop * 2.5f else viewConfiguration.touchSlop
                val timedOut = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (gesture == null) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id }
                        gesture = when {
                            ev.changes.count { it.pressed } > 1 -> { multiTouch = true; Gesture.Pan }
                            ch == null || !ch.pressed -> Gesture.Tap
                            (ch.position - pos).getDistance() > holdSlop -> Gesture.Pan
                            else -> null
                        }
                    }
                    true
                } == null
                // A clip that is already selected moves with a plain drag, no long press needed.
                val dragsSelected = gesture == Gesture.Pan && !multiTouch && hit != null && hit.id == state.selectedId
                val kind = when {
                    dragsSelected -> Gesture.Long
                    gesture != null -> gesture!!
                    timedOut && hit != null -> Gesture.Long
                    else -> Gesture.Pan
                }

                when (kind) {
                    Gesture.Tap -> {
                        if (pos.y < l.ruler) {
                            state.playing = false
                            state.timeMs = l.time(pos.x, now).coerceIn(0L, state.durationMs)
                            return@awaitEachGesture
                        }
                        // Transition markers sit on the cuts of the main track.
                        val main = l.rows.firstOrNull { it.track.main }
                        if (main != null && pos.y in main.top..main.bottom) {
                            val clips = main.track.clips
                            val marker = clips.dropLast(1).firstOrNull { abs(l.x(it.endMs, now) - pos.x) < l.handleW * 1.2f }
                            if (marker != null) {
                                state.select(null)
                                state.selectedTransitionId = marker.id
                                state.panel = Panel.Transition
                                return@awaitEachGesture
                            }
                        }
                        state.select(if (hit != null && hit.id != state.selectedId) hit.id else null)
                    }

                    Gesture.Long -> {
                        val clip = hit ?: return@awaitEachGesture
                        val track = row?.track ?: return@awaitEachGesture
                        state.select(clip.id)
                        state.playing = false
                        state.checkpoint()
                        dragClipId = clip.id
                        dragDx = 0f
                        dragDy = 0f
                        var totalX = 0f
                        var lastY = pos.y
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) { lastY = ch.position.y; break }
                            // Measured from where the finger went down, so movement made before the
                            // gesture was recognised as a move still counts.
                            totalX = ch.position.x - pos.x
                            dragDy = ch.position.y - pos.y
                            lastY = ch.position.y
                            ch.consume()
                            if (track.main) {
                                dragDx = totalX
                            } else {
                                var delta = (totalX / l.pps * 1000f).toLong()
                                val newStart = clip.startMs + delta
                                val s1 = snap(state, newStart, clip.id, l.pps)
                                val s2 = snap(state, newStart + clip.durationMs, clip.id, l.pps)
                                when {
                                    s1 != null -> { delta += s1 - newStart; state.snapGuideMs = s1 }
                                    s2 != null -> { delta += s2 - (newStart + clip.durationMs); state.snapGuideMs = s2 }
                                    else -> state.snapGuideMs = null
                                }
                                state.moveLive(clip, delta)
                            }
                        }
                        val drop = TimelineLayout(this, size.width.toFloat(), state.project, scroll, state.zoomDpPerSec, state.timeMs)
                        val target = drop.rowAt(lastY)
                        val aboveAll = target == null && drop.rows.isNotEmpty() && lastY < drop.rows.first().top
                        val isPicture = clip.type == ClipType.Video || clip.type == ClipType.Image
                        when {
                            // Main video → a layer: dropped on a video/text layer row, or above every row.
                            track.main && (aboveAll || (target != null && target.track.kind == TrackKind.Visual && !target.track.main)) ->
                                state.moveMainToLayer(clip.id, target?.index, record = false)
                            track.main -> state.reorderMain(clip.id, clip.startMs + clip.durationMs / 2 + (totalX / l.pps * 1000f).toLong())
                            // A layer's video or picture dropped on the main video row joins it.
                            isPicture && target != null && target.track.main -> state.moveLayerToMain(clip.id, record = false)
                            target != null && target.track.id != track.id -> state.moveToTrack(clip.id, target.index)
                        }
                        dragClipId = null
                        dragDx = 0f
                        dragDy = 0f
                        state.snapGuideMs = null
                    }

                    Gesture.Pan -> {
                        state.playing = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.changes.none { it.pressed }) break
                            val zoom = ev.calculateZoom()
                            if (zoom != 1f) state.zoomDpPerSec = (state.zoomDpPerSec * zoom).coerceIn(6f, 800f)
                            val pan = ev.calculatePan()
                            val pps = state.zoomDpPerSec * density
                            // Swiping right always goes back in time. Near 0:00 the tracks are already
                            // against the left edge, so the playhead moves left instead, down to 0:00.
                            val delta = (pan.x / pps * 1000f).toLong()
                            state.timeMs = (state.timeMs - delta).coerceIn(0L, state.durationMs)
                            val lay = TimelineLayout(this, size.width.toFloat(), state.project, 0f, state.zoomDpPerSec, state.timeMs)
                            val maxScroll = (lay.contentHeight - size.height).coerceAtLeast(0f)
                            scroll = (scroll - pan.y).coerceIn(0f, maxScroll)
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                }
            }
        }
    ) {
        frames.version
        audio.version
        val project = state.project
        val now = state.timeMs
        val l = TimelineLayout(this, size.width, project, scroll, state.zoomDpPerSec, now)

        drawRect(Palette.Slate)
        clipRect(l.header, l.ruler, size.width, size.height) {
            // Area before 0:00
            val zeroX = l.x(0, now)
            if (zeroX > l.header) drawRect(Color.Black.copy(alpha = 0.25f), Offset(l.header, l.ruler), Size(zeroX - l.header, size.height))

            for (row in l.rows) {
                if (row.bottom < l.ruler || row.top > size.height) continue
                drawRect(Palette.Raised.copy(alpha = if (row.track.main) 0.55f else 0.3f), Offset(l.header, row.top), Size(size.width - l.header, row.height))
                val dim = (row.track.hidden || row.track.muted)
                for (clip in row.track.clips) {
                    val dx = if (clip.id == dragClipId) dragDx else 0f
                    val dy = if (clip.id == dragClipId) dragDy else 0f
                    val left = l.x(clip.startMs, now) + dx
                    val right = l.x(clip.endMs, now) + dx
                    if (right < l.header || left > size.width) continue
                    drawClip(clip, Rect(left, row.top + dy, right, row.bottom + dy), now, l, frames, audio, measurer, dim, selected = clip.id == state.selectedId)
                }
                if (row.track.main) drawTransitionMarkers(row, l, now, state.selectedTransitionId)
            }
            state.snapGuideMs?.let { g ->
                val gx = l.x(g, now)
                drawLine(Palette.TextLane, Offset(gx, l.ruler), Offset(gx, size.height), 1.5.dp.toPx())
            }
        }

        drawRuler(l, now, measurer)

        // Headers
        drawRect(Palette.Panel, Offset.Zero, Size(l.header, size.height))
        clipRect(0f, l.ruler, l.header, size.height) {
            for (row in l.rows) {
                if (row.bottom < l.ruler || row.top > size.height) continue
                val painter = when {
                    row.track.kind == TrackKind.Audio -> if (row.track.muted) volOff else vol
                    row.track.hidden -> eyeOff
                    // Layers with video or pictures show the film mark like the main video; tap it to hide the layer.
                    row.track.main || row.track.clips.any { it.type == ClipType.Video || it.type == ClipType.Image } -> movie
                    else -> eye
                }
                val s = 18.dp.toPx()
                val active = !(row.track.hidden || row.track.muted)
                translate((l.header - s) / 2f, row.top + (row.height - s) / 2f) {
                    with(painter) { draw(Size(s, s), colorFilter = ColorFilter.tint(if (active) Palette.TextLo else Palette.Safelight)) }
                }
            }
        }
        drawLine(Palette.Rule, Offset(l.header, 0f), Offset(l.header, size.height), 1f)

        // Playhead
        val head = Path().apply {
            val hw = 6.dp.toPx()
            moveTo(l.cx - hw, 3.dp.toPx())
            lineTo(l.cx + hw, 3.dp.toPx())
            lineTo(l.cx + hw, l.ruler - 8.dp.toPx())
            lineTo(l.cx, l.ruler - 2.dp.toPx())
            lineTo(l.cx - hw, l.ruler - 8.dp.toPx())
            close()
        }
        drawPath(head, Palette.Safelight)
        drawLine(Palette.Safelight, Offset(l.cx, l.ruler - 4.dp.toPx()), Offset(l.cx, size.height), 2.dp.toPx())
    }
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.waitForUpOrCancel(id: androidx.compose.ui.input.pointer.PointerId): Boolean {
    while (true) {
        val ev = awaitPointerEvent()
        val ch = ev.changes.firstOrNull { it.id == id } ?: return false
        if (!ch.pressed) return true
        if (ch.positionChange().getDistance() > viewConfiguration.touchSlop) return false
    }
}

/** Snaps [t] to the playhead or any other clip edge within 10 dp. */
private fun snap(state: EditorState, t: Long, exclude: Long, pps: Float): Long? {
    // 10 dp expressed in milliseconds at the current zoom
    val threshold = (10f / state.zoomDpPerSec * 1000f).toLong()
    val candidates = sequence {
        yield(state.timeMs)
        yield(0L)
        for (c in state.project.allClips()) if (c.id != exclude) { yield(c.startMs); yield(c.endMs) }
    }
    return candidates.filter { abs(it - t) <= threshold }.minByOrNull { abs(it - t) }
}

private fun DrawScope.drawRuler(l: TimelineLayout, now: Long, measurer: TextMeasurer) {
    drawRect(Palette.Slate, Offset(l.header, 0f), Size(size.width - l.header, l.ruler))
    val minGap = 60.dp.toPx()
    val stepSec = listOf(0.5f, 1f, 2f, 5f, 10f, 15f, 30f, 60f, 120f, 300f).firstOrNull { it * l.pps >= minGap } ?: 600f
    val majorMs = (stepSec * 1000).toLong()
    val minorMs = (majorMs / (if (stepSec >= 5f) 5 else 2)).coerceAtLeast(100)
    val tStart = l.time(l.header, now)
    val tEnd = l.time(size.width, now)
    var t = (floor(tStart.toDouble() / minorMs) * minorMs).toLong().coerceAtLeast(0)
    val style = TextStyle(color = Palette.TextLo, fontSize = 10.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = TabularNums)
    clipRect(l.header, 0f, size.width, l.ruler) {
        while (t <= tEnd) {
            val x = l.x(t, now)
            val major = t % majorMs == 0L
            val tick = if (major) 7.dp.toPx() else 4.dp.toPx()
            drawLine(Palette.Rule, Offset(x, l.ruler - tick), Offset(x, l.ruler), 1.dp.toPx())
            if (major) {
                val label = if (stepSec < 1f) "${formatShort(t)}.${(t % 1000) / 100}" else formatShort(t)
                // Measure without size limits: drawText(measurer, String, …) derives its width from the
                // space left of the canvas, which goes negative for labels past the right edge.
                if (x + 3.dp.toPx() < size.width) {
                    drawText(measurer.measure(label, style), topLeft = Offset(x + 3.dp.toPx(), 3.dp.toPx()))
                }
            }
            t += minorMs
        }
    }
}

private fun DrawScope.drawTransitionMarkers(row: RowLayout, l: TimelineLayout, now: Long, selected: Long?) {
    val clips = row.track.clips
    val s = 18.dp.toPx()
    for (c in clips.dropLast(1)) {
        val x = l.x(c.endMs, now)
        if (x < l.header || x > size.width) continue
        val y = row.top + row.height / 2
        val has = c.transition.type != TransitionType.None
        val r = Rect(x - s / 2, y - s / 2, x + s / 2, y + s / 2)
        drawRoundRect(if (has) Palette.VideoLane else Palette.Panel, r.topLeft, r.size, CornerRadius(4.dp.toPx()))
        drawRoundRect(if (c.id == selected) Color.White else Palette.TextHi.copy(alpha = 0.6f), r.topLeft, r.size, CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        val k = s * 0.2f
        val col = if (has) Palette.Slate else Palette.TextHi
        drawPath(Path().apply { moveTo(x - k * 1.6f, y - k); lineTo(x - k * 0.2f, y); lineTo(x - k * 1.6f, y + k); close() }, col)
        drawPath(Path().apply { moveTo(x + k * 1.6f, y - k); lineTo(x + k * 0.2f, y); lineTo(x + k * 1.6f, y + k); close() }, col)
    }
}

private fun DrawScope.drawClip(
    clip: Clip, r: Rect, now: Long, l: TimelineLayout, frames: FrameProvider, audio: AudioCache,
    measurer: TextMeasurer, dim: Boolean, selected: Boolean,
) {
    val inset = 1.dp.toPx()
    val rr = RoundRect(r.left + inset, r.top, max(r.left + inset, r.right - inset), r.bottom, CornerRadius(6.dp.toPx()))
    val shape = Path().apply { addRoundRect(rr) }
    val lane = Palette.lane(clip.type)
    clipPath(shape) {
        when (clip.type) {
            ClipType.Video, ClipType.Image -> {
                drawRect(Color(0xFF14161C), r.topLeft, r.size)
                val band = 6.dp.toPx()
                val fh = r.height - band * 2
                val aspect = if (clip.mediaW > 0 && clip.mediaH > 0) clip.mediaW.toFloat() / clip.mediaH else 16f / 9f
                val tileW = (fh * aspect).coerceIn(fh * 0.6f, fh * 2f)
                var tx = r.left
                while (tx < r.right) {
                    if (tx + tileW > l.header && tx < size.width) {
                        val path = clip.path
                        val img = if (path == null) null else if (clip.type == ClipType.Image) frames.image(path, 160, null)
                        else frames.video(path, clip.sourceAt(l.time(tx, now)) / 500 * 500, 140, null, exact = false)
                        if (img != null) {
                            val s = max(tileW / img.width, fh / img.height)
                            val sw = (tileW / s).toInt().coerceAtMost(img.width)
                            val sh = (fh / s).toInt().coerceAtMost(img.height)
                            drawImage(
                                img,
                                srcOffset = IntOffset((img.width - sw) / 2, (img.height - sh) / 2),
                                srcSize = IntSize(sw, sh),
                                dstOffset = IntOffset(tx.toInt(), (r.top + band).toInt()),
                                dstSize = IntSize(tileW.toInt() - 1, fh.toInt()),
                                filterQuality = FilterQuality.Low,
                            )
                        } else {
                            drawRect(lane.copy(alpha = 0.25f), Offset(tx, r.top + band), Size(tileW - 1, fh))
                        }
                    }
                    tx += tileW
                }
                // sprocket holes
                val pitch = 9.dp.toPx()
                var hx = r.left + pitch / 2
                val holeW = 4.dp.toPx(); val holeH = 2.5.dp.toPx()
                while (hx < r.right) {
                    if (hx > l.header - pitch && hx < size.width) {
                        drawRoundRect(Palette.TextLo.copy(alpha = 0.55f), Offset(hx, r.top + (band - holeH) / 2), Size(holeW, holeH), CornerRadius(1f))
                        drawRoundRect(Palette.TextLo.copy(alpha = 0.55f), Offset(hx, r.bottom - band + (band - holeH) / 2), Size(holeW, holeH), CornerRadius(1f))
                    }
                    hx += pitch
                }
                val badges = buildList {
                    if (clip.speed != 1f) add("${speedText(clip.speed)}")
                    if (clip.reversed) add("↺")
                    if (clip.chroma.enabled) add("GS")
                    if (clip.type == ClipType.Video && clip.hasAudio && clip.audio.muted) add("🔇")
                }
                label(measurer, (badges + clip.label).joinToString("  "), r, l, r.bottom - band - 17.dp.toPx(), Color.White, Color.Black.copy(alpha = 0.5f))
            }
            ClipType.Audio -> {
                drawRect(lane.copy(alpha = 0.2f), r.topLeft, r.size)
                val peaks = clip.path?.let { audio.peaks(it) }
                val mid = r.top + r.height / 2 + 4.dp.toPx()
                val maxAmp = (r.height - 16.dp.toPx()) / 2
                var x = max(r.left, l.header) + 1
                val end = min(r.right, size.width)
                while (x < end) {
                    val idx = (clip.sourceAt(l.time(x, now)) / 10).toInt()
                    val p = peaks?.getOrNull(idx) ?: 0.15f
                    val amp = (maxAmp * p * clip.audio.volume.coerceAtMost(1.6f)).coerceAtLeast(1f)
                    drawLine(lane, Offset(x, mid - amp), Offset(x, mid + amp), 2f)
                    x += 3.dp.toPx()
                }
                val badges = buildList {
                    if (clip.speed != 1f) add(speedText(clip.speed))
                    if (clip.audio.voice != com.gursoft.vidcat.model.VoiceEffect.None) add(clip.audio.voice.label)
                    if (clip.audio.muted) add("🔇")
                }
                label(measurer, (badges + clip.label).joinToString("  "), r, l, r.top + 2.dp.toPx(), lane, null)
            }
            else -> {
                drawRect(lane, r.topLeft, r.size)
                val prefix = when (clip.type) {
                    ClipType.Text -> "T  "
                    ClipType.Sticker -> if (clip.sticker == com.gursoft.vidcat.model.StickerKind.Emoji) "" else "★  "
                    else -> "▤  "
                }
                val text = if (clip.type == ClipType.Sticker && clip.sticker == com.gursoft.vidcat.model.StickerKind.Emoji) clip.text else prefix + (if (clip.type == ClipType.Text || clip.type == ClipType.Ticker) clip.text else clip.label)
                label(measurer, text, r, l, r.top + (r.height - 16.dp.toPx()) / 2, Palette.Slate, null, FontWeight.SemiBold)
            }
        }
        if (dim) drawRect(Color.Black.copy(alpha = 0.45f), r.topLeft, r.size)
    }
    if (selected) {
        val stroke = 2.dp.toPx()
        drawRoundRect(Color.White, Offset(r.left + stroke / 2, r.top + stroke / 2), Size(max(0f, r.width - stroke), r.height - stroke), CornerRadius(6.dp.toPx()), style = Stroke(stroke))
        for (hx in listOf(r.left, r.right - l.handleW)) {
            drawRoundRect(Color.White, Offset(hx, r.top), Size(l.handleW, r.height), CornerRadius(4.dp.toPx()))
            drawLine(Palette.Slate, Offset(hx + l.handleW / 2, r.top + r.height * 0.32f), Offset(hx + l.handleW / 2, r.top + r.height * 0.68f), 2.dp.toPx())
        }
    }
}

private fun DrawScope.label(measurer: TextMeasurer, text: String, r: Rect, l: TimelineLayout, y: Float, color: Color, scrim: Color?, weight: FontWeight = FontWeight.Medium) {
    val x = max(r.left, l.header) + 14.dp.toPx()
    val available = r.right - x - 14.dp.toPx()
    if (available < 16.dp.toPx()) return
    val layout = measurer.measure(
        text, TextStyle(color = color, fontSize = 11.sp, fontWeight = weight),
        maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = available.toInt()),
    )
    if (scrim != null) drawRoundRect(scrim, Offset(x - 4.dp.toPx(), y), Size(layout.size.width + 8.dp.toPx(), layout.size.height.toFloat()), CornerRadius(4.dp.toPx()))
    drawText(layout, topLeft = Offset(x, y))
}

fun speedText(speed: Float): String {
    val whole = speed.toInt()
    return if (speed == whole.toFloat()) "${whole}x" else "${speed}x"
}
