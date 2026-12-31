package app.liverelay.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.liverelay.core.alerts.*
import app.liverelay.core.highlight.CommentCard
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/**
 * Sizes and places of the pop-ups, in density-independent pixels. The same numbers are used for the window above the
 * TikTok app, for the one on Windows, and inside the app.
 */
object PopupGeometry {
    const val MARGIN = 8f; const val GAP = 6f
    fun width(screen: Float, wide: Boolean, size: PopupSize) = ((if (wide) (screen / 3).coerceIn(230f, 300f) else 330f) * size.scale).coerceAtMost(screen - 2 * MARGIN)
    fun comment(screen: Float, wide: Boolean, size: PopupSize) = ((if (wide) 400f else 350f) * size.scale).coerceAtMost(if (wide) screen * 0.6f else screen - 2 * MARGIN)
    /** How far the comment is moved down from the middle. */
    fun commentShift(place: Float, areaHeight: Float) = (place.coerceIn(0f, 1f) - 0.5f) * (areaHeight - COMMENT - 2 * MARGIN).coerceAtLeast(0f)
    /** About as high as a comment of two lines. */
    private const val COMMENT = 120f
    fun card(wide: Boolean, size: PopupSize) = (if (wide) 44f else 62f) * size.scale
    /** The bars for people who join are slimmer than the others. */
    fun guest(wide: Boolean) = if (wide) 40f else 52f
    /** Under a fight sideways: there the title stands on the lower edge, so that it needs less room above. */
    const val TITLE_BELOW = 15f
    /** Without the size the streamer chose. Sideways nothing is higher than one line of a gift, except the knights who stand on theirs for a moment. */
    fun height(k: AlertKind, wide: Boolean) = if (k == AlertKind.TOP) (if (wide) 94f + 44f + TITLE_BELOW else 160f + 62f) else if (k.isArrival || k == AlertKind.GOAL) guest(wide) else if (wide) 44f else when (k) { AlertKind.TAPPER -> 108f; AlertKind.COMBO -> 68f; else -> 62f }
    /** The highest three that can stand below each other, and what flies from the last of them. */
    const val TALLEST = 108f + 68f + 62f + 2 * GAP + 130f
    /** How large the picture of a gift comes up. With its glow it stays within what confetti needs. */
    fun gift(tier: Int, wide: Boolean) = if (wide) 48f + 9 * tier else 74f + 19 * tier
    /** How far the confetti flies from it. A window with a guest is so much taller, also when nothing else is up. */
    fun confetti(wide: Boolean) = if (wide) 74f else 140f
    /** In the lower half the pop-ups grow upwards, so that they never leave the screen. */
    fun fromBottom(p: PopupPlace) = p.y > 0.5f
    /** Distance of the first pop-up from the left, and from the top or, with [fromBottom], from the bottom. */
    fun offset(p: PopupPlace, areaWidth: Float, areaHeight: Float, width: Float, card: Float): Pair<Float, Float> = Pair(
        MARGIN + p.x.coerceIn(0f, 1f) * (areaWidth - width - 2 * MARGIN).coerceAtLeast(0f), MARGIN + (if (fromBottom(p)) 1 - p.y.coerceIn(0f, 1f) else p.y.coerceIn(0f, 1f)) * (areaHeight - card - 2 * MARGIN).coerceAtLeast(0f))
    /** The other way round, for a pop-up that was dragged. Close to the middle or an edge it snaps there. */
    fun placeAt(x: Float, y: Float, areaWidth: Float, areaHeight: Float, width: Float, card: Float): PopupPlace { fun f(v: Float, room: Float) = if (room <= 0) 0.5f else ((v - MARGIN) / room).coerceIn(0f, 1f).let { s -> listOf(0f, 0.5f, 1f).firstOrNull { abs(it - s) < 0.03f } ?: s }
        return PopupPlace(f(x, areaWidth - width - 2 * MARGIN), f(y, areaHeight - card - 2 * MARGIN)) }
}

/** For windows that only draw: everything a real screen could ask for is refused. */
abstract class DrawOnlyHost(override val isPhone: Boolean) : UiHost {
    override suspend fun openFile(title: String): Pair<String, ByteArray>? = null
    override suspend fun saveFile(name: String, bytes: ByteArray): String? = null
    override suspend fun pickSound(): Pair<String, File>? = null
    override suspend fun scanCode(): String? = null
    override fun copy(text: String) {}
    override fun qr(text: String): Array<BooleanArray> = emptyArray()
    override val popups = object : PopupHost { override val allowed = true; override fun askPermission() {}; override val turns = false; override val maxOpacity = 100 }
    abstract override fun decodeImage(bytes: ByteArray): ImageBitmap?
}

/** All pop-ups that are up. [wide]: a phone held sideways, where every pop-up is one line. */
@Composable fun PopupStack(cards: List<AlertCard>, size: PopupSize, wide: Boolean, fromBottom: Boolean, modifier: Modifier = Modifier, /** The window ends where the pop-ups end, so it has to leave room for the confetti. */ room: Boolean = false, still: Float? = null) = Scaled(size) {
    val fly = PopupGeometry.guest(wide) + PopupGeometry.confetti(wide)
    // Where the lowest paper of all may come to, counted from the edge at which the first pop-up stands.
    var down = 0f; var need = 0f; cards.forEach { c -> if (papers(c, wide) > 0 || c.scene != null) need = maxOf(need, down + fly); down += PopupGeometry.height(c.kind, wide) + PopupGeometry.GAP }
    Box(if (room && need > 0) modifier.heightIn(min = need.dp) else modifier, contentAlignment = if (fromBottom) Alignment.BottomStart else Alignment.TopStart) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PopupGeometry.GAP.dp)) { (if (fromBottom) cards.asReversed() else cards).forEach { c -> key(c.id) { val n = papers(c, wide); val play = giftPlay(c, still)
            Box(Modifier.zIndex(if (play != null) 50f else n.toFloat())) {
                when { c.kind.isArrival -> GuestBar(c, wide, fromBottom); c.kind == AlertKind.TOP -> ThroneShow(c, wide, still); c.kind == AlertKind.TAPPER -> RankingCard(c, wide, fromBottom); c.kind == AlertKind.GOAL -> key(c.likes >= c.goal) { GoalBar(c, wide, fromBottom) }; c.kind == AlertKind.COMBO -> ComboCard(c, wide, still); else -> PopupCard(c, wide, play) }
                if (play != null) GiftShow(play, c.kind, wide, fromBottom, Modifier.align(if (fromBottom) Alignment.BottomStart else Alignment.TopStart).over(fly, fromBottom))
                // Once for everybody who comes; for a long combo again with every ten gifts.
                if (n > 0) key(if (c.kind == AlertKind.COMBO) c.count / 10 else c.goal) { Confetti(wide, fromBottom, Modifier.align(if (fromBottom) Alignment.BottomStart else Alignment.TopStart).over(fly, fromBottom), still, n) } } } } } } }
/** As wide as the pop-ups and [height] high, without making the stack any larger. */
private fun Modifier.over(height: Float, fromBottom: Boolean) = fillMaxWidth().layout { m, c -> val h = height.dp.roundToPx(); val p = m.measure(c.copy(minHeight = h, maxHeight = h)); layout(p.width, 0) { p.place(0, if (fromBottom) -h else 0) } }

/** Large system text makes the pop-up a little bigger, not so big that it hides the LIVE. */
@Composable internal fun Scaled(size: PopupSize, content: @Composable () -> Unit) { val d = LocalDensity.current; CompositionLocalProvider(LocalDensity provides Density(d.density * size.scale, d.fontScale.coerceIn(0.85f, 1.15f)), content = content) }

@Composable private fun Frame(big: Boolean, wide: Boolean, tone: Color? = null, content: @Composable RowScope.() -> Unit) { val shape = RoundedCornerShape(if (wide) 14.dp else 18.dp)
    Row(Modifier.fillMaxWidth().height(if (wide) 44.dp else 62.dp).clip(shape).background(if (tone != null) lerp(C.raised, tone, if (C.dark) 0.16f else 0.07f) else if (big) (if (C.dark) C.warnBg else Color(0xFFFFFBF0)) else C.raised).border(if (big || tone != null) 2.dp else 1.5.dp, if (tone != null) lerp(tone, Color.White, 0.25f) else if (big) C.gold else C.peer, shape).padding(horizontal = if (wide) 8.dp else 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 10.dp), content = content) }

@Composable private fun PopupCard(c: AlertCard, wide: Boolean, play: GiftPlay? = null) {
    val seen = remember { Animatable(0f) }; LaunchedEffect(Unit) { seen.animateTo(1f, tween(160)) }
    val top = c.gifts.firstOrNull(); val big = c.kind == AlertKind.BIG_GIFT && play == null; val large = c.kind == AlertKind.BIG_GIFT
    // One gift: its number stands large at the end. Several: all of them are named in the text.
    val number = top?.takeIf { c.gifts.size == 1 }?.let { "× ${Fmt.n(it.count)}" }
    val about = when { c.gifts.size > 1 -> c.gifts.take(3).joinToString(" + ") { "${Fmt.n(it.count)} × ${it.name}" } + if (c.gifts.size > 3) " …" else ""
        top != null -> if (large && !wide && top.value != null) "${top.name} · ${Fmt.n(top.value)} coins" else top.name
        c.kind == AlertKind.SUBSCRIBE -> "subscribed"; c.kind == AlertKind.SUPER_FAN -> if (wide) "Super Fan" else "is now a Super Fan"; c.kind == AlertKind.PLAYER -> if (wide) "new player" else "is on the player list"; else -> "followed" }
    // A gift with an animation colours its pop-up, and its picture and the words come when it has landed.
    val tone = play?.tone; val words = if (play == null) Modifier else Modifier.graphicsLayer { alpha = play.words }
    Box(Modifier.graphicsLayer { alpha = seen.value; val s = 0.94f + 0.06f * seen.value; scaleX = s; scaleY = s }) { Frame(big, wide, tone) {
        if (top != null) Tiled(if (wide) 32 else 44, if (tone != null) tone.copy(alpha = 0.16f) else if (big) C.warnBg else C.surface2) { GiftPicture(top.icon, if (wide) 26 else 36, if (play == null) Modifier else Modifier.graphicsLayer { alpha = if (play.landed < 1f) 0f else 1f }) } else if (c.kind == AlertKind.PLAYER) Tile(Icons.SportsEsports, if (wide) 30 else 42) else Avatar(c.name, c.avatar, if (wide) 30 else 42)
        val name: @Composable (Modifier) -> Unit = { m -> Row(m, verticalAlignment = Alignment.CenterVertically) { Text(c.name, Modifier.weight(1f, false), color = C.text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            if (c.others > 0) Text(" +${Fmt.n(c.others)} more", color = C.link, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge) } }
        val ink = if (c.kind == AlertKind.SUPER_FAN) C.warn else C.muted
        // In one line the text about the gift is measured first and the name gets all that is left, so nothing is cut while there is room.
        if (wide) Row(words.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { name(Modifier.weight(1f, false)); Text(about, Modifier.widthIn(max = 104.dp), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
        else Column(words.weight(1f)) { name(Modifier); Text(about, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
        if (c.simulated) Text("Test", color = C.info, style = MaterialTheme.typography.labelSmall)
        if (number != null) { val jump = remember { Animatable(1f) }; LaunchedEffect(number) { if (seen.value == 1f) { jump.snapTo(1.18f); jump.animateTo(1f, tween(140)) } }
            Text(number, words.graphicsLayer { scaleX = jump.value; scaleY = jump.value }, color = if (tone != null) readable(tone, C.raised) else if (big) C.warn else C.link, maxLines = 1, softWrap = false, style = if (wide) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge) }
    } }
}

/** The comment a moderator highlighted. Unlike the other pop-ups it can be touched: pushed to either side, or closed with its cross. */
@Composable fun CommentPopup(c: CommentCard, size: PopupSize, wide: Boolean, close: () -> Unit, modifier: Modifier = Modifier) = Scaled(size) { key(c.id) {
    val seen = remember { Animatable(0f) }; LaunchedEffect(Unit) { seen.animateTo(1f, tween(180)) }
    // The finger moves it directly, not through a coroutine: a quick flick is over before one would have run, and would count as no movement at all.
    val scope = rememberCoroutineScope(); var x by remember { mutableFloatStateOf(0f) }; var width by remember { mutableFloatStateOf(1f) }; var moving by remember { mutableStateOf<Job?>(null) }; val density = LocalDensity.current; val fast = with(density) { 400.dp.toPx() }; val short = with(density) { 24.dp.toPx() }; val shape = RoundedCornerShape(22.dp)
    val drag = rememberDraggableState { d -> x += d }
    Column(modifier.onSizeChanged { width = it.width.coerceAtLeast(1).toFloat() }
        .draggable(drag, Orientation.Horizontal, onDragStarted = { moving?.cancel() }, onDragStopped = { v -> val away = abs(x) > width * 0.25f && v * x > -fast * abs(x) || abs(x) > short && abs(v) > fast && v * x > 0; val to = if (!away) 0f else if (x < 0) -width else width
            moving?.cancel(); moving = scope.launch { animate(x, to, animationSpec = tween(150)) { now, _ -> x = now }; if (away) close() } })
        .graphicsLayer { translationX = x; alpha = seen.value * (1f - abs(x) / width).coerceIn(0f, 1f); val s = 0.94f + 0.06f * seen.value; scaleX = s; scaleY = s }
        .clip(shape).background(C.raised).border(2.dp, C.accent, shape).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Avatar(c.name, c.avatar, 36)
            Text(c.name, Modifier.weight(1f), color = C.muted, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            if (c.simulated) Text("Test", color = C.info, style = MaterialTheme.typography.labelSmall)
            IconButton(close, Modifier.size(44.dp)) { Icon(Icons.Close, "Close", Modifier.size(20.dp), tint = C.muted) } }
        // TikTok allows 150 characters. A long comment gets smaller letters rather than an end nobody can read.
        if (c.stickers.isNotEmpty()) Stickers(c.stickers, if (c.stickers.size == 1) 96 else if (c.stickers.size <= 4) 64 else 48, 10, Modifier.padding(top = 4.dp, end = 8.dp))
        if (c.text.isNotEmpty() || c.stickers.isEmpty()) Text(c.text.ifEmpty { "Sticker" }, Modifier.padding(top = 2.dp, end = 8.dp), color = C.text, fontWeight = FontWeight.SemiBold, maxLines = if (wide) 4 else 6, overflow = TextOverflow.Ellipsis, style = if (c.text.length <= 80) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
    }
} }

/** What is dragged to choose the place. As large as a real pop-up, so that it shows exactly what will be covered. */
@OptIn(ExperimentalMaterial3Api::class) @Composable fun PlacingCard(size: PopupSize, wide: Boolean, done: () -> Unit, modifier: Modifier = Modifier) = Scaled(size) { Box(modifier) { Frame(false, wide) {
    Tile(Icons.OpenWith, if (wide) 30 else 42)
    if (wide) Text("Drag me", Modifier.weight(1f), color = C.text, maxLines = 1, style = MaterialTheme.typography.bodyMedium) else Column(Modifier.weight(1f)) { Text("Pop-ups appear here", color = C.text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge); Text("Drag to move", color = C.muted, maxLines = 1, style = MaterialTheme.typography.bodyMedium) }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) { Button(done, Modifier.height(if (wide) 34.dp else 44.dp), shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Done") } }
} } }

/**
 * The pop-ups inside LiveRelay itself: while it is in front, and always when the system does not allow them above other apps.
 * Android makes a window above other apps see-through whatever it asks for, and here the words of the page would show through.
 */
@Composable fun InAppPopups() {
    val app = LocalApp.current; val cards by app.popups.collectAsState(); val comment by app.comments.card.collectAsState(); val donation by app.donation.collectAsState(); val s by app.settings.collectAsState(); val now by rememberTick(cards.isNotEmpty() || comment != null || donation != null); val host = LocalHost.current
    val front by app.inFront.collectAsState()
    if (cards.isEmpty() && comment == null && donation == null || !front && remember(now) { host.popups.allowed }) return
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) { val wide = maxWidth > maxHeight; val p = s.alerts.popup; val at = p.place(wide)
        PopupStack(cards, p.size, wide, PopupGeometry.fromBottom(at), Modifier.align(BiasAlignment(at.x * 2 - 1, at.y * 2 - 1)).padding(PopupGeometry.MARGIN.dp).width((PopupGeometry.width(maxWidth.value, wide, p.size) / p.size.scale).dp))
        val covered = if (comment != null) s.alerts.comment.place(wide) else null; SideEffect { app.popupsBesideDonation = DonationGeometry.beside(s.alerts, covered, wide, maxWidth.value, maxHeight.value) }
        donation?.let { d -> DonationOverlay(d, s.alerts.donations, s.alerts.donation.volume, p.size, wide, covered != null, app::videoEnded, Modifier.align(Alignment.TopCenter).padding(top = DonationGeometry.top(s.alerts.donations, covered, wide, maxHeight.value, p.size).dp).width((DonationGeometry.width(maxWidth.value, wide, p.size) / p.size.scale).dp)) }
        comment?.let { c -> CommentPopup(c, p.size, wide, { app.comments.close(c.id) }, Modifier.align(BiasAlignment(0f, s.alerts.comment.place(wide) * 2 - 1)).padding(PopupGeometry.MARGIN.dp).width((PopupGeometry.comment(maxWidth.value, wide, p.size) / p.size.scale).dp)) } }
}
