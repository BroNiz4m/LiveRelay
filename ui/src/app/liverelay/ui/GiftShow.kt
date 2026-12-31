package app.liverelay.ui

import androidx.compose.foundation.Canvas as Drawing
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.liverelay.core.alerts.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.*

/**
 * A gift comes up large, glows in its own colour and throws sparks, then takes its place in the pop-up, and only then the
 * name can be read. The many cheap ones only make a short jump, so that nobody waits for a name. Everything is made from the gift's picture: TikTok's own animation
 * is not used. It is drawn over the pop-up and under it, never above it, because a pop-up may stand at the very edge.
 */
internal class GiftPlay(val scene: GiftScene, val lands: Boolean) {
    /** How far it is, in milliseconds. Read only while drawing, so that a picture of it costs no new layout. */
    var ms by mutableFloatStateOf(0f)
    var picture by mutableStateOf<ImageBitmap?>(null)
    /** The colour of the gift, and what is drawn in it, once its picture is there. */
    var art by mutableStateOf<GiftArt?>(null)
    val tone get() = art?.tone
    val total = scene.length + if (scene.tier == 3) SHINE else REST
    /** 0 while the picture is large, 1 when it has arrived. */
    val landed get() = out(((ms - scene.large) / scene.landing).coerceIn(0f, 1f))
    /** How much can be read of what the pop-up says. */
    val words get() = if (lands) ((ms - scene.large - scene.landing * 0.55f) / if (scene.small) 110 else 220).coerceIn(0f, 1f) else 1f
    val over get() = ms >= total
}
private const val SHINE = 1_300L
/** For the last letters and sparks. */
private const val REST = 350L
/** So long it waits for the picture. Without internet a plain gift does it. */
private const val PATIENCE = 700L; private const val SHORT = 180L
private val PLAIN = Color(0xFF0F55EE); private val PAPER_GOLD = Color(0xFFFFC83C)

/** [still]: a fixed moment from 0 to 1, for pictures. */
@Composable internal fun giftPlay(c: AlertCard, still: Float? = null): GiftPlay? {
    val s = c.scene ?: return null
    val play = remember(c.id, s.id) { GiftPlay(s, c.kind != AlertKind.COMBO).apply { still?.let { ms = it * total } } }
    val picture = rememberUpdatedState(picture(s.icon)); val phone = LocalHost.current.isPhone
    LaunchedEffect(play) {
        suspend fun take() { val i = snapshotFlow { picture.value }.first { it != null }!!; val a = withContext(Dispatchers.Default) { GiftArt(giftTone(i), s.tier) }; play.picture = i; play.art = a }
        if (still != null) { if (s.icon != null) take(); return@LaunchedEffect }
        if (s.icon != null) withTimeoutOrNull(if (s.small) SHORT else PATIENCE) { take() }; if (play.art == null) play.art = withContext(Dispatchers.Default) { GiftArt(PLAIN, s.tier) }
        if (coroutineContext[MotionDurationScale]?.scaleFactor != 0f) { val begin = withFrameMillis { it }; var last = -100L
            // A phone may be busy with a game and the LIVE: thirty pictures a second, as in a video, also on a screen that could show 120.
            while (true) { val now = withFrameMillis { it } - begin; if (now >= play.total) break; if (now - last >= if (phone) 30 else 15) { play.ms = now.toFloat(); last = now } } }
        play.ms = play.total.toFloat()
    }
    return play
}

/** The colour that catches the eye in a picture: strong colours count, white and grey do not. */
internal fun giftTone(i: ImageBitmap): Color { val w = i.width; val h = i.height; if (w == 0 || h == 0) return PLAIN; val px = IntArray(w * h); i.readPixels(px); var r = 0f; var g = 0f; var b = 0f; var sum = 0f
    for (y in 0 until 40) for (x in 0 until 40) { val p = px[(y * h / 40) * w + x * w / 40]; val a = (p ushr 24) / 255f; val pr = p shr 16 and 255; val pg = p shr 8 and 255; val pb = p and 255; val s = (max(pr, max(pg, pb)) - min(pr, min(pg, pb))) / 255f * a; val k = s * s; r += pr * k; g += pg * k; b += pb * k; sum += k }
    return if (sum < 4f) PLAIN else Color(r / sum / 255, g / sum / 255, b / sum / 255) }
/** The same colour dark or light enough to be read on [back]. */
internal fun readable(tone: Color, back: Color): Color { val to = if (back.luminance() > 0.4f) Color.Black else Color.White; val b = back.luminance() + 0.05f
    for (i in 0..18) { val c = lerp(tone, to, i * 0.05f); val l = c.luminance() + 0.05f; if (max(l, b) / min(l, b) >= 4.5f) return c }; return to }

private class Spark(val at: Float, val dx: Float, val dy: Float, val life: Float, val size: Float, val look: Int, val turn: Float)
private fun sparks(tier: Int, wide: Boolean): List<Spark> { val r = java.util.Random(77L + tier); val n = if (wide) 12 else 16
    return (0 until tier).flatMap { burst -> List(n + tier * 2) { val a = r.nextFloat() * 6.2832f; val far = 0.45f + r.nextFloat() * 0.55f; Spark(BURSTS[burst] + r.nextFloat() * 60, cos(a) * far, sin(a) * far, 700 + r.nextFloat() * 500, 3.5f + r.nextFloat() * 4 + tier * 0.5f, r.nextInt(10), r.nextFloat() * 240 - 120) } } }
private val BURSTS = floatArrayOf(200f, 780f, 1_380f)
/** Beams and stars, drawn once for a gift and then only moved: shapes that are worked out anew for every picture are hard work for a phone. */
internal class GiftArt(val tone: Color, tier: Int) {
    val pale = lerp(tone, Color.White, 0.35f); val stars = listOf(tone, pale, Color.White, PAPER_GOLD).map { c -> image(2 * STAR) { drawPath(star(), c) } }
    val beams = if (tier <= 1) null else image(2 * BEAM) { val n = if (tier == 3) 14 else 10; val wedge = Path().apply { moveTo(BEAM * 0.2f, -1.6f); lineTo(BEAM * 1f, -BEAM * 0.08f); lineTo(BEAM * 1f, BEAM * 0.08f); lineTo(BEAM * 0.2f, 1.6f); close() }
        for (i in 0 until n) rotate(i * 360f / n, Offset.Zero) { drawPath(wedge, lerp(tone, Color.White, if (i % 2 == 0) 0.65f else 0.3f), 0.66f) }
        drawCircle(Brush.radialGradient(0.2f to Color.Black, 1f to Color.Transparent, center = Offset.Zero, radius = BEAM.toFloat()), BEAM * 1.5f, Offset.Zero, blendMode = BlendMode.DstIn) }
    // Around 0,0 and one point large, to be stretched as needed.
    val glow = Brush.radialGradient(0.15f to pale.copy(alpha = 0.75f), 0.6f to tone.copy(alpha = 0.34f), 1f to tone.copy(alpha = 0f), center = Offset.Zero, radius = 1f)
    val shine = Brush.linearGradient(0f to pale.copy(alpha = 0f), 0.5f to pale.copy(alpha = 0.5f), 1f to pale.copy(alpha = 0f), start = Offset(-1f, 0f), end = Offset(1f, 0f))
    companion object { const val STAR = 24; const val BEAM = 160
        private fun star() = Path().apply { for (i in 0 until 8) { val a = i * PI.toFloat() / 4; val d = STAR * if (i % 2 == 0) 1f else 0.32f; if (i == 0) moveTo(d, 0f) else lineTo(cos(a) * d, sin(a) * d) }; close() }
        /** With 0,0 in the middle. */
        private fun image(size: Int, draw: DrawScope.() -> Unit) = ImageBitmap(size, size).also { i -> CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(i), Size(size.toFloat(), size.toFloat())) { translate(size / 2f, size / 2f, draw) } } }
}

@Composable internal fun GiftShow(play: GiftPlay, kind: AlertKind, wide: Boolean, up: Boolean, modifier: Modifier = Modifier) {
    val plain = rememberVectorPainter(Icons.CardGiftcard); val tier = play.scene.tier; val sparks = remember(play, wide) { sparks(tier, wide) }; val round = remember { Path() }; val art = play.art
    val act = play.scene.act?.let(Act::of); val easel = rememberEasel(gift = play.picture)
    if (art == null || play.over) return
    if (act != null) { Drawing(modifier) { own(play, act, easel, PopupGeometry.height(kind, wide).dp.toPx(), PopupGeometry.gift(tier, wide).dp.toPx(), (if (wide) 26 else 36).dp.toPx(), (if (wide) 24 else 32).dp.toPx(), up) }; return }
    Drawing(modifier) { val t = play.ms; val f = play.landed; val card = PopupGeometry.height(kind, wide).dp.toPx(); val large = PopupGeometry.gift(tier, wide).dp.toPx(); val small = (if (wide) 26 else 36).dp.toPx(); fun edge(y: Float) = if (up) size.height - y else y
        // Hanging from the pop-up, as far down as it takes to be seen whole, and then to where the picture belongs.
        val middle = Offset(size.width / 2, edge(max(large * 0.62f, card / 2))); val home = Offset((if (wide) 24 else 32).dp.toPx(), edge(card / 2)); val at = lerp(middle, home, f)
        val p = (t / if (tier == 0) 190 else 300).coerceIn(0f, 1f) - 1; val pop = (1 + 2.2f * p * p * p + 1.2f * p * p).coerceAtLeast(0f); val beat = 1 + 0.07f * sin(max(0f, t - 300) / 1000 * 10.7f) * (1 - f); val z = (large + (small - large) * f) * pop * beat; val begin = (t / if (tier == 0) 120 else 260).coerceIn(0f, 1f)
        if (f < 1f) { val above = if (up) size.height - at.y else at.y
            val r = min(z * 0.95f, above * 1.08f); if (r > 1f) withTransform({ translate(at.x, at.y); scale(r, r, Offset.Zero) }) { drawCircle(art.glow, 1f, Offset.Zero, alpha = begin * (1 - f)) }
            // Turning beams, squeezed so that they end where the window ends: above and below there may be different room.
            art.beams?.let { i -> val long = z * if (tier == 3) 1.3f else 1.05f; val x = min(long, size.width / 2); for (lower in 0..1) { val y = min(long, if (lower == 1) size.height - at.y else at.y); if (y > 1f) clipRect(0f, if (lower == 1) at.y else 0f, size.width, if (lower == 1) size.height else at.y) {
                withTransform({ translate(at.x, at.y); scale(x / GiftArt.BEAM, y / GiftArt.BEAM, Offset.Zero); rotate(t / 1_500 * 57.2958f, Offset.Zero) }) { drawImage(i, Offset(-GiftArt.BEAM.toFloat(), -GiftArt.BEAM.toFloat()), begin * (1 - f)) } } } } }
        for (b in 0 until tier) { val w = (t - BURSTS[b]) / 560; if (w > 0f && w < 1f) drawCircle(art.pale, large * (0.42f + w * (0.3f + 0.08f * tier)), middle, alpha = (1 - w) * 0.8f, style = Stroke((3 * (1 - w) + 0.6f).dp.toPx())) }
        if (f < 1f && z > 1f) { val fade = if (play.lands) 1f else 1 - f; val i = play.picture; val k = if (i == null) z * 0.75f else z / max(i.width, i.height); val w = if (i == null) k else i.width * k; val h = if (i == null) k else i.height * k
            if (i != null) drawImage(i, IntOffset.Zero, IntSize(i.width, i.height), IntOffset((at.x - w / 2).roundToInt(), (at.y - h / 2).roundToInt()), IntSize(w.roundToInt(), h.roundToInt()), alpha = fade, filterQuality = FilterQuality.Medium)
            else translate(at.x - w / 2, at.y - h / 2) { with(plain) { draw(Size(w, h), fade, ColorFilter.tint(Color.White)) } } }
        for (s in sparks) { val u = (t - s.at) / s.life; if (u <= 0f || u >= 1f) continue; val go = 1 - (1 - u) * (1 - u); val x = middle.x + s.dx * go * (size.width / 2 - 6.dp.toPx()); val y = middle.y + s.dy * go * ((if (s.dy > 0) size.height - middle.y else middle.y) - 5.dp.toPx())
            val ink = if (s.look < 4) 0 else if (s.look < 6) 1 else if (tier == 3 && s.look == 9) 3 else 2; val q = s.size.dp.toPx() * (1 - 0.4f * u); val alpha = 1 - u * u
            if (s.look % 3 != 0) withTransform({ translate(x, y); rotate(s.turn * u, Offset.Zero); scale(q / GiftArt.STAR, q / GiftArt.STAR, Offset.Zero) }) { drawImage(art.stars[ink], Offset(-GiftArt.STAR.toFloat(), -GiftArt.STAR.toFloat()), alpha) } else drawCircle(if (ink == 0) art.tone else if (ink == 1) art.pale else if (ink == 3) PAPER_GOLD else Color.White, q * 0.38f, Offset(x, y), alpha) }
        // At last a light runs once over the dearest ones.
        val w = (t - play.scene.length) / SHINE; if (tier == 3 && play.lands && w > 0f && w < 1f) { val top = if (up) size.height - card else 0f; val half = 34.dp.toPx(); round.rewind(); round.addRoundRect(RoundRect(Rect(0f, top, size.width, top + card), CornerRadius(corner(wide).toPx())))
            clipPath(round) { withTransform({ translate(-half + w * (size.width + 2 * half), top); scale(half, 1f, Offset.Zero) }) { drawRect(art.shine, Offset(-1f, 0f), Size(2f, card)) } } }
    }
}
/** One of the gifts that move in a way of their own. [large]: its picture, [small]: when it has landed at [home]. */
private fun DrawScope.own(play: GiftPlay, act: Act, e: Easel, card: Float, large: Float, small: Float, home: Float, up: Boolean) { val t = play.ms; val len = play.scene.large.toFloat(); val f = io(cl((t - len) / play.scene.landing)); val k = large / Act.BIG; val y = max(large * 0.62f, card / 2).let { if (up) size.height - it else it }; val end = if (up) size.height - card / 2 else card / 2
    // Its own drawing has the picture at 380,96. The last pictures are on the way to the place in the pop-up.
    fun around(paint: Easel.() -> Unit) = withTransform({ translate(size.width / 2, y); scale(k, k, Offset.Zero); translate(-Act.CX, -Act.CY) }) { e.draw(this, paint) }
    around { if (f < 1f) glow(this, Act.CX, Act.CY, 100f, act.tone, (1 - f) * cl(t / 300) * 0.75f); act.behind(this, t) }
    if (f < 1f) { val p = act.at(min(t, len)); withTransform({ translate(mix(size.width / 2 + p.x * k, home, f), mix(y + p.y * k, end, f) - sin(f * PIF) * 16 * k); }) { e.draw(this) { pic(this, 0f, 0f, mix(p.z * k, small, f), mix(p.r, 0f, f), mix(p.sx, 1f, f), mix(p.sy, 1f, f)) } } }
    around { act.front(this, t) } }
private fun lerp(a: Offset, b: Offset, f: Float) = Offset(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
