package app.liverelay.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.alerts.*
import app.liverelay.core.highlight.CommentCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Sizes of the comments above the game, in density-independent pixels. They hang from the bar, whose place the streamer chooses. */
object ChatGeometry {
    fun depth(screen: Float, y: Float, scale: Float): Float {
        val above = y / scale
        val below = (screen - y) / scale - BAR - EDGE * 2
        val room = maxOf(above, below).coerceIn(0f, 300f)
        return if (below >= room) room else -room
    }
    /** How high the largest highlighted comment can be. */ const val CARD = 215f
    const val BAR = 25f; const val ROW = 30f; const val WIDTH = 266f; /** Room around it for the shadow and for a finger. */ const val EDGE = 6f
    /** Of the bar and the comments below it. */ const val HEIGHT = BAR + 6 + ROW * ScreenChat.LINES
    fun scale(c: ChatConfig, wide: Boolean) = c.size.scale * if (wide) 1f else 1.12f
    /** From the left and the top. The comments stay on the screen wherever the bar is put. */
    fun offset(p: PopupPlace, areaWidth: Float, areaHeight: Float, scale: Float): Pair<Float, Float> = Pair(p.x.coerceIn(0f, 1f) * (areaWidth - WIDTH * scale).coerceAtLeast(0f), p.y.coerceIn(0f, 1f) * (areaHeight - HEIGHT * scale).coerceAtLeast(0f))
    fun placeAt(x: Float, y: Float, areaWidth: Float, areaHeight: Float, scale: Float): PopupPlace { fun f(v: Float, room: Float) = if (room <= 0f) 0f else (v / room).coerceIn(0f, 1f)
        return PopupPlace(f(x, areaWidth - WIDTH * scale), f(y, areaHeight - HEIGHT * scale)) }
}

private val ChatRole.tint get() = when (this) {
    ChatRole.GUEST -> Color(0xFFFFDA85)
    ChatRole.SUPER -> Color(0xFFFFAB52)
    ChatRole.MOD -> Color(0xFF70C8FF)
    ChatRole.VIP -> Color(0xFFC59AFF)
    ChatRole.SUB -> Color(0xFF58E2B1)
    ChatRole.FAN -> Color(0xFFFF88AE)
}

private fun short(n: Long) = if (n < 10_000) Fmt.n(n) else if (n < 1_000_000) "${n / 1_000}K" else "%.1fM".format(n / 1_000_000.0)
private val BOLD = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
@Composable private fun Sized(scale: Float, content: @Composable () -> Unit) { val d = LocalDensity.current; CompositionLocalProvider(LocalDensity provides Density(d.density * scale, d.fontScale.coerceIn(0.9f, 1.15f)), content = content) }

/** The bar on top: likes, viewers, and how many comments came while it was folded. A tap folds and unfolds, a finger that moves carries everything along. */
@Composable fun ChatBar(v: ChatView, c: ChatConfig, wide: Boolean, tap: (() -> Unit)? = null, drag: ((Float, Float) -> Unit)? = null, dropped: () -> Unit = {}, modifier: Modifier = Modifier,
    panel: Float = 0f, toggle: (() -> Unit)? = null, scale: Float = ChatGeometry.scale(c, wide)) = Sized(scale) {
    val turn by animateFloatAsState(if (v.folded) -90f else 0f, tween(280)); val small = BOLD.copy(fontSize = if (v.folded && v.fresh > 0) 10.sp else 11.5.sp, fontFeatureSettings = "tnum"); val say = if (v.folded) "Show the comments" else "Fold the comments"
    val press by rememberUpdatedState(tap); val pull by rememberUpdatedState(drag); val drop by rememberUpdatedState(dropped)
    val open = panel != 0f
    val app = LocalApp.current
    val scroll = if (open) androidx.compose.foundation.lazy.rememberLazyListState() else null
    val rows = if (open) remember(app) { app.fullHistory() }.collectAsState(initial = v.lines).value else emptyList()
    val content: @Composable () -> Unit = {
        HistoryRows(rows, kotlin.math.abs(panel), scroll!!)
    }
    val controls = Modifier.then(if (tap == null) Modifier else Modifier.clickable(onClickLabel = say) { press?.invoke() })
        .then(if (drag == null) Modifier else Modifier.pointerInput(Unit) {
            detectDragGestures(onDragEnd = { drop() }, onDragCancel = { drop() }) { ch, by -> ch.consume(); pull?.invoke(by.x, by.y) }
        })
    Column(modifier.widthIn(max = ChatGeometry.WIDTH.dp).padding(ChatGeometry.EDGE.dp).then(if (open) Modifier.width((ChatGeometry.WIDTH - 12).dp) else Modifier)
        .clear(13.dp, if (open) .78f else c.smoke / 100f)) {
        if (panel < 0) content()
        Row(Modifier.height(ChatGeometry.BAR.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().then(if (toggle == null) Modifier else Modifier.clickable(onClick = toggle))
                .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                Clearly(if (open) "Close" else "Full Chat", style = small, edge = 1.6.dp)
            }
            Box(Modifier.width(1.dp).height(13.dp).background(Color.White.copy(alpha = .46f)))
            Row(controls.weight(1f, fill = open).fillMaxHeight().padding(start = 5.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { Canvas(Modifier.size(7.dp)) { drawCircle(Color(0x55FF3355), size.width * 0.95f); drawCircle(Color(0xFFFF3355)) }; Clearly("LIVE", style = small.copy(letterSpacing = 0.4.sp), edge = 1.6.dp) }
            @Composable fun part(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, n: Long) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { Icon(icon, null, Modifier.size(12.dp), tint = tint); Clearly(short(n), style = small, edge = 1.6.dp) }
            v.likes?.let { part(Icons.HeartFull, Color(0xFFFF4D6D), it) }; v.viewers?.let { part(Icons.PersonFull, Color.White, it) }
            if (!open && v.folded && v.fresh > 0) Box(Modifier.height(17.dp).background(Color.White.copy(alpha = 0.94f), CircleShape).padding(horizontal = 4.dp), Alignment.Center) { Text(if (v.fresh > 99) "99+" else "+${v.fresh}", color = Color(0xFF1B1B1B), style = small.copy(fontSize = 10.5.sp), maxLines = 1) }
            }
            Box(Modifier.width(26.dp).fillMaxHeight().then(controls), contentAlignment = Alignment.Center) {
                Icon(Icons.ExpandMore, say, Modifier.size(14.dp).graphicsLayer { rotationZ = turn }, tint = Color.White)
            }
        }
        if (panel > 0) content()
    }
}

@Composable internal fun HistoryRows(rows: List<ChatLine>, height: Float, scroll: androidx.compose.foundation.lazy.LazyListState) {
    // Stable keys and normal list order keep incoming rows below the reader. Never scroll on append.
    LazyColumn(Modifier.fillMaxWidth().height(height.dp), state = scroll, contentPadding = PaddingValues(vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items(rows, key = { it.id }) { Bubble(it, .08f, Modifier.fillMaxWidth(), history = true) }
    }
}

private const val GLIDE = 420
private val SOFT = CubicBezierEasing(0.22f, 0.9f, 0.3f, 1f)

/**
 * The newest comments, each in its own glass as long as its words. Nothing here can be touched: the game has the finger.
 * [card]: the comment a moderator highlighted. It stands first, and the others make room for it. Without comments on the
 * screen ([v] is null) it stands there alone. [still]: for pictures, without coming in from the side.
 */
@Composable fun ChatLines(v: ChatView?, c: ChatConfig, wide: Boolean, modifier: Modifier = Modifier, card: CommentCard? = null, still: Boolean = false, scale: Float = ChatGeometry.scale(c, wide)) = Sized(scale) {
    val last = remember { mutableStateOf(card.takeIf { still }) }; val here = remember { Animatable(if (still) 1f else 0f) }; val row = with(LocalDensity.current) { ChatGeometry.ROW.dp.toPx() }; val gap = with(LocalDensity.current) { 5.dp.toPx() }; var high by remember { mutableIntStateOf(0) }
    if (!still) LaunchedEffect(card?.id) { if (card == null) { here.animateTo(0f, tween(220)); last.value = null } else { if (last.value != null) here.snapTo(0f); last.value = card; here.animateTo(1f, tween(420, easing = SOFT)) } }
    val room = if (last.value == null || card == null) 0f else high + gap
    val under by animateFloatAsState(room, tween(if (still) 0 else GLIDE, easing = SOFT))
    val open by animateFloatAsState(if (v?.folded == true) 0f else 1f, tween(if (still) 0 else GLIDE))
    val lines = v?.lines.orEmpty().takeLast(ScreenChat.LINES)
    val heights = remember { mutableStateMapOf<String, Int>() }
    LaunchedEffect(lines) { heights.keys.retainAll(lines.map { it.id }.toSet()) }
    // Leave room for fractional dp rounding across four independently measured rows.
    var space = row * ScreenChat.LINES - room + with(LocalDensity.current) { 2.dp.toPx() }
    var first = lines.size
    for (i in lines.indices.reversed()) {
        space -= (heights[lines[i].id]?.plus(gap) ?: row)
        if (space < -1f && (room > 0 || first < lines.size)) break
        first = i
    }
    if (!still && v?.folded == false) {
        val app = LocalApp.current
        LaunchedEffect(lines, first) { app.chatRendered(lines.drop(first).map { it.id }) }
    }
    Box(modifier.width(ChatGeometry.WIDTH.dp).heightIn(min = (ChatGeometry.ROW * ScreenChat.LINES).dp)) {
        last.value?.let { Lifted(it, c.smoke / 100f, Modifier.onSizeChanged { s -> high = s.height }.graphicsLayer {
            val o = here.value; alpha = o; translationX = -26.dp.toPx() * (1 - o)
            val z = 0.9f + 0.1f * o; scaleX = z; scaleY = z; transformOrigin = TransformOrigin(0f, 0f)
        }) }
        var top = 0f
        lines.forEachIndexed { index, line ->
            val at = top
            val visible = index >= first
            if (visible) top += heights[line.id]?.plus(gap) ?: row
            key(line.id) {
                val y by animateFloatAsState(if (visible) at else -row, tween(if (still) 0 else GLIDE, easing = SOFT))
                val shown = remember { Animatable(if (still || heights.isEmpty()) 1f else 0f) }
                LaunchedEffect(visible) { shown.animateTo(if (visible) 1f else 0f, tween(if (still) 0 else 230)) }
                Bubble(line, c.smoke / 100f, Modifier.onSizeChanged { heights[line.id] = it.height }.graphicsLayer {
                    translationY = under + y * open - (1 - open) * 20.dp.toPx() + (1 - shown.value) * 9.dp.toPx()
                    alpha = if (!visible) 0f else shown.value * open
                    val z = 0.86f + 0.14f * open; scaleX = z; scaleY = z; transformOrigin = TransformOrigin(0f, 0f)
                })
            }
        }
    }
}

/** A comment that is to be read: a little larger than the others, with a blue rim. */
@Composable private fun Lifted(c: CommentCard, smoke: Float, modifier: Modifier) = Column(modifier.widthIn(max = (ChatGeometry.WIDTH - 2).dp).padding(start = ChatGeometry.EDGE.dp).clear(15.dp, (smoke + 0.24f).coerceAtMost(0.9f), Color(0xFF8FC4FF), 1.8.dp).gleam(15.dp).padding(start = 6.dp, end = 13.dp, top = 5.dp, bottom = 6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Avatar(c.name, c.avatar, 22); Clearly(c.name, Modifier.weight(1f, false), Color(0xFFA9D3FF), BOLD.copy(fontWeight = FontWeight.ExtraBold), edge = 1.8.dp); if (c.simulated) Clearly("Test", color = Ink.violet, style = BOLD.copy(fontSize = 10.sp), edge = 1.6.dp) }
    if (c.text.isNotEmpty() || c.stickers.isEmpty()) Clearly(c.text.ifEmpty { "Sticker" }, Modifier.padding(start = 4.dp, top = 2.dp), style = BOLD.copy(fontSize = 13.5.sp, lineHeight = 18.sp), lines = 6, edge = 1.8.dp)
    if (c.stickers.isNotEmpty()) Stickers(c.stickers, if (c.stickers.size == 1) 64 else 40, 6, Modifier.padding(start = 4.dp, top = 3.dp)) }

@Composable private fun Bubble(l: ChatLine, smoke: Float, modifier: Modifier, history: Boolean = false) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = LocalTextStyle.current.merge(BOLD).copy(fontSize = 9.sp, lineHeight = 11.sp,
        fontWeight = FontWeight.ExtraBold, letterSpacing = 0.15.sp)
    val candidates = l.roles.take(2)
    val ink = candidates.firstOrNull()?.tint ?: Ink.soft
    val labels = candidates.associateWith { role ->
        when (role) {
            ChatRole.GUEST -> "SPECIAL GUEST"
            ChatRole.SUPER -> "SUPER FAN"
            ChatRole.FAN -> "FAN ${l.badges.fanLevel}"
            else -> role.name
        }
    }
    val widths = labels.mapValues { (_, label) ->
        measurer.measure(label, style = labelStyle, softWrap = false).size.width + with(density) { 10.dp.roundToPx() }
    }
    // Reserve avatar, padding, gaps and stickers before fitting the second pill.
    val roles = if (candidates.size < 2) candidates else {
        val available = with(density) { (ChatGeometry.WIDTH - ChatGeometry.EDGE - 41 - l.stickers.size * 25).dp.toPx() }
        val nameWidth = measurer.measure(l.name, style = LocalTextStyle.current.merge(BOLD).copy(fontWeight = FontWeight.ExtraBold), softWrap = false).size.width
        if (nameWidth + widths.values.sum() + with(density) { 10.sp.toPx() } <= available) candidates else candidates.take(1)
    }
    val inline = roles.associate { role ->
        val width = with(density) { widths.getValue(role).toFloat().toSp() }
        role.name to InlineTextContent(Placeholder(width, 15.sp, PlaceholderVerticalAlign.TextCenter)) {
            Box(Modifier.fillMaxSize().background(Ink.edge.copy(alpha = .80f), CircleShape)
                .background(role.tint.copy(alpha = .14f), CircleShape)
                .border(.6.dp, role.tint.copy(alpha = .65f), CircleShape), contentAlignment = Alignment.Center) {
                Text(labels.getValue(role), color = role.tint, style = labelStyle, maxLines = 1, softWrap = false)
            }
        }
    }.toMutableMap()
    val gift = l.gift
    val gold = Color(0xFFFFDA85)
    if (gift != null) inline["gift"] = InlineTextContent(Placeholder(16.sp, 16.sp, PlaceholderVerticalAlign.TextCenter)) {
        picture(gift.image)?.let { Image(it, gift.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            ?: Icon(Icons.CardGiftcard, gift.name, Modifier.fillMaxSize(), tint = gold)
    }
    val message = buildAnnotatedString {
        withStyle(SpanStyle(color = ink, fontWeight = FontWeight.ExtraBold)) { append(l.name) }
        roles.forEach { append(" "); appendInlineContent(it.name) }
        if (gift != null) {
            append("  sent ")
            appendInlineContent("gift", "gift")
            append(" " + gift.name.take(30).dropLastWhile { it.isHighSurrogate() })
            withStyle(SpanStyle(color = gold, fontWeight = FontWeight.ExtraBold)) { append(" ×" + Fmt.n(gift.count)) }
        } else if (l.text.isNotEmpty() || l.stickers.isEmpty()) { append("  "); append(l.text.ifEmpty { "Sticker" }) }
    }
    Row(modifier.widthIn(max = ChatGeometry.WIDTH.dp).padding(start = ChatGeometry.EDGE.dp, end = 2.dp)
        .then(if (history) Modifier else Modifier.clear(13.dp, smoke, if (gift == null) Color.White else gold).gleam(13.dp)).padding(start = 3.dp, end = 11.dp, top = 3.dp, bottom = 3.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Avatar(l.name, l.avatar, 19)
        Text(message, Modifier.weight(1f, false), color = Color.White, maxLines = if (history) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
            inlineContent = inline, style = BOLD.copy(shadow = Shadow(Ink.edge, Offset(0f, 1f), 3f)))
        if (l.repetitions > 1) {
            Text("×" + Fmt.n(l.repetitions.toLong()), Modifier.background(Ink.edge.copy(alpha = .78f), CircleShape)
                .padding(horizontal = 5.dp, vertical = 1.dp), color = Color.White,
                style = BOLD.copy(fontSize = 10.sp, lineHeight = 13.sp), maxLines = 1)
        }
        l.stickers.forEach { u ->
            picture(u)?.let { Image(it, "Sticker", Modifier.size(19.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium) }
                ?: Icon(Icons.HeartFull, "Sticker loading", Modifier.size(16.dp), tint = Ink.soft)
        }
    }
}

/** The comments inside LiveRelay itself, while they are tried out there. */
@Composable internal fun BoxWithConstraintsScope.ChatInApp(v: ChatView?, card: CommentCard?, c: ChatConfig, wide: Boolean, tap: () -> Unit, moved: (PopupPlace) -> Unit) { val scale = ChatGeometry.scale(c, wide); val w = maxWidth.value; val h = maxHeight.value; val d = LocalDensity.current.density; var at by remember(c.place(wide), w, h) { mutableStateOf(ChatGeometry.offset(c.place(wide), w, h, scale)) }
    val locked = LocalApp.current.settings.collectAsState().value.overlays.chatLocked
    var full by remember(v != null) { mutableStateOf(false) }
    val panel = if (full) ChatGeometry.depth(h, at.second, scale) else 0f
    Box(Modifier.offset { IntOffset((at.first * d).roundToInt(), (at.second * d).roundToInt()) }) { if (!full) ChatLines(v, c, wide, Modifier.offset(y = ((ChatGeometry.EDGE + ChatGeometry.BAR + 6) * scale).dp), card); if (v != null) ChatBar(v, c, wide, { if (full) full = false else tap() }, { x, y -> if (!locked) at = Pair(at.first + x / d, at.second + y / d) }, { moved(ChatGeometry.placeAt(at.first, at.second, w, h, scale)) }, Modifier.offset(y = (minOf(0f, panel) * scale).dp), panel, { full = !full }) } }
