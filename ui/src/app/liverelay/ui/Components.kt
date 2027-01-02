package app.liverelay.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.highlight.Highlights
import app.liverelay.core.model.*
import app.liverelay.core.monitor.*
import app.liverelay.core.recovery.PeerStatus
import app.liverelay.core.store.*
import app.liverelay.db.Gifter
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.net.HttpURLConnection
import java.net.URL
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object Fmt {
    private val nf = NumberFormat.getIntegerInstance()
    fun n(v: Long?) = if (v == null) "—" else nf.format(v)
    fun n(v: Int) = nf.format(v)
    fun dur(ms: Long?): String { if (ms == null) return "—"; val s = ms / 1000; return "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) }
    private val hms = DateTimeFormatter.ofPattern("HH:mm:ss"); private val full = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
    fun time(ms: Long): String = hms.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    private val hm = DateTimeFormatter.ofPattern("HH:mm"); fun clock(ms: Long): String = hm.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    fun date(ms: Long): String = full.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    private val dm = DateTimeFormatter.ofPattern("d MMM"); private val dmy = DateTimeFormatter.ofPattern("d MMM yyyy")
    /** 6 Jan, with the year only when it is another one. */
    fun day(ms: Long): String { val d = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()); return (if (d.year == java.time.Year.now().value) dm else dmy).format(d) }
    fun ago(ms: Long): String { val s = (System.currentTimeMillis() - ms).coerceAtLeast(0) / 1000; return when { s < 60 -> "$s s ago"; s < 3600 -> "${s / 60} min ago"; s < 86400 -> "${s / 3600} h ago"; else -> date(ms) } }
    /** Rounded, but never 0% for something or 100% for not quite everything. */
    fun pct(d: Double) = when { d <= 0.0 -> "0%"; d < 0.005 -> "<1%"; d >= 1.0 -> "100%"; d > 0.99 -> ">99%"; else -> "${Math.round(d * 100)}%" }
    fun bytes(b: Long) = if (b < 1024 * 1024) "${b / 1024} KB" else "%.1f MB".format(b / 1048576.0)
}

val largeText: Boolean @Composable get() = LocalDensity.current.fontScale >= 1.3f

// -------------------------------------------------------------------- surfaces

/** A card of glass, coloured by [tint] when it says something special. */
@Composable fun Panel(modifier: Modifier = Modifier, tint: Color = Color.Transparent, padding: PaddingValues = PaddingValues(16.dp), gap: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().glass(cardRadius, tint).padding(padding), verticalArrangement = Arrangement.spacedBy(gap), content = content)

/** The pale square behind an icon at the start of a row. */
@Composable fun Tile(icon: ImageVector, size: Int = 40, tint: Color = C.link, color: Color = C.surface2) = Tiled(size, color) { Icon(icon, null, Modifier.size((size * 0.52f).dp), tint = tint) }
@Composable fun Tiled(size: Int, color: Color = C.surface2, content: @Composable BoxScope.() -> Unit) = Box(Modifier.size(size.dp).background(color, RoundedCornerShape((size * 0.3f).dp)), contentAlignment = Alignment.Center, content = content)

enum class Tone { INFO, WARN, ERROR }
/** One message across the page, with at most one thing to do about it. [button] makes that a button instead of a word. */
@Composable fun Banner(text: String, tone: Tone, modifier: Modifier = Modifier, icon: ImageVector? = null, action: String? = null, button: Boolean = false, onAction: () -> Unit = {}, close: (() -> Unit)? = null) {
    val ink = when (tone) { Tone.INFO -> C.link; Tone.WARN -> C.warn; Tone.ERROR -> C.error }; val back = when (tone) { Tone.INFO -> C.infoBg; Tone.WARN -> C.warnBg; Tone.ERROR -> C.errorBg }
    val act: @Composable () -> Unit = { if (action != null) { if (button) Btn(action, onAction, color = C.raised) else TextBtn(action, onAction) } }
    Column(modifier.fillMaxWidth().glass(if (LocalHost.current.isPhone) 20.dp else 17.dp, back.copy(alpha = 0.85f)).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)) {
        Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(20.dp), tint = ink); Spacer(Modifier.width(10.dp)) }
            Text(text, Modifier.weight(1f).padding(end = 8.dp).padding(vertical = 7.dp), color = ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (!largeText) act(); if (close != null) IconButton(close) { Icon(Icons.Close, "Dismiss", Modifier.size(18.dp), tint = ink) } }
        if (largeText) Box(Modifier.align(Alignment.End)) { act() } }
}

@Composable fun Line(modifier: Modifier = Modifier) = HorizontalDivider(modifier, color = C.line)
@Composable fun Muted(text: String, modifier: Modifier = Modifier) = Text(text, modifier, color = C.muted, style = MaterialTheme.typography.bodySmall)
@Composable fun Section(title: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium); trailing?.invoke() }
    content()
}
/** Rows of a name and a value with a line between them. */
@Composable fun KeyValue(k: String, v: String, color: Color = C.text, line: Boolean = true) = Column { Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(k, Modifier.weight(1.1f), style = MaterialTheme.typography.bodyMedium); Text(v, Modifier.weight(1f), color = color, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End) }; if (line) Line() }
class Fact(val name: String, val value: String, val color: Color? = null)
@Composable fun Facts(all: List<Fact?>) = Panel(padding = PaddingValues(horizontal = 16.dp, vertical = 5.dp)) { val rows = all.filterNotNull(); rows.forEachIndexed { i, f -> KeyValue(f.name, f.value, f.color ?: C.text, i < rows.lastIndex) } }
@Composable fun Empty(title: String, text: String, modifier: Modifier = Modifier, icon: ImageVector = Icons.MonitorHeart) = Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(icon, null, Modifier.size(38.dp), tint = C.link); Spacer(Modifier.height(14.dp)); Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center); Spacer(Modifier.height(5.dp))
    Text(text, Modifier.widthIn(max = 520.dp), color = C.muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
}

/** A long list with a scroll bar where the platform has one. */
/** Space for the floating navigation at the end of a scrollable page. */
val LocalNavSpace = androidx.compose.runtime.compositionLocalOf { 0.dp }
@Composable private fun PaddingValues.aboveNavigation(): PaddingValues {
    val space = LocalNavSpace.current
    if (space == 0.dp) return this
    return object : PaddingValues by this {
        override fun calculateBottomPadding() = this@aboveNavigation.calculateBottomPadding() + space
    }
}

@Composable fun Listing(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), padding: PaddingValues = PaddingValues(bottom = 20.dp), content: LazyListScope.() -> Unit) = Box(modifier) { LazyColumn(Modifier.fillMaxSize(), state, padding.aboveNavigation(), content = content); LocalBar.current(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) }
/** A page that scrolls as a whole. */
@Composable fun Scrolling(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(start = edge, end = edge, top = 8.dp, bottom = 24.dp), gap: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) { val s = rememberScrollState()
    Box(modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().verticalScroll(s).padding(padding.aboveNavigation()), verticalArrangement = Arrangement.spacedBy(gap), content = content); LocalBar.current(s, Modifier.align(Alignment.CenterEnd).fillMaxHeight()) } }
/** Side by side where there is room for two readable columns, one below the other elsewhere. [last] ends the page there, and the left column here. */
@Composable fun Two(left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit, last: @Composable ColumnScope.() -> Unit = {}) = BoxWithConstraints(Modifier.fillMaxWidth()) { val gap = Arrangement.spacedBy(18.dp)
    if (maxWidth >= 780.dp) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) { Column(Modifier.weight(1f), gap) { left(); last() }; Column(Modifier.weight(1f), gap, content = right) } else Column(verticalArrangement = gap) { left(); right(); last() } }

// -------------------------------------------------------------------- buttons and fields

@Composable fun Btn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true, danger: Boolean = false, icon: ImageVector? = null, color: Color = C.tonal) { val solid = primary && !danger && enabled; val ink = if (!enabled) C.offText else if (danger) C.error else C.link; val r = dropRadius
    Row(modifier.minimumInteractiveComponentSize().heightIn(min = if (LocalHost.current.isPhone) 44.dp else 38.dp).then(if (solid) Modifier.glassSelection(r) else Modifier.drop(r, if (!enabled) C.off.copy(alpha = 0.8f) else if (danger) C.errorBg else color, false, enabled)).clip(RoundedCornerShape(r)).actionable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 17.dp, vertical = 7.dp), Arrangement.Center, Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp), tint = ink); Spacer(Modifier.width(8.dp)) }; Text(text, color = ink, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) } }

/** A choice that is only a word: Cancel, Undo, or the way to a longer list. */
@Composable fun TextBtn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, more: Boolean = false) =
    TextButton(onClick, modifier.hand(enabled).heightIn(min = if (LocalHost.current.isPhone) 44.dp else 36.dp), enabled, RoundedCornerShape(dropRadius), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp), colors = ButtonDefaults.textButtonColors(contentColor = C.link, disabledContentColor = C.offText)) { Text(text); if (more) Icon(Icons.ChevronRight, null, Modifier.padding(start = 2.dp).size(14.dp)) }

/** A round drop with only an icon. */
@Composable fun IconBtn(icon: ImageVector, about: String, onClick: () -> Unit) { val shape = CircleShape
    Box(Modifier.size(if (LocalHost.current.isPhone) 44.dp else 38.dp).drop(22.dp, C.raised.copy(alpha = if (C.dark) 0.7f else 0.75f), false).clip(shape).actionable(role = Role.Button, onClickLabel = about, onClick = onClick), contentAlignment = Alignment.Center) { Icon(icon, about, Modifier.size(20.dp), tint = C.link) } }

/** A text field with a small name above what was typed. */
@Composable fun Field(value: String, change: (String) -> Unit, modifier: Modifier = Modifier, label: String? = null, hint: String = "", prefix: String = "", leading: ImageVector? = null, trailing: @Composable (() -> Unit)? = null, wrong: Boolean = false, lines: Int = 1, secret: Boolean = false, keyboard: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default) {
    val source = remember { MutableInteractionSource() }; val focused by source.collectIsFocusedAsState(); val shape = MaterialTheme.shapes.small; val named = label != null && (value.isNotEmpty() || focused); val style = MaterialTheme.typography.bodyLarge.copy(color = C.text, fontWeight = FontWeight.Medium, fontSize = 15.sp)
    BasicTextField(value, change, modifier.semantics(mergeDescendants = true) { if (wrong) error("Not valid") }, textStyle = style, cursorBrush = SolidColor(C.accent), singleLine = lines == 1, maxLines = lines, visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None, keyboardOptions = keyboard, keyboardActions = actions, interactionSource = source) { inner ->
        Row(Modifier.heightIn(min = if (label != null) 54.dp else if (LocalHost.current.isPhone) 48.dp else 42.dp).clip(shape).background(C.raised.copy(alpha = if (C.dark) 0.48f else 0.43f)).border(if (focused || wrong) 1.5.dp else 1.dp, if (wrong) C.error else if (focused) C.accent else C.field, shape).padding(start = 14.dp, end = if (trailing == null) 14.dp else 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) { Icon(leading, null, Modifier.size(18.dp), tint = C.muted); Spacer(Modifier.width(10.dp)) }
            Column(Modifier.weight(1f).padding(vertical = 7.dp)) { if (named) Text(label!!, color = C.muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                Row { if (prefix.isNotEmpty() && (value.isNotEmpty() || focused)) Text(prefix, style = style); Box { if (value.isEmpty()) Text(if (label != null && !focused) label else hint, color = C.muted, style = style.copy(color = C.muted, fontWeight = FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis); inner() } } }
            trailing?.invoke() } }
}
@Composable fun SearchField(value: String, hint: String, modifier: Modifier = Modifier, change: (String) -> Unit) = Field(value, change, modifier, hint = hint, leading = Icons.Search, trailing = if (value.isEmpty()) null else {{ IconButton({ change("") }) { Icon(Icons.Close, "Clear search", Modifier.size(16.dp), tint = C.muted) } }})

/** Small menu for picking one of a few values. */
@Composable fun <T> Choice(label: String, value: T, all: List<T>, name: (T) -> String, modifier: Modifier = Modifier, change: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }; val shape = MaterialTheme.shapes.small
    Box(modifier, propagateMinConstraints = true) {
        Row(Modifier.heightIn(min = if (LocalHost.current.isPhone || label.isNotEmpty()) 50.dp else 42.dp).clip(shape).background(C.raised.copy(alpha = if (C.dark) 0.75f else 0.85f)).border(1.dp, C.field, shape).actionable(role = Role.DropdownList) { open = true }.padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f, false)) { if (label.isNotEmpty()) Text(label, color = C.muted, style = MaterialTheme.typography.labelSmall, maxLines = 1); Text(name(value), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Icon(Icons.ExpandMore, null, Modifier.padding(start = 8.dp).size(16.dp), tint = C.muted) }
        Menu(open, { open = false }) { all.forEachIndexed { i, v -> if (i > 0) Line(Modifier.padding(horizontal = 14.dp)); DropdownMenuItem({ Text(name(v), fontWeight = if (v == value) FontWeight.SemiBold else FontWeight.Normal) }, { open = false; change(v) }, trailingIcon = { if (v == value) Icon(Icons.Check, "selected", Modifier.size(18.dp), tint = C.link) }) } }
    }
}
@Composable fun Menu(open: Boolean, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) = DropdownMenu(open, close, shape = MaterialTheme.shapes.large, containerColor = C.raised, shadowElevation = 14.dp, border = BorderStroke(1.dp, rimColor), content = content)
/** The light on the edge of what stands above a page. */ private val rimColor get() = if (C.dark) C.border else Color.White

/** Two or three ways to see the same page. */
@Composable fun <T> Segments(value: T, all: List<Pair<T, String>>, modifier: Modifier = Modifier, change: (T) -> Unit) = Row(modifier.fillMaxWidth().drop(dropRadius + 4.dp, Color.White.copy(alpha = if (C.dark) 0.05f else 0.25f), false).padding(4.dp).selectableGroup(), Arrangement.spacedBy(4.dp)) { val r = dropRadius
    all.forEach { (v, l) -> val on = v == value; Box(Modifier.weight(1f).heightIn(min = if (LocalHost.current.isPhone) 42.dp else 34.dp).then(if (on) Modifier.glassSelection(r) else Modifier).clip(RoundedCornerShape(r)).hand().selectable(on, role = Role.Tab) { change(v) }.padding(horizontal = 6.dp, vertical = 6.dp), Alignment.Center) {
        Text(l, color = if (on) C.text else C.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) } } }

/** Without [change] it only shows the state; the row around it is what is pressed. */
@Composable fun Sw(on: Boolean, change: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, about: String? = null) {
    val x by animateDpAsState(if (on) 19.dp else 3.dp); val track by animateColorAsState(if (!enabled) (if (on) C.accent.copy(alpha = 0.4f) else C.off) else if (on) C.accent else C.switchOff)
    Box(modifier.then(if (change == null) Modifier else Modifier.minimumInteractiveComponentSize().clip(CircleShape).hand(enabled).toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change).semantics { if (about != null) contentDescription = about }), contentAlignment = Alignment.Center) {
        Box(Modifier.size(48.dp, 27.dp).drawBehind { drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2)); drawRoundRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.10f), Color.Transparent)), cornerRadius = CornerRadius(size.height / 2)) }, Alignment.CenterStart) { Box(Modifier.offset(x = x).size(26.dp, 21.dp).drop(11.dp, if (C.dark) C.onAccent else Color.White, false)) } }
}
@Composable fun Toggle(title: String, about: String?, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).hand(enabled).toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) { Text(title, style = MaterialTheme.typography.titleSmall); if (about != null) Muted(about) }; Sw(on, null, enabled = enabled) }

@OptIn(ExperimentalMaterial3Api::class) @Composable fun Slide(value: Float, change: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier, enabled: Boolean = true, steps: Int = 0, about: String = "") {
    val on = if (enabled) C.accent else C.offText
    Slider(value, change, modifier.semantics { if (about.isNotEmpty()) contentDescription = about }, enabled, valueRange = range, steps = steps, thumb = { Box(Modifier.size(28.dp, 20.dp).drop(10.dp, if (enabled) C.onAccent else C.off, false).padding(6.dp).background(on, CircleShape)) }, track = { s -> val part = ((s.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
        Box(Modifier.fillMaxWidth().height(6.dp).background(C.selected, CircleShape)) { Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(on, CircleShape)) } })
}

/** A window above the page. [no] is the way out that changes nothing. */
@Composable fun Sheet(title: String, close: () -> Unit, yes: @Composable () -> Unit, no: @Composable (() -> Unit)? = { TextBtn("Cancel", close) }, content: @Composable () -> Unit) = AlertDialog(close, yes, dismissButton = no, modifier = Modifier.border(1.dp, rimColor, MaterialTheme.shapes.extraLarge), containerColor = C.raised, shape = MaterialTheme.shapes.extraLarge, titleContentColor = C.text, textContentColor = C.text, tonalElevation = 0.dp,
    title = { Text(title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp, lineHeight = 26.sp), maxLines = 3, overflow = TextOverflow.Ellipsis) }, text = content)
@Composable fun Ask(title: String, text: String, yes: String, danger: Boolean = false, onNo: () -> Unit, onYes: () -> Unit) = Sheet(title, onNo, { Btn(yes, { onNo(); onYes() }, primary = true, danger = danger) }) { Text(text, color = C.muted, style = MaterialTheme.typography.bodyMedium) }

// -------------------------------------------------------------------- states and numbers

@Composable fun Badge(icon: ImageVector?, text: String, color: Color, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = color) else Box(Modifier.size(16.dp).background(color.copy(alpha = 0.16f), CircleShape), Alignment.Center) { Box(Modifier.size(8.dp).background(color, CircleShape)) }
    Spacer(Modifier.width(7.dp)); Text(text, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

@Composable fun StateBadge(s: MonitorState, modifier: Modifier = Modifier) {
    val now by rememberTick(s.retryAt != null)
    val wait = s.retryAt?.let { ((it - now) / 1000).coerceAtLeast(0) }
    when (s.phase) {
        Phase.CONNECTED -> if (s.paused) Badge(null, "Recording · LIVE paused", C.warn, modifier) else Badge(null, "Recording", C.link, modifier)
        Phase.CHECKING, Phase.CONNECTING -> Badge(Icons.Sync, s.phase.label + "…", C.muted, modifier)
        Phase.WAITING -> Badge(Icons.History, "Not live · checking again in ${wait ?: 0} s", C.muted, modifier)
        Phase.RECONNECTING -> Badge(Icons.Sync, "Reconnecting (${s.attempt})" + (wait?.takeIf { it > 0 }?.let { " in ${if (it > 90) "${it / 60} min" else "$it s"}" } ?: ""), C.warn, modifier)
        Phase.FAILED, Phase.NO_USER -> Badge(Icons.Error, s.phase.label, C.error, modifier)
        else -> Badge(null, s.phase.label, C.muted, modifier)
    }
}

@Composable fun BackupBadge(peers: List<PeerStatus>, roomId: String?, modifier: Modifier = Modifier) {
    val now by rememberTick(peers.isNotEmpty())
    val syncing = peers.firstOrNull { it.syncing && it.lastReport == null }
    val good = peers.firstOrNull { it.online && it.health?.backupFor(roomId, now) == true }
    when {
        syncing != null -> Badge(Icons.Sync, "Recovering from ${syncing.name}", C.info, modifier)
        good != null -> Badge(Icons.Shield, "Backup: ${good.name}", C.link, modifier)
        peers.any { it.online } -> Badge(Icons.Shield, "${peers.first { it.online }.name} connected, not recording this LIVE", C.muted, modifier)
        else -> Badge(Icons.Shield, "No backup", C.muted, modifier)
    }
}

@Composable fun rememberTick(active: Boolean = true): State<Long> = produceState(System.currentTimeMillis(), active) { while (active) { value = System.currentTimeMillis(); delay(1000) } }

class Figure(val label: String, val value: String, val icon: ImageVector, val hint: String? = null)
/** The most important numbers on one card, in one or more rows of [columns]. */
@Composable fun Figures(all: List<Figure>, columns: Int, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().glass(cardRadius, C.heroTo.copy(alpha = 0.6f)).drawBehind {
    val c = Offset(size.width + 16.dp.toPx(), size.height - 22.dp.toPx()); val w = 17.dp.toPx(); listOf(98f to 1f, 115f to 0.6f, 132f to 0.3f).forEach { (r, a) -> drawCircle(C.ring.copy(alpha = C.ring.alpha * a), r.dp.toPx(), c, style = Stroke(w)) } }.padding(vertical = 18.dp), Arrangement.spacedBy(18.dp)) {
    all.chunked(columns).forEach { row -> Row(Modifier.height(IntrinsicSize.Max)) { row.forEachIndexed { i, f -> if (i > 0) VerticalDivider(color = C.heroLine)
        Column(Modifier.weight(1f).padding(start = 18.dp, end = 6.dp).semantics(mergeDescendants = true) {}) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(f.icon, null, Modifier.size(18.dp), tint = C.link); Text(f.label, Modifier.padding(start = 7.dp), style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.5.sp), maxLines = 2) }
            // A number that is cut off is a wrong number, so a long one is written smaller.
            val n = f.value.length; val s = MaterialTheme.typography.displaySmall; Text(f.value, Modifier.padding(top = 3.dp), style = if (n <= 7) s else s.copy(fontSize = (if (n <= 9) 24 else if (n <= 11) 20 else 16).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (f.hint != null) Muted(f.hint) } }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) } } } }

/** Puts the cursor into the first field of a window. The window is drawn a moment after this runs, and asking for the cursor before that is an error. */
@Composable fun CursorAt(focus: androidx.compose.ui.focus.FocusRequester) = LaunchedEffect(Unit) { repeat(20) { withFrameNanos {}; if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect } }

/** A small number under its name. */
@Composable fun Count(label: String, value: String, modifier: Modifier = Modifier) = Column(modifier.semantics(mergeDescendants = true) {}) { Muted(label); Text(value, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)) }

// -------------------------------------------------------------------- people and events

/** Pictures of people and gifts, straight from TikTok's image servers. Nothing is kept after the app closes. */
private object Pictures {
    private val cache = object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ImageBitmap?>?) = size > 300 }
    private val slots = Semaphore(4)
    private val loading = Array(64) { Mutex() }
    fun cached(u: String) = synchronized(cache) { cache[u] }
    suspend fun load(u: String, decode: (ByteArray) -> ImageBitmap?): ImageBitmap? {
        synchronized(cache) { if (u in cache) return cache[u] }
        // Only TikTok's own image servers: the address comes from the network.
        val url = runCatching { URL(u) }.getOrNull()?.takeIf { it.protocol == "https" && Regex("""(^|\.)(tiktokcdn(-\w+)?|ibyteimg|tiktokv|byteimg)\.com$""").containsMatchIn(it.host) } ?: return null
        // Adjacent comments often show the same avatar. Share the decode and avoid caching cancellation.
        return loading[u.hashCode() and 63].withLock {
            synchronized(cache) { if (u in cache) return@withLock cache[u] }
            val img = slots.withPermit { try { withContext(Dispatchers.IO) {
            val c = url.openConnection() as HttpURLConnection; c.connectTimeout = 8000; c.readTimeout = 8000; c.instanceFollowRedirects = false
            try { if (c.responseCode != 200) null else c.inputStream.use { i -> val b = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192); while (b.size() < 400_000) { val n = i.read(buf); if (n < 0) break; b.write(buf, 0, n) }; decode(b.toByteArray()) } } finally { c.disconnect() }
            } } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { null } }
            synchronized(cache) { cache[u] = img }
            img
        }
    }
}

@Composable internal fun picture(url: String?): ImageBitmap? {
    val host = LocalHost.current; if (url == null) return null
    return key(url) { produceState(Pictures.cached(url)) { value = Pictures.load(url, host::decodeImage) }.value }
}

/** The gift's own picture; a plain gift icon until it has loaded, without internet, or when TikTok sent no address. */
@Composable fun GiftPicture(url: String?, size: Int = 24, modifier: Modifier = Modifier, plain: Color = C.link) = Box(modifier.size(size.dp), contentAlignment = Alignment.Center) {
    val i = picture(url)
    if (i != null) Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium) else Icon(Icons.CardGiftcard, null, Modifier.size((size * 3 / 4).dp), tint = plain)
}

/** The pictures in a comment, at most [most] of them. */
@OptIn(ExperimentalLayoutApi::class) @Composable fun Stickers(urls: List<String>, size: Int, most: Int, modifier: Modifier = Modifier) = FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    urls.take(most).forEach { u -> Box(Modifier.size(size.dp)) { picture(u)?.let { Image(it, "Sticker", Modifier.fillMaxSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium) } ?: Box(Modifier.fillMaxSize().background(C.surface2, RoundedCornerShape(8.dp))) } }
    if (urls.size > most) Text("+${urls.size - most}", Modifier.align(Alignment.CenterVertically), color = C.muted, style = MaterialTheme.typography.labelMedium)
}

@Composable private fun Tag(text: String, color: Color, back: Color, icon: ImageVector? = null) = Row(Modifier.background(back, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    if (icon != null) { Icon(icon, null, Modifier.size(11.dp), tint = color); Spacer(Modifier.width(3.dp)) }; Text(text, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
}
/** What TikTok's badges say about a person. */
@OptIn(ExperimentalLayoutApi::class) @Composable fun PersonTags(b: Badges, modifier: Modifier = Modifier) { if (b != Badges()) FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    if (b.superFan) Tag("Super Fan", C.warn, C.warnBg, Icons.StarFull); if (b.moderator) Tag("Mod", C.info, C.surface2); if (b.subscriber) Tag("Subscriber", C.link, C.tonal); b.fanLevel?.let { Tag("KAI $it", C.muted, C.off) } } }

/** Somebody without a picture has colours of their own, the same on every page. Yellow and green are darker, so that the letter can be read. */
private fun face(name: String): Brush { val h = (name.hashCode() and 0x7FFFFFFF) % 360; val l = if (h in 35..195) 0.42f else 0.58f; return Brush.linearGradient(listOf(Color.hsl(h.toFloat(), 0.66f, l), Color.hsl((h + 28) % 360f, 0.6f, l - 0.16f))) }
@Composable fun UiAvatar(name: String, url: String?, size: Int = 40) = Avatar(name, url, size, C.person(name))

@Composable fun Avatar(name: String, url: String?, size: Int = 40, colors: Pair<Color, Color>? = null) {
    val img = picture(url); val clean = name.trimStart('@'); val ink = colors?.second ?: Color.White
    Box(Modifier.size(size.dp).clip(CircleShape).then(if (colors != null) Modifier.background(colors.first) else Modifier.background(remember(clean) { face(clean) })), contentAlignment = Alignment.Center) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
        else Text(clean.takeIf { it.isNotEmpty() }?.let { it.substring(0, Character.charCount(it.codePointAt(0))) }?.uppercase() ?: "?", color = ink, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontSize = (size * 0.4f).sp / LocalDensity.current.fontScale))
    }
}

@Composable fun RecoveredDot(modifier: Modifier = Modifier) = Box(modifier.size(8.dp).background(C.peer, CircleShape).semantics { contentDescription = "Includes recovered events" })

private val CanonicalEvent.who get() = user?.nickname ?: user?.handle ?: "Someone"
fun CanonicalEvent.sentence(): String { val who = who
    return when (type) {
        EventType.GIFT -> "$who sent ${gift!!.repeatCount * gift!!.sendSize} × ${gift!!.name ?: "gift ${gift!!.id}"}"
        EventType.FOLLOW -> "$who followed"; EventType.SHARE -> "$who shared the LIVE"; EventType.SUBSCRIBE -> "$who subscribed"; EventType.SUPER_FAN -> "$who became a Super Fan"; EventType.CHAT -> "$who: ${text.orEmpty().ifBlank { "Sticker" }}"
        EventType.CONTROL -> when (action) { ControlAction.PAUSED -> "LIVE paused"; ControlAction.UNPAUSED -> "LIVE continues"; ControlAction.ENDED -> "LIVE ended"; ControlAction.SUSPENDED -> "LIVE suspended by TikTok"; else -> "LIVE status changed" }
        else -> type.lowercase().replaceFirstChar { it.uppercase() } } }

/** A row about somebody opens their card. */
@Composable private fun Modifier.opening(userId: String?): Modifier { val app = LocalApp.current; return if (userId.isNullOrBlank()) this else actionable(onClickLabel = "Open viewer details") { app.showPerson(userId) } }

/** While a streak is running TikTok sends one message per tap; the list shows only the newest of each streak. */
fun List<LiveStore.Activity>.withoutStreakSteps(): List<LiveStore.Activity> { val seen = HashSet<String>(); return filter { a -> a.event.streakKey?.let { seen.add(it) } ?: true } }

/** Brings a comment onto the streamer's screen, as often as wanted. [marked]: it was the last one. [word]: there is room to say what it does. */
@Composable fun HighlightButton(marked: Boolean, word: Boolean = true, press: () -> Unit) { val shape = MaterialTheme.shapes.small; val label = if (marked) "Highlight this comment again" else "Highlight this comment"; val phone = LocalHost.current.isPhone
    val m = Modifier.clip(shape).background(if (marked) C.accent else C.selected).actionable(onClickLabel = label, role = Role.Button, onClick = press); val ink = if (marked) C.onAccent else C.link
    if (!phone && word) Row(m.padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Icon(Icons.Highlight, null, Modifier.size(15.dp), tint = ink); Text(if (marked) "Again" else "Highlight", color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
    else Column(m.size(if (phone) 42.dp else 34.dp), Arrangement.Center, Alignment.CenterHorizontally) { Icon(Icons.Highlight, label, Modifier.size(if (phone) 18.dp else 16.dp), tint = ink); if (marked && phone) Fixed { Text("Again", color = ink, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 12.sp), fontWeight = FontWeight.SemiBold, maxLines = 1) } } }

/** Something that was written, beside the face of whoever wrote it. */
@Composable fun SayRow(a: LiveStore.Activity, side: Dp = edge, marked: Boolean = false, word: Boolean = true, highlight: ((CanonicalEvent) -> Unit)? = null) { val e = a.event; val pictures = e.stickers.orEmpty().mapNotNull { it.url }; val mod = e.user?.moderator == true
    Row(Modifier.fillMaxWidth().padding(horizontal = side, vertical = 4.dp), Arrangement.spacedBy(9.dp)) { Box(Modifier.padding(top = 3.dp).clip(CircleShape).opening(e.user?.id)) { UiAvatar(e.who, e.user?.avatar, 32) }
        Bubble(Modifier.weight(1f).clip(RoundedCornerShape(5.dp, 15.dp, 15.dp, 15.dp)).opening(e.user?.id), marked) { Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { if (mod) Icon(Icons.Shield, "Moderator", Modifier.size(14.dp), tint = Hue.ink(Hue.SHIELD)); if (e.user?.superFan == true) Icon(Icons.StarFull, "Super Fan", Modifier.size(13.dp), tint = C.warn)
                    Text(e.who, Modifier.weight(1f, false), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(Fmt.clock(e.serverTime), color = C.muted, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Normal, fontSize = 12.sp)); if (a.provenance != "LOCAL") RecoveredDot(); if (!e.user?.id.isNullOrBlank()) DetailsArrow(true) }
                if (!e.text.isNullOrBlank() || pictures.isEmpty()) Text(e.text.orEmpty().ifBlank { "Sticker" }, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis); if (pictures.isNotEmpty()) Stickers(pictures, 34, 6, Modifier.padding(top = 4.dp)) }
            if (highlight != null && Highlights.usable(e)) HighlightButton(marked, word) { highlight(e) } else if (marked) Badge(Icons.Highlight, if (word) "Highlighted" else "", C.link) } } } }

/** The sign of an event, and its colour. */
private fun sign(type: String) = when (type) { EventType.FOLLOW -> Icons.PersonAdd to Hue.BLUE; EventType.SHARE -> Icons.Share to Hue.GREEN; EventType.SUBSCRIBE -> Icons.Star to Hue.SKY; EventType.SUPER_FAN -> Icons.StarFull to Hue.ORANGE; EventType.LIKE -> Icons.Favorite to Hue.RED; EventType.CHAT -> Icons.Chat to Hue.VIOLET; else -> Icons.Info to Hue.VIOLET }

/** One thing that happened. A gift stands out: it has its picture, a card of its own and its coins. [highlight]: what the button on a comment does; without it there is no button. [marked]: this comment is the highlighted one, and can be highlighted again. */
@Composable fun ActivityRow(a: LiveStore.Activity, side: Dp = edge, marked: Boolean = false, word: Boolean = true, highlight: ((CanonicalEvent) -> Unit)? = null) { val e = a.event; if (e.type == EventType.CHAT) return SayRow(a, side, marked, word, highlight)
    val g = e.gift.takeIf { e.type == EventType.GIFT }; val phone = LocalHost.current.isPhone; val shape = RoundedCornerShape(14.dp); val inner = 10.dp
    val m = if (g != null) Modifier.padding(horizontal = (side - inner).coerceAtLeast(0.dp), vertical = 3.dp).fillMaxWidth().clip(shape).background(C.soft).opening(e.user?.id).padding(horizontal = inner, vertical = if (phone) 8.dp else 6.dp) else Modifier.fillMaxWidth().opening(e.user?.id).padding(horizontal = side, vertical = if (phone) 8.dp else 6.dp)
    Row(m, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) { val size = if (phone) 36 else 32
        if (g != null) GiftPicture(g.icon, size, plain = Hue.ink(Hue.PINK)) else sign(e.type).let { (icon, hue) -> HueTile(icon, hue, size) }
        if (e.user?.superFan == true && e.type != EventType.SUPER_FAN) Icon(Icons.StarFull, "Super Fan", Modifier.size(14.dp), tint = C.warn)
        val info: @Composable () -> Unit = {
            g?.coins?.let { Text(Fmt.n(it.toLong() * g.repeatCount * g.sendSize), color = C.coins, style = MaterialTheme.typography.titleSmall) }
            if (a.provenance != "LOCAL") RecoveredDot()
            Text(if (phone) Fmt.clock(e.serverTime) else Fmt.time(e.serverTime), color = C.muted, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Normal, fontSize = 12.sp))
        }
        val message = remember(a, C.dark) { told(e) }
        if (phone && largeText) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Text(message, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { info() }
            }
        } else {
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            info()
        }
        if (!e.user?.id.isNullOrBlank()) DetailsArrow(true)
    } }
/** The same sentence as [sentence], with the name and the gift standing out. */
private fun told(e: CanonicalEvent) = androidx.compose.ui.text.buildAnnotatedString { val all = e.sentence(); val who = e.who; if (!all.startsWith(who)) { append(all); return@buildAnnotatedString }
    val strong = androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold); pushStyle(strong); append(who); pop(); val rest = all.substring(who.length); val gift = if (e.type == EventType.GIFT) rest.removePrefix(" sent ") else null
    pushStyle(androidx.compose.ui.text.SpanStyle(C.muted)); append(if (gift != null) " sent " else rest); pop(); if (gift != null) { pushStyle(strong); append(gift); pop() } }

/** One of the first ten: how far they are from the first is seen at the bar. */
@Composable fun RankRow(rank: Int, id: String, name: String, avatar: String?, amount: Long, part: Float, hue: Int, side: Dp = edge, badges: Badges = Badges(), recovered: Boolean = false, small: Boolean = false, about: String = "") { val app = LocalApp.current
    Row(Modifier.fillMaxWidth().actionable(onClickLabel = "Open the card") { app.showPerson(id) }.padding(horizontal = side, vertical = if (small) 6.dp else 8.dp), Arrangement.spacedBy(if (small) 9.dp else 12.dp), Alignment.CenterVertically) {
        Text("$rank", Modifier.widthIn(min = 20.dp), color = if (rank <= 3) MEDALS[rank - 1] else C.muted, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), textAlign = TextAlign.Center); UiAvatar(name, avatar, if (small) 32 else 42)
        Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) { if (small && badges.superFan) Icon(Icons.StarFull, "Super Fan", Modifier.size(14.dp), tint = C.warn); if (small && badges.moderator) Icon(Icons.Shield, "Moderator", Modifier.size(14.dp), tint = Hue.ink(Hue.SHIELD))
                Row(Modifier.weight(1f), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { Text(name, Modifier.weight(1f, false), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); if (recovered) RecoveredDot() }; Text(Fmt.n(amount), color = if (hue == Hue.GOLD) C.coins else C.text, style = MaterialTheme.typography.titleSmall) }
            Meter(part, Hue.mark(hue), high = 6.dp); if (about.isNotEmpty()) Muted(about); if (!small) PersonTags(badges) }; DetailsArrow(true) } }
