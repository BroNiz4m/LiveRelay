package app.liverelay.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Sizes of the comments above the game, in density-independent pixels. They hang from the bar, whose place the streamer chooses. */
object ChatGeometry {
    const val BAR = 25f; const val ROW = 30f; const val WIDTH = 266f; /** Room around it for the shadow and for a finger. */ const val EDGE = 6f
    /** Of the bar and the comments below it. */ const val HEIGHT = BAR + 6 + ROW * ScreenChat.LINES
    fun scale(c: ChatConfig, wide: Boolean) = c.size.scale * if (wide) 1f else 1.12f
    /** From the left and the top. The comments stay on the screen wherever the bar is put. */
    fun offset(p: PopupPlace, areaWidth: Float, areaHeight: Float, scale: Float): Pair<Float, Float> = Pair(p.x.coerceIn(0f, 1f) * (areaWidth - WIDTH * scale).coerceAtLeast(0f), p.y.coerceIn(0f, 1f) * (areaHeight - HEIGHT * scale).coerceAtLeast(0f))
    fun placeAt(x: Float, y: Float, areaWidth: Float, areaHeight: Float, scale: Float): PopupPlace { fun f(v: Float, room: Float) = if (room <= 0f) 0f else (v / room).coerceIn(0f, 1f)
        return PopupPlace(f(x, areaWidth - WIDTH * scale), f(y, areaHeight - HEIGHT * scale)) }
}

private val NAMES = listOf(Color(0xFFFFD45E), Color(0xFF8DDCFF), Color(0xFFFFA3C4), Color(0xFFD3C0FF), Color(0xFF8DF5C0))
private fun short(n: Long) = if (n < 100_000) Fmt.n(n) else if (n < 1_000_000) "${n / 1_000}K" else "%.1fM".format(n / 1_000_000.0)
private val BOLD = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
@Composable private fun Sized(scale: Float, content: @Composable () -> Unit) { val d = LocalDensity.current; CompositionLocalProvider(LocalDensity provides Density(d.density * scale, d.fontScale.coerceIn(0.9f, 1.15f)), content = content) }

/** The bar on top: likes, viewers, and how many comments came while it was folded. A tap folds and unfolds, a finger that moves carries everything along. */
@Composable fun ChatBar(v: ChatView, c: ChatConfig, wide: Boolean, tap: (() -> Unit)? = null, drag: ((Float, Float) -> Unit)? = null, dropped: () -> Unit = {}, modifier: Modifier = Modifier) = Sized(ChatGeometry.scale(c, wide)) {
    val turn by animateFloatAsState(if (v.folded) -90f else 0f, tween(280)); val small = BOLD.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"); val say = if (v.folded) "Show the comments" else "Fold the comments"
    val press by rememberUpdatedState(tap); val pull by rememberUpdatedState(drag); val drop by rememberUpdatedState(dropped)
    Box(modifier.then(if (tap == null) Modifier else Modifier.semantics { contentDescription = say; onClick(say) { press?.invoke(); true } }.pointerInput(Unit) { detectTapGestures { press?.invoke() } }.pointerInput(Unit) { detectDragGestures(onDragEnd = { drop() }, onDragCancel = { drop() }) { ch, by -> ch.consume(); pull?.invoke(by.x, by.y) } }).padding(ChatGeometry.EDGE.dp)) {
        Row(Modifier.height(ChatGeometry.BAR.dp).clear(13.dp, c.smoke / 100f).padding(start = 10.dp, end = 7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { Canvas(Modifier.size(7.dp)) { drawCircle(Color(0x55FF3355), size.width * 0.95f); drawCircle(Color(0xFFFF3355)) }; Clearly("LIVE", style = small.copy(letterSpacing = 0.4.sp), edge = 1.6.dp) }
            @Composable fun part(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, n: Long) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { Icon(icon, null, Modifier.size(12.dp), tint = tint); Clearly(short(n), style = small, edge = 1.6.dp) }
            v.likes?.let { part(Icons.HeartFull, Color(0xFFFF4D6D), it) }; v.viewers?.let { part(Icons.PersonFull, Color.White, it) }
            if (v.folded && v.fresh > 0) Box(Modifier.height(17.dp).background(Color.White.copy(alpha = 0.94f), CircleShape).padding(horizontal = 7.dp), Alignment.Center) { Text(if (v.fresh > 99) "99+" else "+${v.fresh}", color = Color(0xFF1B1B1B), style = small.copy(fontSize = 10.5.sp), maxLines = 1) }
            Icon(Icons.ExpandMore, null, Modifier.size(13.dp).graphicsLayer { rotationZ = turn }, tint = Color.White) } } }

/** One comment and where it stands: 0 is the place right below the bar. */
private class Said(val line: ChatLine, y: Float, seen: Float) { val y = Animatable(y); val seen = Animatable(seen) }
private const val GLIDE = 420
private suspend fun follow(rows: MutableList<Said>, lines: List<ChatLine>) = coroutineScope<Unit> { val first = rows.isEmpty(); val ids = lines.mapTo(HashSet()) { it.id }
    for (r in rows.toList()) if (r.line.id !in ids) launch { launch { r.y.animateTo(-1f, tween(GLIDE, easing = SOFT)) }; r.seen.animateTo(0f, tween(260)); rows.remove(r) }
    lines.forEachIndexed { i, l -> val here = rows.find { it.line.id == l.id }; if (here != null) launch { launch { here.seen.animateTo(1f, tween(200)) }; here.y.animateTo(i.toFloat(), tween(GLIDE, easing = SOFT)) }
        else { val r = Said(l, i + if (first) 0f else 0.9f, if (first) 1f else 0f); rows.add(r); if (!first) launch { launch { r.seen.animateTo(1f, tween(240)) }; r.y.animateTo(i.toFloat(), tween(GLIDE, easing = SOFT)) } } } }
private val SOFT = CubicBezierEasing(0.22f, 0.9f, 0.3f, 1f)

/** The newest comments, each in its own glass as long as its words. Nothing here can be touched: the game has the finger. */
@Composable fun ChatLines(v: ChatView, c: ChatConfig, wide: Boolean, modifier: Modifier = Modifier) = Sized(ChatGeometry.scale(c, wide)) {
    val rows = remember { mutableStateListOf<Said>() }; LaunchedEffect(v.lines) { follow(rows, v.lines) }; val open = remember { Animatable(if (v.folded) 0f else 1f) }; LaunchedEffect(v.folded) { open.animateTo(if (v.folded) 0f else 1f, tween(300, easing = SOFT)) }
    Box(modifier.width(ChatGeometry.WIDTH.dp).height((ChatGeometry.ROW * ScreenChat.LINES).dp)) { rows.forEach { r -> key(r.line.id) {
        Bubble(r.line, c.smoke / 100f, Modifier.layout { m, k -> val b = m.measure(k.copy(minWidth = 0, minHeight = 0)); layout(b.width, b.height) { b.placeWithLayer(IntOffset(0, 0)) { val o = open.value; val at = r.y.value
            translationY = at * ChatGeometry.ROW.dp.toPx() * o - (1 - o) * 20.dp.toPx(); alpha = r.seen.value * o * (1 + at.coerceIn(-1f, 0f)); val z = 0.86f + 0.14f * o; scaleX = z; scaleY = z; transformOrigin = TransformOrigin(0f, 0f) } } }) } } } }

@Composable private fun Bubble(l: ChatLine, smoke: Float, modifier: Modifier) { val ink = NAMES[(l.name.hashCode() and 0x7FFFFFFF) % NAMES.size]
    Row(modifier.widthIn(max = ChatGeometry.WIDTH.dp).padding(start = ChatGeometry.EDGE.dp, end = 2.dp).height(25.dp).clear(13.dp, smoke).gleam(13.dp).padding(start = 3.dp, end = 11.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Avatar(l.name, l.avatar, 19); Row(Modifier.widthIn(max = 116.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Clearly(l.name, Modifier.weight(1f, false), ink, BOLD.copy(fontWeight = FontWeight.ExtraBold), edge = 1.8.dp); if (l.moderator) Image(Icons.Guard, "Moderator", Modifier.size(13.dp)) }
        if (l.text.isNotEmpty() || l.stickers.isEmpty()) Clearly(l.text.ifEmpty { "Sticker" }, Modifier.weight(1f, false), style = BOLD, edge = 1.8.dp)
        l.stickers.forEach { u -> picture(u)?.let { Image(it, "Sticker", Modifier.size(21.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium) } ?: Box(Modifier.size(19.dp).background(Color.White.copy(alpha = 0.25f), CircleShape)) } } }

/** The comments inside LiveRelay itself, while they are tried out there. */
@Composable internal fun BoxWithConstraintsScope.ChatInApp(v: ChatView, c: ChatConfig, wide: Boolean, tap: () -> Unit, moved: (PopupPlace) -> Unit) { val scale = ChatGeometry.scale(c, wide); val w = maxWidth.value; val h = maxHeight.value; val d = LocalDensity.current.density; var at by remember(c.place(wide), w, h) { mutableStateOf(ChatGeometry.offset(c.place(wide), w, h, scale)) }
    Box(Modifier.offset { IntOffset((at.first * d).roundToInt(), (at.second * d).roundToInt()) }) { ChatLines(v, c, wide, Modifier.offset(y = ((ChatGeometry.EDGE + ChatGeometry.BAR + 6)).dp)); ChatBar(v, c, wide, tap, { x, y -> at = Pair(at.first + x / d, at.second + y / d) }, { moved(ChatGeometry.placeAt(at.first, at.second, w, h, scale)) }) } }
