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
// Orange, coral, grey and pink are the ones TikTok uses for the same things. They are in the rim, the icon and the small
// words; the glass itself has no colour.

private class Paint(val back: Color, val edge: Color, val disc: Color, val letter: Color, val soft: Color, val label: String, val icon: ImageVector)
private val GOLD = Color(0xFFF3C46F); private val NAVY = Color(0xFF0B1B45); private val PAPER = listOf(GOLD, Color(0xFF6E9BFF), Color(0xFFFFFFFF), Color(0xFFF28AB2), Color(0xFF7FD6B0))
private fun paint(k: AlertKind) = when (k) {
    AlertKind.SUPER_HERE -> Paint(Color(0xFFA84300), Color(0xFFFFBF83), Color(0xFFFFBF83), Color(0xFF5A2300), Color(0xFFFFE3CB), "Super Fan", Icons.SuperHeart)
    AlertKind.MOD_HERE -> Paint(Color(0xFF3F3F3F), Color(0xFFD9D9D9), Color(0xFFD9D9D9), Color(0xFF2C2C2C), Color(0xFFE6E6E6), "Moderator", Icons.Guard)
    AlertKind.FAN_HERE -> Paint(Color(0xFF2B1410), Color(0xFFFF5E3A), Color(0xFFFFB5A3), Color(0xFF5A1608), Color(0xFFFFB5A3), "KAI", Icons.FanHeart)
    else -> Paint(NAVY, Color(0xFFE3A92B), Color(0xFFF4D58A), Color(0xFF412402), GOLD, "Special guest", Icons.Popper)
}
/** What the kinds are called and how they are marked, for the pages that switch them. */
internal fun arrivalLabel(k: AlertKind) = paint(k).label
@Composable internal fun ArrivalMark(k: AlertKind, size: Int = 36) { val p = paint(k); Box(Modifier.size(size.dp).clip(CircleShape).background(p.back).border(1.5.dp, p.edge, CircleShape), contentAlignment = Alignment.Center) { Image(p.icon, null, Modifier.size((size * 0.58f).dp)) } }

private val strong = FontWeight.Bold
/** In half a second it drops in from its edge of the screen. */
@Composable private fun Modifier.dropping(fromBottom: Boolean): Modifier { val drop = remember { Animatable(0f) }; LaunchedEffect(Unit) { drop.animateTo(1f, tween(400, easing = FastOutSlowInEasing)) }
    return graphicsLayer { alpha = (drop.value * 2).coerceAtMost(1f); translationY = (1 - drop.value) * (if (fromBottom) 1 else -1) * size.height } }
@Composable private fun Line(text: String, m: Modifier = Modifier, color: Color = Color.White, style: TextStyle, weight: FontWeight? = null) = Clearly(text, m, color, style, weight ?: FontWeight.SemiBold)

/** Somebody special has come: one slim line in the colours of what they are. [fromBottom]: it stands at the lower edge and rises. */
@Composable internal fun GuestBar(c: AlertCard, wide: Boolean, fromBottom: Boolean) { val p = paint(c.kind); val t = MaterialTheme.typography; val fan = c.kind == AlertKind.SUPER_HERE; val what = if (c.reached) "reached level ${c.level}" else if (c.joined) "joined" else "is here"
    Row(Modifier.dropping(fromBottom).fillMaxWidth().height(PopupGeometry.guest(wide).dp).clear(40.dp, LocalSmoke.current, p.edge, 2.dp).gleam(40.dp).padding(start = if (wide) 5.dp else 6.dp, end = if (wide) 11.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 7.dp else 10.dp)) {
        Avatar(c.name, c.avatar, if (wide) 30 else 40, p.disc to p.letter)
        @Composable fun name(m: Modifier, more: String?) = Row(m, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Line(c.name, Modifier.weight(1f, false), style = if (wide) t.bodyMedium else t.bodyLarge, weight = strong); if (c.others > 0) Line("+${Fmt.n(c.others)}", color = p.soft, style = t.labelLarge); more?.let { Line(it, color = if (wide) p.soft else Color.White, style = t.bodyMedium) } }
        // Sideways there is one line only. The colour and the icon say already who it is.
        if (wide) name(Modifier.weight(1f), if (c.reached || !c.joined && !fan) what else p.label)
        // A Super Fan is always called that, however we noticed them.
        else Column(Modifier.weight(1f)) { name(Modifier, what.takeIf { !c.reached && (c.joined || !fan) }); Line(if (c.reached) what else p.label, color = p.soft, style = t.labelMedium) }
        if (c.simulated) Line("Test", color = p.soft, style = t.labelSmall)
        val size = Modifier.size(if (wide) 20.dp else 26.dp)
        if (c.level != null && c.kind != AlertKind.GUEST) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) { if (c.kind == AlertKind.MOD_HERE) Image(Icons.FanHeart, null, Modifier.size(if (wide) 14.dp else 17.dp)) else Image(p.icon, null, size); Line("${c.level}", style = if (wide) t.bodyMedium else t.bodyLarge, weight = strong) }
        if (c.level == null || c.kind == AlertKind.GUEST || c.kind == AlertKind.MOD_HERE) Image(p.icon, null, size)
    }
}

/** How much paper flies for a pop-up: everything for a guest and for a long combo, a little for a Super Fan. */
internal fun papers(c: AlertCard, wide: Boolean) = when { c.kind == AlertKind.GUEST || c.kind == AlertKind.COMBO && c.count >= SPECIAL_COMBO -> if (wide) 10 else 22; c.kind == AlertKind.SUPER_HERE -> if (wide) 5 else 9; else -> 0 }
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
