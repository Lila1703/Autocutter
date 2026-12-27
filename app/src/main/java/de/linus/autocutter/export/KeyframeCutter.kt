package de.linus.autocutter.export

import android.content.Context
import android.media.MediaExtractor
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4OrientationData
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.SeekableMuxerOutput
import de.linus.autocutter.analysis.UnsupportedVideoException
import de.linus.autocutter.analysis.findTrack
import java.io.Closeable
import java.io.FileOutputStream
import java.nio.ByteBuffer

/** Time range in the original; starts at a keyframe and ends at the next keyframe or the end of the video. */
data class CutRange(val startUs: Long, val endUs: Long) {
    val durationUs get() = endUs - startUs
}

/** Copies parts of a video into a new MP4 file without re-encoding. */
@OptIn(UnstableApi::class)
class KeyframeCutter(context: Context, uri: Uri) : Closeable {
    private val video = MediaExtractor()
    private val audio = MediaExtractor()
    private val videoTrack: Int
    private val audioTrack: Int?
    private val durationUs: Long
    private val buffer: ByteBuffer

    init {
        try {
            video.setDataSource(context, uri, null)
            audio.setDataSource(context, uri, null)
            videoTrack = video.findTrack("video/") ?: throw UnsupportedVideoException("The file does not contain a video track.")
            audioTrack = audio.findTrack("audio/")
            video.selectTrack(videoTrack)
            audioTrack?.let(audio::selectTrack)
            val format = video.getTrackFormat(videoTrack)
            durationUs = format.getLong(android.media.MediaFormat.KEY_DURATION)
            val maxInput = if (format.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)
            } else 0
            buffer = ByteBuffer.allocateDirect(maxOf(maxInput, MIN_BUFFER))
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    /** Extends the requested ranges to keyframes and merges those that overlap as a result. */
    fun snap(ranges: List<CutRange>, merge: Boolean): List<CutRange> {
        val result = mutableListOf<CutRange>()
        for (range in ranges.sortedBy { it.startUs }) {
            video.seekTo(range.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val start = video.sampleTime.coerceAtLeast(0)
            video.seekTo(range.endUs, MediaExtractor.SEEK_TO_NEXT_SYNC)
            val next = video.sampleTime
            val end = if (next >= range.endUs) next else maxOf(durationUs, range.endUs)
            val last = result.lastOrNull()
            if (merge && last != null && start <= last.endUs) {
                result[result.lastIndex] = last.copy(endUs = maxOf(last.endUs, end))
            } else {
                result += CutRange(start, end)
            }
        }
        return result
    }

    /** Writes [ranges] (from [snap]) one after another to [output]. Returns false if cancelled. */
    fun write(ranges: List<CutRange>, output: FileOutputStream, isCancelled: () -> Boolean, onProgress: (Long) -> Unit): Boolean {
        val muxer = Mp4Muxer.Builder(SeekableMuxerOutput.of(output)).build()
        var finished = false
        try {
            val videoFormat = MediaFormatUtil.createFormatFromMediaFormat(video.getTrackFormat(videoTrack))
            muxer.addMetadataEntry(Mp4OrientationData(videoFormat.rotationDegrees))
            val videoOut = muxer.addTrack(videoFormat)
            val audioOut = audioTrack?.let { muxer.addTrack(MediaFormatUtil.createFormatFromMediaFormat(audio.getTrackFormat(it))) }

            var offsetUs = 0L
            for (range in ranges) {
                video.seekTo(range.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                if (audioOut != null) seekAudio(range.startUs)
                while (true) {
                    if (isCancelled()) return false
                    val videoUs = video.sampleTime.takeIf { it >= 0 && !video.reached(range.endUs) }
                    val audioUs = if (audioOut == null) null else audio.sampleTime.takeIf { it >= 0 && it < range.endUs }
                    when {
                        videoUs != null && (audioUs == null || videoUs <= audioUs) -> {
                            // Frames that would be shown before the keyframe refer to parts that were cut away.
                            if (videoUs >= range.startUs) copy(video, muxer, videoOut, videoUs - range.startUs + offsetUs)
                            video.advance()
                            onProgress((offsetUs + videoUs - range.startUs).coerceAtLeast(0))
                        }
                        audioUs != null -> {
                            copy(audio, muxer, audioOut!!, audioUs - range.startUs + offsetUs)
                            audio.advance()
                        }
                        else -> break
                    }
                }
                offsetUs += range.durationUs
            }
            val end = BufferInfo(offsetUs, 0, C.BUFFER_FLAG_END_OF_STREAM)
            muxer.writeSampleData(videoOut, ByteBuffer.allocateDirect(0), end)
            audioOut?.let { muxer.writeSampleData(it, ByteBuffer.allocateDirect(0), end) }
            finished = true
            return true
        } finally {
            if (finished) muxer.close() else runCatching { muxer.close() }
        }
    }

    private fun MediaExtractor.reached(endUs: Long) =
        sampleTime >= endUs && sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0

    private fun seekAudio(startUs: Long) {
        audio.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        while (audio.sampleTime in 0 until startUs) audio.advance()
    }

    private fun copy(source: MediaExtractor, muxer: Mp4Muxer, track: Int, timeUs: Long) {
        buffer.clear()
        val size = source.readSampleData(buffer, 0)
        if (size <= 0) return
        buffer.position(0).limit(size)
        val flags = if (source.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) C.BUFFER_FLAG_KEY_FRAME else 0
        muxer.writeSampleData(track, buffer, BufferInfo(timeUs, size, flags))
    }

    override fun close() {
        video.release()
        audio.release()
    }

    private companion object {
        const val MIN_BUFFER = 8 * 1024 * 1024
    }
}
