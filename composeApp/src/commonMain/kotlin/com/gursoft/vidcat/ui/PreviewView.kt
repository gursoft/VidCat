package com.gursoft.vidcat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gursoft.vidcat.editor.EditorState
import com.gursoft.vidcat.engine.Chroma
import com.gursoft.vidcat.engine.Compositor
import com.gursoft.vidcat.engine.FrameProvider
import com.gursoft.vidcat.model.ClipType
import com.gursoft.vidcat.t

/**
 * Live preview at the project's aspect ratio. Tap a layer to select it; drag to move it,
 * pinch to resize and twist to rotate. In eyedropper mode a tap picks the green-screen color.
 */
@Composable
fun PreviewView(state: EditorState, frames: FrameProvider, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val compositor = remember(frames, measurer) { Compositor(frames, measurer, preview = true) }
    val project = state.project

    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .aspectRatio(project.aspect, matchHeightConstraintsFirst = project.aspect < 1.2f)
                .clipToBounds()
                .background(Color.Black)
                .pointerInput(state) {
                    detectTapGestures { pos ->
                        if (state.eyedropper) {
                            val sel = state.selected
                            val rect = sel?.let { compositor.bounds[it.id] }
                            val path = sel?.path
                            if (sel != null && rect != null && path != null) {
                                val img = if (sel.type == ClipType.Image) frames.image(path, 720, null)
                                else frames.video(path, sel.sourceAt(state.timeMs), 720, null, exact = true)
                                if (img != null) {
                                    val color = Chroma.sample(img, (pos.x - rect.left) / rect.width, (pos.y - rect.top) / rect.height)
                                    state.updateClip(sel.id) { it.copy(chroma = it.chroma.copy(enabled = true, color = color)) }
                                    state.message = t("Renk seçildi", "Color picked")
                                }
                            }
                            state.eyedropper = false
                        } else {
                            val id = compositor.hitTest(pos)
                            if (id != state.selectedId) state.select(id)
                        }
                    }
                }
                .pointerInput(state) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val sel = state.selected ?: return@awaitEachGesture
                        if (!sel.isVisual || state.eyedropper) return@awaitEachGesture
                        val rect = compositor.bounds[sel.id] ?: return@awaitEachGesture
                        if (!rect.inflate(24.dp.toPx()).contains(down.position)) return@awaitEachGesture
                        var started = false
                        var moved = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.changes.none { it.pressed }) break
                            val pan = ev.calculatePan()
                            val zoom = ev.calculateZoom()
                            val rotation = ev.calculateRotation()
                            val centroid = ev.calculateCentroid(useCurrent = true)
                            if (!moved && pan.getDistance() < viewConfiguration.touchSlop / 3 && zoom == 1f && rotation == 0f) continue
                            moved = true
                            if (!started) {
                                state.checkpoint()
                                state.playing = false
                                started = true
                            }
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            state.updateClip(sel.id, record = false) { c ->
                                val tf = c.transform
                                c.copy(
                                    transform = tf.copy(
                                        x = (tf.x + pan.x / w).coerceIn(-0.5f, 1.5f),
                                        y = (tf.y + pan.y / h).coerceIn(-0.5f, 1.5f),
                                        scale = (tf.scale * zoom).coerceIn(0.05f, 8f),
                                        rotation = tf.rotation + rotation,
                                    )
                                )
                            }
                            if (centroid.x.isNaN()) continue
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                frames.version
                compositor.draw(this, state.project, state.timeMs, state.selectedId)
            }
            if (project.durationMs == 0L) {
                Text(
                    t("Başlamak için medya ekleyin", "Add media to start editing"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.TextLo,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (state.eyedropper) {
                Text(
                    t("Silinecek renge dokunun", "Tap the color to remove"),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.TopCenter).padding(8.dp).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}
