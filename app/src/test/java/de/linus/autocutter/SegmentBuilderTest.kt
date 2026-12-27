package de.linus.autocutter

import de.linus.autocutter.analysis.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentBuilderTest {
    private val settings = DetectionSettings(paddingUs = 2_000_000, mergeGapUs = 4_000_000)

    private fun segments(seconds: Int, vararg active: IntRange, s: DetectionSettings = settings): List<Pair<Long, Long>> {
        val curve = MotionCurve(
            seconds * 1_000_000L,
            LongArray(seconds) { it * 1_000_000L },
            FloatArray(seconds) { t -> if (active.any { t in it }) 0.1f else 0f },
        )
        return SegmentBuilder.build(curve, s).map { it.startUs / 1_000_000 to it.endUs / 1_000_000 }
    }

    @Test fun `ohne Bewegung keine Szenen`() = assertEquals(emptyList<Any>(), segments(60))

    @Test fun `Szene bekommt Vor- und Nachlauf`() = assertEquals(listOf(17L to 34L), segments(60, 20..31))

    @Test fun `kurze Pause wird ueberbrueckt`() = assertEquals(listOf(17L to 33L), segments(60, 20..22, 27..30))

    @Test fun `lange Pause trennt`() = assertEquals(listOf(7L to 14L, 37L to 44L), segments(60, 10..11, 40..41))

    @Test fun `ueberlappende Raender werden verbunden`() =
        assertEquals(listOf(6L to 26L), segments(60, 10..12, 20..22, s = settings.copy(paddingUs = 3_000_000, mergeGapUs = 0)))

    @Test fun `Anfang und Ende bleiben im Video`() = assertEquals(listOf(0L to 5L, 55L to 60L), segments(60, 0..2, 58..59))

    @Test fun `hoehere Empfindlichkeit senkt die Schwelle`() {
        assertTrue(DetectionSettings(sensitivity = 1f).threshold < DetectionSettings(sensitivity = 0f).threshold)
        assertEquals(0.05f, DetectionSettings(sensitivity = 0f).threshold, 1e-4f)
        assertEquals(0.0005f, DetectionSettings(sensitivity = 1f).threshold, 1e-5f)
    }
}
