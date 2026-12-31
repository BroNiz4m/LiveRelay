package app.liverelay.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.alerts.AlertCard
import app.liverelay.core.players.PlayerQueue
import app.liverelay.core.players.Waiting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// Blue is whose turn it is, gold a VIP and green somebody who has played. The same in every look, like the other pop-ups.
private val NEXT = Brush.horizontalGradient(listOf(Color(0xFF0F55EE), Color(0xFF1F86F5))); private val VIP_NEXT = Brush.horizontalGradient(listOf(Color(0xFFF4B522), Color(0xFFFFDF7E)))
private val DONE = Color(0xFF0E8259); private val BROWN = Color(0xFF3C2600)

/** Sizes of the card in density-independent pixels: upright, and in one third of a phone held sideways. */
private class Sizes(wide: Boolean) { val pad = if (wide) 11f else 13f; val chip = if (wide) 28f else 36f; val disc = if (wide) 19f else 24f; val gap = if (wide) 5f else 6f; val letters = if (wide) 13f else 15f; val head = if (wide) 11f else 12.5f; val badge = if (wide) 9f else 10f
    /** Longer names are cut, so that at least two people can be seen. */ val first = if (wide) 128f else 150f; val rest = if (wide) 84f else 104f; val more = if (wide) 24f else 28f }
private class Spot(val x: Float, val w: Float, val n: Int)
/** Who fits, where, and how many do not. */
private class Stand(val at: Map<String, Spot>, val more: Int, val end: Float)

/** One person on the card and everything about them that moves. */
private class Chip(who: Waiting, s: Spot) { var who by mutableStateOf(who); var n by mutableIntStateOf(s.n); val x = Animatable(s.x); val w = Animatable(s.w); val y = Animatable(0f); val seen = Animatable(1f); val size = Animatable(1f)
    /** How much of "NEXT", of the tick, and of the ring that spreads around it. */ val first = Animatable(if (s.n == 1) 1f else 0f); val done = Animatable(0f); val ring = Animatable(1f) }
private const val MOVE = 520
/** Counted in pictures like every movement here, so that nothing moves before it has been seen. */
private suspend fun pause(ms: Int) { animate(0f, 1f, animationSpec = tween(ms, easing = LinearEasing)) { _, _ -> } }

/** The player list: first as it was, then what has changed. More news while it is up goes on from there. */
@Composable internal fun QueueCard(c: AlertCard, q: PlayerQueue, wide: Boolean) = BoxWithConstraints(Modifier.fillMaxWidth()) { val s = remember(wide) { Sizes(wide) }; val room = maxWidth.value - 2 * s.pad
    val density = LocalDensity.current; val measurer = rememberTextMeasurer(); val font = LocalTextStyle.current.merge(TextStyle(fontSize = s.letters.sp, lineHeight = (s.letters * 1.25f).sp))
    fun long(text: String, style: TextStyle) = with(density) { measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp().value }
    val badge = remember(s, density) { long("NEXT", font.copy(fontSize = s.badge.sp, fontWeight = FontWeight.Bold)) + 12 }; val edge = (s.chip - s.disc) / 2
    fun stand(l: List<Waiting>): Stand { val at = LinkedHashMap<String, Spot>(); var x = 0f
        for ((i, p) in l.withIndex()) { val w = if (i == 0) (edge + badge + 6 + long(p.name, font.copy(fontWeight = FontWeight.SemiBold)) + 12).coerceAtMost(if (l.size == 1) room else s.first) else (edge + s.disc + 6 + long(p.name, font.copy(fontWeight = FontWeight.Medium)) + 11).coerceAtMost(s.rest)
            if (x + w + (if (i < l.lastIndex) s.gap + s.more else 0f) > room) break; at[p.id] = Spot(x, w, i + 1); x += w + s.gap }
        return Stand(at, l.size - at.size, x + 2) }
    val chips = remember { mutableStateListOf<Chip>() }; var told by remember { mutableStateOf<PlayerQueue?>(null) }; val seen = remember { Animatable(0f) }; val news = remember { Animatable(1f) }
    var more by remember { mutableIntStateOf(0) }; val end = remember { Animatable(0f) }
    LaunchedEffect(Unit) { seen.animateTo(1f, tween(200)) }
    LaunchedEffect(q, room) { coroutineScope {
        if (told == null) { val from = stand(q.before); chips += q.before.mapNotNull { p -> from.at[p.id]?.let { Chip(p, it) } }; more = from.more; end.snapTo(from.end)
            if (!q.changed) told = q else if (chips.isNotEmpty()) pause(850) }
        val to = stand(q.now); val gone = chips.filter { it.who.id !in to.at }; val done = gone.filter { it.who.id in q.done }
        if (done.isNotEmpty()) { done.forEach { launch { it.done.animateTo(1f, tween(200)) } }; pause(440) }
        if (told != q && q.changed) { news.snapTo(0f); launch { news.animateTo(1f, tween(240)) } }; told = q
        for (g in gone) launch { if (g in done) launch { g.y.animateTo(-1f, tween(320)) } else launch { g.x.animateTo(g.x.value + 30, tween(320)) }; g.seen.animateTo(0f, tween(320)); chips.remove(g) }
        for (p in q.now) { val spot = to.at[p.id] ?: continue; val here = chips.find { it.who.id == p.id }; if (here != null) back(here, p, spot) else come(Chip(p, spot).also { chips += it }, q.before.none { it.id == p.id }, chips.size > 1 && spot.n < to.at.size) }
        if (to.more > 0 && more > 0) launch { end.animateTo(to.end, tween(MOVE)) } else end.snapTo(to.end); more = to.more
        if (q.asked) chips.firstOrNull { it.n == 1 }?.let { f -> launch { pause(300); launch { ring(f) }; f.size.animateTo(1.06f, tween(180)); f.size.animateTo(1f, tween(240)) } }
    } }
    Column(Modifier.graphicsLayer { alpha = seen.value; val z = 0.94f + 0.06f * seen.value; scaleX = z; scaleY = z }.fillMaxWidth().height(PopupGeometry.height(c.kind, wide).dp).clear(corner(wide), LocalSmoke.current, Ink.blue, 1.8.dp).gleam(corner(wide)).padding(horizontal = s.pad.dp), Arrangement.spacedBy(if (wide) 5.dp else 8.dp, Alignment.CenterVertically)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { val small = TextStyle(fontSize = s.head.sp, lineHeight = (s.head * 1.3f).sp, fontWeight = FontWeight.SemiBold)
            Icon(Icons.SportsEsports, null, Modifier.size(if (wide) 14.dp else 17.dp), tint = Ink.blue); One(if (room < 235 * density.fontScale) "QUEUE" else "PLAYER QUEUE", Color.White, small.copy(letterSpacing = 0.4.sp)); if (c.simulated) One("Test", Ink.violet, small)
            val t = told; val (who, what) = t?.news ?: (null to "${Fmt.n(q.before.size)} waiting"); val ink = if (t?.changed == true) Ink.blue else Ink.soft
            Row(Modifier.weight(1f).graphicsLayer { alpha = news.value }, horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) { if (who != null) One(who, ink, small, Modifier.weight(1f, false)); One(what, ink, small) } }
        Box(Modifier.fillMaxWidth().height(s.chip.dp)) { chips.forEach { p -> key(p.who.id) { Person(p, s, edge, font) } }
            if (more > 0) Box(Modifier.height(s.chip.dp).graphicsLayer { translationX = end.value.dp.toPx() }, contentAlignment = Alignment.CenterStart) { One("+${Fmt.n(more)}", Ink.soft, font.copy(fontWeight = FontWeight.SemiBold)) } }
    }
}
@Composable private fun One(text: String, color: Color, style: TextStyle, m: Modifier = Modifier) = Clearly(text, m, color, style, edge = 1.9.dp)
/** On a chip of its own colour letters need no edge. */
@Composable private fun Flat(text: String, color: Color, style: TextStyle) = Text(text, color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = LocalTextStyle.current.merge(style))

/** Somebody who is there already goes to the new place, also from the middle of a movement. */
private fun CoroutineScope.back(p: Chip, who: Waiting, s: Spot) { p.who = who; val up = s.n == 1 && p.n > 1
    launch { p.x.animateTo(s.x, tween(MOVE)) }; launch { p.w.animateTo(s.w, tween(MOVE)) }; launch { p.first.animateTo(if (s.n == 1) 1f else 0f, tween(MOVE)) }; launch { pause(MOVE / 2); p.n = s.n; if (up) ring(p) }
    launch { p.y.animateTo(0f, tween(200)) }; launch { p.seen.animateTo(1f, tween(200)) }; launch { p.size.animateTo(1f, tween(200)) }; launch { p.done.animateTo(0f, tween(200)) } }
/** [new]: drops in from above, after the others have made [way]. Otherwise there was no room for them until now, and they come in from the side. */
private fun CoroutineScope.come(p: Chip, new: Boolean, way: Boolean) = launch { p.seen.snapTo(0f); if (!new) { val x = p.x.value; p.x.snapTo(x + 30); pause(180); launch { p.seen.animateTo(1f, tween(MOVE - 180)) }; p.x.animateTo(x, tween(MOVE - 180)); return@launch }
    p.y.snapTo(-0.8f); p.size.snapTo(0.8f); pause(if (way) 330 else 120); launch { p.seen.animateTo(1f, tween(150)) }; launch { p.size.animateTo(1f, tween(420)) }; launch { pause(300); ring(p) }; p.y.animateTo(0f, tween(420, easing = CubicBezierEasing(0.3f, 1.5f, 0.6f, 1f))) }
private suspend fun ring(p: Chip) { p.ring.snapTo(0f); p.ring.animateTo(1f, tween(620)) }

/** Three layers above each other, of which one is seen: a number, "NEXT", or a tick. The words of one go before those of the other come. */
@Composable private fun Person(p: Chip, s: Sizes, edge: Float, font: TextStyle) { val vip = p.who.vip; val round = CircleShape
    // Places and widths are read while it is laid out, not while it is composed: a movement costs no new composition.
    Box(Modifier.layout { m, _ -> val w = p.w.value.dp.roundToPx(); val h = s.chip.dp.roundToPx(); val b = m.measure(androidx.compose.ui.unit.Constraints.fixed(w, h)); layout(w, h) { b.placeWithLayer(p.x.value.dp.roundToPx(), 0) { translationY = p.y.value * size.height; alpha = p.seen.value; scaleX = p.size.value; scaleY = p.size.value } } }) {
        Box(Modifier.fillMaxSize().graphicsLayer { val r = p.ring.value; alpha = if (r < 1f) (1 - r) * 0.75f else 0f; scaleX = 1 + 0.1f * r; scaleY = 1 + 0.35f * r }.border(2.5.dp, if (vip) Color(0xFFF4B522) else Color(0xFF1F86F5), round))
        @Composable fun layer(back: Modifier, ink: Color, weight: FontWeight, words: () -> Float, solid: Boolean = true, disc: @Composable () -> Unit) = Row(back.fillMaxSize().graphicsLayer { alpha = words().coerceIn(0f, 1f) }.padding(start = edge.dp, end = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { disc(); if (solid) Flat(p.who.name, ink, font.copy(fontWeight = weight)) else One(p.who.name, ink, font.copy(fontWeight = weight)) }
        val mark = font.copy(fontSize = (s.letters - 2).sp, fontWeight = FontWeight.Bold)
        layer(Modifier.clip(round).background(Color.White.copy(alpha = 0.17f)).border(1.dp, if (vip) Ink.gold else Color.White.copy(alpha = 0.45f), round), if (vip) Ink.gold else Color.White, FontWeight.SemiBold, { 1 - 2.4f * p.first.value }, false) { Box(Modifier.size(s.disc.dp).clip(round).background(Color.White), contentAlignment = Alignment.Center) { Flat("${p.n}", if (vip) Color(0xFF7A4B00) else Color(0xFF0F55EE), mark) } }
        layer(Modifier.graphicsLayer { alpha = p.first.value }.clip(round).background(if (vip) VIP_NEXT else NEXT), if (vip) BROWN else Color.White, FontWeight.SemiBold, { 2.4f * p.first.value - 1.4f }) { Box(Modifier.height(s.disc.dp).clip(round).background(Color.White).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) { Flat("NEXT", if (vip) Color(0xFF7A4B00) else Color(0xFF0F55EE), font.copy(fontSize = s.badge.sp, fontWeight = FontWeight.Bold)) } }
        layer(Modifier.graphicsLayer { alpha = p.done.value }.clip(round).background(DONE), Color.White, FontWeight.SemiBold, { 1f }) { Icon(Icons.Check, null, Modifier.size(s.disc.dp).padding(2.dp), tint = Color.White) }
    }
}
