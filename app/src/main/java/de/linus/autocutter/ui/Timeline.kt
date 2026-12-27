package de.linus.autocutter.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.linus.autocutter.analysis.DetectionSettings
import de.linus.autocutter.analysis.MotionCurve
import de.linus.autocutter.analysis.Segment
import kotlin.math.abs
import kotlin.math.ln

/** Ganzes Video: Szenen, Bewegungskurve und Abspielposition. Tippen springt an die Stelle. */
@Composable
fun OverviewTimeline(
    curve: MotionCurve,
    segments: List<Segment>,
    selectedId: Int?,
    positionUs: () -> Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = timelineColors()
    Canvas(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .semantics { contentDescription = "Zeitleiste des ganzen Videos" }
            .pointerInput(curve) {
                detectTapGestures { onSeek((it.x / size.width * curve.durationUs).toLong()) }
            },
    ) {
        drawTimeline(curve, segments, selectedId, 0, curve.durationUs, colors)
        drawPlayhead(positionUs(), 0, curve.durationUs, colors)
    }
}

/** Ausschnitt rund um eine Szene mit verschiebbarem Anfang und Ende. */
@Composable
fun SegmentEditor(
    curve: MotionCurve,
    segments: List<Segment>,
    segment: Segment,
    fromUs: Long,
    toUs: Long,
    positionUs: () -> Long,
    onResize: (startUs: Long, endUs: Long) -> Unit,
    onScrub: (Long) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = timelineColors()
    val current by rememberUpdatedState(segment)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(72.dp)
            .semantics { contentDescription = "Anfang und Ende der Szene verschieben" }
            .pointerInput(segment.id, fromUs, toUs) {
                val usPerPx = (toUs - fromUs).toDouble() / size.width
                fun x(us: Long) = ((us - fromUs) / usPerPx).toFloat()
                var movesStart: Boolean? = null
                var targetUs = 0.0
                detectHorizontalDragGestures(
                    onDragStart = { at ->
                        val toStart = abs(at.x - x(current.startUs))
                        val toEnd = abs(at.x - x(current.endUs))
                        movesStart = if (minOf(toStart, toEnd) > 40.dp.toPx()) null else toStart <= toEnd
                        targetUs = (if (movesStart == true) current.startUs else current.endUs).toDouble()
                    },
                    onDragEnd = onDone,
                    onDragCancel = onDone,
                ) { change, dx ->
                    val start = movesStart ?: return@detectHorizontalDragGestures
                    change.consume()
                    targetUs = (targetUs + dx * usPerPx).coerceIn(fromUs.toDouble(), toUs.toDouble())
                    if (start) onResize(targetUs.toLong(), current.endUs) else onResize(current.startUs, targetUs.toLong())
                    onScrub(targetUs.toLong())
                }
            },
    ) {
        drawTimeline(curve, segments, segment.id, fromUs, toUs, colors)
        for (us in listOf(segment.startUs, segment.endUs)) {
            val x = xOf(us, fromUs, toUs)
            drawRoundRect(colors.handle, Offset(x - 4.dp.toPx(), 0f), Size(8.dp.toPx(), size.height), CornerRadius(4.dp.toPx()))
        }
        drawPlayhead(positionUs(), fromUs, toUs, colors)
    }
}

private class TimelineColors(val track: Color, val scene: Color, val selected: Color, val disabled: Color, val curve: Color, val handle: Color, val playhead: Color)

@Composable
private fun timelineColors() = with(MaterialTheme.colorScheme) {
    TimelineColors(surfaceVariant, primaryContainer, primary.copy(alpha = 0.55f), onSurface.copy(alpha = 0.12f), onSurface.copy(alpha = 0.75f), primary, secondary)
}

private fun DrawScope.xOf(us: Long, fromUs: Long, toUs: Long) = ((us - fromUs).toDouble() / (toUs - fromUs) * size.width).toFloat()

private fun DrawScope.drawTimeline(curve: MotionCurve, segments: List<Segment>, selectedId: Int?, fromUs: Long, toUs: Long, colors: TimelineColors) {
    drawRect(colors.track)
    for (s in segments) {
        if (s.endUs < fromUs || s.startUs > toUs) continue
        val left = xOf(s.startUs, fromUs, toUs).coerceAtLeast(0f)
        val right = xOf(s.endUs, fromUs, toUs).coerceAtMost(size.width)
        val color = if (!s.enabled) colors.disabled else if (s.id == selectedId) colors.selected else colors.scene
        drawRect(color, Offset(left, 0f), Size((right - left).coerceAtLeast(2f), size.height))
    }

    // Pro Bildschirmspalte der höchste Wert, damit kurze Bewegungen sichtbar bleiben.
    val step = 2.dp.toPx()
    val columns = FloatArray((size.width / step).toInt() + 1)
    for (i in curve.timesUs.indices) {
        val t = curve.timesUs[i]
        if (t !in fromUs..toUs) continue
        val c = (xOf(t, fromUs, toUs) / step).toInt()
        columns[c] = maxOf(columns[c], curve.scores[i])
    }
    for (c in columns.indices) {
        val h = levelOf(columns[c]) * size.height * 0.9f
        if (h > 0) drawLine(colors.curve, Offset(c * step, size.height), Offset(c * step, size.height - h), step * 0.6f)
    }
}

/** Logarithmisch, passend zum Empfindlichkeitsregler. */
private fun levelOf(score: Float): Float {
    if (score <= DetectionSettings.MIN_THRESHOLD) return 0f
    return (ln(score / DetectionSettings.MIN_THRESHOLD) / ln(0.5f / DetectionSettings.MIN_THRESHOLD)).coerceIn(0f, 1f)
}

private fun DrawScope.drawPlayhead(us: Long, fromUs: Long, toUs: Long, colors: TimelineColors) {
    if (us !in fromUs..toUs) return
    val x = xOf(us, fromUs, toUs)
    drawLine(colors.playhead, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
}
