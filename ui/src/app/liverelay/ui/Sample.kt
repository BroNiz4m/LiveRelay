package app.liverelay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.*
import app.liverelay.core.highlight.CommentCard
import app.liverelay.core.players.PlayerQueue
import app.liverelay.core.players.Waiting
import app.liverelay.core.sim.SimFactory

/*
 * How something will look, shown before it happens: the real pop-ups, drawn small on a screen with a game on it.
 */

/** A small screen on which a game is played. */
@Composable fun GameScreen(modifier: Modifier = Modifier, frame: Dp = 6.dp, content: @Composable BoxWithConstraintsScope.() -> Unit) = Box(modifier.background(Color(0xFF0B1020), RoundedCornerShape(16.dp)).padding(frame), propagateMinConstraints = true) {
    BoxWithConstraints(Modifier.clip(RoundedCornerShape(if (frame > 0.dp) 11.dp else 14.dp)).background(Brush.linearGradient(0f to Color(0xFF7D9C62), 0.55f to Color(0xFFBFB27C), 1f to Color(0xFF65906F))).drawBehind { // Two paths and a river, as on the map of a game.
        val w = size.width; val h = size.height; drawLine(Color(0x33FFF3C4), Offset(-0.1f * w, 1.05f * h), Offset(1.1f * w, -0.05f * h), h * 0.22f); drawLine(Color(0x3D6FB8D8), Offset(-0.1f * w, 0.1f * h), Offset(1.1f * w, 0.95f * h), h * 0.13f) }, Alignment.Center, content = content) }

/** Draws what is inside [k] times as large, whatever the size of the system's text. */
@Composable fun Shrunk(k: Float, content: @Composable () -> Unit) { val d = LocalDensity.current; CompositionLocalProvider(LocalDensity provides Density(d.density * k, 1f), content = content) }

private fun line(g: app.liverelay.core.sim.SimGift, n: Long) = GiftLine("${g.id}", g.name, SimFactory.picture(g), n, g.coins)
private fun faces(vararg names: String) = names.mapIndexed { i, n -> Place("f$i", n, 900L - i * 60) }
/** One pop-up of every kind, always with invented names. */
private fun example(k: AlertKind): AlertCard { fun card(name: String, vararg g: GiftLine) = AlertCard("s$k", k, name, null, g.toList())
    fun show(s: Show) = AlertCard("s$k", k, s.who?.name.orEmpty(), null, show = s)
    fun p(id: Int, n: String, v: Long) = Place("$id", n, v)
    return when (k) {
        AlertKind.GIFT -> card("Ali", line(SimFactory.ROSE, 5)); AlertKind.BIG_GIFT -> card("Farah", line(SimFactory.LION, 1)); AlertKind.COMBO -> card("Ali", line(SimFactory.ROSE, 24)).copy(count = 24, lasts = 20_000)
        AlertKind.TOP -> show(Duel(1, p(1, "Ali", 140), p(2, "Farah", 110), 40, needs = 31, id = 1)); AlertKind.TAPPER -> show(Lead(p(1, "Farah", 2_916), p(2, "Danish", 2_900), 2_540, needs = 17, id = 1)); AlertKind.TAPS -> show(Step(p(3, "Mira", 1_500), 1_500, 1))
        AlertKind.GOAL -> show(GoalShow(9_120, 10_000, 20_000, 10_000, faces("Farah", "Danish", "Mira"), 27, 1)); AlertKind.PLAYER -> card("Danial").copy(queue = PlayerQueue(listOf(Waiting("1", "Danial"), Waiting("2", "Siti", true), Waiting("3", "Hafiz"))))
        AlertKind.GUEST -> card("Dato Amir"); AlertKind.SUPER_HERE -> card("Farah").copy(level = 34); AlertKind.MOD_HERE -> card("Siti").copy(level = 23); AlertKind.FAN_HERE -> card("Danish").copy(level = 11)
        AlertKind.SUBSCRIBE -> card("Raj"); AlertKind.SUPER_FAN -> card("Mei Ling"); else -> card("Aina") } }
/** The moment of a film that says most. */
private fun moment(k: AlertKind) = when (k) { AlertKind.TOP -> 0.42f; AlertKind.TAPPER -> 0.64f; AlertKind.TAPS -> 0.55f; AlertKind.GOAL -> 0.6f; AlertKind.COMBO -> 0.6f; else -> 0.999f }

/** The pop-up of one kind, as large as there is room. */
@Composable fun AlertPicture(kind: AlertKind, modifier: Modifier = Modifier, frame: Dp = 0.dp) = GameScreen(modifier.clearAndSetSemantics {}, frame) { val c = remember(kind) { example(kind) }; val high = PopupGeometry.height(c, false, 330f).first; val k = minOf(maxWidth.value / 352f, maxHeight.value / (high + 14f))
    if (k > 0f) Shrunk(k) { Box(Modifier.requiredSize(330.dp, high.dp)) { PopupStack(listOf(c), PopupSize.MEDIUM, false, false, Modifier.fillMaxWidth(), still = moment(kind)) } } }

/** The same with a round button on it that plays it on the real screen. */
@Composable fun PlayPicture(kind: AlertKind, about: String, enabled: Boolean, modifier: Modifier = Modifier, faint: Boolean = false, play: () -> Unit) = Box(modifier.clip(RoundedCornerShape(14.dp)).clickable(enabled, onClickLabel = about, role = Role.Button, onClick = play).semantics { contentDescription = about }, propagateMinConstraints = true) { AlertPicture(kind, Modifier)
    if (faint) Box(Modifier.background(C.raised.copy(alpha = 0.55f)))
    Box(Modifier.padding(6.dp), Alignment.BottomEnd) { Box(Modifier.size(26.dp).background(Color.White.copy(alpha = if (enabled) 0.94f else 0.5f), CircleShape), Alignment.Center) { Icon(Icons.PlayArrow, null, Modifier.size(14.dp), tint = Color(0xFF1056EE)) } } }

val PLACES = listOf("Top left" to PopupPlace(0f, 0f), "Top middle" to PopupPlace(0.5f, 0f), "Top right" to PopupPlace(1f, 0f), "Middle" to PopupPlace(0.5f, 0.5f), "Bottom left" to PopupPlace(0f, 1f), "Bottom middle" to PopupPlace(0.5f, 1f), "Bottom right" to PopupPlace(1f, 1f))

/** One place that can be chosen on a small screen. */
@Composable private fun Spot(about: String, x: Float, y: Float, w: Float, h: Float, pick: () -> Unit) = Box(Modifier.fillMaxSize(), Alignment.TopStart) { Box(Modifier.offset(x.dp, y.dp).size(w.dp, h.dp).clip(RoundedCornerShape(9.dp)).drawBehind { drawRoundRect(Color(0x26000000), cornerRadius = CornerRadius(9.dp.toPx())); drawRoundRect(Color.White.copy(alpha = 0.8f), cornerRadius = CornerRadius(9.dp.toPx()), style = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))) }.clickable(onClickLabel = about, role = Role.Button, onClick = pick).semantics { contentDescription = about }) }

/** A screen of [area] units on which the place of the pop-ups is chosen by pressing it. The pop-up there is as large as a real one. */
@Composable fun PlaceScreen(area: Pair<Float, Float>, wide: Boolean, at: PopupPlace, size: PopupSize, modifier: Modifier = Modifier, set: (PopupPlace) -> Unit) = GameScreen(modifier.aspectRatio(area.first / area.second)) { val (aw, ah) = area; val k = maxWidth.value / aw; val pw = PopupGeometry.width(aw, wide, size); val card = PopupGeometry.card(wide, size)
    fun spot(p: PopupPlace): Pair<Float, Float> { val (x, y) = PopupGeometry.offset(p, aw, ah, pw, card); return x to if (PopupGeometry.fromBottom(p)) ah - y - card else y }
    // The three at the top would lie on each other where the pop-up is nearly as wide as the screen.
    val narrow = pw > aw * 0.6f; PLACES.filter { !narrow || it.second.x == 0.5f }.forEach { (n, p) -> if (p != at) { val (x, y) = spot(p); val tall = maxOf(card * k, 30f); Spot(n, x * k, (y * k - (tall - card * k) / 2).coerceIn(0f, ah * k - tall), pw * k, tall) { set(p) } } }
    val (x, y) = spot(at); val c = remember { example(AlertKind.GIFT) }; Box(Modifier.fillMaxSize().clearAndSetSemantics {}, Alignment.TopStart) { Shrunk(k) { Box(Modifier.offset(x.dp, y.dp).width(pw.dp)) { PopupStack(listOf(c), size, wide, false, Modifier.fillMaxWidth(), still = 0.999f) } } } }

private val SAID = listOf("Aina" to "hi abang", "Raj" to "gg", "Jun" to "next saya?", "Budi" to "salam dari Jakarta").mapIndexed { i, (n, t) -> ChatLine("$i", n, null, t) }
/** The comments and a highlighted one on a phone held sideways. [place] lets the height be chosen by pressing it. */
@Composable fun CommentsScreen(c: ChatConfig, lines: Boolean, card: Boolean, modifier: Modifier = Modifier, place: ((Float) -> Unit)? = null) = GameScreen(modifier.aspectRatio(20f / 10.2f)) { val aw = 760f; val ah = 760f * 10.2f / 20; val k = maxWidth.value / aw * 1.18f; val scale = ChatGeometry.scale(c, true); val w = aw / 1.18f; val h = ah / 1.18f
    val at = if (place == null) c.sideways else c.upright; val (x, y) = ChatGeometry.offset(at, w, h, scale); val example = remember { CommentCard("e", "Siti", null, "Bang, kalau MVP dapat main lagi kan?") }
    if (place != null) listOf("Top" to 0f, "Middle" to 0.5f, "Bottom" to 1f).forEach { (n, v) -> if (kotlin.math.abs(v - at.y) > 0.12f) Spot(n, 6f, 6f + v * (maxHeight.value - 12f - 44f), 190f * k * 1.3f, 44f) { place(v) } }
    Box(Modifier.fillMaxSize().clearAndSetSemantics {}, Alignment.TopStart) { Shrunk(k) { Box(Modifier.offset(x.dp, y.dp)) {
        ChatLines(if (lines) ChatView(SAID) else null, c, true, Modifier.offset(y = if (lines) ((ChatGeometry.EDGE + ChatGeometry.BAR + 6) * scale).dp else 0.dp), example.takeIf { card }, true); if (lines) ChatBar(ChatView(SAID, likes = 7_914, viewers = 31), c, true) } } } }
