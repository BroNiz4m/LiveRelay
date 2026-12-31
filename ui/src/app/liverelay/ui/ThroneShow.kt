package app.liverelay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.alerts.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/** So long it waits for the pictures of the two. Those that come later take the place of the first letter. */
private const val PATIENCE = 400L
private class ThronePlay(val fight: Fight) {
    /** How far it is, in milliseconds. Read only while drawing, so that a picture of it costs no new layout. */ var ms by mutableFloatStateOf(0f)
    var art by mutableStateOf<ThroneArt?>(null)
    val seen get() = if (art == null) 0f else part(ms / 150) * part((fight.length - ms) / 160)
    /** From who stands against whom to who has won. */ val change get() = part((ms - fight.win - 120) / 200)
}

/**
 * Somebody takes one of the first three places among the gifters. A title says what it is about, both stand on the pop-up
 * with their pictures and coins in it, the gift becomes the strength of the sword, and at the end the pop-up says who has
 * the place and what it takes to win it back: a viewer has never seen LiveRelay. [still]: a fixed moment, for pictures.
 */
@Composable internal fun ThroneShow(c: AlertCard, wide: Boolean, still: Float? = null) { val d = c.duel ?: return; val density = LocalDensity.current; val dp = density.density; val phone = LocalHost.current.isPhone; val app = LocalApp.current; val u = dp * if (wide) 0.58f else 0.86f
    val play = remember(c.id, d) { ThronePlay(Fight(d)) }; val fight = play.fight; val gift = picture(d.gift); val one = picture(d.winner.avatar); val two = picture(d.loser?.avatar)
    val ready = rememberUpdatedState((gift != null || d.gift == null) && (one != null || d.winner.avatar == null) && (two != null || d.loser?.avatar == null))
    val style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold, color = fight.metal.ink, lineHeight = TextUnit.Unspecified); val pen = rememberTextMeasurer(); val fixed = Density(dp, 1f)
    fun word(s: String, size: Float, spread: Float = 0f) = pen.measure(s, style.copy(fontSize = size.sp, letterSpacing = spread.sp), density = fixed)
    val z = u / dp; val onFlag = remember(play, u) { word("${d.rank}", 22 * z) }; val onBlock = remember(play, u) { word("${d.rank}", (if (d.rank == 3) 13 else 16) * z) }
    val titles = remember(play, u) { listOf(if (d.loser == null) "TOP GIFTER" else "TOP GIFTER BATTLE", if (d.back) "REVENGE!" else if (d.first) "FIRST TOP GIFTER" else "NEW TOP ${d.rank} GIFTER").map { word(it, if (wide) 11.5f else 15f, if (wide) 0.6f else 0.9f) } }
    LaunchedEffect(play, u) { val since = System.nanoTime(); val art = withContext(Dispatchers.Default) { ThroneArt(u, dp, fight, wide, titles, onBlock, onFlag) }; if (play.art == null) withTimeoutOrNull(if (still == null) (PATIENCE - (System.nanoTime() - since) / 1_000_000).coerceAtLeast(1) else 5_000) { snapshotFlow { ready.value }.first { it } }; val again = play.art != null; play.art = art
        if (still != null) { play.ms = still * fight.length; return@LaunchedEffect }; if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) { play.ms = fight.result; delay(d.length + 500); app.duelOver(d); return@LaunchedEffect }
        val begin = withFrameMillis { it } - if (again) play.ms.toLong() else 0; var last = -100L
        while (true) { val now = withFrameMillis { it } - begin; if (now >= fight.length) break; if (now - last >= if (phone) 30 else 15) { play.ms = now.toFloat(); last = now } }; play.ms = fight.length; app.duelOver(d) }
    val high = if (wide) 44 else 62; val below = if (wide) PopupGeometry.TITLE_BELOW else 0f
    BoxWithConstraints(Modifier.fillMaxWidth().height(PopupGeometry.height(c.kind, wide).dp)) { val narrow = maxWidth < 270.dp
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = play.seen }.drawWithContent { val art = play.art ?: return@drawWithContent; val t = play.ms; if (t >= fight.length) return@drawWithContent; val now = fight.people(t); val shake = fight.shake(t) * dp; val card = size.height - (high + below) * dp; val x = size.width / 2
            translate(shake, abs(shake) * 0.4f) { with(art) { translate(x, card) { behind(t, now) }; this@drawWithContent.drawContent()
                translate(x, card + 2 * dp) { front(t, now, wide, Offset((if (wide) 26 else 31) * dp - x + 3 * dp, high * dp / 2), gift) }
                val done = t > fight.win + 90; val pop = 0.82f + 0.18f * Ease.BACK(part(if (done) (t - fight.win - 90) / 240 else t / 220)); translate(x, if (wide) card + (high + 5) * dp else 14 * dp) { title(if (done) 1 else 0, pop) } } } }) {
            Ground(play, d, wide, narrow, Modifier.align(Alignment.BottomCenter).padding(start = 3.dp, end = 3.dp, bottom = below.dp).height(high.dp))
            if (c.simulated) Text("Test", Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = (high + below + 4).dp).background(Color(0xC018213F), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp), Color.White, style = MaterialTheme.typography.labelSmall) } } }

/** The pop-up they stand on. */
@Composable private fun Ground(play: ThronePlay, d: Duel, wide: Boolean, narrow: Boolean, modifier: Modifier) { val fight = play.fight; val m = fight.metal; val shape = RoundedCornerShape(if (wide) 14.dp else 18.dp); val r = if (wide) 15 else 20; val side = 11 + 2 * r + 9
    val win = d.winner; val lose = d.loser; val won by remember(play) { derivedStateOf { play.ms > fight.win } }; val lost by remember(play) { derivedStateOf { play.ms > fight.win + 60 } }; val coins by remember(play) { derivedStateOf { if (d.before >= win.value) win.value else mid(d.before.toFloat(), win.value.toFloat(), Ease.IO(part((play.ms - 120) / 300))).let { if (play.ms >= 420) win.value else it.roundToInt().toLong() } } }
    val big = MaterialTheme.typography.bodyLarge.copy(fontSize = if (wide) 13.5.sp else 16.sp, lineHeight = if (wide) 17.sp else 21.sp); val small = MaterialTheme.typography.bodyMedium.copy(fontSize = if (wide) 11.5.sp else 13.sp, lineHeight = if (wide) 15.sp else 18.sp)
    @Composable fun Price(n: Long, strong: Boolean) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { Coin(if (wide) 10 else 12); Text(Fmt.n(n), color = if (strong) C.warn else C.muted, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, style = small.copy(fontSize = if (wide) 12.5.sp else 14.5.sp)) }
    @Composable fun Name(p: Place, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.SemiBold) = Text(p.name, modifier, C.text, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis, style = big)
    /** Sideways the title reaches into the pop-up. */ val lower = if (wide) 5.dp else 0.dp; val tint = if (C.dark) m.main.copy(alpha = 0.16f) else m.pale
    Box(modifier.fillMaxWidth().graphicsLayer { val s = 0.94f + 0.06f * Ease.OUT(part(play.ms / 200)); scaleX = s; scaleY = s }.background(C.raised, shape).drawBehind { drawRoundRect(tint, cornerRadius = CornerRadius((if (wide) 14 else 18).dp.toPx()), alpha = 0.35f + 0.65f * part((play.ms - fight.win) / 250)) }.border(2.dp, m.main, shape)) {
        // Who stands against whom.
        Row(Modifier.fillMaxSize().graphicsLayer { alpha = part(1 - play.change * 2.2f) }.padding(start = side.dp, end = (if (lose == null) 11 else side).dp, bottom = lower), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Name(win); Price(coins, lose == null || coins > lose.value) }
            if (lose != null) { Medal(d.rank, m, if (wide) 13 else 17); Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) { Name(lose); Price(lose.value, coins <= lose.value) } } }
        // Who has the place now, and what it takes to win it back.
        Column(Modifier.fillMaxSize().graphicsLayer { val f = play.change; alpha = part((f - 0.45f) * 1.9f); translationY = (1 - Ease.OUT(f)) * 6 * density }.padding(start = side.dp, end = (side - 3).dp, bottom = lower), Arrangement.Center) {
            Row { Name(win, Modifier.weight(1f, false), FontWeight.Bold); Text(if (narrow) " · Top ${d.rank}" else if (d.back) " is back on Top ${d.rank}" else " takes Top ${d.rank}", color = C.text, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, style = big) }
            @Composable fun Say(s: String) = Text(s, color = C.muted, maxLines = 1, softWrap = false, style = small)
            Row(verticalAlignment = Alignment.CenterVertically) { if (lose != null) { if (!narrow && d.needs < 1_000) { Text(lose.name, Modifier.weight(1f, false), C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = small); Say(" needs ") }; Coin(if (wide) 10 else 12); Say(" ${Fmt.n(d.needs)} to win it back") }
                else if (d.rank > 1) { Coin(if (wide) 10 else 12); Say(" ${Fmt.n(d.needs)} more for Top ${d.rank - 1}") } else Say(if (d.first) "First gift of this LIVE" else "Give more to take the crown") } }
        Face(win, r, if (won) m.main else fight.left.main, false, Modifier.align(Alignment.CenterStart).padding(start = 11.dp))
        if (lose != null) { Face(lose, r, if (lost) Color(0xFFC9D2E4) else fight.right.main, lost, Modifier.align(Alignment.CenterEnd).padding(end = 11.dp).graphicsLayer { val s = 1 - 0.14f * play.change; scaleX = s; scaleY = s }); Medal(d.rank, m, if (wide) 8 else 10, Modifier.align(Alignment.CenterStart).offset((11 + r * 1.78f - if (wide) 8 else 10).dp, (r * 0.72f).dp).pop(play)) }
        else Medal(d.rank, m, r - 1, Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).pop(play)) } }
private fun Modifier.pop(play: ThronePlay) = graphicsLayer { val f = play.change; val s = if (f <= 0f) 0f else Ease.BACK(f).coerceAtLeast(0f); alpha = f; scaleX = s; scaleY = s }

@Composable private fun Face(p: Place, r: Int, ring: Color, grey: Boolean, modifier: Modifier) = Box(modifier.size((2 * r).dp).drawBehind { drawCircle(ring, size.width / 2 + 2.6.dp.toPx()) }) { Avatar(p.name, p.avatar, 2 * r); if (grey) Box(Modifier.fillMaxSize().clip(CircleShape).background(Color(0x7A5A698C))) }
@Composable private fun Medal(rank: Int, m: Metal, r: Int, modifier: Modifier = Modifier) = Box(modifier.size((2 * r).dp).drawBehind { drawCircle(ThroneArt.metal(m, 0f, size.height)); drawCircle(m.dark, style = Stroke(1.6.dp.toPx())); drawCircle(Color.White, size.width * 0.38f, alpha = 0.75f, style = Stroke(1.3.dp.toPx())) }, contentAlignment = Alignment.Center) {
    Text("$rank", color = m.ink, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false, style = MaterialTheme.typography.titleMedium.copy(fontSize = (r * 1.15f).sp / LocalDensity.current.fontScale, lineHeight = TextUnit.Unspecified)) }
@Composable private fun Coin(size: Int) { val g = METAL[0]; Box(Modifier.size(size.dp).drawBehind { drawCircle(ThroneArt.metal(g, 0f, this.size.height)); drawCircle(g.dark, this.size.width / 2 - 0.6.dp.toPx(), style = Stroke(1.2.dp.toPx())); drawCircle(Color.White, this.size.width * 0.27f, alpha = 0.9f, style = Stroke(1.dp.toPx())) }) }
