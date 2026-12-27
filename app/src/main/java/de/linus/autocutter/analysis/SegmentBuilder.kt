package de.linus.autocutter.analysis

import kotlin.math.exp
import kotlin.math.ln

/** A scene in the original video. */
data class Segment(
    val id: Int,
    val startUs: Long,
    val endUs: Long,
    val enabled: Boolean = true,
) {
    val durationUs get() = endUs - startUs
}

data class DetectionSettings(
    /** 0 = only large movements, 1 = even the smallest. */
    val sensitivity: Float = 0.4f,
    val paddingUs: Long = 0,
    val mergeGapUs: Long = 0,
) {
    /** From this share of the image area on, a point in time counts as motion (logarithmic, 5% … 0.05%). */
    val threshold: Float
        get() = exp(ln(MAX_THRESHOLD) + sensitivity * (ln(MIN_THRESHOLD) - ln(MAX_THRESHOLD)))

    companion object {
        const val MAX_THRESHOLD = 0.05f
        const val MIN_THRESHOLD = 0.0005f
    }
}

object SegmentBuilder {
    fun build(curve: MotionCurve, settings: DetectionSettings): List<Segment> {
        val times = curve.timesUs
        val threshold = settings.threshold
        val raw = mutableListOf<LongArray>()
        for (i in times.indices) {
            if (curve.scores[i] < threshold) continue
            // The motion may lie anywhere between the previous and the next sample.
            val start = if (i > 0) times[i - 1] else 0L
            val end = if (i < times.lastIndex) times[i + 1] else curve.durationUs
            val last = raw.lastOrNull()
            if (last != null && start - last[1] <= settings.mergeGapUs) last[1] = end
            else raw += longArrayOf(start, end)
        }

        val padded = mutableListOf<LongArray>()
        for ((start, end) in raw.map { it[0] to it[1] }) {
            val from = (start - settings.paddingUs).coerceAtLeast(0)
            val to = (end + settings.paddingUs).coerceAtMost(curve.durationUs)
            val last = padded.lastOrNull()
            if (last != null && from <= last[1]) last[1] = maxOf(last[1], to)
            else padded += longArrayOf(from, to)
        }
        return padded.mapIndexed { i, (from, to) -> Segment(i, from, to) }
    }
}
