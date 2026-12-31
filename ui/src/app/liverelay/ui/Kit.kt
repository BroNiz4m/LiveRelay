package app.liverelay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * What the pages are built from since 1.18. A page has to be understood by looking at it: every subject has one colour
 * everywhere, an amount has a bar beside its number, and people have a face.
 */

/** Places on the colour wheel, one for each subject. Colour is never the only sign: there is always an icon or a word. */
object Hue { const val BLUE = 215; const val PINK = 330; const val GREEN = 165; const val VIOLET = 255; const val SKY = 200; const val GOLD = 42; const val RED = 350; const val ORANGE = 28; const val SHIELD = 235
    /** The icon, the pale square behind it, and a bar or a ring. */
    fun ink(h: Int) = if (C.dark) Color.hsl(h.toFloat(), 0.95f, 0.76f) else Color.hsl(h.toFloat(), 0.78f, if (h in 40..190) 0.32f else 0.4f)
    fun back(h: Int) = if (C.dark) Color.hsl(h.toFloat(), 0.85f, 0.6f, 0.2f) else Color.hsl(h.toFloat(), 0.9f, 0.55f, 0.17f)
    fun mark(h: Int) = Color.hsl(h.toFloat(), 0.82f, if (C.dark) 0.6f else 0.54f) }

/** Behind what stands out a little within a card, and the empty part of a bar. */
val C.soft get() = if (dark) Color(0x1A6E9BFF) else Color(0x141056EE)
val C.track get() = if (dark) Color(0x2996AFE6) else Color(0x294664A0)
/** Coins, wherever they are counted. */
val C.coins get() = if (dark) Color(0xFFF0BF55) else Color(0xFF8A5A00)
val C.good get() = if (dark) Color(0xFF58D6A4) else Color(0xFF0B7A54)

// -------------------------------------------------------------------- signs

@Composable fun HueTile(icon: ImageVector, hue: Int, size: Int = 34, modifier: Modifier = Modifier) = Box(modifier.size(size.dp).background(Hue.back(hue), RoundedCornerShape((size * 0.31f).dp)), Alignment.Center) { Icon(icon, null, Modifier.size((size * 0.52f).dp), tint = Hue.ink(hue)) }

/** The heading of a card. */
@Composable fun Head(title: String, icon: ImageVector? = null, hue: Int = Hue.BLUE, modifier: Modifier = Modifier, end: @Composable (() -> Unit)? = null) = Row(modifier.fillMaxWidth().heightIn(min = 36.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    if (icon != null) HueTile(icon, hue, 32); Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.5.sp, lineHeight = 21.sp), maxLines = 2, overflow = TextOverflow.Ellipsis); end?.invoke() }

/** Green is well, amber wants a look, grey is off. The words beside it say the same. */
@Composable fun Lamp(color: Color, size: Int = 10, modifier: Modifier = Modifier) { /** As texts green and amber are dark on white; as a light they shine. */ val c = if (C.dark) color else when (color) { C.good -> Color(0xFF14AE6F); C.warn -> Color(0xFFE8920C); else -> color }; Box(modifier.size((size * 1.9f).dp).background(c.copy(alpha = 0.2f), CircleShape), Alignment.Center) { Box(Modifier.size(size.dp).background(c, CircleShape)) } }

/** A part of a whole. */
@Composable fun Meter(part: Float, color: Color, modifier: Modifier = Modifier, high: Dp = 7.dp) = Box(modifier.fillMaxWidth().height(high).clip(CircleShape).background(C.track)) { if (part > 0f) Box(Modifier.fillMaxWidth(part.coerceIn(0.012f, 1f)).fillMaxHeight().background(color, CircleShape)) }

/** The same as a ring, with what is left written in it. */
@Composable fun Ring(part: Float, hue: Int, number: String, unit: String, size: Int = 66) { val track = C.track; val ink = Hue.mark(hue)
    Box(Modifier.size(size.dp).semantics(true) {}, Alignment.Center) { Canvas(Modifier.fillMaxSize()) { val w = 7.dp.toPx(); val s = Size(this.size.width - w, this.size.height - w); val at = Offset(w / 2, w / 2)
            drawArc(track, 0f, 360f, false, at, s, style = Stroke(w)); if (part > 0f) drawArc(ink, -90f, 360f * part.coerceIn(0.02f, 1f), false, at, s, style = Stroke(w, cap = StrokeCap.Round)) }
        Fixed { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(number, style = MaterialTheme.typography.titleMedium.copy(fontSize = if (number.length > 3) 14.sp else 18.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold), maxLines = 1); Text(unit, color = C.muted, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 11.sp), maxLines = 1) } } } }

/** Words inside a shape of a fixed size do not grow with the system's text. */
@Composable fun Fixed(content: @Composable () -> Unit) { val d = LocalDensity.current; CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.1f)), content = content) }

/** A number that is cut off is a wrong number, so a long one is written smaller. */
@Composable fun Number(text: String, size: Int, modifier: Modifier = Modifier, color: Color = C.text, align: TextAlign = TextAlign.Start) =
    BasicText(text, modifier.heightIn(min = with(LocalDensity.current) { (size * 1.12f).sp.toDp() }), TextStyle(color = color, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp, fontFeatureSettings = "tnum", textAlign = align, lineHeight = 1.12.em), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minOf(10, size).sp, size.sp, 0.5.sp))
private val Double.em get() = androidx.compose.ui.unit.TextUnit(toFloat(), androidx.compose.ui.unit.TextUnitType.Em)

/** One number in a small box: what it is, and how much. */
@Composable fun Stat(label: String, value: String, modifier: Modifier = Modifier, icon: ImageVector? = null, hue: Int = Hue.BLUE, size: Int = 18) = Column(modifier.background(C.soft, RoundedCornerShape(14.dp)).padding(horizontal = 11.dp, vertical = 9.dp).semantics(true) {}, Arrangement.spacedBy(3.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { if (icon != null) Icon(icon, null, Modifier.size(14.dp), tint = Hue.ink(hue)); Text(label, color = C.muted, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    Number(value, size, Modifier.fillMaxWidth()) }

/** The day of a LIVE, as it stands on a calendar. */
@Composable fun Calendar(ms: Long, size: Int = 60) { val d = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    Fixed { Column(Modifier.width(size.dp).clip(RoundedCornerShape(14.dp)).background(C.soft).border(1.dp, C.line, RoundedCornerShape(14.dp)), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(MONTH.format(d).uppercase(), Modifier.fillMaxWidth().background(if (C.dark) Color(0xFFC83348) else Color(0xFFD22F46)).padding(vertical = 2.dp), color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1)
        Text("${d.dayOfMonth}", Modifier.padding(top = 3.dp, bottom = 5.dp), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp, lineHeight = 31.sp), maxLines = 1) } } }
private val MONTH = DateTimeFormatter.ofPattern("MMM"); private val WEEK = DateTimeFormatter.ofPattern("EEE, HH:mm")
internal fun weekday(ms: Long): String = WEEK.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
/** 2 h 13 min. */
internal fun long(ms: Long): String { val m = ms / 60_000; return if (m < 60) "$m min" else if (m >= 6_000) "${Fmt.n(m / 60)} h" else if (m % 60 == 0L) "${m / 60} h" else "${m / 60} h ${m % 60} min" }

/** Two or three words in a coloured pill. */
@Composable fun Pill(text: String, hue: Int, modifier: Modifier = Modifier, icon: ImageVector? = null, solid: Color? = null) = Row(modifier.background(solid ?: Hue.back(hue), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { val ink = if (solid != null) Color.White else Hue.ink(hue)
    if (icon != null) Icon(icon, null, Modifier.size(13.dp), tint = ink); Text(text, color = ink, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), maxLines = 1) }

/** What somebody said. */
@Composable fun Bubble(modifier: Modifier = Modifier, marked: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Column(modifier.background(if (marked) C.selected else C.soft, RoundedCornerShape(5.dp, 15.dp, 15.dp, 15.dp)).padding(horizontal = 12.dp, vertical = 8.dp), content = content)

/** A round button that shows how something looks. */
@Composable fun Play(about: String, enabled: Boolean = true, size: Int = 34, click: () -> Unit) = Box(Modifier.minimumInteractiveComponentSize().size(size.dp).clip(CircleShape).background(if (enabled) C.selected else C.off).clickable(enabled, onClickLabel = about, role = Role.Button, onClick = click), Alignment.Center) { Icon(Icons.PlayArrow, about, Modifier.size((size * 0.5f).dp), tint = if (enabled) C.link else C.offText) }

// -------------------------------------------------------------------- choices

class Pick<T>(val value: T, val label: String, val icon: ImageVector, val hue: Int, val count: Long? = null)
/** Which part of a list is shown. All of them can be seen at once where there is room; on a phone they are pushed along with a finger, up to the edge of the screen. */
@OptIn(ExperimentalLayoutApi::class) @Composable fun <T> Picks(value: T, all: List<Pick<T>>, modifier: Modifier = Modifier, side: Dp = 0.dp, change: (T) -> Unit) { val phone = LocalHost.current.isPhone
    val each: @Composable () -> Unit = { all.forEach { c -> val on = c.value == value; val shape = CircleShape
        Row(Modifier.heightIn(min = if (phone) 42.dp else 36.dp).clip(shape).background(if (on) C.selected else C.raised.copy(alpha = if (C.dark) 0.5f else 0.6f)).border(if (on) 1.5.dp else 1.dp, if (on) C.accent else C.border, shape).selectable(on, role = Role.Tab) { change(c.value) }.padding(start = 6.dp, end = 13.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Box(Modifier.size(26.dp).background(Hue.back(c.hue), shape), Alignment.Center) { Icon(c.icon, null, Modifier.size(14.dp), tint = Hue.ink(c.hue)) }
            Text(c.label, color = if (on) C.link else C.text, style = MaterialTheme.typography.labelLarge, maxLines = 1); c.count?.let { Text(Fmt.n(it), color = C.muted, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp), maxLines = 1) } } } }
    if (phone) Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = side).selectableGroup(), Arrangement.spacedBy(8.dp)) { each() }
    else FlowRow(modifier.fillMaxWidth().padding(horizontal = side).selectableGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { each() } }

// -------------------------------------------------------------------- small charts

/** How a number went through the LIVE, without scales: those are in Analytics. [bars]: how many in each stretch of time instead of a line. */
@Composable fun Spark(points: List<Pair<Long, Long>>, hue: Int, modifier: Modifier = Modifier, bars: Boolean = false, about: String = "") { if (points.size < 2) return; val ink = Hue.mark(hue)
    Canvas(modifier.semantics { if (about.isNotEmpty()) contentDescription = about }) { val from = points.first().first; val span = (points.last().first - from).coerceAtLeast(1).toFloat(); val w = size.width; val h = size.height
        if (bars) { val n = (w / 7.dp.toPx()).toInt().coerceIn(4, 60); val sums = LongArray(n); points.forEach { (t, v) -> sums[((t - from) / span * n).toInt().coerceIn(0, n - 1)] += v }; val most = sums.max().coerceAtLeast(1); val slot = w / n; val r = CornerRadius(minOf(2.dp.toPx(), slot / 3))
            sums.forEachIndexed { i, v -> val high = if (v == 0L) 0f else (v.toFloat() / most * h).coerceAtLeast(2.dp.toPx()); if (high > 0f) drawRoundRect(ink, Offset(i * slot, h - high), Size(slot - 2.dp.toPx(), high), r, alpha = 0.85f) }; return@Canvas }
        val top = points.maxOf { it.second }.coerceAtLeast(1); val low = points.minOf { it.second }; val base = if (top - low < top * 0.6f) low - (top - low) * 0.35f else 0f; val high = (top - base).coerceAtLeast(1f)
        val line = Path(); thin(points, (w / 2).toInt().coerceIn(20, 400)).forEachIndexed { i, (t, v) -> val x = (t - from) / span * w; val y = h - 2.dp.toPx() - (v - base) / high * (h - 4.dp.toPx()); if (i == 0) line.moveTo(x, y) else line.lineTo(x, y) }
        val area = Path().apply { addPath(line); lineTo(w, h); lineTo(0f, h); close() }; drawPath(area, Brush.verticalGradient(listOf(ink.copy(alpha = 0.28f), ink.copy(alpha = 0.02f)))); drawPath(line, ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)) } }

// -------------------------------------------------------------------- first three

class Winner(val id: String, val name: String, val avatar: String?, val amount: Long, val unit: String, val more: @Composable (() -> Unit)? = null)
val MEDALS get() = listOf(if (C.dark) Color(0xFFFFC845) else Color(0xFFE9A800), if (C.dark) Color(0xFFC3CEDE) else Color(0xFF8698B4), if (C.dark) Color(0xFFD89058) else Color(0xFFBC6F35))
/** Second, first, third, as after a race. [tall]: how high the highest step is. */
@Composable fun Podium(all: List<Winner>, tall: Dp, modifier: Modifier = Modifier, small: Boolean = false) { val app = LocalApp.current; val order = listOf(1, 0, 2).filter { it < all.size }
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(if (small) 7.dp else 12.dp), Alignment.Bottom) { order.forEach { i -> val p = all[i]; val c = MEDALS[i]; val face = if (small) listOf(58, 46, 46)[i] else listOf(92, 70, 70)[i]; val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 14.dp, bottomEnd = 14.dp)
        Box(Modifier.weight(if (i == 0) 1.14f else 1f).clip(shape).clickable(onClickLabel = "Open the card") { app.showPerson(p.id) }.semantics(true) {}, Alignment.TopCenter) {
            Column(Modifier.padding(top = (face * 0.58f).dp).fillMaxWidth().then(if (small) Modifier.heightIn(min = tall * listOf(1f, 0.84f, 0.72f)[i]) else Modifier.height(tall * listOf(1f, 0.8f, 0.68f)[i])).background(Brush.verticalGradient(listOf(c.copy(alpha = if (C.dark) 0.42f else 0.46f), c.copy(alpha = 0.10f))), shape).border(1.dp, c.copy(alpha = 0.45f), shape).padding(start = 8.dp, end = 8.dp, top = (face * 0.42f + if (small) 9 else 13).dp, bottom = if (small) 5.dp else 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(p.name, style = if (small) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Number(Fmt.n(p.amount), if (small) (if (i == 0) 19 else 16) else (if (i == 0) 30 else 23), Modifier.fillMaxWidth(), if (p.unit == "coins") C.coins else C.text, TextAlign.Center); Text(p.unit, color = C.muted, style = MaterialTheme.typography.labelSmall)
                if (!small) p.more?.invoke(); if (!small) Spacer(Modifier.weight(1f)); Fixed { Text("${i + 1}", color = c, style = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = if (small) 30.sp else 60.sp, lineHeight = if (small) 32.sp else 60.sp)) } }
            Box(Modifier.size((face + 7).dp).background(c, CircleShape), Alignment.Center) { Avatar(p.name, p.avatar, face) } } } } }

// -------------------------------------------------------------------- beside the title

/** On the PC a page puts what belongs to all of it beside its title. */
class HeadSlot { var middle by mutableStateOf<(@Composable () -> Unit)?>(null); var end by mutableStateOf<(@Composable () -> Unit)?>(null) }
val LocalHead = staticCompositionLocalOf<HeadSlot?> { null }
/** [middle]: which part of the page is shown. [end]: a search field, a button. A phone has no room beside the title: there both stand at the top of the page. */
@Composable fun Top(middle: (@Composable (Modifier) -> Unit)? = null, modifier: Modifier = Modifier, end: (@Composable RowScope.(Modifier) -> Unit)? = null) { val slot = LocalHead.current; val m by rememberUpdatedState(middle); val e by rememberUpdatedState(end)
    if (slot != null) return DisposableEffect(slot, middle != null, end != null) { val a: (@Composable () -> Unit)? = if (middle != null) {{ m?.invoke(Modifier) }} else null; val b: (@Composable () -> Unit)? = if (end != null) {{ Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) { e?.invoke(this, Modifier.width(230.dp)) } }} else null
        slot.middle = a; slot.end = b; onDispose { if (slot.middle === a) slot.middle = null; if (slot.end === b) slot.end = null } }
    if (middle != null || end != null) Column(modifier.fillMaxWidth().padding(start = edge, end = edge, top = 4.dp, bottom = 8.dp), Arrangement.spacedBy(9.dp)) { middle?.invoke(Modifier.fillMaxWidth()); if (end != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { end(Modifier.weight(1f)) } } }
