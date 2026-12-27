package de.linus.autocutter.analysis

import android.content.Context
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import java.io.IOException

class UnsupportedVideoException(message: String, cause: Throwable? = null) : IOException(message, cause)

class SampledVideo(val durationUs: Long, val frames: List<LumaFrame>)

/**
 * Liest ein Video und verkleinert ausgewählte Bilder auf das Helligkeitsraster.
 *
 * Normalerweise werden nur Keyframes dekodiert. Liegen sie zu weit auseinander, wird das ganze Video
 * dekodiert und regelmäßig abgetastet.
 */
class FrameSampler(private val context: Context) {

    /** [onProgress] bekommt 0..1. [isCancelled] wird laufend geprüft; bei Abbruch ist das Ergebnis null. */
    fun sample(uri: Uri, isCancelled: () -> Boolean, onProgress: (Float) -> Unit): SampledVideo? {
        val extractor = MediaExtractor()
        try {
            try {
                extractor.setDataSource(context, uri, null)
            } catch (e: IOException) {
                throw UnsupportedVideoException("Die Datei lässt sich nicht als Video öffnen.", e)
            }
            val track = extractor.findTrack("video/")
                ?: throw UnsupportedVideoException("Die Datei enthält keine Videospur.")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (durationUs <= 0) throw UnsupportedVideoException("Die Länge des Videos ist unbekannt.")

            val keyframesOnly = hasFrequentKeyframes(extractor)
            val frames = decode(extractor, format, durationUs, keyframesOnly, isCancelled, onProgress) ?: return null
            if (frames.isEmpty()) throw UnsupportedVideoException("Aus dem Video ließen sich keine Bilder lesen.")
            return SampledVideo(durationUs, frames)
        } finally {
            extractor.release()
        }
    }

    private fun hasFrequentKeyframes(extractor: MediaExtractor): Boolean {
        val times = mutableListOf<Long>()
        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        while (times.size < PROBED_KEYFRAMES) {
            val time = extractor.sampleTime
            if (time < 0 || (times.isNotEmpty() && time <= times.last())) break
            times += time
            extractor.seekTo(time + 1, MediaExtractor.SEEK_TO_NEXT_SYNC)
        }
        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        return times.size >= 2 && times.zipWithNext { a, b -> b - a }.max() <= MAX_KEYFRAME_GAP_US
    }

    private fun decode(
        extractor: MediaExtractor,
        format: MediaFormat,
        durationUs: Long,
        keyframesOnly: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ): List<LumaFrame>? {
        val codec = openDecoder(format)
        try {
            val frames = ArrayList<LumaFrame>()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var lastInputUs = -1L
            var nextSampleUs = Long.MIN_VALUE
            var lastActivity = SystemClock.elapsedRealtime()
            while (true) {
                if (isCancelled()) return null

                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(0)
                    if (index >= 0) {
                        lastActivity = SystemClock.elapsedRealtime()
                        val time = extractor.sampleTime
                        val size = if (time < 0 || (keyframesOnly && time <= lastInputUs)) -1
                        else extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, time, 0)
                            lastInputUs = time
                            if (keyframesOnly) extractor.seekTo(time + 1, MediaExtractor.SEEK_TO_NEXT_SYNC)
                            else extractor.advance()
                        }
                    }
                }

                val index = codec.dequeueOutputBuffer(info, 5_000)
                if (index >= 0) {
                    lastActivity = SystemClock.elapsedRealtime()
                    if (info.size > 0 && (keyframesOnly || info.presentationTimeUs >= nextSampleUs)) {
                        codec.getOutputImage(index)?.use { frames += LumaFrame(info.presentationTimeUs, shrink(it)) }
                            ?: throw UnsupportedVideoException("Der Decoder liefert ein unbekanntes Bildformat.")
                        nextSampleUs = info.presentationTimeUs + DENSE_SAMPLE_INTERVAL_US
                        onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return frames
                }
                if (SystemClock.elapsedRealtime() - lastActivity > STALL_TIMEOUT_MS) {
                    throw UnsupportedVideoException("Der Videodecoder reagiert nicht mehr.")
                }
            }
        } catch (e: IllegalStateException) { // schließt MediaCodec.CodecException ein
            throw UnsupportedVideoException("Beim Lesen des Videos ist ein Fehler aufgetreten.", e)
        } finally {
            codec.release()
        }
    }

    private fun openDecoder(source: MediaFormat): MediaCodec {
        val format = MediaFormat(source)
        // Die Drehung ist für die Erkennung egal.
        format.setInteger(MediaFormat.KEY_ROTATION, 0)
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        var name = list.findDecoderForFormat(MediaFormat(format).apply { setString(MediaFormat.KEY_FRAME_RATE, null) })
        if (name == null && format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION) {
            // Dolby-Vision-Aufnahmen von Handys enthalten eine HEVC-kompatible Basis.
            format.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_VIDEO_HEVC)
            format.removeKey(MediaFormat.KEY_PROFILE)
            format.removeKey(MediaFormat.KEY_LEVEL)
            name = list.findDecoderForFormat(MediaFormat(format).apply { setString(MediaFormat.KEY_FRAME_RATE, null) })
        }
        if (name == null) throw UnsupportedVideoException("Dieses Handy kann das Videoformat nicht abspielen.")

        val codec = MediaCodec.createByCodecName(name)
        try {
            val colors = codec.codecInfo.getCapabilitiesForType(format.getString(MediaFormat.KEY_MIME)!!).colorFormats
            val color = if (format.isTenBit() && Build.VERSION.SDK_INT >= 33 && MediaCodecInfo.CodecCapabilities.COLOR_FormatYUVP010 in colors) {
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUVP010
            } else {
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            }
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, color)
            // Kein Wiedergabetempo vorgeben: so schnell dekodieren wie möglich.
            format.setInteger(MediaFormat.KEY_PRIORITY, 1)
            format.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
            codec.configure(format, null, null, 0)
            codec.start()
            return codec
        } catch (e: Exception) {
            codec.release()
            throw UnsupportedVideoException("Der Videodecoder lässt sich nicht starten.", e)
        }
    }

    private fun MediaFormat.isTenBit(): Boolean {
        val transfer = if (containsKey(MediaFormat.KEY_COLOR_TRANSFER)) getInteger(MediaFormat.KEY_COLOR_TRANSFER) else 0
        val profile = if (containsKey(MediaFormat.KEY_PROFILE)) getInteger(MediaFormat.KEY_PROFILE) else 0
        return transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084 ||
            (getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_HEVC && profile in HEVC_TEN_BIT_PROFILES)
    }

    /** Mittelt je Rasterzelle [POINTS]×[POINTS] Bildpunkte der Helligkeitsebene. */
    private fun shrink(image: Image): ByteArray {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val crop = image.cropRect
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        // P010 speichert 10 Bit linksbündig in zwei Bytes; das zweite enthält die oberen 8 Bit.
        val byteOffset = if (image.format == ImageFormat.YCBCR_P010) 1 else 0
        val columns = IntArray(GRID_WIDTH * POINTS) {
            (crop.left + ((it + 0.5f) * crop.width() / (GRID_WIDTH * POINTS)).toInt()) * pixelStride + byteOffset
        }
        val sums = IntArray(GRID_CELLS)
        for (py in 0 until GRID_HEIGHT * POINTS) {
            val row = (crop.top + ((py + 0.5f) * crop.height() / (GRID_HEIGHT * POINTS)).toInt()) * rowStride
            val cellRow = py / POINTS * GRID_WIDTH
            for (px in columns.indices) sums[cellRow + px / POINTS] += buffer.get(row + columns[px]).toInt() and 0xFF
        }
        return ByteArray(GRID_CELLS) { (sums[it] / (POINTS * POINTS)).toByte() }
    }

    private companion object {
        const val POINTS = 4
        const val PROBED_KEYFRAMES = 12
        const val MAX_KEYFRAME_GAP_US = 1_500_000L
        const val DENSE_SAMPLE_INTERVAL_US = 490_000L
        const val STALL_TIMEOUT_MS = 15_000L
        val HEVC_TEN_BIT_PROFILES = setOf(
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10,
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10,
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus,
        )
    }
}

fun MediaExtractor.findTrack(mimePrefix: String): Int? =
    (0 until trackCount).firstOrNull { getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(mimePrefix) == true }
