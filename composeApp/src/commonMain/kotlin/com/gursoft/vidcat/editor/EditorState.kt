package com.gursoft.vidcat.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gursoft.vidcat.model.Clip
import com.gursoft.vidcat.model.ClipType
import com.gursoft.vidcat.model.FormatPreset
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.model.StickerKind
import com.gursoft.vidcat.model.TickerTemplate
import com.gursoft.vidcat.model.Track
import com.gursoft.vidcat.model.TrackKind
import com.gursoft.vidcat.model.Transform
import com.gursoft.vidcat.model.Transition
import com.gursoft.vidcat.model.TransitionType
import com.gursoft.vidcat.platform.MediaInfo
import com.gursoft.vidcat.platform.MediaKind
import com.gursoft.vidcat.t
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class Edge { Start, End }

enum class Panel {
    // nothing selected
    AddText, Stickers, Tickers, Format,
    // clip tools
    EditText, TextStyle, Speed, Volume, Equalizer, Transition, Filter, Chroma, Transform, Animation, TickerEdit, StickerEdit,
}

data class PickedMedia(val path: String, val info: MediaInfo)

/**
 * The open project and every editing operation. The project is immutable; each edit swaps in a
 * new copy, which makes undo/redo a stack of snapshots.
 */
class EditorState(initial: Project, private val onChange: (Project) -> Unit) {

    var project by mutableStateOf(normalize(initial))
        private set

    var timeMs by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var selectedId by mutableStateOf<Long?>(null)
    /** Id of the main-track clip whose outgoing transition is being edited. */
    var selectedTransitionId by mutableStateOf<Long?>(null)
    var panel by mutableStateOf<Panel?>(null)
    var zoomDpPerSec by mutableFloatStateOf(64f)
    var message by mutableStateOf<String?>(null)
    var eyedropper by mutableStateOf(false)
    var snapGuideMs by mutableStateOf<Long?>(null)

    private var undoStack by mutableStateOf(listOf<Project>())
    private var redoStack by mutableStateOf(listOf<Project>())
    private var idCounter = (initial.tracks.flatMap { t -> t.clips.map { it.id } + t.id }.maxOrNull() ?: 0L) + 1

    val durationMs get() = project.durationMs
    val selected: Clip? get() = selectedId?.let { id -> project.find(id)?.second }
    val selectedTrack: Track? get() = selectedId?.let { project.trackOf(it) }

    fun newId(): Long = idCounter++

    // region history

    fun checkpoint() {
        if (undoStack.lastOrNull() == project) { redoStack = emptyList(); return }
        undoStack = (undoStack + listOf(project)).takeLast(80)
        redoStack = emptyList()
    }

    // A gesture that ended without changing anything (a long press, a drag back to where it
    // started) leaves a step identical to the project. Those are skipped, so every press of
    // Undo or Redo visibly changes something.
    val canUndo get() = undoStack.any { it != project }
    val canRedo get() = redoStack.any { it != project }

    fun undo() {
        var stack = undoStack
        while (stack.isNotEmpty() && stack.last() == project) stack = stack.dropLast(1)
        val prev = stack.lastOrNull() ?: run { undoStack = stack; return }
        redoStack = redoStack + listOf(project)
        undoStack = stack.dropLast(1)
        set(prev)
    }

    fun redo() {
        var stack = redoStack
        while (stack.isNotEmpty() && stack.last() == project) stack = stack.dropLast(1)
        val next = stack.lastOrNull() ?: run { redoStack = stack; return }
        undoStack = undoStack + listOf(project)
        redoStack = stack.dropLast(1)
        set(next)
    }

    private fun set(p: Project) {
        playing = false
        project = normalize(p)
        if (selected == null) selectedId = null
        timeMs = timeMs.coerceIn(0, max(0, durationMs))
        onChange(project)
    }

    /** Applies an edit. [record] = false is used for live gesture updates after a [checkpoint]. */
    fun edit(record: Boolean = true, change: (Project) -> Project) {
        if (record) checkpoint()
        val next = normalize(change(project))
        // Free version: the main video plus one more video layer. A change that would add a
        // third is turned back and the Pro offer shown.
        val layers = next.videoLayers()
        if (!com.gursoft.vidcat.Pro.isPro && layers > com.gursoft.vidcat.Pro.FREE_VIDEO_LAYERS && layers > project.videoLayers()) {
            message = t(
                "Ücretsiz sürümde en fazla ${com.gursoft.vidcat.Pro.FREE_VIDEO_LAYERS} video katmanı olur. Sınırsız katman için Pro'ya geç.",
                "The free version has up to ${com.gursoft.vidcat.Pro.FREE_VIDEO_LAYERS} video layers. Go Pro for unlimited layers.",
            )
            com.gursoft.vidcat.Pro.openPaywall()
            return
        }
        project = next
        timeMs = timeMs.coerceIn(0, max(0, durationMs))
        onChange(project)
    }

    fun updateClip(id: Long, record: Boolean = true, change: (Clip) -> Clip) = edit(record) { p ->
        p.copy(tracks = p.tracks.map { tr -> tr.copy(clips = tr.clips.map { if (it.id == id) change(it) else it }) })
    }

    // endregion

    fun togglePlay() {
        if (durationMs <= 0) return
        if (!playing && timeMs >= durationMs - 20) timeMs = 0
        playing = !playing
    }

    fun stepFrame(direction: Int) {
        playing = false
        val frame = 1000L / project.fps
        timeMs = ((timeMs / frame + direction) * frame).coerceIn(0, durationMs)
    }

    fun select(id: Long?) {
        selectedId = id
        selectedTransitionId = null
        panel = null
        eyedropper = false
    }

    // region adding

    fun addToMain(items: List<PickedMedia>) {
        if (items.isEmpty()) return
        var addedIds = emptySet<Long>()
        edit { p ->
            val main = p.mainTrack ?: return@edit p
            val newClips = items.filter { it.info.kind != MediaKind.Audio }.map { mediaClip(it, overlay = false, start = 0) }
            addedIds = newClips.map { it.id }.toSet()
            if (newClips.isEmpty()) return@edit p
            val at = main.clips.indexOfFirst { it.contains(timeMs) }.let { if (it < 0) main.clips.size else it + 1 }
            val clips = main.clips.toMutableList().apply { addAll(at, newClips) }
            p.replaceTrack(main.copy(clips = clips))
        }
        val audio = items.filter { it.info.kind == MediaKind.Audio }
        if (audio.isNotEmpty()) addAudio(audio, record = false)
        separateNewAudio(addedIds)
        message = t("${items.size} öğe eklendi", "${items.size} item(s) added")
    }

    fun addOverlay(items: List<PickedMedia>) {
        val visual = items.filter { it.info.kind != MediaKind.Audio }
        if (visual.isEmpty()) return
        checkpoint()
        var last: Clip? = null
        val ids = mutableSetOf<Long>()
        visual.forEachIndexed { i, item ->
            val clip = mediaClip(item, overlay = true, start = timeMs).copy(
                transform = Transform(x = 0.5f + 0.06f * i, y = 0.5f + 0.06f * i),
            )
            edit(record = false) { it.placeOverlay(clip) }
            ids += clip.id
            last = clip
        }
        separateNewAudio(ids)
        last?.let { select(it.id) }
    }

    fun addAudio(items: List<PickedMedia>, record: Boolean = true) {
        if (record) checkpoint()
        items.filter { it.info.hasAudio || it.info.kind == MediaKind.Audio }.forEach { item ->
            val clip = Clip(
                id = newId(), type = ClipType.Audio, startMs = timeMs,
                durationMs = item.info.durationMs, mediaLengthMs = item.info.durationMs,
                path = item.path, hasAudio = true, label = fileLabel(item.path),
            )
            edit(record = false) { it.placeAudio(clip) }
        }
    }

    fun addText(): Clip {
        val clip = Clip(
            id = newId(), type = ClipType.Text, startMs = timeMs, durationMs = 3000,
            text = t("Metninizi yazın", "Your text"), label = t("Metin", "Text"),
        )
        edit { it.placeOverlay(clip) }
        select(clip.id)
        return clip
    }

    fun addSticker(kind: StickerKind, text: String = "") {
        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val months = if (com.gursoft.vidcat.I18n.turkish)
            listOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
        else listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
        val value = when (kind) {
            StickerKind.Date -> "${now.dayOfMonth} ${months[now.monthNumber - 1]} ${now.year}"
            StickerKind.Time -> "${now.hour.toString().padStart(2, '0')}:${now.minute.toString().padStart(2, '0')}"
            StickerKind.Location -> text.ifBlank { t("Konum", "Location") }
            StickerKind.Subscribe -> t("ABONE OL", "SUBSCRIBE")
            else -> text
        }
        val clip = Clip(
            id = newId(), type = ClipType.Sticker, startMs = timeMs, durationMs = 3000,
            sticker = kind, text = value, label = if (kind == StickerKind.Emoji) text else kind.label,
            transform = Transform(y = if (kind == StickerKind.Subscribe) 0.82f else 0.4f),
        )
        edit { it.placeOverlay(clip) }
        select(clip.id)
    }

    fun addTicker(template: TickerTemplate) {
        val clip = Clip(
            id = newId(), type = ClipType.Ticker, startMs = timeMs, durationMs = 5000,
            ticker = template, text = template.defaultText, subText = template.defaultSub,
            label = template.label, transform = Transform(y = template.defaultY),
            anim = com.gursoft.vidcat.model.Anim(
                inType = if (template == TickerTemplate.LowerThird || template == TickerTemplate.Breaking) com.gursoft.vidcat.model.AnimType.SlideLeft else com.gursoft.vidcat.model.AnimType.Fade,
                outType = com.gursoft.vidcat.model.AnimType.Fade,
            ),
        )
        edit { it.placeOverlay(clip) }
        select(clip.id)
        panel = Panel.TickerEdit
    }

    private fun mediaClip(item: PickedMedia, overlay: Boolean, start: Long): Clip {
        val info = item.info
        val isImage = info.kind == MediaKind.Image
        return Clip(
            id = newId(),
            type = if (isImage) ClipType.Image else ClipType.Video,
            startMs = start,
            durationMs = if (isImage) (if (overlay) 4000 else 3000) else info.durationMs,
            path = item.path,
            mediaLengthMs = if (isImage) 0 else info.durationMs,
            mediaW = info.width, mediaH = info.height,
            hasAudio = info.hasAudio && !isImage,
            label = fileLabel(item.path),
        )
    }

    // endregion

    // region clip operations

    val canSplit: Boolean
        get() {
            val c = selected ?: return false
            return timeMs > c.startMs + 40 && timeMs < c.endMs - 40
        }

    /** Cuts [c] at timeline time [at] into two pieces; the second gets [secondId]. */
    private fun cutClip(c: Clip, at: Long, secondId: Long): Pair<Clip, Clip> {
        val cut = at - c.startMs
        val span1 = (cut * c.speed).toLong()
        val first: Clip
        val second: Clip
        if (c.isMedia && c.type != ClipType.Image) {
            if (!c.reversed) {
                first = c.copy(durationMs = cut)
                second = c.copy(id = secondId, startMs = at, durationMs = c.durationMs - cut, sourceInMs = c.sourceInMs + span1)
            } else {
                val span2 = c.sourceSpanMs - span1
                first = c.copy(durationMs = cut, sourceInMs = c.sourceInMs + span2)
                second = c.copy(id = secondId, startMs = at, durationMs = c.durationMs - cut, sourceInMs = c.sourceInMs)
            }
        } else {
            first = c.copy(durationMs = cut)
            second = c.copy(id = secondId, startMs = at, durationMs = c.durationMs - cut)
        }
        return first.copy(audio = first.audio.copy(fadeOutMs = 0), transition = Transition()) to
            second.copy(audio = second.audio.copy(fadeInMs = 0))
    }

    /**
     * Cuts only the selected clip: a video's picture and its separated sound are cut on their own,
     * so a piece of either can be deleted without touching the other. Cutting separates the pieces
     * from each other, so they no longer move or change together.
     */
    fun split() {
        val c = selected ?: return
        if (!canSplit) return
        val at = timeMs
        val (first, second) = cutClip(c, at, newId())
        edit { p ->
            p.copy(tracks = p.tracks.map { tr ->
                val i = tr.clips.indexOfFirst { it.id == c.id }
                if (i < 0) tr.copy(clips = tr.clips.map { if (it.linkedId == c.id) it.copy(linkedId = null) else it })
                else tr.copy(clips = tr.clips.toMutableList().apply {
                    set(i, first.copy(linkedId = null))
                    add(i + 1, second.copy(linkedId = null))
                })
            })
        }
        selectedId = second.id
    }

    /** The clip that directly follows [c] on its track. */
    private fun nextOnTrack(c: Clip): Clip? {
        val tr = project.trackOf(c.id) ?: return null
        if (tr.main) return tr.clips.getOrNull(tr.clips.indexOfFirst { it.id == c.id } + 1)
        return tr.clips.filter { it.id != c.id && abs(it.startMs - c.endMs) <= 60 }.minByOrNull { it.startMs }
    }

    fun mergeReason(): String? {
        val a = selected ?: return t("Bir klip seçin", "Select a clip")
        val b = nextOnTrack(a) ?: return t("Sağında bitişik klip yok", "No adjacent clip on the right")
        if (a.type != b.type || a.path != b.path) return t("Yalnızca aynı kaynaktan bölünmüş parçalar birleşir", "Only parts split from the same source can be merged")
        if (a.isMedia && a.type != ClipType.Image) {
            if (a.speed != b.speed || a.reversed || b.reversed) return t("Hızları aynı olmalı ve ters çevrilmemiş olmalı", "Speeds must match and clips can't be reversed")
            if (abs(a.sourceInMs + a.sourceSpanMs - b.sourceInMs) > 80) return t("Parçalar kaynakta art arda değil", "Parts are not continuous in the source")
        } else if (a.text != b.text || a.sticker != b.sticker || a.ticker != b.ticker) {
            return t("İçerikleri aynı olmalı", "Contents must match")
        }
        return null
    }

    fun mergeWithNext() {
        mergeReason()?.let { message = it; return }
        val a = selected ?: return
        val b = nextOnTrack(a) ?: return
        edit { p ->
            p.copy(tracks = p.tracks.map { tr ->
                if (tr.clips.none { it.id == a.id }) tr
                else tr.copy(clips = tr.clips.filter { it.id != b.id }.map {
                    if (it.id == a.id) it.copy(durationMs = a.durationMs + b.durationMs, transition = b.transition, audio = it.audio.copy(fadeOutMs = b.audio.fadeOutMs)) else it
                })
            })
        }
        message = t("Birleştirildi", "Merged")
    }

    /** Audio of [video] as its own clip on an audio track, linked so it moves with the video. */
    private fun separatedAudio(video: Clip): Clip = video.copy(
        id = newId(), type = ClipType.Audio, label = "♪ ${video.label}",
        transform = Transform(), adjust = com.gursoft.vidcat.model.ColorAdjust(), chroma = com.gursoft.vidcat.model.ChromaKey(),
        transition = Transition(), anim = com.gursoft.vidcat.model.Anim(),
        audio = video.audio.copy(muted = false), linkedId = video.id, linkOffsetMs = 0,
    )

    /** Every imported video gets its sound on a separate audio track, so either can be cut on its own. */
    private fun separateNewAudio(ids: Set<Long>) {
        val videos = project.allClips().filter { it.id in ids && it.type == ClipType.Video && it.hasAudio && !it.audio.muted }.toList()
        if (videos.isEmpty()) return
        edit(record = false) { p ->
            var q = p
            for (v in videos) {
                val placed = q.find(v.id)?.second ?: v
                q = q.mapClip(v.id) { it.copy(audio = it.audio.copy(muted = true)) }.placeAudio(separatedAudio(placed).copy(startMs = placed.startMs))
            }
            q
        }
    }

    fun detachAudio() {
        val c = selected ?: return
        if (c.type != ClipType.Video || !c.hasAudio || c.audio.muted) return
        val audio = separatedAudio(c)
        edit { p -> p.mapClip(c.id) { it.copy(audio = it.audio.copy(muted = true)) }.placeAudio(audio) }
        message = t("Ses ayrı bir parçaya taşındı", "Audio moved to its own track")
    }

    fun delete() {
        val c = selected ?: return
        // Only the selected clip goes; a video's separated sound stays where it is, now on its own.
        edit { p ->
            p.copy(tracks = p.tracks.map { tr ->
                tr.copy(clips = tr.clips.filter { it.id != c.id }.map { if (it.linkedId == c.id) it.copy(linkedId = null) else it })
            })
        }
        select(null)
    }

    fun duplicate() {
        val c = selected ?: return
        val tr = project.trackOf(c.id) ?: return
        val copy = c.copy(id = newId(), startMs = c.endMs)
        edit { p ->
            if (tr.main) {
                p.copy(tracks = p.tracks.map { t ->
                    if (!t.main) t else t.copy(clips = t.clips.toMutableList().apply { add(indexOfFirst { it.id == c.id } + 1, copy) })
                })
            } else if (c.type == ClipType.Audio) p.placeAudio(copy) else p.placeOverlay(copy)
        }
        selectedId = copy.id
    }

    fun setSpeed(speed: Float) {
        val c = selected ?: return
        if (c.type == ClipType.Image || c.speed == speed) return
        val after = c.copy(speed = speed, durationMs = (c.sourceSpanMs / speed).toLong().coerceAtLeast(100))
        edit { p -> p.mapClip(c.id) { after }.syncLinked(c, after) }
    }

    fun toggleReverse() {
        val c = selected ?: return
        if (c.type != ClipType.Video && c.type != ClipType.Audio) return
        val after = c.copy(reversed = !c.reversed)
        edit { p -> p.mapClip(c.id) { after }.syncLinked(c, after) }
    }

    /**
     * Keeps the sound separated from a video in step after the video changed from [before] to [after].
     * The sound follows the video's speed and direction, and an end of the sound that touched the
     * video's cut moves with that cut. A part of the sound the user cut on its own keeps its cut and its
     * extra shift. [base] is the project the sound is read from: the one before a drag started, so
     * dragging a trim back restores the sound.
     */
    private fun Project.syncLinked(before: Clip, after: Clip, base: Project = this): Project {
        if (before.type != ClipType.Video) return this
        var q = this
        for (a in base.allClips().filter { it.linkedId == before.id }) {
            if (q.find(a.id) == null) continue
            // Only sound that still covers exactly the video's part follows it. Once either was cut
            // on its own, each is edited separately.
            val together = abs(a.sourceInMs - before.sourceInMs) < 50 && abs(a.sourceSpanMs - before.sourceSpanMs) < 50 &&
                a.reversed == before.reversed
            if (!together) continue
            val synced = if (a.reversed || before.reversed || after.reversed) {
                a.copy(
                    speed = after.speed, reversed = after.reversed,
                    durationMs = (a.sourceSpanMs / after.speed).toLong().coerceAtLeast(100),
                    linkOffsetMs = (a.linkOffsetMs * before.speed / after.speed).toLong(),
                )
            } else {
                val b0 = before.sourceInMs
                val b1 = b0 + before.sourceSpanMs
                val v0 = after.sourceInMs
                val v1 = v0 + after.sourceSpanMs
                val s0 = a.sourceInMs
                val s1 = s0 + a.sourceSpanMs
                val shift = a.linkOffsetMs - ((s0 - b0) / before.speed).toLong()
                val n0 = if (s0 <= b0 + 50) v0 else max(s0, v0)
                val n1 = if (s1 >= b1 - 50) v1 else min(s1, v1)
                if (n1 - n0 < 100) a
                else {
                    val speed = if (before.speed != after.speed) after.speed else a.speed
                    a.copy(
                        speed = speed, sourceInMs = n0,
                        durationMs = ((n1 - n0) / speed).toLong(),
                        linkOffsetMs = shift + ((n0 - v0) / after.speed).toLong(),
                    )
                }
            }
            q = q.mapClip(a.id) { synced }
        }
        return q
    }

    /** Allowed delta range when trimming [edge] of [c]. Positive delta moves the edge right. */
    private fun trimRange(c: Clip, edge: Edge, main: Boolean): LongRange {
        val minLen = 100L
        val hasSource = c.type == ClipType.Video || c.type == ClipType.Audio
        val after = if (hasSource) c.mediaLengthMs - (c.sourceInMs + c.sourceSpanMs) else Long.MAX_VALUE / 4
        val before = if (hasSource) c.sourceInMs else Long.MAX_VALUE / 4
        return when (edge) {
            Edge.Start -> {
                val extend: Long = if (!hasSource) (if (main) 600_000L else c.startMs)
                else ((if (c.reversed) after else before) / c.speed).toLong()
                val limitedExtend = if (main) extend else min(extend, c.startMs)
                -limitedExtend..max(-limitedExtend, c.durationMs - minLen)
            }
            Edge.End -> {
                val extend = if (!hasSource) 600_000L else ((if (c.reversed) before else after) / c.speed).toLong()
                min(extend, -(c.durationMs - minLen))..extend
            }
        }
    }

    /** Live trim during a drag. [original] is the clip as it was when the drag started. */
    fun trimLive(original: Clip, edge: Edge, deltaMs: Long) {
        val main = project.trackOf(original.id)?.main == true
        val d = deltaMs.coerceIn(trimRange(original, edge, main))
        val hasSource = original.type == ClipType.Video || original.type == ClipType.Audio
        val trimmed = when (edge) {
            Edge.Start -> original.copy(
                durationMs = original.durationMs - d,
                startMs = if (main) original.startMs else original.startMs + d,
                sourceInMs = if (hasSource && !original.reversed) original.sourceInMs + (d * original.speed).toLong() else original.sourceInMs,
            )
            Edge.End -> original.copy(
                durationMs = original.durationMs + d,
                sourceInMs = if (hasSource && original.reversed) original.sourceInMs - (d * original.speed).toLong() else original.sourceInMs,
            )
        }
        val base = undoStack.lastOrNull() ?: project
        edit(record = false) { it.mapClip(original.id) { trimmed }.syncLinked(original, trimmed, base) }
    }

    fun trimToPlayhead(edge: Edge) {
        val c = selected ?: return
        if (!c.contains(timeMs)) {
            message = t("Oynatma çizgisini klibin üzerine getirin", "Move the playhead over the clip")
            return
        }
        checkpoint()
        when (edge) {
            Edge.Start -> trimLive(c, Edge.Start, timeMs - c.startMs)
            Edge.End -> trimLive(c, Edge.End, timeMs - c.endMs)
        }
        if (edge == Edge.Start && project.trackOf(c.id)?.main == true) timeMs = selected?.startMs ?: timeMs
    }

    /** Live move of a non-main clip in time. */
    fun moveLive(original: Clip, deltaMs: Long) {
        val start = (original.startMs + deltaMs).coerceAtLeast(0)
        val anchor = original.linkedId?.let { project.find(it)?.second }
        edit(record = false) { p ->
            p.mapClip(original.id) { c -> c.copy(startMs = start, linkOffsetMs = anchor?.let { start - it.startMs } ?: c.linkOffsetMs) }
        }
    }

    /** Moves a clip to another track of the same kind; creates a new track if the target is occupied. */
    fun moveToTrack(clipId: Long, targetIndex: Int) {
        val (fromIndex, clip) = project.find(clipId) ?: return
        val target = project.tracks.getOrNull(targetIndex)
        if (target == null || targetIndex == fromIndex || target.main) return
        if (target.kind != project.tracks[fromIndex].kind) return
        edit(record = false) { p ->
            val without = p.copy(tracks = p.tracks.map { tr -> tr.copy(clips = tr.clips.filter { it.id != clipId }) })
            val tgt = without.tracks[targetIndex]
            if (tgt.isFree(clip.startMs, clip.endMs)) {
                without.copy(tracks = without.tracks.mapIndexed { i, tr -> if (i == targetIndex) tr.copy(clips = tr.clips + clip) else tr })
            } else {
                val newTrack = Track(newId(), tgt.kind, clips = listOf(clip))
                without.copy(tracks = without.tracks.toMutableList().apply { add(targetIndex, newTrack) })
            }
        }
    }

    /** Reorders a main-track clip so it lands where [dropTimeMs] falls. */
    fun reorderMain(clipId: Long, dropTimeMs: Long) {
        val main = project.mainTrack ?: return
        val clip = main.clips.firstOrNull { it.id == clipId } ?: return
        val others = main.clips.filter { it.id != clipId }
        var cursor = 0L
        var index = others.size
        for ((i, o) in others.withIndex()) {
            if (dropTimeMs < cursor + o.durationMs / 2) { index = i; break }
            cursor += o.durationMs
        }
        val reordered = others.toMutableList().apply { add(index, clip) }
        edit(record = false) { it.replaceTrack(main.copy(clips = reordered)) }
    }

    /** Moves the selected visual clip one layer up (toward the front) or down. */
    fun moveLayer(up: Boolean) {
        val c = selected ?: return
        val (from, _) = project.find(c.id) ?: return
        val tr = project.tracks[from]
        if (tr.main || tr.kind != TrackKind.Visual) return
        val target = if (up) from - 1 else from + 1
        checkpoint()
        if (up && target < 0) {
            edit(record = false) { p ->
                val without = p.mapTracks { it.copy(clips = it.clips.filter { x -> x.id != c.id }) }
                without.copy(tracks = listOf(Track(newId(), TrackKind.Visual, clips = listOf(c))) + without.tracks)
            }
        } else {
            val tgt = project.tracks.getOrNull(target)
            if (tgt == null || tgt.main || tgt.kind != TrackKind.Visual) {
                message = t("Ana videonun altına inemez", "Can't go below the main video")
                return
            }
            moveToTrack(c.id, target)
        }
        message = if (up) t("Bir katman öne alındı", "Moved one layer forward") else t("Bir katman geri alındı", "Moved one layer back")
    }

    fun setTransition(clipId: Long, type: TransitionType, durationMs: Long, toAll: Boolean = false, record: Boolean = true) {
        edit(record) { p ->
            val main = p.mainTrack ?: return@edit p
            p.replaceTrack(main.copy(clips = main.clips.mapIndexed { i, c ->
                val isLast = i == main.clips.lastIndex
                if (!isLast && (toAll || c.id == clipId)) {
                    val next = main.clips[i + 1]
                    val maxD = min(c.durationMs, next.durationMs).coerceAtLeast(100)
                    c.copy(transition = c.transition.copy(type = type, durationMs = durationMs.coerceIn(100, maxD)))
                } else c
            }))
        }
    }

    fun setTransitionColor(clipId: Long, color: Long) = updateClip(clipId) { it.copy(transition = it.transition.copy(color = color)) }

    /**
     * Softens the sound at the cut after [clipId]: separated sound that ends there fades out and
     * sound that starts there fades in, so there's no click or sudden silence.
     */
    fun crossfadeAudioAtCut(clipId: Long, ms: Long) {
        val cut = project.find(clipId)?.second?.endMs ?: return
        edit { p ->
            p.copy(tracks = p.tracks.map { tr ->
                if (tr.main) tr else tr.copy(clips = tr.clips.map { c ->
                    when {
                        c.type != ClipType.Audio && c.type != ClipType.Video -> c
                        abs(c.endMs - cut) <= 150 -> c.copy(audio = c.audio.copy(fadeOutMs = min(ms, c.durationMs / 2)))
                        abs(c.startMs - cut) <= 150 -> c.copy(audio = c.audio.copy(fadeInMs = min(ms, c.durationMs / 2)))
                        else -> c
                    }
                })
            })
        }
    }

    fun setFormat(preset: FormatPreset, width: Int = preset.width, height: Int = preset.height) =
        edit { it.copy(format = preset, width = width.coerceIn(160, 4096) / 2 * 2, height = height.coerceIn(160, 4096) / 2 * 2) }

    fun toggleTrack(trackId: Long, hidden: Boolean? = null, muted: Boolean? = null) = edit { p ->
        p.mapTracks { if (it.id == trackId) it.copy(hidden = hidden ?: it.hidden, muted = muted ?: it.muted) else it }
    }

    fun rename(name: String) = edit { it.copy(name = name.ifBlank { it.name }) }

    // endregion

    // region helpers on Project

    private fun Project.mapTracks(f: (Track) -> Track) = copy(tracks = tracks.map(f))

    private fun Project.mapClip(id: Long, f: (Clip) -> Clip) =
        mapTracks { tr -> if (tr.clips.none { it.id == id }) tr else tr.copy(clips = tr.clips.map { if (it.id == id) f(it) else it }) }

    /** Video layers: the main video plus every other layer holding a video or picture. */
    private fun Project.videoLayers() = tracks.count { tr ->
        tr.kind == TrackKind.Visual && (tr.main || tr.clips.any { it.type == ClipType.Video || it.type == ClipType.Image })
    }

    /**
     * Lifts a main-video clip onto a layer above, keeping its place in time: onto the layer at
     * [targetIndex] when it has room there, otherwise onto the first layer with room.
     */
    fun moveMainToLayer(clipId: Long? = selectedId, targetIndex: Int? = null, record: Boolean = true) {
        val c = clipId?.let { id -> project.find(id)?.second } ?: return
        val main = project.mainTrack ?: return
        if (main.clips.none { it.id == c.id }) return
        if (record) checkpoint()
        val lifted = c.copy(
            transition = Transition(),
            transform = Transform(x = 0.5f, y = 0.5f, scale = 1f),
        )
        edit(record = false) { p ->
            val without = p.replaceTrack(main.copy(clips = main.clips.filter { it.id != c.id }))
            val target = targetIndex?.let { without.tracks.getOrNull(it) }
            if (target != null && target.kind == TrackKind.Visual && !target.main && target.isFree(lifted.startMs, lifted.endMs)) {
                without.replaceTrack(target.copy(clips = target.clips + lifted))
            } else without.placeOverlay(lifted)
        }
        if (project.find(c.id)?.let { project.tracks[it.first].main } == false) {
            select(c.id)
            message = t("Klip bir üst katmana taşındı", "Clip moved to a layer above")
        }
    }

    /** Puts a layer clip back into the main video, where its start time falls. */
    fun moveLayerToMain(clipId: Long? = selectedId, record: Boolean = true) {
        val c = clipId?.let { id -> project.find(id)?.second } ?: return
        if (c.type != ClipType.Video && c.type != ClipType.Image) return
        val main = project.mainTrack ?: return
        if (main.clips.any { it.id == c.id }) return
        if (record) checkpoint()
        edit(record = false) { p ->
            val without = p.mapTracks { tr -> tr.copy(clips = tr.clips.filter { it.id != c.id }) }
            val m = without.mainTrack ?: return@edit p
            var cursor = 0L
            var index = m.clips.size
            for ((i, o) in m.clips.withIndex()) {
                if (c.startMs < cursor + o.durationMs / 2) { index = i; break }
                cursor += o.durationMs
            }
            val newMain = m.copy(clips = m.clips.toMutableList().apply { add(index, c.copy(transform = Transform())) })
            without.replaceTrack(newMain).let { q ->
                // A layer left empty goes away.
                q.copy(tracks = q.tracks.filter { it.main || it.kind != TrackKind.Visual || it.clips.isNotEmpty() })
            }
        }
        select(c.id)
        message = t("Klip ana videoya alındı", "Clip moved into the main video")
    }

    private fun Project.replaceTrack(track: Track) = mapTracks { if (it.id == track.id) track else it }

    private fun Track.isFree(start: Long, end: Long) = clips.none { it.startMs < end && start < it.endMs }

    /** Puts a visual overlay on the highest free layer; adds a new top layer when every layer is busy. */
    private fun Project.placeOverlay(clip: Clip): Project {
        val index = tracks.indexOfFirst { it.kind == TrackKind.Visual && !it.main && it.isFree(clip.startMs, clip.endMs) }
        return if (index >= 0) copy(tracks = tracks.mapIndexed { i, tr -> if (i == index) tr.copy(clips = tr.clips + clip) else tr })
        else copy(tracks = listOf(Track(newId(), TrackKind.Visual, clips = listOf(clip))) + tracks)
    }

    private fun Project.placeAudio(clip: Clip): Project {
        val index = tracks.indexOfFirst { it.kind == TrackKind.Audio && it.isFree(clip.startMs, clip.endMs) }
        return if (index >= 0) copy(tracks = tracks.mapIndexed { i, tr -> if (i == index) tr.copy(clips = tr.clips + clip) else tr })
        else copy(tracks = tracks + Track(newId(), TrackKind.Audio, clips = listOf(clip)))
    }

    // endregion

    companion object {
        /** Keeps invariants: one main track, packed main clips, sorted clips, no empty extra tracks, audio tracks last. */
        fun normalize(p: Project): Project {
            var tracks = p.tracks
            if (tracks.none { it.main }) tracks = tracks + Track(id = -1, kind = TrackKind.Visual, main = true)
            tracks = tracks.filter { it.main || it.clips.isNotEmpty() }.map { tr ->
                if (tr.main) {
                    var cursor = 0L
                    tr.copy(clips = tr.clips.map { c -> c.copy(startMs = cursor).also { cursor += c.durationMs } }
                        .mapIndexed { i, c -> if (i == tr.clips.lastIndex) c.copy(transition = Transition()) else c })
                } else tr.copy(clips = tr.clips.sortedBy { it.startMs })
            }
            // Separated audio follows its video when the video moves (e.g. main-track ripple).
            val starts = tracks.flatMap { it.clips }.associate { it.id to it.startMs }
            tracks = tracks.map { tr ->
                if (tr.kind != TrackKind.Audio) tr
                else tr.copy(clips = tr.clips.map { c ->
                    val anchor = c.linkedId?.let { starts[it] }
                    if (anchor == null) c else c.copy(startMs = (anchor + c.linkOffsetMs).coerceAtLeast(0))
                }.sortedBy { it.startMs })
            }
            val visual = tracks.filter { it.kind == TrackKind.Visual && !it.main }
            val main = tracks.filter { it.main }
            val audio = tracks.filter { it.kind == TrackKind.Audio }
            return p.copy(tracks = visual + main + audio)
        }

        fun fileLabel(path: String): String = path.substringAfterLast('/').substringBeforeLast('.').take(28)
    }
}
