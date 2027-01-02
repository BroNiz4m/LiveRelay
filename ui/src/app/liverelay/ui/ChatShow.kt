package app.liverelay.ui

import androidx.compose.animation.core.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clipToBounds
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
        val room = maxOf(above, below).coerceIn(0f, 228f)
        return if (below >= room) room else -room
    }
    /** How high the largest highlighted comment can be. */ const val CARD = 215f
    const val BAR = 25f; const val ROW = 64f; const val WIDTH = 236f; /** Room around it for the shadow and for a finger. */ const val EDGE = 6f
    /** Of the bar and the comments below it. */ const val HEIGHT = BAR + 6 + ROW * 2
    fun scale(c: ChatConfig, wide: Boolean) = c.size.scale * if (wide) .94f else 1.12f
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
    val content: @Composable () -> Unit = {
        val reader = remember(app) { ChatReader() }
        val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
        val preview = remember(app) { app.historyPreview(v) }
        val page by remember(app, reader) { app.history(reader) }.collectAsState(initial = preview)
        HistoryRows(page.rows, kotlin.math.abs(panel), scroll, reader, page)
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
                if (open) Clearly("Close", style = small, edge = 1.6.dp)
                else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Chat, "Full Chat", Modifier.size(14.dp), tint = Color.White)
                    Clearly(if (v.folded && v.fresh > 0) "+" + short(v.fresh.toLong()) else short(maxOf(v.count, v.lines.size).toLong()), style = small, edge = 1.6.dp)
                }
            }
            Box(Modifier.width(1.dp).height(13.dp).background(Color.White.copy(alpha = .46f)))
            Row(controls.weight(1f, fill = open).fillMaxHeight().padding(start = 5.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { Canvas(Modifier.size(7.dp)) { drawCircle(Color(0x55FF3355), size.width * 0.95f); drawCircle(Color(0xFFFF3355)) }; Clearly("LIVE", style = small.copy(letterSpacing = 0.4.sp), edge = 1.6.dp) }
            @Composable fun part(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, n: Long) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { Icon(icon, null, Modifier.size(12.dp), tint = tint); Clearly(short(n), style = small, edge = 1.6.dp) }
            v.likes?.let { part(Icons.HeartFull, Color(0xFFFF4D6D), it) }; v.viewers?.let { part(Icons.PersonFull, Color.White, it) }
            }
            Box(Modifier.width(26.dp).fillMaxHeight().then(controls), contentAlignment = Alignment.Center) {
                Icon(Icons.ExpandMore, say, Modifier.size(14.dp).graphicsLayer { rotationZ = turn }, tint = Color.White)
            }
        }
        if (panel > 0) content()
    }
}

@Composable internal fun HistoryRows(rows: List<ChatLine>, height: Float, scroll: androidx.compose.foundation.lazy.LazyListState,
    reader: ChatReader? = null, page: ChatPage? = null) {
    // Index zero is the bottom. While reading older rows, Compose anchors by event ID.
    val newest = rows.lastOrNull()?.id
    val previous = remember(scroll) { arrayOf(newest) }
    val arrivals = page?.arrivals ?: rows.size.toLong()
    var read by remember(scroll) { mutableLongStateOf(arrivals) }
    val previousJump = remember(scroll) { intArrayOf(0) }
    val bottom by remember(scroll) { derivedStateOf { scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset == 0 } }
    val moving = scroll.isScrollInProgress
    val atLive = bottom && page?.after == null
    SideEffect {
        val jumped = page != null && previousJump[0] != page.jump
        reader?.follow(jumped || atLive && !moving)
        if (jumped || atLive && !moving) {
            if (jumped || previous[0] != newest) scroll.requestScrollToItem(0)
            read = arrivals
        }
        previousJump[0] = page?.jump ?: 0
        previous[0] = newest
    }
    if (page != null && reader != null) {
        LaunchedEffect(scroll, page.before, page.after, rows.size, newest) {
            snapshotFlow {
                val layout = scroll.layoutInfo
                val visible = layout.visibleItemsInfo
                val first = visible.firstOrNull()
                val last = visible.lastOrNull()
                // Wait for LazyColumn to anchor the new list before requesting another page.
                when {
                    first == null || last == null || layout.totalItemsCount != rows.size ||
                        rows.getOrNull(rows.lastIndex - first.index)?.id != first.key -> 0
                    page.after != null && first.index < 16 -> 1
                    page.before != null && last.index >= rows.size - 16 -> -1
                    else -> 0
                }
            }.collect { direction ->
                if (direction < 0) reader.older(page)
                if (direction > 0) reader.newer(page)
            }
        }
    }
    val pending = (arrivals - read).coerceAtLeast(0)
    Box(Modifier.fillMaxWidth().height(height.dp)) {
        LazyColumn(Modifier.fillMaxSize(), state = scroll, reverseLayout = true,
            contentPadding = PaddingValues(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.Bottom)) {
            items(rows.asReversed(), key = { it.id }) { Bubble(it, .08f, Modifier.fillMaxWidth(), history = true) }
        }
        if (!atLive) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp)
                .clear(16.dp, .89f, Color(0xFF8FC4FF)).gleam(16.dp)
                .clickable(onClickLabel = "Jump to latest") {
                    if (page?.after != null) reader?.latest() else scroll.requestScrollToItem(0)
                }
                .padding(horizontal = 14.dp, vertical = 8.dp)) {
                Clearly(if (pending > 0) "↓ ${Fmt.n(pending)} new" else "↓ Latest",
                    style = BOLD.copy(fontSize = 12.sp), edge = 1.4.dp)
            }
        }
    }
}

private const val GLIDE = 420
private val SOFT = CubicBezierEasing(0.22f, 0.9f, 0.3f, 1f)

/**
 * The two newest entries share a compact panel. Tap a visible entry to open Full Chat.
 * [card]: the comment a moderator highlighted. It stands first, and the others make room for it. Without comments on the
 * screen ([v] is null) it stands there alone. [still]: for pictures, without coming in from the side.
 */
@Composable fun ChatLines(v: ChatView?, c: ChatConfig, wide: Boolean, modifier: Modifier = Modifier, card: CommentCard? = null, still: Boolean = false, scale: Float = ChatGeometry.scale(c, wide), onOpen: (() -> Unit)? = null, onInteractive: ((Boolean) -> Unit)? = null, reservedPx: Int = 0) = Sized(scale) {
    val last = remember { mutableStateOf(card.takeIf { still }) }; val here = remember { Animatable(if (still) 1f else 0f) }; val row = with(LocalDensity.current) { ChatGeometry.ROW.dp.toPx() }; val gap = with(LocalDensity.current) { 5.dp.toPx() }; var high by remember { mutableIntStateOf(0) }
    if (!still) LaunchedEffect(card?.id) { if (card == null) { here.animateTo(0f, tween(220)); last.value = null } else { if (last.value != null) here.snapTo(0f); last.value = card; here.animateTo(1f, tween(420, easing = SOFT)) } }
    val room = if (reservedPx > 0) reservedPx + gap else if (last.value == null || card == null) 0f else high + gap
    val recent = v?.lines.orEmpty().takeLast(2)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(recent, still) {
        if (!still) {
            now = System.currentTimeMillis()
            for (at in recent.map { it.expires }.filter { it != Long.MAX_VALUE }.sorted()) {
                kotlinx.coroutines.delay((at - System.currentTimeMillis()).coerceAtLeast(0))
                now = System.currentTimeMillis()
            }
        }
    }
    val lines = recent.filter { still || it.expires > now }
    val app = LocalApp.current
    LaunchedEffect(lines, v?.folded) {
        if (!still && v?.folded == false) app.chatRendered(lines.map { it.id })
    }
    val clickable = v?.folded == false && lines.isNotEmpty() && last.value == null && reservedPx == 0
    SideEffect { onInteractive?.invoke(clickable) }
    Column(modifier.widthIn(max = ChatGeometry.WIDTH.dp).defaultMinSize(1.dp, 1.dp)) {
        if (reservedPx > 0 && room < row) Spacer(Modifier.height(with(LocalDensity.current) { room.toDp() }))
        last.value?.let { Lifted(it, c.smoke / 100f, Modifier.onSizeChanged { s -> high = s.height }.graphicsLayer {
            alpha = here.value; translationX = -26.dp.toPx() * (1 - here.value)
        }) }
        if (v?.folded == false) {
            val shown = when { room == 0f -> lines; room < row -> lines.takeLast(1); else -> emptyList() }
            SlidingRows(shown, still) { line ->
                val fade = remember { Animatable(if (still) 1f else 0f) }
                LaunchedEffect(line.expires, still) {
                    if (!still) {
                        fade.animateTo(1f, tween(180))
                        if (line.expires != Long.MAX_VALUE) {
                            kotlinx.coroutines.delay((line.expires - System.currentTimeMillis() - 250).coerceAtLeast(0))
                            fade.animateTo(0f, tween(240))
                        }
                    }
                }
                Bubble(line, c.smoke / 100f, Modifier.then(if (clickable && onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).graphicsLayer {
                    alpha = fade.value; translationY = (1 - fade.value) * 5.dp.toPx()
                })
            }
        }
    }
}

// Keep one copy of the surviving card. Measure both heights so wrapped comments
// travel exactly the right distance and the window never displays a third row.
@Composable private fun SlidingRows(rows: List<ChatLine>, still: Boolean, content: @Composable (ChatLine) -> Unit) {
    val previous = remember { arrayOf(emptyList<ChatLine>()) }
    val ids = rows.map { it.id }
    val leaving = remember(ids, still) {
        val old = previous[0]
        old.firstOrNull()?.takeIf { !still && old.size == 2 && old.last().id == rows.firstOrNull()?.id && it.id !in ids }
    }
    SideEffect { previous[0] = rows }
    val progress = remember(ids, still) { Animatable(if (leaving == null) 1f else 0f) }
    LaunchedEffect(progress) {
        if (leaving != null) progress.animateTo(1f, tween(220, easing = SOFT))
    }
    val top = leaving?.takeIf { progress.value < 1f }
    Layout(content = {
        for (line in listOfNotNull(top) + rows) key(line.id) { content(line) }
    }, modifier = Modifier.clipToBounds()) { children, limits ->
        val cards = children.map { it.measure(limits.copy(minHeight = 0, minWidth = 0)) }
        val gap = 4.dp.roundToPx()
        val distance = if (top == null) 0 else cards.first().height + gap
        val start = if (top == null) 0 else 1
        val height = cards.drop(start).sumOf { it.height } + gap * (rows.size - 1).coerceAtLeast(0)
        val oldHeight = if (top != null && cards.size > 1) distance + cards[1].height else height
        val fraction = if (top != null) progress.value else 1f
        layout((cards.maxOfOrNull { it.width } ?: 0).coerceIn(limits.minWidth, limits.maxWidth),
            (oldHeight + (height - oldHeight) * fraction).roundToInt().coerceIn(limits.minHeight, limits.maxHeight)) {
            var y = -(distance * fraction).roundToInt()
            cards.forEach { card -> card.placeRelative(0, y); y += card.height + gap }
        }
    }
}

@Composable private fun Lifted(c: CommentCard, smoke: Float, modifier: Modifier) = Column(modifier.widthIn(max = (ChatGeometry.WIDTH - 2).dp).padding(start = ChatGeometry.EDGE.dp).clear(15.dp, (smoke + 0.24f).coerceAtMost(0.9f), Color(0xFF8FC4FF), 1.8.dp).gleam(15.dp).padding(start = 6.dp, end = 13.dp, top = 5.dp, bottom = 6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Avatar(c.name, c.avatar, 22); Clearly(c.name, Modifier.weight(1f, false), Color(0xFFA9D3FF), BOLD.copy(fontWeight = FontWeight.ExtraBold), edge = 1.8.dp); if (c.simulated) Clearly("Test", color = Ink.violet, style = BOLD.copy(fontSize = 10.sp), edge = 1.6.dp) }
    if (c.text.isNotEmpty() || c.stickers.isEmpty()) Clearly(c.text.ifEmpty { "Sticker" }, Modifier.padding(start = 4.dp, top = 2.dp), style = BOLD.copy(fontSize = 13.5.sp, lineHeight = 18.sp), lines = 6, edge = 1.8.dp)
    if (c.stickers.isNotEmpty()) Stickers(c.stickers, if (c.stickers.size == 1) 64 else 40, 6, Modifier.padding(start = 4.dp, top = 3.dp)) }

@Composable private fun Bubble(l: ChatLine, smoke: Float, modifier: Modifier, history: Boolean = false) {
    val candidates = remember(l.badges, l.moderator, l.vip, l.special) { l.roles }
    val measurer = if (candidates.isEmpty()) null else rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = LocalTextStyle.current.merge(BOLD).copy(fontSize = 9.sp, lineHeight = 11.sp,
        fontWeight = FontWeight.ExtraBold, letterSpacing = 0.15.sp)
    val ink = candidates.firstOrNull()?.tint ?: Ink.soft
    val labels = remember(candidates, l.badges.fanLevel) { candidates.associateWith { role ->
        when (role) {
            ChatRole.GUEST -> "SPECIAL GUEST"
            ChatRole.SUPER -> "SUPER FAN"
            ChatRole.FAN -> "KAI ${l.badges.fanLevel}"
            else -> role.name
        }
    } }
    val widths = remember(labels, measurer, labelStyle, density) {
        labels.mapValues { (_, label) ->
            measurer!!.measure(label, style = labelStyle, softWrap = false).size.width + with(density) { 10.dp.roundToPx() }
        }
    }
    // Reserve avatar, padding, gaps and stickers before fitting the second pill.
    val roles = if (candidates.size < 2) candidates else {
        val available = with(density) { (ChatGeometry.WIDTH - ChatGeometry.EDGE - 41 - l.stickers.size * 25).dp.toPx() }
        val nameWidth = measurer!!.measure(l.name, style = LocalTextStyle.current.merge(BOLD).copy(fontWeight = FontWeight.ExtraBold), softWrap = false).size.width
        var used = nameWidth.toFloat()
        candidates.filterIndexed { index, role ->
            val need = widths.getValue(role) + with(density) { 4.sp.toPx() }
            (index == 0 || used + need <= available).also { if (it) used += need }
        }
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
        append("\n")
        if (gift != null) {
            append("Sent ")
            appendInlineContent("gift", "gift")
            append(" " + gift.name.take(30).dropLastWhile { it.isHighSurrogate() })
            withStyle(SpanStyle(color = gold, fontWeight = FontWeight.ExtraBold)) { append(" ×" + Fmt.n(gift.count)) }
        } else if (l.text.isNotEmpty() || l.stickers.isEmpty()) { append(l.text.ifEmpty { "Sticker" }) }
    }
    Row(modifier.widthIn(max = ChatGeometry.WIDTH.dp).padding(start = ChatGeometry.EDGE.dp, end = 2.dp)
        .then(if (history) Modifier else Modifier.clear(12.dp, (.22f + smoke).coerceAtMost(.82f), Color.White, 1.dp)
            .gleam(12.dp)).padding(start = if (history) 3.dp else 7.dp, end = 9.dp, top = 4.dp, bottom = 4.dp),
        Arrangement.spacedBy(5.dp), Alignment.Top) {
        Avatar(l.name, l.avatar, 17)
        Text(message, Modifier.weight(1f, false), color = Color.White, maxLines = if (history) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
            inlineContent = inline, style = BOLD.copy(shadow = Shadow(Color.Black, Offset(0f, 1.2f), 3.5f)))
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
    val opts = LocalApp.current.settings.collectAsState().value.overlays
    val locked = opts.chatLocked
    val detached = opts.detached(wide)
    if (detached) {
        val style = opts.card(c)
        val point = style.at(wide)
        val config = c.copy(size = style.size)
        val ratio = minOf(ChatGeometry.scale(config, wide), w / ChatGeometry.WIDTH)
        var measured by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        ChatLines(null, config, wide, Modifier.offset {
            IntOffset(((w * d - measured.width).coerceAtLeast(0f) * point.x).roundToInt(),
                ((h * d - measured.height).coerceAtLeast(0f) * point.y).roundToInt())
        }.onSizeChanged { measured = it }.graphicsLayer { alpha = style.opacity / 80f }, card, scale = ratio)
    }
    var full by remember(v != null) { mutableStateOf(false) }
    val panel = if (full) ChatGeometry.depth(h, at.second, scale) else 0f
    Box(Modifier.offset { IntOffset((at.first * d).roundToInt(), (at.second * d).roundToInt()) }) { if (!full) ChatLines(v, c, wide, Modifier.offset(y = ((ChatGeometry.EDGE + ChatGeometry.BAR + 6) * scale).dp), card.takeUnless { detached }); if (v != null) ChatBar(v, c, wide, { if (full) full = false else tap() }, { x, y -> if (!locked) at = Pair(at.first + x / d, at.second + y / d) }, { moved(ChatGeometry.placeAt(at.first, at.second, w, h, scale)) }, Modifier.offset(y = (minOf(0f, panel) * scale).dp), panel, { full = !full }) } }
