package app.liverelay.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/*
 * Clear glass, for everything that stands above the game or TikTok. Android lets no app see what is under its own window,
 * so nothing can be bent here: the glass is painted. It has no colour of its own, only a breath of grey. What kind of
 * pop-up it is, the rim, the icon and the number say. Letters are white with a dark edge, readable on snow and at night.
 */

/** How much grey is in it. More inside LiveRelay, where the words of a page would show through. */
internal val LocalSmoke = staticCompositionLocalOf { 0.46f }
/** On clear glass nothing depends on the light or dark look of the app. */
internal object Ink { val soft = Color(0xFFE4EAF5); val blue = Color(0xFF9CCBFF); val gold = Color(0xFFFFD45E); val orange = Color(0xFFFFB45E); val violet = Color(0xFFC9B8FF); val edge = Color(0xFF0B0D12) }

/** The bright places of the rim, going round from the right: where the light falls in, and where it leaves. */
private val LIGHT = listOf(0f to 0.35f, 0.111f to 1f, 0.208f to 0.85f, 0.361f to 0.25f, 0.583f to 1f, 0.694f to 0.95f, 0.847f to 0.28f, 1f to 0.35f)

/** [rim]: the colour of the kind. White is plain glass. */
internal fun Modifier.clear(radius: Dp, smoke: Float, rim: Color = Color.White, width: Dp = 1.3.dp) = drawWithCache { val g = ClearGlass(size, radius.toPx(), smoke, rim, width.toPx(), 1.dp.toPx()); onDrawBehind { g.draw(this) } }
/** One piece of it. [line]: how thick the rim is. [px]: one point. */
internal class ClearGlass(private val size: Size, radius: Float, smoke: Float, private val rim: Color, private val line: Float, private val px: Float) {
    private val r = radius.coerceAtMost(size.minDimension / 2); private val round = CornerRadius(r); private val plain = rim == Color.White; private val body = Color(0xFF121212).copy(alpha = smoke)
    private val light = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.30f), 0.30f to Color.White.copy(alpha = 0.07f), 0.62f to Color.White.copy(alpha = 0.02f), 1f to Color.White.copy(alpha = 0.16f), startY = 0f, endY = size.height)
    private val around = Brush.sweepGradient(*LIGHT.map { (at, a) -> at to if (plain) Color.White.copy(alpha = a) else lerp(rim, Color.White, ((a - 0.4f) * 0.75f).coerceIn(0f, 0.45f)).copy(alpha = 0.82f + 0.18f * a) }.toTypedArray(), center = Offset(size.width / 2, size.height / 2))
    fun draw(on: DrawScope, alpha: Float = 1f) = with(on) { val all = this@ClearGlass.size
        fun ring(w: Float, inset: Float, c: Color) = drawRoundRect(c, Offset(inset, inset), Size(all.width - 2 * inset, all.height - 2 * inset), CornerRadius((r - inset).coerceAtLeast(0f)), Stroke(w), alpha)
        for (i in 1..3) drawRoundRect(Color.Black.copy(alpha = 0.06f), Offset(-i * px, -i * px + 2 * px), Size(all.width + 2 * i * px, all.height + 2 * i * px), CornerRadius(r + i * px), Stroke(2 * i * px), alpha)
        drawRoundRect(body, Offset.Zero, all, round, alpha = alpha); drawRoundRect(light, Offset.Zero, all, round, alpha = alpha)
        if (!plain) { ring(9 * px, 4.5f * px, rim.copy(alpha = 0.13f)); ring(4 * px, 2 * px, rim.copy(alpha = 0.26f)) }
        ring(px, line + px / 2, Color.Black.copy(alpha = 0.16f)); drawRoundRect(around, Offset(line / 2, line / 2), Size(all.width - line, all.height - line), CornerRadius((r - line / 2).coerceAtLeast(0f)), alpha, Stroke(line)) }
}

/** One light that runs over the glass when it appears. */
@Composable internal fun Modifier.gleam(radius: Dp): Modifier { val run = remember { Animatable(0f) }; LaunchedEffect(Unit) { run.animateTo(1f, tween(760, 170, FastOutSlowInEasing)) }
    return drawWithCache { val r = radius.toPx().coerceAtMost(size.minDimension / 2); val round = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(r))) }; val half = 26.dp.toPx() + size.height * 0.3f; val lean = size.height * 0.2f
        val light = Brush.linearGradient(0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.5f), 1f to Color.Transparent, start = Offset(-half, -lean), end = Offset(half, lean))
        onDrawWithContent { drawContent(); val f = run.value; if (f > 0f && f < 1f) clipPath(round) { val x = -half * 1.5f + f * (size.width + 3 * half); translate(x) { drawRect(light, Offset(-half * 1.5f, 0f), Size(half * 3, size.height)) } } } } }

/** White letters with a dark edge around them. The edge is a second drawing of the same words, which nobody has to be told about. */
@Composable internal fun Clearly(text: String, modifier: Modifier = Modifier, color: Color = Color.White, style: TextStyle = LocalTextStyle.current, weight: FontWeight? = null, lines: Int = 1, align: TextAlign? = null, edge: Dp = 2.2.dp) { val d = LocalDensity.current; val s = LocalTextStyle.current.merge(style).let { if (weight == null) it else it.copy(fontWeight = weight) }
    val dark = remember(s, d, edge) { with(d) { s.copy(drawStyle = Stroke(edge.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round), shadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 1.dp.toPx()), 4.dp.toPx())) } }
    Box(modifier, propagateMinConstraints = true) { Text(text, Modifier.clearAndSetSemantics {}, Ink.edge.copy(alpha = 0.86f), textAlign = align, maxLines = lines, softWrap = lines > 1, overflow = TextOverflow.Ellipsis, style = dark)
        Text(text, color = color, textAlign = align, maxLines = lines, softWrap = lines > 1, overflow = TextOverflow.Ellipsis, style = s) } }
