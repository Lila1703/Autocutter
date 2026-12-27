package de.linus.autocutter

import de.linus.autocutter.analysis.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MotionScorerTest {
    private val threshold = DetectionSettings().threshold

    /** Eine Aufnahme mit einem Bild pro Sekunde, strukturiertem Hintergrund und leichtem Rauschen. */
    private fun video(seconds: Int, noise: Int = 1, gain: (Int) -> Float = { 1f }, paint: (Int, IntArray) -> Unit): MotionCurve {
        val random = Random(1)
        val frames = List(seconds) { t ->
            val cells = IntArray(GRID_CELLS) { 60 + (it % GRID_WIDTH) + (it / GRID_WIDTH) }
            paint(t, cells)
            LumaFrame(t * 1_000_000L, ByteArray(GRID_CELLS) {
                (cells[it] * gain(t) + random.nextInt(-noise, noise + 1)).toInt().coerceIn(0, 255).toByte()
            })
        }
        return MotionScorer.score(frames, seconds * 1_000_000L)
    }

    private fun IntArray.person(x: Int, y: Int = 20, value: Int = 20) {
        for (dy in 0 until 14) for (dx in 0 until 5) this[(y + dy) * GRID_WIDTH + x + dx] = value
    }

    private fun MotionCurve.active() = scores.indices.filter { scores[it] >= threshold }

    @Test fun `leere Szene mit Rauschen ergibt keine Bewegung`() {
        assertEquals(emptyList<Int>(), video(300, noise = 3) { _, _ -> }.active())
    }

    @Test fun `durchlaufende Person wird erkannt`() {
        val active = video(300) { t, c -> if (t in 100..120) c.person(10 + (t - 100) * 3) }.active()
        assertTrue(active.containsAll((100..120).toList()))
        assertTrue(active.all { it in 100..121 })
    }

    @Test fun `kurz stillstehende Person bleibt erkannt`() {
        val active = video(300) { t, c ->
            if (t in 100..130) c.person(if (t < 110) 10 + t - 100 else if (t > 122) 20 + t - 122 else 20)
        }.active()
        assertTrue("$active", active.containsAll((100..130).toList()))
    }

    @Test fun `abgestellter Gegenstand zaehlt nur kurz`() {
        val active = video(400) { t, c -> if (t >= 250) c.person(40) }.active()
        assertTrue("$active", active.isNotEmpty() && active.all { it in 250..258 })
    }

    @Test fun `Belichtungssprung wird ignoriert`() {
        assertEquals(emptyList<Int>(), video(300, gain = { if (it in 100..200) 1.4f else 1f }) { _, _ -> }.active())
    }

    @Test fun `staendig flackernde Flaeche wird ignoriert`() {
        val active = video(300) { t, c -> c.person(60, value = 100 + (t * 37) % 60) }.active()
        assertTrue("$active", active.isEmpty())
    }

    @Test fun `eine Stunde wird zuegig bewertet`() {
        val start = System.nanoTime()
        video(3600) { t, c -> if (t % 600 in 100..130) c.person(10 + t % 60) }
        assertTrue((System.nanoTime() - start) / 1e9 < 30)
    }
}
