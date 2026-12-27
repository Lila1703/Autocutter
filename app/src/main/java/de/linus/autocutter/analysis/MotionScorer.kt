package de.linus.autocutter.analysis

import kotlin.math.abs
import kotlin.math.roundToInt

/** Größe des Helligkeitsrasters, auf das jedes Bild verkleinert wird. */
const val GRID_WIDTH = 96
const val GRID_HEIGHT = 54
const val GRID_CELLS = GRID_WIDTH * GRID_HEIGHT

/** Ein verkleinertes Bild: ein Helligkeitswert (0..255) pro Rasterzelle. */
class LumaFrame(val timeUs: Long, val luma: ByteArray)

/** Bewegungswert je Zeitpunkt: Anteil der Bildfläche (0..1), auf der sich etwas tut. */
class MotionCurve(val durationUs: Long, val timesUs: LongArray, val scores: FloatArray) {
    init {
        require(timesUs.size == scores.size)
    }
}

/**
 * Bewertet, wie viel in jedem Bild einer Stativaufnahme passiert.
 *
 * Zwei Signale, das stärkere zählt:
 *  - Bewegung: Unterschied zum vorherigen Bild.
 *  - Anwesenheit: Unterschied zum Hintergrund (Median über einige Minuten), aber nur in Zellen, die
 *    sich vor Kurzem oder gleich danach verändern. Ein abgestellter Stuhl weicht zwar auch vom
 *    Hintergrund ab, bewegt sich aber nicht und zählt deshalb nach kurzer Zeit nicht mehr.
 */
object MotionScorer {
    private const val MIN_THRESHOLD = 9f
    private const val NOISE_FACTOR = 4f
    private const val BACKGROUND_STEP_US = 60_000_000L
    private const val BACKGROUND_HALF_WINDOW_US = 300_000_000L
    private const val BACKGROUND_SAMPLES = 41
    private const val NOISE_SAMPLES = 201
    private const val STILL_TIMEOUT_US = 8_000_000L

    fun score(frames: List<LumaFrame>, durationUs: Long): MotionCurve {
        val n = frames.size
        val times = LongArray(n) { frames[it].timeUs }
        val scores = FloatArray(n)
        if (n < 2) return MotionCurve(durationUs, times, scores)

        val thresholds = cellThresholds(frames)
        val moved = Array(n) { i ->
            if (i == 0) BooleanArray(GRID_CELLS)
            else changedCells(frames[i].luma, frames[i - 1].luma, thresholds)
        }
        val nextMove = nextMoveTimes(moved, times)

        val lastMove = LongArray(GRID_CELLS) { Long.MIN_VALUE / 2 }
        var background = ByteArray(0)
        var backgroundSlot = -1L
        for (i in 0 until n) {
            val t = times[i]
            val slot = t / BACKGROUND_STEP_US
            if (slot != backgroundSlot) {
                background = backgroundAround(frames, times, slot * BACKGROUND_STEP_US + BACKGROUND_STEP_US / 2)
                backgroundSlot = slot
            }
            val present = changedCells(frames[i].luma, background, thresholds)
            for (c in 0 until GRID_CELLS) {
                if (moved[i][c]) lastMove[c] = t
                val recently = t - lastMove[c] <= STILL_TIMEOUT_US
                val soon = nextMove[i][c]
                present[c] = present[c] && (recently || soon)
            }
            scores[i] = maxOf(clusteredCells(moved[i]), clusteredCells(present)) / GRID_CELLS.toFloat()
        }
        return MotionCurve(durationUs, times, scores)
    }

    /** Je Bild und Zelle: Verändert sich die Zelle innerhalb der nächsten Sekunden? */
    private fun nextMoveTimes(moved: Array<BooleanArray>, times: LongArray): Array<BooleanArray> {
        val next = LongArray(GRID_CELLS) { Long.MAX_VALUE / 2 }
        val result = Array(moved.size) { BooleanArray(GRID_CELLS) }
        for (i in moved.indices.reversed()) {
            for (c in 0 until GRID_CELLS) {
                result[i][c] = next[c] - times[i] <= STILL_TIMEOUT_US
                if (moved[i][c]) next[c] = times[i]
            }
        }
        return result
    }

    /** Zellen, die ständig rauschen oder flackern, bekommen eine höhere Schwelle. */
    private fun cellThresholds(frames: List<LumaFrame>): FloatArray {
        val picks = spread(1, frames.lastIndex, NOISE_SAMPLES)
        val histograms = ShortArray(GRID_CELLS * 256)
        for (i in picks) {
            val a = frames[i].luma
            val b = frames[i - 1].luma
            val gain = gainBetween(a, b)
            for (c in 0 until GRID_CELLS) {
                histograms[c * 256 + difference(a.u(c), b.u(c), gain).roundToInt()]++
            }
        }
        return FloatArray(GRID_CELLS) { c -> MIN_THRESHOLD + NOISE_FACTOR * median(histograms, c * 256, picks.size) }
    }

    private fun backgroundAround(frames: List<LumaFrame>, times: LongArray, centerUs: Long): ByteArray {
        val from = lowerBound(times, centerUs - BACKGROUND_HALF_WINDOW_US)
        val to = (lowerBound(times, centerUs + BACKGROUND_HALF_WINDOW_US) - 1).coerceAtLeast(from)
        val picks = spread(from.coerceAtMost(frames.lastIndex), to.coerceAtMost(frames.lastIndex), BACKGROUND_SAMPLES)
        val histograms = ShortArray(GRID_CELLS * 256)
        for (i in picks) {
            val luma = frames[i].luma
            for (c in 0 until GRID_CELLS) histograms[c * 256 + luma.u(c)]++
        }
        return ByteArray(GRID_CELLS) { c -> median(histograms, c * 256, picks.size).toByte() }
    }

    private fun changedCells(a: ByteArray, b: ByteArray, thresholds: FloatArray): BooleanArray {
        val gain = gainBetween(a, b)
        return BooleanArray(GRID_CELLS) { c -> difference(a.u(c), b.u(c), gain) > thresholds[c] }
    }

    /**
     * Unterschied zweier Zellwerte nach Ausgleich der Belichtung. Überstrahlte Zellen können in
     * Wirklichkeit beliebig heller sein; dort zählt nur, was sich damit nicht erklären lässt.
     */
    private fun difference(a: Int, b: Int, gain: Float): Float {
        val expected = (gain * b).coerceAtMost(255f)
        if (b >= SATURATED && a > expected) return 0f
        if (a >= SATURATED && expected > SATURATED) return 0f
        return abs(a - expected)
    }

    /** Gemeinsamer Helligkeitsfaktor zweier Bilder, z. B. durch die Belichtungsautomatik. */
    private fun gainBetween(a: ByteArray, b: ByteArray): Float {
        val histogram = ShortArray(GAIN_BINS)
        var count = 0
        for (c in 0 until GRID_CELLS) {
            val av = a.u(c)
            val bv = b.u(c)
            // Fast schwarze und überstrahlte Zellen sagen nichts über den Faktor aus.
            if (bv in 16..240 && av in 16..240) {
                histogram[(av * GAIN_SCALE / bv).coerceAtMost(GAIN_BINS - 1)]++
                count++
            }
        }
        if (count < GRID_CELLS / 10) return 1f
        return (median(histogram, 0, count) + 0.5f) / GAIN_SCALE
    }

    /** Zählt veränderte Zellen, die mindestens zwei veränderte Nachbarn haben. */
    private fun clusteredCells(cells: BooleanArray): Int {
        var total = 0
        for (y in 0 until GRID_HEIGHT) for (x in 0 until GRID_WIDTH) {
            if (!cells[y * GRID_WIDTH + x]) continue
            var neighbours = 0
            for (ny in maxOf(0, y - 1)..minOf(GRID_HEIGHT - 1, y + 1)) {
                for (nx in maxOf(0, x - 1)..minOf(GRID_WIDTH - 1, x + 1)) {
                    if (cells[ny * GRID_WIDTH + nx]) neighbours++
                }
            }
            if (neighbours >= 3) total++ // die Zelle selbst zählt mit
        }
        return total
    }

    private fun median(histogram: ShortArray, offset: Int, count: Int): Int {
        var remaining = count / 2
        var value = 0
        while (true) {
            remaining -= histogram[offset + value]
            if (remaining < 0) return value
            value++
        }
    }

    private fun spread(from: Int, to: Int, max: Int): List<Int> {
        val size = to - from + 1
        if (size <= max) return (from..to).toList()
        return List(max) { from + (it.toLong() * (size - 1) / (max - 1)).toInt() }
    }

    private fun lowerBound(times: LongArray, value: Long): Int {
        val i = times.binarySearch(value)
        return if (i >= 0) i else -i - 1
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF

    private const val SATURATED = 245
    private const val GAIN_SCALE = 256
    private const val GAIN_BINS = 256 * 16
}
