package app.liverelay.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.AlertCard

/** The colours of the bar are the same in every look: it has to stand out above the LIVE, not fit into the app. */
private object Gala { val back = Color(0xFF0B1B45); val gold = Color(0xFFE3A92B); val disc = Color(0xFFF4D58A); val letter = Color(0xFF412402); val soft = Color(0xFFC9D6FF); val spark = Color(0xFFF3C46F)
    val paper = listOf(Color(0xFFF3C46F), Color(0xFF6E9BFF), Color(0xFFFFFFFF), Color(0xFFF28AB2), Color(0xFF7FD6B0)) }

/** A special guest: one slim line, dark blue with a gold frame, that drops in. [fromBottom]: it stands at the lower edge and rises. */
@Composable internal fun GuestBar(c: AlertCard, wide: Boolean, fromBottom: Boolean) {
    val drop = remember { Animatable(0f) }; LaunchedEffect(Unit) { drop.animateTo(1f, tween(400, easing = FastOutSlowInEasing)) }
    Row(Modifier.graphicsLayer { alpha = (drop.value * 2).coerceAtMost(1f); translationY = (1 - drop.value) * (if (fromBottom) 1 else -1) * size.height }.fillMaxWidth().height(PopupGeometry.guest(wide).dp).clip(CircleShape).background(Gala.back).border(2.dp, Gala.gold, CircleShape).padding(start = if (wide) 5.dp else 6.dp, end = if (wide) 13.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 10.dp)) {
        Avatar(c.name, c.avatar, if (wide) 30 else 40, Gala.disc to Gala.letter)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(c.name, Modifier.weight(1f, false), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = if (wide) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge)
            Text(if (c.joined) "joined" else "is here", color = Gala.soft, maxLines = 1, softWrap = false, style = MaterialTheme.typography.bodyMedium) }
        if (c.simulated) Text("Test", color = Gala.soft, style = MaterialTheme.typography.labelSmall)
        Icon(Icons.Confetti, null, Modifier.size(if (wide) 20.dp else 24.dp), tint = Gala.spark)
    }
}

/**
 * Paper that falls for a second and a half, once for every guest. It takes no room of its own: a window has to be tall
 * enough by itself ([PopupGeometry.confetti]). At the lower edge there is nothing to fall into, so it is thrown up instead.
 * [at]: a fixed moment from 0 to 1, for pictures.
 */
@Composable internal fun Confetti(wide: Boolean, up: Boolean, modifier: Modifier = Modifier, at: Float? = null) {
    val run = remember { Animatable(0f) }; LaunchedEffect(Unit) { run.animateTo(1f, tween(TIME, easing = LinearEasing)) }
    Canvas(modifier) { val ms = (at ?: run.value) * TIME; if (ms <= 0f || ms >= TIME) return@Canvas; val n = if (wide) 10 else 22; val bar = PopupGeometry.guest(wide).dp.toPx(); val fall = PopupGeometry.confetti(wide).dp.toPx() * 0.92f; val dir = if (up) -1 else 1; val from = if (up) size.height - bar / 2 else bar / 2
        repeat(n) { i -> val late = i * 37 % 160; val t = ((ms - late) / (TIME - 160)).coerceIn(0f, 1f); if (t == 0f || t == 1f) return@repeat; val e = 1 - (1 - t) * (1 - t); val side = (i + 0.5f) / n * 2 - 1; val w = (4 + i % 3).dp.toPx() * 1.25f; val h = (7 + i % 4).dp.toPx() * 1.25f
            // Spread over the width of the bar, and further apart the longer they fly.
            val x = size.width / 2 + side * size.width * (0.3f + 0.2f * e); val y = from + dir * fall * (0.55f + (i * 53 % 46) / 100f) * e
            rotate((180 + i * 23) * e, Offset(x, y)) { drawRect(Gala.paper[i % Gala.paper.size], Offset(x - w / 2, y - h / 2), Size(w, h), alpha = if (t < 0.7f) 1f else (1 - t) / 0.3f) } } }
}
private const val TIME = 1_500
