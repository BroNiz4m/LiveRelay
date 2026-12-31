package app.liverelay.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.alerts.*
import kotlinx.coroutines.delay

// The colours here are the same in every look: these pop-ups have to stand out above the LIVE, not fit into the app.
// Orange, coral, grey and pink are the ones TikTok uses for the same things, darker where white letters stand on them.

private class Paint(val back: Color, val edge: Color, val disc: Color, val letter: Color, val soft: Color, val label: String, val icon: ImageVector)
private val GOLD = Color(0xFFF3C46F); private val NAVY = Color(0xFF0B1B45); private val PINK = Color(0xFFFE2C55); private val WINE = Color(0xFF2A0A14)
private val PAPER = listOf(GOLD, Color(0xFF6E9BFF), Color(0xFFFFFFFF), Color(0xFFF28AB2), Color(0xFF7FD6B0))
private fun paint(k: AlertKind) = when (k) {
    AlertKind.SUPER_HERE -> Paint(Color(0xFFA84300), Color(0xFFFFBF83), Color(0xFFFFBF83), Color(0xFF5A2300), Color(0xFFFFE3CB), "Super Fan", Icons.SuperHeart)
    AlertKind.MOD_HERE -> Paint(Color(0xFF3F3F3F), Color(0xFFD9D9D9), Color(0xFFD9D9D9), Color(0xFF2C2C2C), Color(0xFFE6E6E6), "Moderator", Icons.Guard)
    AlertKind.FAN_HERE -> Paint(Color(0xFF2B1410), Color(0xFFFF5E3A), Color(0xFFFFB5A3), Color(0xFF5A1608), Color(0xFFFFB5A3), "Fan", Icons.FanHeart)
    else -> Paint(NAVY, Color(0xFFE3A92B), Color(0xFFF4D58A), Color(0xFF412402), GOLD, "Special guest", Icons.Popper)
}
/** What the kinds are called and how they are marked, for the pages that switch them. */
internal fun arrivalLabel(k: AlertKind) = paint(k).label
@Composable internal fun ArrivalMark(k: AlertKind, size: Int = 36) { val p = paint(k); Box(Modifier.size(size.dp).clip(CircleShape).background(p.back).border(1.5.dp, p.edge, CircleShape), contentAlignment = Alignment.Center) { Image(p.icon, null, Modifier.size((size * 0.58f).dp)) } }

private val strong = FontWeight.SemiBold
/** In half a second it drops in from its edge of the screen. */
@Composable private fun Modifier.dropping(fromBottom: Boolean): Modifier { val drop = remember { Animatable(0f) }; LaunchedEffect(Unit) { drop.animateTo(1f, tween(400, easing = FastOutSlowInEasing)) }
    return graphicsLayer { alpha = (drop.value * 2).coerceAtMost(1f); translationY = (1 - drop.value) * (if (fromBottom) 1 else -1) * size.height } }
@Composable private fun Line(text: String, m: Modifier = Modifier, color: Color = Color.White, style: TextStyle, weight: FontWeight? = null) = Text(text, m, color = color, fontWeight = weight, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = style)

/** Somebody special has come: one slim line in the colours of what they are. [fromBottom]: it stands at the lower edge and rises. */
@Composable internal fun GuestBar(c: AlertCard, wide: Boolean, fromBottom: Boolean) { val p = paint(c.kind); val t = MaterialTheme.typography; val what = if (c.reached) "reached level ${c.level}" else if (c.joined) "joined" else "is here"
    Row(Modifier.dropping(fromBottom).fillMaxWidth().height(PopupGeometry.guest(wide).dp).clip(CircleShape).background(p.back).border(2.dp, p.edge, CircleShape).padding(start = if (wide) 5.dp else 6.dp, end = if (wide) 11.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 7.dp else 10.dp)) {
        Avatar(c.name, c.avatar, if (wide) 30 else 40, p.disc to p.letter)
        @Composable fun name(m: Modifier, more: String?) = Row(m, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Line(c.name, Modifier.weight(1f, false), style = if (wide) t.bodyMedium else t.bodyLarge, weight = strong); if (c.others > 0) Line("+${Fmt.n(c.others)}", color = p.soft, style = t.labelLarge); more?.let { Line(it, color = if (wide) p.soft else Color.White, style = t.bodyMedium) } }
        // Sideways there is one line only. The colour and the icon say already who it is.
        if (wide) name(Modifier.weight(1f), if (c.reached || !c.joined) what else p.label)
        else Column(Modifier.weight(1f)) { name(Modifier, what.takeIf { !c.reached }); Line(if (c.reached) what else p.label, color = p.soft, style = t.labelMedium) }
        if (c.simulated) Line("Test", color = p.soft, style = t.labelSmall)
        val size = Modifier.size(if (wide) 20.dp else 26.dp)
        if (c.level != null && c.kind != AlertKind.GUEST) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) { if (c.kind == AlertKind.MOD_HERE) Image(Icons.FanHeart, null, Modifier.size(if (wide) 14.dp else 17.dp)) else Image(p.icon, null, size); Line("${c.level}", style = if (wide) t.bodyMedium else t.bodyLarge, weight = strong) }
        if (c.level == null || c.kind == AlertKind.GUEST || c.kind == AlertKind.MOD_HERE) Image(p.icon, null, size)
    }
}

/** Somebody else is first: among the gifters in blue and gold, among the tappers in the pink of a like. */
@Composable internal fun RankingCard(c: AlertCard, wide: Boolean, fromBottom: Boolean) { val taps = c.kind == AlertKind.TAPPER; val t = MaterialTheme.typography; val edge = if (taps) PINK else Color(0xFFE3A92B); val first = if (taps) Color(0xFFFF7C97) else GOLD; val rest = if (taps) Color(0xFFFFD9E0) else Color(0xFFC9D6FF); val shape = RoundedCornerShape(if (wide) 13.dp else 18.dp)
    @Composable fun row(i: Int, r: Place) { val lead = i == 0; val style = if (wide) t.bodySmall else if (lead) t.bodyLarge else t.bodyMedium; val ink = if (lead) Color.White else rest
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Line("${i + 1}", Modifier.widthIn(min = 11.dp), if (lead) first else rest, style, if (lead) strong else null); Line(r.name, Modifier.weight(1f), ink, style, if (lead) strong else null)
            if (lead && !wide) Icon(Icons.Up, null, Modifier.size(15.dp), tint = Color(0xFF7FD6B0)); Line(Fmt.n(r.value), color = ink, style = style, weight = if (lead) strong else null) } }
    val box = Modifier.dropping(fromBottom).fillMaxWidth().height(PopupGeometry.height(c.kind, wide).dp).clip(shape).background(if (taps) WINE else NAVY).border(2.dp, edge, shape)
    @Composable fun mark(size: Int) = if (taps) Image(Icons.TapHeart, null, Modifier.size(size.dp)) else Icon(Icons.Leaderboard, null, Modifier.size(size.dp), tint = GOLD)
    if (wide) Row(box.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) { mark(22); Column(Modifier.weight(1f)) { c.rows.take(2).forEachIndexed { i, r -> row(i, r) } } }
    else Column(box.padding(horizontal = 14.dp), verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) { mark(17); Line(if (taps) "New Top Tapper" else "New Top 1", Modifier.weight(1f), if (taps) Color(0xFFFFB3C2) else GOLD, t.labelLarge); if (c.simulated) Line("Test", color = rest, style = t.labelSmall) }
        c.rows.take(3).forEachIndexed { i, r -> row(i, r) } }
}

/** How far the likes are from their goal, or that it is reached. */
@Composable internal fun GoalBar(c: AlertCard, wide: Boolean, fromBottom: Boolean) { val t = MaterialTheme.typography; val done = c.likes >= c.goal; val shape = RoundedCornerShape(if (wide) 14.dp else 20.dp); val box = Modifier.dropping(fromBottom).fillMaxWidth().height(PopupGeometry.height(c.kind, wide).dp).clip(shape)
    if (done) Row(box.background(Color(0xFFC21C40)).border(2.dp, Color(0xFFFFD0DA), shape), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Icon(Icons.HeartFull, null, Modifier.size(if (wide) 18.dp else 22.dp), tint = Color.White); Line("${Fmt.n(c.goal)} likes!", style = if (wide) t.titleSmall else t.titleLarge, weight = FontWeight.Bold); if (c.simulated) Line("Test", color = Color(0xFFFFD0DA), style = t.labelSmall) }
    else Column(box.background(WINE).border(2.dp, PINK, shape).padding(horizontal = if (wide) 11.dp else 14.dp), Arrangement.spacedBy(if (wide) 3.dp else 5.dp, Alignment.CenterVertically)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Icon(Icons.HeartFull, null, Modifier.size(if (wide) 13.dp else 16.dp), tint = Color(0xFFFF7C97)); Line("Like goal", Modifier.weight(1f), style = if (wide) t.bodySmall else t.bodyMedium, weight = strong); if (c.simulated) Line("Test", color = Color(0xFFFFD0DA), style = t.labelSmall); Line("${Fmt.n(c.likes)} / ${Fmt.n(c.goal)}", style = if (wide) t.bodySmall else t.bodyMedium) }
        Box(Modifier.fillMaxWidth().height(if (wide) 6.dp else 8.dp).clip(CircleShape).background(Color(0xFF5A1A2C))) { Box(Modifier.fillMaxWidth((c.likes.toFloat() / c.goal).coerceIn(0f, 1f)).fillMaxHeight().background(PINK)) } }
}

private val RAINBOW = listOf(Color(0xFFFF5C9A), Color(0xFFFFB020), Color(0xFF5DDC9A), Color(0xFF5AB4FF), Color(0xFFC08BFF))
/** From 50 on a combo runs through all colours. */
internal const val SPECIAL_COMBO = 50L
/** Many gifts of one person in a row: the number is what counts, and the line at the lower edge is the time left for the next one. [still]: a fixed moment, for pictures. */
@Composable internal fun ComboCard(c: AlertCard, wide: Boolean, still: Float? = null) { val t = MaterialTheme.typography; val special = c.count >= SPECIAL_COMBO
    // Ten pictures a second are enough for a line that takes twenty seconds, and spare the battery.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }; LaunchedEffect(c.id) { while (still == null) { now = System.currentTimeMillis(); delay(100) } }
    val turn = (now % 4_000) / 800f; val tone = if (special) lerp(RAINBOW[turn.toInt()], RAINBOW[(turn.toInt() + 1) % 5], turn - turn.toInt()) else if (c.count >= 20) PINK else if (c.count >= 10) Color(0xFFFF8A1F) else Color(0xFF6E9BFF)
    val left = still ?: if (c.lasts > 0) ((c.until - now).toFloat() / c.lasts).coerceIn(0f, 1f) else 0f; val back = if (special) Color(0xFF120A24) else Color(0xFF14060B); val shape = RoundedCornerShape(if (wide) 13.dp else 18.dp); val seen = remember { Animatable(0f) }; LaunchedEffect(Unit) { seen.animateTo(1f, tween(160)) }
    val jump = remember { Animatable(1f) }; LaunchedEffect(c.count) { jump.snapTo(1.35f); jump.animateTo(1f, tween(180, easing = FastOutSlowInEasing)) }
    Box(Modifier.graphicsLayer { alpha = seen.value }.fillMaxWidth().height(PopupGeometry.height(c.kind, wide).dp).clip(shape).background(back).border(if (special) 3.dp else 2.dp, tone, shape)) {
        Row(Modifier.fillMaxSize().padding(start = if (wide) 9.dp else 12.dp, end = if (wide) 11.dp else 15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 7.dp else 10.dp)) {
            Avatar(c.name, c.avatar, if (wide) 28 else 42, (if (special) Color.White else tone) to back)
            Column(Modifier.weight(1f)) { Line(c.name, style = if (wide) t.bodyMedium else t.bodyLarge, weight = strong)
                if (!wide) Line(c.gifts.singleOrNull()?.let { "${it.name} combo" } ?: "Gift combo", color = Color(0xFFDCD0E4), style = t.bodyMedium) }
            if (wide && c.gifts.size == 1) Line(c.gifts[0].name, Modifier.widthIn(max = 70.dp), Color(0xFFDCD0E4), t.bodySmall)
            if (c.simulated) Line("Test", color = Color(0xFFDCD0E4), style = t.labelSmall)
            val n = "×${Fmt.n(c.count)}"; val size = (if (wide) 25 else 36) * if (n.length > 5) 0.68f else if (n.length > 4) 0.8f else 1f
            Text(n, Modifier.graphicsLayer { scaleX = jump.value; scaleY = jump.value; rotationZ = (jump.value - 1) * -11 }, color = tone, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = size.sp, maxLines = 1, softWrap = false, textAlign = TextAlign.End) }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(left).height(if (wide) 3.dp else 4.dp).background(tone)) }
}

/** How much paper flies for a pop-up: everything for a guest and for a goal, a little for a Super Fan. */
internal fun papers(c: AlertCard, wide: Boolean) = when { c.kind == AlertKind.GUEST || c.kind == AlertKind.GOAL && c.likes >= c.goal || c.kind == AlertKind.COMBO && c.count >= SPECIAL_COMBO -> if (wide) 10 else 22; c.kind == AlertKind.SUPER_HERE -> if (wide) 5 else 9; else -> 0 }
/**
 * Paper that falls for a second and a half, once for every guest. It takes no room of its own: a window has to be tall
 * enough by itself ([PopupGeometry.confetti]). At the lower edge there is nothing to fall into, so it is thrown up instead.
 * [at]: a fixed moment from 0 to 1, for pictures.
 */
@Composable internal fun Confetti(wide: Boolean, up: Boolean, modifier: Modifier = Modifier, at: Float? = null, n: Int = if (wide) 10 else 22) {
    val run = remember { Animatable(0f) }; LaunchedEffect(Unit) { run.animateTo(1f, tween(TIME, easing = LinearEasing)) }
    Canvas(modifier) { val ms = (at ?: run.value) * TIME; if (ms <= 0f || ms >= TIME) return@Canvas; val bar = PopupGeometry.guest(wide).dp.toPx(); val fall = PopupGeometry.confetti(wide).dp.toPx() * 0.92f; val dir = if (up) -1 else 1; val from = if (up) size.height - bar / 2 else bar / 2
        repeat(n) { i -> val late = i * 37 % 160; val t = ((ms - late) / (TIME - 160)).coerceIn(0f, 1f); if (t == 0f || t == 1f) return@repeat; val e = 1 - (1 - t) * (1 - t); val side = (i + 0.5f) / n * 2 - 1; val w = (4 + i % 3).dp.toPx() * 1.25f; val h = (7 + i % 4).dp.toPx() * 1.25f
            // Spread over the width of the bar, and further apart the longer they fly.
            val x = size.width / 2 + side * size.width * (0.3f + 0.2f * e); val y = from + dir * fall * (0.55f + (i * 53 % 46) / 100f) * e
            rotate((180 + i * 23) * e, Offset(x, y)) { drawRect(PAPER[i % PAPER.size], Offset(x - w / 2, y - h / 2), Size(w, h), alpha = if (t < 0.7f) 1f else (1 - t) / 0.3f) } } }
}
private const val TIME = 1_500
