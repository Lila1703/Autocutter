package de.linus.autocutter

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.linus.autocutter.analysis.*
import de.linus.autocutter.export.CutRange
import de.linus.autocutter.export.KeyframeCutter
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class PipelineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "test").apply { mkdirs() }

    @After fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun source(name: String = "source.mp4", video: TestVideo) = File(dir, name).also(video::writeTo)

    /** The same video for several tests; generating it is the slowest part. */
    private fun sharedSource() = shared ?: File(context.cacheDir, "shared-source.mp4").also {
        TestVideo(moving = twoScenes).writeTo(it)
        shared = it
    }

    private fun detect(file: File): Pair<SampledVideo, List<Segment>> {
        val sampled = FrameSampler(context).sample(Uri.fromFile(file), { false }, {})!!
        val curve = MotionScorer.score(sampled.frames, sampled.durationUs)
        return sampled to SegmentBuilder.build(curve, DetectionSettings(paddingUs = 0, mergeGapUs = 2_000_000))
    }

    private fun assertScenes(found: List<Segment>) {
        assertEquals("$found", 2, found.size)
        for ((scene, expected) in found.zip(listOf(20.0 to 28.0, 40.0 to 46.0))) {
            assertEquals("start $scene", expected.first, scene.startUs / 1e6, 1.6)
            assertEquals("end $scene", expected.second, scene.endUs / 1e6, 2.1)
        }
    }

    private val twoScenes = { s: Int -> s in 20..27 || s in 40..45 }

    @Test fun findsScenesFromKeyframes() {
        val (sampled, scenes) = detect(sharedSource())
        assertTrue("${sampled.frames.size} frames", sampled.frames.size in 55..65)
        assertScenes(scenes)
    }

    @Test fun findsScenesWithRareKeyframes() {
        val (sampled, scenes) = detect(source(video = TestVideo(keyframeInterval = 10, moving = twoScenes)))
        assertTrue("${sampled.frames.size} frames", sampled.frames.size in 110..130)
        assertScenes(scenes)
    }

    @Test fun cutsLosslesslyAndKeepsAudioInSync() {
        val source = sharedSource()
        val output = File(dir, "out.mp4")
        val ranges = KeyframeCutter(context, Uri.fromFile(source)).use { cutter ->
            val snapped = cutter.snap(listOf(CutRange(20_300_000, 28_400_000), CutRange(40_700_000, 60_000_000)), merge = true)
            assertTrue(cutter.write(snapped, output.outputStream(), { false }, {}))
            snapped
        }
        assertEquals(2, ranges.size)
        assertTrue("$ranges", ranges[0].startUs in 19_200_000..20_300_000 && ranges[0].endUs in 28_400_000..29_500_000)
        assertTrue("$ranges", ranges[1].startUs in 39_600_000..40_700_000)

        val totalUs = ranges.sumOf { it.durationUs }
        MediaMetadataRetriever().use { info ->
            info.setDataSource(output.path)
            assertEquals("90", info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION))
            assertEquals(totalUs / 1e6, info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() / 1e3, 0.1)
        }

        // Every packet must come from the original unchanged and sit at the right position.
        for (type in listOf("video/", "audio/")) {
            val original = packets(source, type).groupBy({ it.second }, { it.first })
            val copied = packets(output, type)
            val expected = original.values.flatten().count { t -> ranges.any { t >= it.startUs && t < it.endUs } }
            assertEquals(type, expected, copied.size)
            for ((time, hash) in copied) {
                val offset = ranges[0].durationUs
                val sourceTime = if (time < offset - 500) time + ranges[0].startUs else time - offset + ranges[1].startUs
                val candidates = original[hash] ?: error("$type packet at $time is not from the original")
                assertTrue("$type at $time: expected $sourceTime, candidates $candidates", candidates.any { abs(it - sourceTime) < 1_000 })
            }
        }

        // The result can be decoded and contains both scenes.
        val frames = FrameSampler(context).sample(Uri.fromFile(output), { false }, {})!!.frames
        assertEquals(totalUs / 1e6, frames.size.toDouble(), 2.0)
    }

    /** Writes a video for trying out the UI: `-e demo true` */
    @Test fun writesDemoVideo() {
        assumeTrue(argument("demo"))
        TestVideo(1280, 720, seconds = 180, rotation = 0, moving = { it in 20..34 || it in 80..95 || it in 140..150 })
            .writeTo(File(context.getExternalFilesDir(null), "demo.mp4"))
    }

    /** Needs about 5 GB of space, so it only runs on request: `-e large true` */
    @Test fun writesFilesLargerThan4GB() {
        assumeTrue(argument("large"))
        val source = source(video = TestVideo(1280, 720, seconds = 6, fps = 30, bitRate = 200_000_000, noisy = true))
        val repeats = (4_600_000_000L / source.length() + 1).toInt()
        val output = File(dir, "large.mp4")
        KeyframeCutter(context, Uri.fromFile(source)).use { cutter ->
            val whole = cutter.snap(listOf(CutRange(0, 6_000_000)), merge = false)
            assertTrue(cutter.write(List(repeats) { whole.single() }, output.outputStream(), { false }, {}))
        }
        assertTrue("${output.length()}", output.length() > 4_294_967_296)
        val extractor = MediaExtractor().apply { setDataSource(output.path) }
        val track = extractor.findTrack("video/")!!
        val duration = extractor.getTrackFormat(track).getLong(MediaFormat.KEY_DURATION)
        extractor.selectTrack(track)
        extractor.seekTo(duration, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        assertTrue(extractor.sampleTime > duration - 2_000_000)
        val buffer = ByteBuffer.allocateDirect(8 shl 20)
        val last = ByteArray(extractor.readSampleData(buffer, 0)).also { buffer.get(it) }
        extractor.release()
        assertTrue("last keyframe does not match", packets(source, "video/").any { it.second == last.contentHashCode() })
    }

    private fun argument(name: String) = InstrumentationRegistry.getArguments().getString(name) == "true"

    private fun packets(file: File, type: String): List<Pair<Long, Int>> {
        val extractor = MediaExtractor().apply { setDataSource(file.path) }
        extractor.selectTrack(extractor.findTrack(type)!!)
        val buffer = ByteBuffer.allocateDirect(8 shl 20)
        val result = mutableListOf<Pair<Long, Int>>()
        while (extractor.sampleTime >= 0) {
            buffer.clear()
            val bytes = ByteArray(extractor.readSampleData(buffer, 0))
            buffer.position(0)
            buffer.get(bytes)
            result += extractor.sampleTime to bytes.contentHashCode()
            extractor.advance()
        }
        extractor.release()
        return result
    }

    private companion object {
        var shared: File? = null

        @AfterClass @JvmStatic fun deleteShared() {
            shared?.delete()
            shared = null
        }
    }
}
