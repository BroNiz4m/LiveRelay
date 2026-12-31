package app.liverelay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.store.Coverage

/** Who watched which part of the LIVE. Colour plus legend text, never colour alone. */
@Composable fun CoverageBar(c: Coverage, modifier: Modifier = Modifier, legend: Boolean = true, more: @Composable (() -> Unit)? = null) = Column(modifier.fillMaxWidth()) {
    val text = when {
        c.segments.isEmpty() -> "Nothing recorded yet"
        c.complete -> "The whole LIVE was recorded"
        !c.startKnown && c.gaps.isEmpty() -> "No gaps since recording began. TikTok did not say when the LIVE started."
        c.gaps.isEmpty() -> "No gaps"
        else -> { val away = c.gaps.sumOf { it.length }; "${c.gaps.size} gap${if (c.gaps.size == 1) "" else "s"}, ${if (away < 1_000) "less than a second" else Fmt.dur(away)} not recorded" }
    }
    Canvas(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(C.selected).semantics { contentDescription = "Coverage: $text" }) {
        val from = c.segments.firstOrNull()?.from ?: return@Canvas; val total = (c.segments.last().to - from).coerceAtLeast(1).toFloat()
        for (s in c.segments) { val x = (s.from - from) / total * size.width; val w = (s.length / total * size.width)
            // A short gap in a long LIVE would vanish; it is drawn at least 3 px wide.
            drawRect(when (s.kind) { Coverage.Kind.LOCAL -> C.local; Coverage.Kind.PEER -> C.peer; Coverage.Kind.NONE -> C.gap }, Offset(x, 0f), Size(if (s.kind == Coverage.Kind.NONE) maxOf(3f, w) else w, size.height)) }
    }
    if (legend) {
        Spacer(Modifier.height(8.dp))
        @OptIn(ExperimentalLayoutApi::class) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(3.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (c.segments.isNotEmpty()) { Key(C.local, C.link, "This app ${Fmt.pct(c.local)}"); if (c.peer > 0) Key(C.peer, C.info, "Recovered ${Fmt.pct(c.peer)}"); if (c.gaps.isNotEmpty()) Key(C.gap, C.error, "Not recorded ${Fmt.pct(c.none)}") }
            Text(text, color = C.muted, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp)); more?.invoke() }
    }
}
@Composable private fun Key(mark: Color, ink: Color, text: String) = Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(9.dp).background(mark, RoundedCornerShape(5.dp))); Spacer(Modifier.width(6.dp)); Text(text, color = ink, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp)) }

/** One series over time. [breaks] are times nothing was recorded; the line is interrupted there instead of guessing. */
@Composable fun TimeChart(title: String, points: List<Pair<Long, Long>>, breaks: List<Coverage.Segment>, bars: Boolean, unit: String, modifier: Modifier = Modifier, step: Long = 60_000, icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.ShowChart, hue: Int = Hue.BLUE) = Panel(modifier, padding = PaddingValues(14.dp)) { val ink = Hue.mark(hue)
    var at by remember(title) { mutableStateOf<Float?>(null) }
    val from = points.firstOrNull()?.first ?: 0; val span = ((points.lastOrNull()?.first ?: 1) - from + if (bars) step else 0).coerceAtLeast(1)
    val max = nice(points.maxOfOrNull { it.second } ?: 1)
    val hit = at?.let { f -> val t = from + (f * span).toLong(); if (bars) points.lastOrNull { it.first <= t } else points.minByOrNull { kotlin.math.abs(it.first - t) } }
    Head(title, icon, hue) {
        if (hit != null) { Row(verticalAlignment = Alignment.CenterVertically) { Text(Fmt.n(hit.second), style = MaterialTheme.typography.titleSmall); Muted("  $unit · ${Fmt.clock(hit.first)}") } }
        else if (points.isNotEmpty()) Muted("Most ${Fmt.n(points.maxOf { it.second })} at ${Fmt.clock(points.maxBy { it.second }.first)}")
    }
    Spacer(Modifier.height(12.dp))
    if (points.size < 2) { Muted("Not enough data yet"); return@Panel }
    Row(Modifier.fillMaxWidth().weight(1f)) {
        Column(Modifier.fillMaxHeight().widthIn(min = 34.dp).padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) { Muted(Fmt.n(max)); Muted(Fmt.n(max / 2)); Muted("0") }
        Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 7.dp).semantics { contentDescription = "$title, highest ${points.maxOf { it.second }} $unit" }.pointerInput(points) {
            awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); at = if (e.type == PointerEventType.Exit || e.type == PointerEventType.Release) null else (e.changes.first().position.x / size.width).coerceIn(0f, 1f) } }
        }) {
            for (i in 0..2) drawLine(C.border, Offset(0f, size.height * i / 2), Offset(size.width, size.height * i / 2), 1f)
            fun x(t: Long) = (t - from).toFloat() / span * size.width
            fun y(v: Long) = size.height * (1 - v.toFloat() / max)
            if (bars) {
                // A LIVE of a few minutes has few bars; they keep the width of a bar.
                val slot = step.toFloat() / span * size.width; val w = (slot - 2f).coerceIn(1f, 24.dp.toPx()); val r = minOf(4.dp.toPx(), w / 2)
                for (p in points) if (p.second > 0) { val top = y(p.second); val lift = p == hit
                    drawPath(Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(x(p.first) + (slot - w) / 2, top, x(p.first) + (slot + w) / 2, size.height, CornerRadius(r), CornerRadius(r), CornerRadius.Zero, CornerRadius.Zero)) }, ink, alpha = if (lift) 1f else 0.8f) }
            } else {
                val path = Path(); val under = Path(); var last: Long? = null
                for (p in points) { if (last == null || breaks.any { apart(it, last!!, p.first) }) { last?.let { under.lineTo(x(it), size.height); under.close() }; path.moveTo(x(p.first), y(p.second)); under.moveTo(x(p.first), size.height); under.lineTo(x(p.first), y(p.second)) } else { path.lineTo(x(p.first), y(p.second)); under.lineTo(x(p.first), y(p.second)) }; last = p.first }; last?.let { under.lineTo(x(it), size.height); under.close() }
                drawPath(under, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(ink.copy(alpha = 0.30f), ink.copy(alpha = 0.04f))))
                drawPath(path, ink, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (hit != null) { drawLine(C.muted, Offset(x(hit.first), 0f), Offset(x(hit.first), size.height), 1f); drawCircle(C.surface, 7.dp.toPx(), Offset(x(hit.first), y(hit.second))); drawCircle(ink, 5.dp.toPx(), Offset(x(hit.first), y(hit.second))) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 40.dp)) { Muted(Fmt.clock(from), Modifier.weight(1f)); if (span > 600_000) { Muted(Fmt.clock(from + span / 2)); Spacer(Modifier.weight(1f)) }; Muted(Fmt.clock(from + span)) }
}

/** Whether most of a gap lies between two neighbouring points. Its edges are not exactly at a point: the last viewer count can be a moment after the last sign of life. */
internal fun apart(gap: Coverage.Segment, before: Long, after: Long) = 2 * (minOf(after, gap.to) - maxOf(before, gap.from)) > gap.to - gap.from

private fun nice(v: Long): Long { if (v <= 2) return 2; var p = 1L; while (p * 10 < v) p *= 10; return listOf(1L, 2L, 4L, 5L, 6L, 8L, 10L).map { it * p }.first { it >= v } }

/** Evenly spaced minutes with zeros where nothing happened, or fewer, longer steps for a long LIVE. */
fun perMinute(times: List<Pair<Long, Long>>, maxBars: Int = 120): Pair<Long, List<Pair<Long, Long>>> {
    if (times.isEmpty()) return 60_000L to emptyList()
    val length = times.last().first - times.first().first
    val step = listOf(1L, 2, 5, 10, 15, 30, 60, 120, 240).map { it * 60_000 }.firstOrNull { length / it < maxBars } ?: 480 * 60_000L
    val sums = HashMap<Long, Long>(); times.forEach { (t, q) -> sums.merge(t / step, q, Long::plus) }
    return step to ((times.first().first / step)..(times.last().first / step)).map { it * step to (sums[it] ?: 0L) }
}
fun thin(points: List<Pair<Long, Long>>, max: Int = 600): List<Pair<Long, Long>> { if (points.size <= max) return points; val n = points.size.toDouble() / max; return (0 until max).map { i -> points.subList((i * n).toInt(), ((i + 1) * n).toInt().coerceAtLeast((i * n).toInt() + 1)).maxBy { it.second } } }
