package app.liverelay.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.MultiParagraph
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liverelay.core.alerts.AlertConfig
import app.liverelay.core.alerts.PopupSize
import app.liverelay.core.donations.*
import java.io.File

/** Sizes and place of a donation, in density-independent pixels: a picture and two lines, with nothing behind them. */
object DonationGeometry {
    fun width(screen: Float, wide: Boolean, size: PopupSize) = ((if (wide) 350f else 330f) * size.scale).coerceAtMost(screen - 2 * PopupGeometry.MARGIN)
    /** About as high as one with a picture and a short message. */
    fun height(size: PopupSize) = 235f * size.scale
    /** While a highlighted comment is up, a donation is only its words, and stands where the comment is not. */
    private fun words(wide: Boolean, size: PopupSize) = (if (wide) 66f else 96f) * size.scale
    /** Distance from the top. Sideways a game is played: there it is always at the top in the middle, below the score and one pop-up. [comment]: the place of the comment that is up. */
    fun top(look: DonationLook, comment: Float?, wide: Boolean, areaHeight: Float, size: PopupSize): Float = PopupGeometry.MARGIN + when {
        comment != null -> if (comment < 0.35f) (areaHeight - words(wide, size)) * 0.8f else 0f
        wide -> 40f * size.scale
        else -> look.place.coerceIn(0f, 1f) * (areaHeight - height(size) - 2 * PopupGeometry.MARGIN).coerceAtLeast(0f) }
    /** How many pop-ups have room beside a donation: above it, or below it where they stand at the bottom. [comment] as in [top]. */
    fun beside(a: AlertConfig, comment: Float?, wide: Boolean, areaWidth: Float, areaHeight: Float): Int {
        val size = a.popup.size; val s = size.scale; val at = a.popup.place(wide); val most = if (wide) 2 else 3; val card = PopupGeometry.card(wide, size); val gap = PopupGeometry.GAP * s
        val w = PopupGeometry.width(areaWidth, wide, size); val (x, y) = PopupGeometry.offset(at, areaWidth, areaHeight, w, card); val own = width(areaWidth, wide, size); val left = (areaWidth - own) / 2
        if (x + w <= left || x >= left + own) return most
        // The picture has a see-through edge of its own.
        val from = top(a.donations, comment, wide, areaHeight, size); val start = from + (if (comment == null) 8f * s else 0f); val end = from + if (comment != null) words(wide, size) else if (wide) 140f * s else height(size)
        val room = if (PopupGeometry.fromBottom(at)) { val bottom = areaHeight - y; if (bottom <= start) return most; bottom - end } else { if (y >= end) return most; start - y }
        // Upright a ranking is higher than the others. It may come at any time, so there is room for one of them.
        return ((room - (if (wide) 0f else 46f * s) + gap) / (card + gap)).toInt().coerceIn(if (room >= card) 1 else 0, most)
    }
}

private val DARK = Color(0xFF0A1220)

/** Letters that can be read on any picture: white or coloured with a dark edge around them. Drawn by hand, because Text cuts off the edge below the last line as soon as a name is too long. */
@Composable private fun Outlined(text: AnnotatedString, size: TextUnit, line: TextUnit, weight: FontWeight, edge: Float, lines: Int, modifier: Modifier = Modifier) {
    val style = TextStyle(color = Color.White, fontSize = size, lineHeight = line, fontWeight = weight, textAlign = TextAlign.Center); val px = with(LocalDensity.current) { edge.dp.toPx() }
    val measurer = rememberTextMeasurer(); var drawn by remember { mutableStateOf<Pair<MultiParagraph, MultiParagraph>?>(null) }; val round = Stroke(px, join = StrokeJoin.Round)
    Layout({}, modifier.semantics { this.text = text }.drawBehind { drawn?.let { (edges, letters) -> edges.paint(drawContext.canvas, DARK, drawStyle = round); letters.paint(drawContext.canvas, Color.White, drawStyle = Fill) } }) { _, c ->
        fun put(t: AnnotatedString, s: TextStyle) = measurer.measure(t, s, TextOverflow.Ellipsis, maxLines = lines, constraints = Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth))
        val letters = put(text, style); drawn = put(AnnotatedString(text.text), style.copy(color = DARK, drawStyle = round)).multiParagraph to letters.multiParagraph; layout(c.maxWidth, letters.size.height) {} }
}

/** Who gave how much and what they wrote. [compact]: without a picture, because a highlighted comment needs the room. */
@Composable fun DonationOverlay(c: DonationCard, look: DonationLook, volume: Int, size: PopupSize, wide: Boolean, compact: Boolean, videoEnded: (String?) -> Unit, modifier: Modifier = Modifier) = Scaled(size) { key(c.id) {
    val host = LocalHost.current; val seen = remember { Animatable(0f) }; LaunchedEffect(Unit) { seen.animateTo(1f, tween(220)) }
    Column(modifier.graphicsLayer { alpha = seen.value; val s = 0.9f + 0.1f * seen.value; scaleX = s; scaleY = s }, horizontalAlignment = Alignment.CenterHorizontally) {
        val video = c.video
        if (video != null) host.Video(video, volume, videoEnded, Modifier.padding(bottom = 6.dp).fillMaxWidth(if (wide) 0.72f else 1f).aspectRatio(16f / 9).clip(RoundedCornerShape(14.dp)))
        else if (!compact) DonationImage(look, wide, Modifier.padding(bottom = if (wide) 0.dp else 2.dp))
        Outlined(buildAnnotatedString { withStyle(SpanStyle(Color(look.color.rgb))) { append(c.amount) }; append(" from "); withStyle(SpanStyle(Color(look.color.rgb))) { append(c.name) } }, if (wide) 18.sp else 23.sp, if (wide) 23.sp else 29.sp, FontWeight.ExtraBold, if (wide) 4f else 5f, if (wide) 1 else 2)
        if (c.message.isNotEmpty()) Outlined(AnnotatedString(c.message), if (wide) 14.5.sp else 18.sp, if (wide) 19.sp else 24.sp, FontWeight.Bold, if (wide) 3.5f else 4.5f, if (wide) 2 else 3, Modifier.padding(top = 1.dp))
        if (c.test) Outlined(AnnotatedString("Test"), 12.sp, 16.sp, FontWeight.Bold, 3f, 1)
    }
} }

/** The boy when the phone is upright, the words when it is held sideways, unless the streamer chose one of them or an own picture. */
@Composable private fun DonationImage(look: DonationLook, wide: Boolean, modifier: Modifier) { val host = LocalHost.current
    val kind = when (look.picture) { DonationPicture.AUTO -> if (wide) DonationPicture.WORDS else DonationPicture.BOY; DonationPicture.OWN -> if (remember(look.own) { File(look.own).isFile }) DonationPicture.OWN else DonationPicture.BOY; else -> look.picture }
    val high = when (kind) { DonationPicture.NONE -> return; DonationPicture.BOY -> if (wide) 100 else 156; DonationPicture.WORDS -> if (wide) 72 else 112; else -> if (wide) 84 else 130 }
    val name = when (kind) { DonationPicture.BOY -> "/liverelay/boy.gif"; DonationPicture.WORDS -> "/liverelay/words.gif"; else -> look.own }
    host.Moving(name, { if (kind == DonationPicture.OWN) File(name).readBytes() else DonationLook::class.java.getResourceAsStream(name)?.use { it.readBytes() } }, modifier.fillMaxWidth().height(high.dp)) }
