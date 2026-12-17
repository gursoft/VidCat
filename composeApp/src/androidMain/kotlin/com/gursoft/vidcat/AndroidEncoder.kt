package com.gursoft.vidcat

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.gursoft.vidcat.platform.AudioSource
import com.gursoft.vidcat.platform.SAMPLE_RATE
import com.gursoft.vidcat.platform.VideoEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * H.264 via MediaCodec with YUV420 flexible input (exact timestamps, no EGL), written to a
 * temporary video-only MP4. On finish the audio mix is encoded to AAC and both are muxed,
 * interleaved by time, into the final file.
 */
class AndroidEncoder(
    private val path: String,
    private val width: Int,
    private val height: Int,
    fps: Int,
    bitrate: Int,
    private val audio: AudioSource?,
    cacheDir: String,
) : VideoEncoder {
    private val tmp = File(cacheDir, "video_${System.nanoTime()}.mp4")
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val muxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1
    private var muxing = false
    private val info = MediaCodec.BufferInfo()
    private var lastPts = 0L

    init {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            muxer.release()
            tmp.delete()
            throw IllegalStateException("${width}x$height: ${e.message}", e)
        }
    }

    override suspend fun writeFrame(argb: IntArray, ptsUs: Long) = withContext(Dispatchers.IO) {
        var index: Int
        while (true) {
            index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) break
            drain(endOfStream = false)
        }
        val image = codec.getInputImage(index) ?: error("encoder input")
        val y = image.planes[0]
        val u = image.planes[1]
        val v = image.planes[2]
        val yb = y.buffer; val ub = u.buffer; val vb = v.buffer
        val yRow = y.rowStride; val yPix = y.pixelStride
        val uRow = u.rowStride; val uPix = u.pixelStride
        val vRow = v.rowStride; val vPix = v.pixelStride
        for (j in 0 until height) {
            val rowBase = j * width
            for (i in 0 until width) {
                val c = argb[rowBase + i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                yb.put(j * yRow + i * yPix, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
            }
        }
        for (j in 0 until height / 2) {
            for (i in 0 until width / 2) {
                val c = argb[(j * 2) * width + i * 2]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                ub.put(j * uRow + i * uPix, (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
                vb.put(j * vRow + i * vPix, (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
            }
        }
        codec.queueInputBuffer(index, 0, width * height * 3 / 2, ptsUs, 0)
        lastPts = ptsUs
        drain(endOfStream = false)
    }

    private fun drain(endOfStream: Boolean) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxing = true
                }
                index >= 0 -> {
                    val buf = codec.getOutputBuffer(index)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxing) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buf, info)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    override suspend fun finish(): Boolean = withContext(Dispatchers.IO) {
        try {
            var index: Int
            while (true) {
                index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) break
                drain(endOfStream = false)
            }
            codec.queueInputBuffer(index, 0, 0, lastPts + 1, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(endOfStream = true)
            codec.stop()
            codec.release()
            muxer.stop()
            muxer.release()
            if (audio == null) {
                File(path).delete()
                tmp.renameTo(File(path)) || run { tmp.copyTo(File(path), overwrite = true); tmp.delete(); true }
            } else {
                muxWithAudio(audio)
                tmp.delete()
                true
            }
        } catch (e: Exception) {
            cancel()
            false
        }
    }

    private class Sample(val data: ByteArray, val pts: Long, val flags: Int)

    private fun encodeAudio(source: AudioSource): Pair<MediaFormat, List<Sample>> {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()
        val samples = ArrayList<Sample>()
        var outFormat: MediaFormat? = null
        var written = 0L
        var inputDone = false
        val bi = MediaCodec.BufferInfo()
        while (true) {
            if (!inputDone) {
                val ii = enc.dequeueInputBuffer(10_000)
                if (ii >= 0) {
                    val ib = enc.getInputBuffer(ii)!!
                    ib.clear()
                    val frames = ib.capacity() / 4
                    val chunk = source.read(frames)
                    val pts = written * 1_000_000L / SAMPLE_RATE
                    if (chunk.isEmpty()) {
                        enc.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        ib.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(chunk)
                        enc.queueInputBuffer(ii, 0, chunk.size * 2, pts, 0)
                        written += chunk.size / 2
                    }
                }
            }
            val oi = enc.dequeueOutputBuffer(bi, 10_000)
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outFormat = enc.outputFormat
            else if (oi >= 0) {
                val ob = enc.getOutputBuffer(oi)!!
                if (bi.size > 0 && bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    ob.position(bi.offset)
                    ob.limit(bi.offset + bi.size)
                    val bytes = ByteArray(bi.size)
                    ob.get(bytes)
                    samples += Sample(bytes, bi.presentationTimeUs, bi.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                }
                enc.releaseOutputBuffer(oi, false)
                if (bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        enc.stop()
        enc.release()
        return (outFormat ?: format) to samples
    }

    private fun muxWithAudio(source: AudioSource) {
        val (audioFormat, audioSamples) = encodeAudio(source)
        val ex = MediaExtractor()
        ex.setDataSource(tmp.absolutePath)
        ex.selectTrack(0)
        val out = MediaMuxer(path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val vTrack = out.addTrack(ex.getTrackFormat(0))
        val aTrack = out.addTrack(audioFormat)
        out.start()
        val buffer = ByteBuffer.allocateDirect(8 * 1024 * 1024)
        val vi = MediaCodec.BufferInfo()
        val ai = MediaCodec.BufferInfo()
        var a = 0
        while (true) {
            buffer.clear()
            val size = ex.readSampleData(buffer, 0)
            if (size < 0) break
            val pts = ex.sampleTime
            while (a < audioSamples.size && audioSamples[a].pts <= pts) {
                writeAudio(out, aTrack, audioSamples[a], ai)
                a++
            }
            vi.set(0, size, pts, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            out.writeSampleData(vTrack, buffer, vi)
            ex.advance()
        }
        while (a < audioSamples.size) { writeAudio(out, aTrack, audioSamples[a], ai); a++ }
        out.stop()
        out.release()
        ex.release()
    }

    private fun writeAudio(out: MediaMuxer, track: Int, s: Sample, info: MediaCodec.BufferInfo) {
        info.set(0, s.data.size, s.pts, s.flags)
        out.writeSampleData(track, ByteBuffer.wrap(s.data), info)
    }

    override fun cancel() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { if (muxing) muxer.stop() }
        runCatching { muxer.release() }
        tmp.delete()
    }
}
