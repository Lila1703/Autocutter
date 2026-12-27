package de.linus.autocutter

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Erzeugt ein Testvideo mit Ton, in dem sich zu festgelegten Sekunden ein Block bewegt. */
class TestVideo(
    private val width: Int = 640,
    private val height: Int = 360,
    private val seconds: Int = 60,
    private val fps: Int = 10,
    private val keyframeInterval: Int = 1,
    private val bitRate: Int = 1_000_000,
    private val rotation: Int = 90,
    private val noisy: Boolean = false,
    private val moving: (second: Int) -> Boolean = { false },
) {
    private class Sample(val track: Int, val data: ByteBuffer, val timeUs: Long, val flags: Int)

    fun writeTo(file: File) {
        val videoSamples = mutableListOf<Sample>()
        val audioSamples = mutableListOf<Sample>()
        val videoFormat = encodeVideo(videoSamples)
        val audioFormat = encodeAudio(audioSamples)
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer.setOrientationHint(rotation)
        muxer.addTrack(videoFormat)
        muxer.addTrack(audioFormat)
        muxer.start()
        for (s in (videoSamples + audioSamples).sortedBy { it.timeUs }) {
            muxer.writeSampleData(s.track, s.data, MediaCodec.BufferInfo().apply { set(0, s.data.remaining(), s.timeUs, s.flags) })
        }
        muxer.stop()
        muxer.release()
    }

    private fun encodeVideo(out: MutableList<Sample>): MediaFormat {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, keyframeInterval)
        }
        val random = Random(3)
        val noiseRow = ByteArray(width)
        val plainRow = ByteArray(width) { (50 + it * 80 / width).toByte() }
        return encode(format, 0, seconds * fps, out) { codec, index, frame ->
            val image = codec.getInputImage(index)!!
            val second = frame / fps
            val blockX = if (moving(second)) (frame * 17) % (width - 60) else -1
            val y = image.planes[0]
            val blockRow = plainRow.copyOf().also { if (blockX >= 0) it.fill(230.toByte(), blockX, blockX + 60) }
            for (line in 0 until height) {
                y.buffer.position(line * y.rowStride)
                y.buffer.put(if (noisy) random.nextBytes(noiseRow) else if (line in 120 until 280) blockRow else plainRow)
            }
            for (plane in image.planes.drop(1)) {
                plane.buffer.position(0)
                plane.buffer.put(ByteArray(plane.buffer.remaining()) { 128.toByte() })
            }
            width * height * 3 / 2 to frame * 1_000_000L / fps
        }
    }

    private fun encodeAudio(out: MutableList<Sample>): MediaFormat {
        val rate = 44_100
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
        }
        // Steigende Tonhöhe, damit sich alle Audiopakete unterscheiden.
        return encode(format, 1, seconds * rate / 1024, out) { codec, index, packet ->
            val buffer = codec.getInputBuffer(index)!!
            for (i in 0 until 1024) {
                val t = (packet * 1024L + i) / rate.toDouble()
                buffer.putShort((sin(2 * PI * (200 + 20 * t) * t) * 8000).toInt().toShort())
            }
            2048 to packet * 1024L * 1_000_000 / rate
        }
    }

    private fun encode(
        format: MediaFormat,
        track: Int,
        count: Int,
        out: MutableList<Sample>,
        fill: (MediaCodec, Int, Int) -> Pair<Int, Long>,
    ): MediaFormat {
        val codec = MediaCodec.createEncoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var next = 0
        while (true) {
            if (next <= count) {
                val i = codec.dequeueInputBuffer(0)
                if (i >= 0) {
                    if (next == count) codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    else fill(codec, i, next).let { (size, time) -> codec.queueInputBuffer(i, 0, size, time, 0) }
                    next++
                }
            }
            val o = codec.dequeueOutputBuffer(info, 5_000)
            if (o < 0) continue
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val source = codec.getOutputBuffer(o)!!
                source.position(info.offset).limit(info.offset + info.size)
                val copy = ByteBuffer.allocateDirect(info.size).put(source)
                copy.flip()
                out += Sample(track, copy, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
            }
            val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            codec.releaseOutputBuffer(o, false)
            if (end) break
        }
        return codec.outputFormat.also { codec.release() }
    }
}
