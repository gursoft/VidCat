package com.gursoft.vidcat.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.gursoft.vidcat.model.AudioFx
import com.gursoft.vidcat.model.Clip
import com.gursoft.vidcat.model.ClipType
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.model.TrackKind
import com.gursoft.vidcat.model.VoiceEffect
import com.gursoft.vidcat.platform.AudioSource
import com.gursoft.vidcat.platform.Platform
import com.gursoft.vidcat.platform.SAMPLE_RATE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Decoded PCM per source file, plus waveform peaks for the timeline. */
class AudioCache(private val platform: Platform, private val scope: CoroutineScope) {
    var version by mutableIntStateOf(0)
        private set
    private val pcm = HashMap<String, ShortArray>()
    private val peaks = HashMap<String, FloatArray>()
    private val failed = HashSet<String>()
    private val pending = HashSet<String>()
    private val lock = Mutex()

    /** Peaks at 100 per second, 0..1. Null until decoded. */
    fun peaks(path: String): FloatArray? {
        peaks[path]?.let { return it }
        if (path !in failed && pending.add(path)) scope.launch { load(path); pending.remove(path) }
        return null
    }

    suspend fun load(path: String): ShortArray? = lock.withLock {
        pcm[path]?.let { return@withLock it }
        if (path in failed) return@withLock null
        val data = platform.decodeAudio(path)
        if (data == null) {
            failed += path
            return@withLock null
        }
        pcm[path] = data
        peaks[path] = withContext(Dispatchers.Default) { computePeaks(data) }
        version++
        data
    }

    fun cached(path: String): ShortArray? = pcm[path]

    private fun computePeaks(data: ShortArray): FloatArray {
        val window = SAMPLE_RATE / 100
        val frames = data.size / 2
        val out = FloatArray(frames / window + 1)
        var i = 0
        while (i < frames) {
            var peak = 0
            val end = min(frames, i + window)
            var j = i
            while (j < end) {
                peak = max(peak, max(abs(data[j * 2].toInt()), abs(data[j * 2 + 1].toInt())))
                j += 4
            }
            out[i / window] = peak / 32768f
            i += window
        }
        return out
    }
}

// region DSP

/** RBJ biquad, one per channel. */
private class Biquad {
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
    private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f

    fun lowShelf(f: Float, db: Float) = shelf(f, db, low = true)
    fun highShelf(f: Float, db: Float) = shelf(f, db, low = false)

    private fun shelf(f: Float, db: Float, low: Boolean) {
        val a = 10f.pow(db / 40f)
        val w = 2 * PI.toFloat() * f / SAMPLE_RATE
        val cs = cos(w); val sn = sin(w)
        val alpha = sn / 2f * sqrt(2f)
        val sa = 2 * sqrt(a) * alpha
        if (low) set(
            a * ((a + 1) - (a - 1) * cs + sa), 2 * a * ((a - 1) - (a + 1) * cs), a * ((a + 1) - (a - 1) * cs - sa),
            (a + 1) + (a - 1) * cs + sa, -2 * ((a - 1) + (a + 1) * cs), (a + 1) + (a - 1) * cs - sa,
        ) else set(
            a * ((a + 1) + (a - 1) * cs + sa), -2 * a * ((a - 1) + (a + 1) * cs), a * ((a + 1) + (a - 1) * cs - sa),
            (a + 1) - (a - 1) * cs + sa, 2 * ((a - 1) - (a + 1) * cs), (a + 1) - (a - 1) * cs - sa,
        )
    }

    fun peak(f: Float, db: Float, q: Float) {
        val a = 10f.pow(db / 40f)
        val w = 2 * PI.toFloat() * f / SAMPLE_RATE
        val alpha = sin(w) / (2 * q)
        val cs = cos(w)
        set(1 + alpha * a, -2 * cs, 1 - alpha * a, 1 + alpha / a, -2 * cs, 1 - alpha / a)
    }

    fun highPass(f: Float, q: Float = 0.707f) {
        val w = 2 * PI.toFloat() * f / SAMPLE_RATE
        val alpha = sin(w) / (2 * q); val cs = cos(w)
        set((1 + cs) / 2, -(1 + cs), (1 + cs) / 2, 1 + alpha, -2 * cs, 1 - alpha)
    }

    fun lowPass(f: Float, q: Float = 0.707f) {
        val w = 2 * PI.toFloat() * f / SAMPLE_RATE
        val alpha = sin(w) / (2 * q); val cs = cos(w)
        set((1 - cs) / 2, 1 - cs, (1 - cs) / 2, 1 + alpha, -2 * cs, 1 - alpha)
    }

    private fun set(nb0: Float, nb1: Float, nb2: Float, na0: Float, na1: Float, na2: Float) {
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
    }

    fun process(x: Float): Float {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }
}

/** Pitch shifter: two read heads sweep a short delay line with complementary crossfades. */
private class PitchShifter(semitones: Float) {
    private val ratio = 2f.pow(semitones / 12f)
    private val window = 1800
    private val buf = FloatArray(window * 2 + 8)
    private var w = 0
    private var phase = 0f

    fun process(x: Float): Float {
        buf[w] = x
        phase += (1f - ratio) / window
        if (phase >= 1f) phase -= 1f
        if (phase < 0f) phase += 1f
        val p2 = (phase + 0.5f) % 1f
        val y = read(phase * window + 2) * tri(phase) + read(p2 * window + 2) * tri(p2)
        w = (w + 1) % buf.size
        return y
    }

    private fun tri(p: Float) = 1f - abs(2f * p - 1f)

    private fun read(delay: Float): Float {
        var pos = w - delay
        while (pos < 0) pos += buf.size
        val i = pos.toInt()
        val f = pos - i
        return buf[i % buf.size] * (1 - f) + buf[(i + 1) % buf.size] * f
    }
}

private class Delay(ms: Int, private val feedback: Float, private val mix: Float) {
    private val buf = FloatArray(SAMPLE_RATE * ms / 1000 + 1)
    private var i = 0
    fun process(x: Float): Float {
        val d = buf[i]
        buf[i] = x + d * feedback
        i = (i + 1) % buf.size
        return x * (1 - mix * 0.5f) + d * mix
    }
}

/** Effects chain for one clip, one instance per channel. */
private class ChannelFx(fx: AudioFx) {
    private val bass = if (fx.bassDb != 0f) Biquad().apply { lowShelf(150f, fx.bassDb) } else null
    private val mid = if (fx.midDb != 0f) Biquad().apply { peak(1200f, fx.midDb, 0.8f) } else null
    private val treble = if (fx.trebleDb != 0f) Biquad().apply { highShelf(5000f, fx.trebleDb) } else null
    private val voice = fx.voice
    private val pitch = when (voice) {
        VoiceEffect.Chipmunk -> PitchShifter(7f)
        VoiceEffect.Deep -> PitchShifter(-5f)
        else -> null
    }
    private val hp = when (voice) {
        VoiceEffect.Telephone -> Biquad().apply { highPass(400f) }
        VoiceEffect.Radio -> Biquad().apply { highPass(250f) }
        else -> null
    }
    private val lp = when (voice) {
        VoiceEffect.Telephone -> Biquad().apply { lowPass(3200f) }
        VoiceEffect.Radio -> Biquad().apply { lowPass(5000f) }
        else -> null
    }
    private val delays = when (voice) {
        VoiceEffect.Echo -> listOf(Delay(320, 0.45f, 0.5f))
        VoiceEffect.Hall -> listOf(Delay(37, 0.6f, 0.18f), Delay(53, 0.55f, 0.16f), Delay(71, 0.5f, 0.14f), Delay(97, 0.45f, 0.12f))
        else -> emptyList()
    }
    private var n = 0L

    fun process(x0: Float): Float {
        var x = x0
        bass?.let { x = it.process(x) }
        mid?.let { x = it.process(x) }
        treble?.let { x = it.process(x) }
        pitch?.let { x = it.process(x) }
        hp?.let { x = it.process(x) }
        lp?.let { x = it.process(x) }
        when (voice) {
            VoiceEffect.Robot -> x *= 0.6f + 0.6f * sin(2f * PI.toFloat() * 45f * n / SAMPLE_RATE)
            VoiceEffect.Telephone, VoiceEffect.Radio -> x = tanh(x * 2.2f) * 0.6f
            else -> {}
        }
        for (d in delays) x = d.process(x)
        n++
        return x
    }
}

// endregion

/**
 * Mixes every audible clip into one 44.1 kHz stereo stream: video sound, separated audio and
 * music, with speed, reverse, fades, EQ and voice effects. Reads are sequential.
 */
class Mixer(project: Project, private val cache: AudioCache) : AudioSource {
    private class Voice(val clip: Clip, val pcm: ShortArray) {
        val left = ChannelFx(clip.audio)
        val right = ChannelFx(clip.audio)
    }

    override val totalFrames: Long = project.durationMs * SAMPLE_RATE / 1000
    private var position = 0L
    private val voices: List<Voice>

    init {
        val clips = project.tracks.filter { !it.muted && (it.kind == TrackKind.Audio || !it.hidden) }
            .flatMap { it.clips }
            .filter { it.hasSound && !it.audio.muted && it.audio.volume > 0f && it.path != null }
        voices = clips.mapNotNull { c -> cache.cached(c.path!!)?.let { Voice(c, it) } }
    }

    /** Paths whose PCM must be loaded into the cache before mixing. */
    companion object {
        fun sources(project: Project): Set<String> = project.allClips()
            .filter { it.hasSound && !it.audio.muted && it.path != null }.mapNotNull { it.path }.toSet()
    }

    override fun read(frames: Int): ShortArray {
        val remaining = (totalFrames - position).coerceAtLeast(0)
        val n = min(frames.toLong(), remaining).toInt()
        if (n <= 0) return ShortArray(0)
        val mixL = FloatArray(n)
        val mixR = FloatArray(n)
        for (v in voices) render(v, mixL, mixR, n)
        val out = ShortArray(n * 2)
        for (i in 0 until n) {
            out[i * 2] = (soft(mixL[i]) * 32767f).toInt().toShort()
            out[i * 2 + 1] = (soft(mixR[i]) * 32767f).toInt().toShort()
        }
        position += n
        return out
    }

    private fun render(v: Voice, l: FloatArray, r: FloatArray, n: Int) {
        val c = v.clip
        val startFrame = c.startMs * SAMPLE_RATE / 1000
        val endFrame = c.endMs * SAMPLE_RATE / 1000
        val from = max(position, startFrame)
        val to = min(position + n, endFrame)
        if (from >= to) return
        val srcFrames = v.pcm.size / 2
        val fadeIn = c.audio.fadeInMs * SAMPLE_RATE / 1000f
        val fadeOut = c.audio.fadeOutMs * SAMPLE_RATE / 1000f
        val gain = c.audio.volume
        val srcStart = c.sourceInMs * SAMPLE_RATE / 1000.0
        val span = c.sourceSpanMs * SAMPLE_RATE / 1000.0
        var f = from
        while (f < to) {
            val local = (f - startFrame).toDouble()
            val s = if (c.reversed) srcStart + span - local * c.speed else srcStart + local * c.speed
            val i = s.toInt()
            var a = 0f
            var b = 0f
            if (i in 0 until srcFrames - 1) {
                val frac = (s - i).toFloat()
                a = (v.pcm[i * 2] * (1 - frac) + v.pcm[i * 2 + 2] * frac) / 32768f
                b = (v.pcm[i * 2 + 1] * (1 - frac) + v.pcm[i * 2 + 3] * frac) / 32768f
            }
            var env = gain
            if (fadeIn > 0 && local < fadeIn) env *= (local / fadeIn).toFloat()
            val toEnd = (endFrame - f).toFloat()
            if (fadeOut > 0 && toEnd < fadeOut) env *= toEnd / fadeOut
            val k = (f - position).toInt()
            l[k] += v.left.process(a) * env
            r[k] += v.right.process(b) * env
            f++
        }
    }

    private fun soft(x: Float): Float = if (x > 0.9f || x < -0.9f) tanh(x) else x
}

fun wavBytes(pcm: ShortArray): ByteArray {
    val dataLen = pcm.size * 2
    val out = ByteArray(44 + dataLen)
    fun int(pos: Int, v: Int) { for (k in 0 until 4) out[pos + k] = (v shr (8 * k)).toByte() }
    fun short(pos: Int, v: Int) { out[pos] = v.toByte(); out[pos + 1] = (v shr 8).toByte() }
    "RIFF".encodeToByteArray().copyInto(out, 0)
    int(4, 36 + dataLen)
    "WAVEfmt ".encodeToByteArray().copyInto(out, 8)
    int(16, 16); short(20, 1); short(22, 2); int(24, SAMPLE_RATE); int(28, SAMPLE_RATE * 4); short(32, 4); short(34, 16)
    "data".encodeToByteArray().copyInto(out, 36)
    int(40, dataLen)
    var p = 44
    for (s in pcm) { out[p] = s.toByte(); out[p + 1] = (s.toInt() shr 8).toByte(); p += 2 }
    return out
}

/** Renders the mix for preview playback whenever the sound-affecting parts of the project change. */
class PreviewAudio(private val platform: Platform, private val cache: AudioCache, private val scope: CoroutineScope) {
    private var lastKey: Int? = null
    private var counter = 0
    var ready = false
        private set

    fun update(project: Project) {
        val key = soundKey(project)
        if (key == lastKey) return
        lastKey = key
        ready = false
        scope.launch {
            val sources = Mixer.sources(project)
            if (sources.isEmpty()) return@launch
            for (s in sources) cache.load(s)
            if (key != lastKey) return@launch
            val bytes = withContext(Dispatchers.Default) {
                val mixer = Mixer(project, cache)
                val all = ShortArray((mixer.totalFrames * 2).toInt())
                var o = 0
                while (true) {
                    val chunk = mixer.read(8192)
                    if (chunk.isEmpty()) break
                    chunk.copyInto(all, o)
                    o += chunk.size
                }
                wavBytes(all)
            }
            if (key != lastKey) return@launch
            val path = "${platform.cacheDir}/preview_${counter++ % 2}.wav"
            withContext(Dispatchers.Default) { platform.writeBytes(path, bytes) }
            platform.audioPlayer.load(path)
            ready = true
        }
    }

    private fun soundKey(p: Project): Int = p.tracks.map { tr ->
        listOf(tr.muted, tr.hidden, tr.kind) + tr.clips.filter { it.hasSound }.map {
            listOf(it.path, it.startMs, it.durationMs, it.sourceInMs, it.speed, it.reversed, it.audio)
        }
    }.hashCode()

    fun play(fromMs: Long) { if (ready) platform.audioPlayer.play(fromMs) }
    fun pause() = platform.audioPlayer.pause()
}

internal fun isSoundClip(c: Clip) = c.type == ClipType.Audio || (c.type == ClipType.Video && c.hasAudio)
