package app.liverelay.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import app.liverelay.core.alerts.Duel
import kotlin.math.*

/*
 * The knights that fight for a place among the first three gifters: what they do at which moment, and how they are drawn.
 * One unit is about a hundredth of a knight; feet at 0,0, looking to the right. See ThroneShow.kt for the pop-up itself.
 */

internal class Metal(val light: Color, val main: Color, val dark: Color, val pale: Color, /** Letters on it. */ val ink: Color)
/** Gold, silver and bronze. */
internal val METAL = listOf(Metal(Color(0xFFFFF3B8), Color(0xFFF9C638), Color(0xFFB97A08), Color(0xFFFFF8DF), Color(0xFF5A3600)), Metal(Color.White, Color(0xFFC4D0E2), Color(0xFF6D7F9C), Color(0xFFF3F7FD), Color(0xFF2C3B5C)), Metal(Color(0xFFFFDFBF), Color(0xFFDE9050), Color(0xFF8D4C1F), Color(0xFFFFF3E8), Color(0xFF4A2408)))
internal class Team(val main: Color, val deep: Color, val light: Color)
/** Who comes, and who is there. When the same two meet again both keep their colour. */
internal val BLUE = Team(Color(0xFF1FA8FF), Color(0xFF0B4FD6), Color(0xFF9ADCFF)); internal val RED = Team(Color(0xFFFF3F63), Color(0xFFB3123A), Color(0xFFFFB3C2))
private val INK = Color(0xFF18213F); private val STEEL = arrayOf(0f to Color.White, 0.42f to Color(0xFFCFD9E8), 1f to Color(0xFF7F8FAC))

internal fun part(v: Float) = v.coerceIn(0f, 1f)
internal fun mid(a: Float, b: Float, f: Float) = a + (b - a) * f
internal enum class Ease { IO, IN, OUT, BACK; operator fun invoke(x: Float) = when (this) { IO -> if (x < 0.5f) 2 * x * x else 1 - 2 * (1 - x) * (1 - x); IN -> x * x * x; OUT -> 1 - (1 - x) * (1 - x) * (1 - x); BACK -> 1 + 2.4f * (x - 1) * (x - 1) * (x - 1) + 1.4f * (x - 1) * (x - 1) } }

/** Hips, how far body and head lean, hand and sword, shield, both feet, and how high above the ground. Degrees and units. */
internal class Pose(var hx: Float = 0f, var hy: Float = -27f, var lean: Float = 0f, var head: Float = 0f, var ax: Float = 16f, var ay: Float = -34f, var sw: Float = -70f, var sx: Float = 11f, var sy: Float = -35f, var sr: Float = 0f, var f1: Float = -8f, var g1: Float = 0f, var f2: Float = 9f, var g2: Float = 0f, var lift: Float = 0f) {
    fun to(o: Pose, f: Float) = Pose(mid(hx, o.hx, f), mid(hy, o.hy, f), mid(lean, o.lean, f), mid(head, o.head, f), mid(ax, o.ax, f), mid(ay, o.ay, f), mid(sw, o.sw, f), mid(sx, o.sx, f), mid(sy, o.sy, f), mid(sr, o.sr, f), mid(f1, o.f1, f), mid(g1, o.g1, f), mid(f2, o.f2, f), mid(g2, o.g2, f), mid(lift, o.lift, f))
}
private val IDLE = Pose()
private val READY = Pose(hy = -23f, lean = 9f, head = -4f, ax = 13f, ay = -46f, sw = -48f, sx = 17f, sy = -36f, f1 = -14f, f2 = 13f)
private val WIND = Pose(hy = -24f, lean = -12f, head = 4f, ax = -12f, ay = -64f, sw = -140f, sx = 16f, sy = -38f, sr = 6f, f1 = -15f, f2 = 12f)
private val LEAP = Pose(hx = 2f, hy = -28f, lean = -14f, head = 8f, ax = -9f, ay = -72f, sw = -150f, sx = 16f, sy = -42f, sr = 10f, f1 = -14f, g1 = -6f, f2 = 12f, g2 = -10f, lift = 26f)
private val CLASH = Pose(hx = 4f, hy = -22f, lean = 16f, head = -8f, ax = 24f, ay = -47f, sw = -52f, sx = 12f, sy = -32f, f1 = -20f, f2 = 17f)
private val STRIKE = Pose(hx = 6f, hy = -19f, lean = 26f, head = -12f, ax = 33f, ay = -32f, sw = 18f, sx = 4f, sy = -32f, sr = -10f, f1 = -23f, f2 = 21f)
private val GUARD = Pose(hy = -23f, lean = -5f, ax = 10f, ay = -50f, sw = -95f, sx = 20f, sy = -44f, sr = -6f, f1 = -15f, f2 = 12f)
private val HIT = Pose(hx = -5f, hy = -25f, lean = -30f, head = -16f, ax = -14f, ay = -60f, sw = -125f, sx = 10f, sy = -52f, sr = -34f, f1 = -17f, f2 = 8f, g2 = -4f)
private val KNEEL = Pose(hx = -2f, hy = -15f, lean = 20f, head = 20f, ax = 19f, ay = -39f, sw = 90f, sx = -13f, sy = -21f, sr = -24f, f1 = -19f, g1 = -2f, f2 = 13f)
private val CHEER = Pose(hy = -28f, lean = -4f, head = -6f, ax = 12f, ay = -75f, sw = -82f, sx = 13f, sy = -34f, f1 = -10f, f2 = 10f)
private val MARCH = Pose(hy = -23f, lean = 9f, head = -4f, ax = 30f, ay = -42f, sw = -90f, sx = -10f, sy = -34f)
private val PLANT = Pose(hx = 3f, hy = -22f, lean = 12f, head = 2f, ax = 32f, ay = -40f, sw = -90f, sx = -10f, sy = -34f, f1 = -14f, f2 = 14f)
private val PROUD = Pose(hy = -28f, lean = -3f, head = -5f, ax = 26f, ay = -44f, sw = -90f, sx = -11f, sy = -34f, f1 = -10f, f2 = 10f)

/** Two equally long bones from one point to another that may be too far away. */
internal class Limb(val x0: Float, val y0: Float, x1: Float, y1: Float, l: Float, bend: Int) { val kx: Float; val ky: Float; val x: Float; val y: Float; /** Which way both bones point, in degrees. */ val upper: Float; val lower: Float
    init { var dx = x1 - x0; var dy = y1 - y0; var d = hypot(dx, dy).coerceAtLeast(0.01f); val m = 2 * l - 0.2f; if (d > m) { dx *= m / d; dy *= m / d; d = m }; val b = atan2(dy, dx) + bend * acos((d / (2 * l)).coerceIn(-1f, 1f)); kx = x0 + cos(b) * l; ky = y0 + sin(b) * l; x = x0 + dx; y = y0 + dy; upper = b / RAD; lower = atan2(y - ky, x - kx) / RAD } }
private const val RAD = PI.toFloat() / 180

internal class Knight(val x: Float, val p: Pose, val team: Team, val flip: Boolean = false) {
    var run = false; /** Kneels, with its eyes closed. */ var down = false; /** The sword glows. */ var hot = false; /** Carries a flag instead of a sword, so far unrolled. */ var flag = -1f
    private val b by lazy(LazyThreadSafetyMode.NONE) { Bones(p) }
    internal class Bones(p: Pose) { private val s = sin(p.lean * RAD); private val c = cos(p.lean * RAD); val nx = p.hx + s * 25; val ny = p.hy - c * 25; val h = p.lean * 0.6f + p.head; val hx = nx + sin(h * RAD) * 19; val hy = ny - cos(h * RAD) * 19; val arm = Limb(nx, ny + 5, p.ax, p.ay, 14f, 1); val tx = arm.x + cos(p.sw * RAD) * 47; val ty = arm.y + sin(p.sw * RAD) * 47 }
    val bones get() = b
    fun world(px: Float, py: Float) = Offset(x + if (flip) -px else px, py - p.lift)
    val tip get() = world(b.tx, b.ty); val hand get() = world(b.arm.x, b.arm.y)
    fun blade(f: Float) = world(mid(b.arm.x, b.tx, f), mid(b.arm.y, b.ty, f))
    /** Where a crown sits, and how it is turned. */
    val top get() = world(b.hx + sin(b.h * RAD) * 18, b.hy - cos(b.h * RAD) * 18); val turn get() = if (flip) -b.h else b.h
}

private class Key(val t: Int, val x: Float, val pose: Pose, val ease: Ease = Ease.IO)
/** What happens at which moment, in milliseconds. The one who comes from the left always wins: the coins have decided it. */
internal class Fight(val d: Duel) {
    val rank = d.rank; val empty = d.loser == null; val metal = METAL[rank - 1]; val length = d.length.toFloat(); private val quick = d.back || rank == 3
    val win = when { empty -> 760f; quick -> 1_900f; rank == 2 -> 2_600f; else -> 3_700f }
    val hits = when { empty -> floatArrayOf(); quick -> floatArrayOf(800f, 1_350f, 1_900f); rank == 2 -> floatArrayOf(750f, 1_350f, 1_950f, 2_600f); else -> floatArrayOf(900f, 1_500f, 2_050f, 2_350f, 2_650f, 3_700f) }
    /** Everything can be seen now, and it is over. For somebody who does not want animations. */
    val result = win + 900
    val left = if (d.back || empty) RED else BLUE; val right = if (d.back) BLUE else RED
    private val a = when { empty -> listOf(Key(0, -200f, MARCH), Key(430, -14f, MARCH, Ease.OUT), Key(520, -12f, PROUD), Key(640, -10f, PLANT, Ease.IN), Key(900, -10f, PLANT), Key(1_050, -10f, PROUD))
        quick -> listOf(Key(0, -215f, READY), Key(620, -54f, READY, Ease.OUT), Key(710, -44f, WIND), Key(800, -34f, CLASH, Ease.IN), Key(980, -46f, READY, Ease.OUT), Key(1_180, -46f, GUARD), Key(1_350, -43f, GUARD), Key(1_450, -54f, GUARD, Ease.OUT), Key(1_720, -48f, WIND), Key(1_900, -22f, STRIKE, Ease.IN), Key(2_080, -20f, STRIKE), Key(2_320, -14f, CHEER, Ease.BACK))
        rank == 2 -> listOf(Key(0, -215f, READY), Key(580, -56f, READY, Ease.OUT), Key(670, -44f, WIND), Key(750, -34f, CLASH, Ease.IN), Key(930, -46f, READY, Ease.OUT), Key(1_180, -46f, GUARD), Key(1_350, -43f, GUARD), Key(1_460, -56f, GUARD, Ease.OUT), Key(1_820, -44f, WIND), Key(1_950, -33f, CLASH, Ease.IN), Key(2_130, -48f, READY, Ease.OUT), Key(2_430, -46f, WIND), Key(2_600, -22f, STRIKE, Ease.IN), Key(2_800, -20f, STRIKE), Key(3_050, -14f, CHEER, Ease.BACK), Key(3_500, -14f, READY), Key(3_720, -14f, CHEER, Ease.BACK))
        else -> listOf(Key(0, -215f, READY), Key(680, -60f, READY, Ease.OUT), Key(810, -44f, WIND), Key(900, -34f, CLASH, Ease.IN), Key(1_080, -46f, READY, Ease.OUT), Key(1_320, -46f, GUARD), Key(1_500, -43f, GUARD), Key(1_610, -58f, GUARD, Ease.OUT), Key(1_900, -46f, WIND), Key(2_050, -33f, CLASH, Ease.IN), Key(2_350, -26f, CLASH), Key(2_650, -39f, CLASH), Key(2_900, -30f, CLASH), Key(3_040, -64f, READY, Ease.OUT), Key(3_280, -60f, READY), Key(3_560, -44f, LEAP, Ease.OUT), Key(3_700, -22f, STRIKE, Ease.IN), Key(3_920, -20f, STRIKE), Key(4_150, -16f, READY), Key(4_400, -12f, CHEER, Ease.BACK), Key(4_900, -12f, READY), Key(5_120, -12f, CHEER, Ease.BACK)) }
    private val b = when { empty -> emptyList()
        quick -> listOf(Key(0, 40f, IDLE), Key(520, 40f, READY), Key(710, 42f, WIND), Key(800, 34f, CLASH, Ease.IN), Key(980, 42f, READY, Ease.OUT), Key(1_210, 44f, WIND), Key(1_350, 24f, STRIKE, Ease.IN), Key(1_480, 28f, STRIKE), Key(1_700, 42f, GUARD, Ease.OUT), Key(1_900, 42f, GUARD), Key(1_980, 56f, HIT, Ease.OUT), Key(2_250, 72f, KNEEL))
        rank == 2 -> listOf(Key(0, 40f, IDLE), Key(480, 40f, READY), Key(670, 42f, WIND), Key(750, 34f, CLASH, Ease.IN), Key(930, 42f, READY, Ease.OUT), Key(1_220, 44f, WIND), Key(1_350, 24f, STRIKE, Ease.IN), Key(1_480, 28f, STRIKE), Key(1_680, 42f, READY, Ease.OUT), Key(1_830, 42f, WIND), Key(1_950, 33f, CLASH, Ease.IN), Key(2_130, 42f, READY, Ease.OUT), Key(2_400, 41f, GUARD), Key(2_600, 42f, GUARD), Key(2_680, 56f, HIT, Ease.OUT), Key(2_980, 72f, KNEEL))
        else -> listOf(Key(0, 40f, IDLE), Key(560, 40f, READY), Key(810, 42f, WIND), Key(900, 34f, CLASH, Ease.IN), Key(1_080, 42f, READY, Ease.OUT), Key(1_370, 44f, WIND), Key(1_500, 24f, STRIKE, Ease.IN), Key(1_630, 28f, STRIKE), Key(1_800, 42f, READY, Ease.OUT), Key(1_930, 42f, WIND), Key(2_050, 33f, CLASH, Ease.IN), Key(2_350, 40f, CLASH), Key(2_650, 27f, CLASH), Key(2_900, 37f, CLASH), Key(3_040, 60f, READY, Ease.OUT), Key(3_300, 56f, READY), Key(3_560, 44f, GUARD), Key(3_700, 44f, GUARD), Key(3_780, 58f, HIT, Ease.OUT), Key(4_120, 74f, KNEEL)) }
    /** Where the podium of each of them stands. */
    val home = a.last().x; val away = 40f
    val high = floatArrayOf(25f, 19f, 15f)[rank - 1]; /** So long the one who comes is running. */ val runs = when { empty -> 400f; quick -> 600f; rank == 2 -> 560f; else -> 660f }
    /** How high the podium is under the one who was there, and under the winner. */
    fun held(t: Float) = if (empty) 0f else { val from = if (quick) 440f else if (rank == 2) 420f else 520f; val to = from + if (rank == 1) 220 else 200; high * (1 - Ease.IO(part((t - from) / (to - from)))) }
    fun won(t: Float) = high * Ease.BACK(part((t - win - if (empty) 200 else 260) / 260))

    private fun at(keys: List<Key>, t: Float): Pair<Float, Pose> { var k = keys[0]; for (i in 1 until keys.size) { val n = keys[i]; if (t < n.t) { val f = n.ease(part((t - k.t) / (n.t - k.t))); return mid(k.x, n.x, f) to k.pose.to(n.pose, f) }; k = n }; return k.x to k.pose.to(k.pose, 0f) }
    fun footstep(t: Float) = at(a, t).first
    /** The winner, and the one who was there if there was somebody. */
    fun people(t: Float): List<Knight> { val (x, p) = at(a, t)
        val one = Knight(x, p, left); if (t < runs) { val w = t / 52; one.run = true; p.f1 = sin(w) * 17; p.g1 = -max(0f, cos(w)) * 11; p.f2 = -sin(w) * 17; p.g2 = -max(0f, -cos(w)) * 11; p.lean = 16f; p.hy = -25 - abs(cos(w)) * 3 }
        if (empty) one.flag = Ease.OUT(part((t - 560) / 320)) else one.hot = t > 330 && t < win + 500
        if (t > win + 350) p.lift += abs(sin((t - win - 350) / 190)) * 3.2f * (1 - part((t - win - 1_000) / 300)); p.lift += won(t); if (empty) return listOf(one)
        val (y, q) = at(b, t); q.lift += held(t); return listOf(one, Knight(y, q, right, true).apply { down = t > win + 60 }) }

    /** Where the crown is: position, turn in degrees, and how much of it can be seen. It flies from the one to the other. */
    fun crown(t: Float, now: List<Knight>, wide: Boolean): Triple<Offset, Float, Float>? { if (rank != 1) return null; val to = now[0].top; val end = if (empty) 1_180f else if (d.back) win + 420 else win + 620; val from = if (empty) 640f else win + 20
        if (t >= end) return Triple(Offset(to.x, to.y - sin(part((t - end) / 180) * PI.toFloat()) * 4), now[0].turn, 1f); val f = (t - from) / (end - from)
        if (empty) { if (t < from) return null; val u = Ease.IO(part(f)); return Triple(Offset(to.x, to.y - (1 - u) * 78), sin(t / 120) * 7 * (1 - u), part((t - from) / 160)) }
        if (t < from) return Triple(now[1].top, now[1].turn, 1f); val s = people(from)[1].top; return Triple(Offset(mid(s.x, to.x, f), mid(s.y, to.y, f) - sin(f * PI.toFloat()) * if (wide) 22 else 46), -f * 360, 1f) }
    /** A blow is felt, the last one most. */
    fun shake(t: Float): Float { var s = 0f; for (h in if (empty) floatArrayOf(640f) else hits) { val last = h == win; val u = (t - h) / if (last) 260 else 130; if (u > 0 && u < 1) s = sin(u * if (last) 26 else 14) * (1 - u) * if (last) (if (rank == 1) 3f else 2.4f) else 1.5f }; return s }

    class Bit(val at: Float, val vx: Float, val vy: Float, val life: Float, val size: Float, val ink: Int, val star: Boolean, val turn: Float, val x: Float, val y: Float)
    /** What flies off where the swords meet. */
    val bits: List<Bit> = java.util.Random(91L + rank * 17 + hits.size).let { r -> (if (empty) floatArrayOf(640f) else hits).flatMap { h -> val last = empty || h == win; List(if (empty) 14 else if (last) intArrayOf(30, 22, 16)[rank - 1] else 10) {
        val a = if (last) -PI.toFloat() * r.nextFloat() else -PI.toFloat() * (0.15f + 0.7f * r.nextFloat()); val v = (if (last) 0.09f else 0.07f) + r.nextFloat() * if (last) 0.13f else 0.08f; val k = r.nextFloat()
        Bit(h + r.nextFloat() * 25, cos(a) * v * 1.35f, sin(a) * v, 380 + r.nextFloat() * if (last) 520 else 220, 2 + r.nextFloat() * if (last) 4.6f else 2.6f, if (k < 0.45f) 0 else if (k < 0.75f) 1 else if (last) 2 else 3, r.nextFloat() < 0.55f, r.nextFloat() * 460 - 230, if (empty) 12f else if (last) 22f else 0f, if (empty) 0f else -52f) } } }
}

/** A part of the one picture that holds everything, and where its corner is, seen from the point it is turned around. */
private class Sprite(val w: Int, val h: Int, val corner: IntOffset, val draw: DrawScope.() -> Unit) { var at = IntOffset.Zero; val size = IntSize(w, h) }
/** With its white edge, which is drawn first for the whole knight: so it is seen in front of any game. */
private class Piece(val plain: Sprite, val edge: Sprite)
/** One bone of an arm or a leg. The dark line around it is drawn for both bones first, so that there is none at the knee. */
private class Bone(val fill: Sprite, val ink: Sprite, val edge: Sprite)
private const val EDGE = 2.2f

/**
 * Everything that keeps its shape, drawn once for a fight and then only moved: [u] is the number of pixels of one unit, [dp]
 * of one point. All of it is in one single picture, which a phone can draw many parts of at once: with a game and the LIVE
 * running beside it, two knights made of shapes would be too much work.
 */
internal class ThroneArt(val u: Float, private val dp: Float, val fight: Fight, wide: Boolean, titles: List<TextLayoutResult>, number: TextLayoutResult, onFlag: TextLayoutResult) {
    private val m = fight.metal; private val gold = METAL[0]; private val sprites = ArrayList<Sprite>()
    private fun sprite(l: Float, t: Float, r: Float, b: Float, z: Float = u, draw: DrawScope.() -> Unit): Sprite { val x = floor(l * z).toInt(); val y = floor(t * z).toInt(); return Sprite(ceil(r * z).toInt() - x, ceil(b * z).toInt() - y, IntOffset(x, y)) { scale(z, z, Offset.Zero, draw) }.also { sprites += it } }
    private fun piece(l: Float, t: Float, r: Float, b: Float, draw: Pen.() -> Unit) = Piece(sprite(l, t, r, b) { Pen(this, false).draw() }, sprite(l, t, r, b) { Pen(this, true).draw() })
    /** Draws the shape in its colours, or its edge in white. */
    private class Pen(val on: DrawScope, val edge: Boolean) {
        fun shape(p: Path, fill: Brush, w: Float = 2.2f) = with(on) { if (edge) { drawPath(p, Color.White); drawPath(p, Color.White, style = line(w + 2 * EDGE)) } else { drawPath(p, fill); drawPath(p, INK, style = line(w)) } }
        fun shape(p: Path, fill: Color, w: Float = 2.2f) = shape(p, SolidColor(fill), w)
        inline fun inside(draw: DrawScope.() -> Unit) { if (!edge) on.draw() }
    }
    private fun helmet(team: Team, down: Boolean) = piece(-24f, -28f, 24f, 24f) {
        shape(path { moveTo(-17f, -2f); cubicTo(-18f, -24f, 17f, -25f, 18f, -3f); lineTo(17f, 11f); quadraticTo(14f, 18f, 4f, 19f); lineTo(-8f, 18f); quadraticTo(-17f, 16f, -17f, -2f); close() }, steel(-14f, -20f, 14f, 16f), 2.4f)
        inside { drawPath(path { moveTo(-3f, -6f); lineTo(18f, -6f); lineTo(18f, 3f); lineTo(-3f, 3f); quadraticTo(-6f, -1.5f, -3f, -6f); close() }, INK)
            for (e in floatArrayOf(3f, 11f)) if (down) drawRect(Color(0xFF8794B4), Offset(e - 2, -1.6f), Size(4.4f, 1.5f)) else drawRoundRect(team.light, Offset(e - 1.6f, -4f), Size(3.4f, 5.2f), CornerRadius(1.6f))
            drawPath(path { moveTo(-16.5f, -8f); quadraticTo(0f, -11.5f, 17f, -8f) }, gold.main, style = line(2.4f)); for (a in floatArrayOf(6f, 11f)) for (c in floatArrayOf(8f, 13f)) drawCircle(Color(0xFF5F6F8E), 1.15f, Offset(a, c))
            rotate(-28f, Offset(-8f, -13f)) { drawOval(Color.White, Offset(-13.5f, -15.4f), Size(11f, 4.8f), 0.75f) } } }
    private fun plume(team: Team) = piece(-39f, -38f, 5f, -4f) { shape(path { moveTo(-1f, -18f); cubicTo(-10f, -36f, -28f, -32f, -33f, -12f); cubicTo(-24f, -20f, -15f, -17f, -10f, -10f); close() }, Brush.linearGradient(0f to team.light, 0.4f to team.main, 1f to team.deep, start = Offset(0f, -34f), end = Offset(-28f, -10f))) }
    /** Seen from the neck, for somebody who stands upright. Its hem follows the hips, see [HEM]. */
    private fun cape(team: Team) = piece(-28f, -6f, 10f, 50f) { shape(path { moveTo(4f, -1f); quadraticTo(-18f, 10f, HEM.x, HEM.y); quadraticTo(-8f, 45f, 2f, 33f); lineTo(4f, 4f); close() }, Brush.linearGradient(listOf(team.main, team.deep), Offset.Zero, Offset(-18f, 43f))) }
    private fun body(team: Team) = piece(-18f, -33f, 18f, 17f) { shape(path { moveTo(-11f, -25f); quadraticTo(0f, -30f, 11f, -25f); quadraticTo(15f, -12f, 9f, 3f); quadraticTo(0f, 6f, -9f, 3f); quadraticTo(-15f, -12f, -11f, -25f); close() }, steel(-12f, -26f, 12f, 4f))
        shape(path { moveTo(-5f, -24f); lineTo(7f, -24f); lineTo(6f, 9f); lineTo(1f, 12f); lineTo(-4f, 9f); close() }, team.main, 1.6f); shape(bar(-10f, -4f, 20f, 5f, 2f), gold.main, 1.6f) }
    private fun shield(team: Team) = piece(-17f, -21f, 17f, 22f) { val p = path { moveTo(-12f, -14f); quadraticTo(0f, -18f, 12f, -14f); quadraticTo(13f, 6f, 0f, 17f); quadraticTo(-13f, 6f, -12f, -14f); close() }; shape(p, steel(-12f, -14f, 12f, 14f), 2.4f)
        inside { scale(0.74f, 0.74f, Offset.Zero) { drawPath(p, team.main) }; drawPath(path { for (i in 0 until 10) { val a = -PI.toFloat() / 2 + i * PI.toFloat() / 5; val d = if (i % 2 == 1) 2.6f else 6.2f; if (i == 0) moveTo(cos(a) * d, sin(a) * d - 1) else lineTo(cos(a) * d, sin(a) * d - 1) }; close() }, Color.White) } }
    private fun sword(hot: Color?) = piece(-14f, -12f, 52f, 12f) { shape(path { moveTo(7f, -3.4f); lineTo(40f, -2.8f); lineTo(48f, 0f); lineTo(40f, 2.8f); lineTo(7f, 3.4f); close() }, Brush.linearGradient(0f to Color.White, 0.5f to if (hot != null) Color.White else Color(0xFFE4EDF9), 0.52f to (hot ?: Color(0xFFA9B9D3)), 1f to (hot ?: Color(0xFF8FA2C2)), start = Offset(0f, -4f), end = Offset(0f, 4f)), 2f)
        shape(bar(3.5f, -8f, 4.5f, 16f, 2f), metal(gold, -8f, 8f), 1.8f); shape(bar(-7f, -2.4f, 11f, 4.8f, 2f), Color(0xFF6B3F24), 1.8f); shape(disc(-8f, 0f, 2.8f), gold.main, 1.6f) }
    private fun foot(fill: Long) = piece(-10f, -9f, 15f, 11f) { shape(path { moveTo(-5f, 5f); lineTo(-5f, -1f); quadraticTo(2f, -4f, 9f, 3f); quadraticTo(10f, 5f, 7f, 5f); close() }, Color(fill)) }
    /** [shine]: on which side the light falls. */
    private fun bone(l: Float, w: Float, c: Long, shine: Int): Bone { fun stick(ink: Color, wide: Float, more: DrawScope.() -> Unit = {}) = sprite(-wide / 2 - 1, -wide / 2 - 1, l + wide / 2 + 1, wide / 2 + 1) { drawLine(ink, Offset.Zero, Offset(l, 0f), wide, StrokeCap.Round); more() }
        return Bone(stick(Color(c), w) { if (shine != 0) drawLine(Color.White, Offset(-w * 0.12f, w * 0.2f * shine), Offset(l - w * 0.12f, w * 0.2f * shine), w * 0.28f, StrokeCap.Round) }, stick(INK, w + 4), stick(Color.White, w + 4 + 2 * EDGE)) }
    private val farLeg = bone(13.5f, 7f, 0xFF8D9CB8, 0); private val nearLeg = bone(13.5f, 7f, 0xFFC2CEE0, 1); private val farArm = bone(15f, 6f, 0xFF93A2BF, 0); private val nearArm = bone(14f, 6.4f, 0xFFC9D4E5, -1)
    private val near = foot(0xFF92A2BE); private val far = foot(0xFF6B7A97); private val shoulder = piece(-11f, -11f, 11f, 11f) { shape(disc(0f, 0f, 7f), steel(-5f, -8f, 7f, 6f)) }; private val fist = piece(-9f, -9f, 9f, 9f) { shape(disc(0f, 0f, 4.6f), Color(0xFF92A2BE), 2f) }
    /** A place on the podium: its upper edge at 0. It grows out of the ground, so only the upper part of it is shown. */
    private val block = (if (fight.rank == 1) 31f else 28f).let { w -> sprite(-w - 9, -7f, w + 9, fight.high + 3) { val p = bar(-w, 0f, w * 2, fight.high + 14, 4f); drawPath(p, Color.White, style = line(7f)); drawPath(p, metal(m, 0f, fight.high + 6)); drawPath(p, INK, style = line(2.4f)); val cap = bar(-w - 3, -1f, w * 2 + 6, 6f, 3f); drawPath(cap, m.light); drawPath(cap, INK, style = line(2.2f))
        scale(1 / u, 1 / u, Offset.Zero) { drawText(number, topLeft = Offset(-number.size.width / 2f, (5.5f + (fight.high - 5) / 2) * u - number.size.height / 2f)) } } }
    private val crown = sprite(-34f, -40f, 34f, 28f) { drawCircle(Brush.radialGradient(0.3f to Color(0xC8FFCD46), 1f to Color(0x00FFCD46), center = Offset(0f, -6f), radius = 34f), 34f, Offset(0f, -6f)); val pen = Pen(this, false); scale(1.06f, 1.06f, Offset.Zero) {
        pen.shape(path { moveTo(-15f, 4f); lineTo(-18f, -12f); lineTo(-9f, -5f); lineTo(0f, -18f); lineTo(9f, -5f); lineTo(18f, -12f); lineTo(15f, 4f); quadraticTo(0f, 8f, -15f, 4f); close() }, metal(gold, -18f, 6f)); for ((a, b) in listOf(-18f to -13f, 0f to -19f, 18f to -13f)) pen.shape(disc(a, b, 2.6f), Color(0xFFFFF6CF), 1.4f)
        for ((a, c) in listOf(-8f to BLUE.main, 0f to RED.main, 8f to BLUE.main)) drawCircle(c, 2.3f, Offset(a, 0f)) } }
    private val beams = floatArrayOf(92f, 74f, 62f)[fight.rank - 1].let { r -> val n = if (fight.rank == 1) 14 else 10; sprite(-r, -r, r, r) { val wedge = path { moveTo(10f, -1.5f); lineTo(r, -r * 0.1f); lineTo(r, r * 0.1f); lineTo(10f, 1.5f); close() }
        for (i in 0 until n) rotate(i * 360f / n, Offset.Zero) { drawPath(wedge, Brush.linearGradient(listOf(if (i % 2 == 1) Color.White else m.main, m.main.copy(alpha = 0f)), Offset(12f, 0f), Offset(r, 0f))) } } }
    private val inks = listOf(m.main, Color.White, m.light, Color(0xFFFFD65C)); private val stars = inks.map { c -> sprite(-STAR, -STAR, STAR, STAR) { drawPath(path { for (i in 0 until 8) { val a = i * PI.toFloat() / 4; val d = if (i % 2 == 1) STAR * 0.3f else STAR; if (i == 0) moveTo(d, 0f) else lineTo(cos(a) * d, sin(a) * d) }; close() }, c) } }; private val dots = inks.map { c -> sprite(-DOT - 0.5f, -DOT - 0.5f, DOT + 0.5f, DOT + 0.5f) { drawCircle(c, DOT, Offset.Zero) } }
    private val shadow = sprite(-21f, -4.4f, 21f, 4.4f) { drawOval(Color(0x42142248), Offset(-20f, -3.4f), Size(40f, 6.8f)) }
    /** Dark behind the fight, bright behind the gift. */
    private val night = sprite(-64f, -64f, 64f, 64f) { drawCircle(Brush.radialGradient(0f to Color(0x75091230), 0.6f to Color(0x3D091230), 1f to Color(0x00091230), center = Offset.Zero, radius = 64f), 64f, Offset.Zero) }
    private val glow = sprite(-20f, -20f, 20f, 20f) { drawCircle(Brush.radialGradient(0.2f to m.light.copy(alpha = 0.85f), 1f to m.main.copy(alpha = 0f), center = Offset.Zero, radius = 20f), 20f, Offset.Zero) }
    /** What it is about, on a ribbon. */
    private val ribbons = titles.map { t -> val h = if (wide) 18f else 25f; val w = t.size.width / 2f / dp + if (wide) 13 else 17; val e = if (wide) 11f else 15f; sprite(-w - e - 1, -h / 2 - 3, w + e + 1, h / 2 + 6, dp) {
        for (i in 1..3) drawRoundRect(Color(0xFF08122D), Offset(-w - i, -h / 2 + 2 - i), Size(2 * w + 2 * i, h + 2 * i), CornerRadius(4f + i), alpha = 0.11f)
        for (d in intArrayOf(-1, 1)) drawPath(path { moveTo(d * (w - 4), -h / 2 + 4); lineTo(d * (w + e), -h / 2 + 4); lineTo(d * (w + e * 0.55f), 4f); lineTo(d * (w + e), h / 2 + 4); lineTo(d * (w - 4), h / 2 + 4); close() }, m.dark)
        drawRoundRect(metal(m, -h / 2, h / 2 + 12), Offset(-w, -h / 2), Size(2 * w, h), CornerRadius(4f)); drawRoundRect(Color.White, Offset(-w, -h / 2), Size(2 * w, h), CornerRadius(4f), Stroke(1.4f), 0.85f); scale(1 / dp, 1 / dp, Offset.Zero) { drawText(t, topLeft = Offset(-t.size.width / 2f, -t.size.height / 2f)) } } }
    private class Kit(val helmet: Piece, val shut: Piece?, val plume: Piece, val cape: Piece, val body: Piece, val shield: Piece, val sword: Piece, val hot: Piece?)
    private fun kit(team: Team, wins: Boolean) = Kit(helmet(team, false), if (wins) null else helmet(team, true), plume(team), cape(team), body(team), shield(team), sword(null), if (wins) sword(m.main) else null)
    private val kits = listOfNotNull(kit(fight.left, true), if (fight.empty) null else kit(fight.right, false)); private val trail = Path(); private val swing = Matrix()
    /** For who comes to an empty place. Both are seen from the top of the pole. */
    private val pole = if (fight.empty) piece(-9f, -12f, 9f, 110f) { val wide = if (edge) 7.4f + 2 * EDGE else 7.4f; on.drawLine(if (edge) Color.White else INK, Offset.Zero, Offset(0f, 102f), wide, StrokeCap.Round); inside { drawLine(Color(0xFFA9703E), Offset.Zero, Offset(0f, 102f), 3.4f, StrokeCap.Round); drawLine(Color(0xFFDCA06A), Offset(-0.8f, 0f), Offset(-0.8f, 102f), 1f, StrokeCap.Round) }; shape(disc(0f, -3f, 4f), gold.main, 1.8f) } else null
    private val cloth = if (fight.empty) piece(-5f, -9f, 52f, 40f) { val wave = { i: Int -> -sin(i * 0.8f) * 2.6f * i / 8 }; shape(path { moveTo(0f, 0f); for (i in 1..8) lineTo(46f * i / 8, wave(i)); for (i in 8 downTo 0) lineTo(46f * i / 8, 28 + wave(i)); close() }, metal(m, -2f, 30f))
        inside { scale(1 / u, 1 / u, Offset.Zero) { drawText(onFlag, topLeft = Offset(23 * u - onFlag.size.width / 2f, (14 + wave(4)) * u - onFlag.size.height / 2f)) } } } else null

    /** The one picture: the highest parts first, in rows. */
    private val sheet: ImageBitmap = run { val width = max(1_024, sprites.maxOf { it.w } + 2); var x = 0; var y = 0; var row = 0
        for (s in sprites.sortedByDescending { it.h }) { if (x + s.w > width) { x = 0; y += row + 2; row = 0 }; s.at = IntOffset(x, y); x += s.w + 2; row = max(row, s.h) }
        ImageBitmap(width, y + row).also { i -> CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(i), Size(i.width.toFloat(), i.height.toFloat())) { for (s in sprites) clipRect(s.at.x.toFloat(), s.at.y.toFloat(), (s.at.x + s.w).toFloat(), (s.at.y + s.h).toFloat()) { translate((s.at.x - s.corner.x).toFloat(), (s.at.y - s.corner.y).toFloat(), s.draw) } }; i.prepareToDraw() } }

    private fun DrawScope.put(s: Sprite, x: Float, y: Float, turn: Float = 0f, alpha: Float = 1f, z: Float = 1f, height: Int = s.h) = withTransform({ translate(x * u, y * u); if (turn != 0f) rotate(turn, Offset.Zero); if (z != 1f) scale(z, z, Offset.Zero) }) { val size = if (height == s.h) s.size else IntSize(s.w, height); drawImage(sheet, s.at, size, s.corner, size, alpha) }
    private fun DrawScope.put(p: Piece, edge: Boolean, x: Float, y: Float, turn: Float = 0f, z: Float = 1f) = put(if (edge) p.edge else p.plain, x, y, turn, 1f, z)
    private fun DrawScope.limb(l: Limb, b: Bone, edge: Boolean) { for (s in if (edge) arrayOf(b.edge) else arrayOf(b.ink, b.fill)) { put(s, l.x0, l.y0, l.upper); put(s, l.kx, l.ky, l.lower) } }

    private fun DrawScope.knight(k: Knight, second: Boolean, t: Float) { val kit = kits[if (second) 1 else 0]; val p = k.p; val b = k.bones; val wave = sin(t / 110 + if (k.flip) 1 else 0); val drag = if (k.run) 1f else 0f
        val back = Limb(p.hx - 3, p.hy, p.f1, p.g1 - 5, 13.5f, -1); val front = Limb(p.hx + 4, p.hy, p.f2, p.g2 - 5, 13.5f, -1); val arm = Limb(b.nx, b.ny + 5, p.sx - 2, p.sy, 15f, 1); val hand = b.arm
        val hem = Offset(p.hx - 20 - drag * 20 + wave * 2.5f - b.nx, p.hy + 17 - drag * 12 + wave * 1.5f - b.ny); val swing = (atan2(hem.y, hem.x) - atan2(HEM.y, HEM.x)) / RAD
        withTransform({ translate(k.x * u, -p.lift * u); if (k.flip) scale(-1f, 1f, Offset.Zero) }) { for (edge in booleanArrayOf(true, false)) {
            put(kit.cape, edge, b.nx, b.ny, swing, hem.getDistance() / HEM.getDistance()); limb(back, farLeg, edge); put(far, edge, back.x, back.y); limb(arm, farArm, edge); put(kit.body, edge, p.hx, p.hy, p.lean); limb(front, nearLeg, edge); put(near, edge, front.x, front.y)
            withTransform({ translate(b.hx * u, b.hy * u); rotate(b.h, Offset.Zero) }) { put(kit.plume, edge, 0f, 0f, wave * 3 + drag * 8); put(if (k.down) kit.shut ?: kit.helmet else kit.helmet, edge, 0f, 0f) }
            put(kit.shield, edge, p.sx, p.sy, p.sr); if (k.flag >= 0) flag(b.arm.x, b.arm.y, k.flag, t, edge) else put(if (k.hot) kit.hot ?: kit.sword else kit.sword, edge, b.arm.x, b.arm.y, p.sw)
            limb(hand, nearArm, edge); put(shoulder, edge, b.nx - 1, b.ny + 4); put(fist, edge, b.arm.x, b.arm.y) } } }
    /** It swings a little; its folds stay as they are. */
    private fun DrawScope.flag(x: Float, y: Float, open: Float, t: Float, edge: Boolean) { val top = y - 62; put(pole!!, edge, x, top); if (open <= 0f) return; swing.values[Matrix.SkewY] = sin(t / 95) * 0.07f; swing.values[Matrix.ScaleX] = open; withTransform({ translate((x + 2) * u, (top + 2) * u); transform(swing) }) { put(cloth!!, edge, 0f, 0f) } }

    /** Behind the pop-up: 0,0 is the middle of its upper edge. */
    fun DrawScope.behind(t: Float, now: List<Knight>) { put(night, 0f, -46f, z = 2f)
        val f = part((t - fight.win - if (fight.empty) 380 else 220) / 260); if (f > 0) put(beams, now[0].x, -52f, t / 1_700 * 57.3f, f * if (fight.rank == 1) 0.8f else 0.55f) }
    /** In front of it: 0,0 is the ground. */
    fun DrawScope.front(t: Float, now: List<Knight>, wide: Boolean, start: Offset, gift: ImageBitmap?) { val win = fight.win; val point = dp / u
        for (k in now) put(shadow, k.x, point)
        for (j in 0 until if (fight.empty) 7 else 13) { val f = (t - j * 48) / 330; if (f > 0 && f < 1) put(dots[1], fight.footstep(j * 48f) - 12, (-3 - f * 9) * point, 0f, 0.5f * (1 - f), (2 + f * 5) * 1.3f / DOT) }
        for ((x, h) in listOf(fight.away to fight.held(t), fight.home to fight.won(t))) if (h >= 5) put(block, x, -h, height = min(block.h, ((h + 8) * u).toInt()))
        val crown = fight.crown(t, now, wide); for (i in now.indices.reversed()) knight(now[i], i == 1, t)
        for (h in fight.hits) if (t > h - 110 && t < h + 70) { val was = List(5) { fight.people(max(0f, t - it * 21)) }; for (w in 0..1) { if (w == 1 && t > win - 120 || (was[0][w].tip - was[2][w].tip).getDistance() < 24) continue
            for (j in 0..3) { val a = was[j][w]; val b = was[j + 1][w]; trail.rewind(); a.tip.let { trail.moveTo(it.x * u, it.y * u) }; b.tip.let { trail.lineTo(it.x * u, it.y * u) }; b.blade(0.45f).let { trail.lineTo(it.x * u, it.y * u) }; a.blade(0.45f).let { trail.lineTo(it.x * u, it.y * u) }; trail.close(); drawPath(trail, if (w == 0 && t > win - 130 && j % 2 == 0) m.light else Color.White, 0.85f * (1 - j / 4f)) } } }
        // The gift goes into the sword: that is what the strength comes from.
        val f = part((t - 40) / 330); val to = if (fight.empty) now[0].hand - Offset(0f, 30f) else now[0].tip
        if (f < 1 && gift != null) { val g = Ease.IO(f); val at = Offset(mid(start.x / u, to.x, g), mid(start.y / u, to.y, g) - sin(f * PI.toFloat()) * 22); val z = (if (wide) 30 else 42) * dp * (1 - 0.45f * f) * Ease.BACK(part(f * 3)).coerceAtLeast(0.01f); put(glow, at.x, at.y, z = z * 0.8f / (20 * u))
            val s = z / max(gift.width, gift.height); withTransform({ translate(at.x * u, at.y * u); scale(s, s, Offset.Zero) }) { drawImage(gift, Offset(-gift.width / 2f, -gift.height / 2f)) } }
        val v = (t - 350) / 260; if (v > 0 && v < 1 && !fight.empty) star(2, now[0].tip, 20 * (1.3f - v * 0.5f), 0f, 1 - v)
        crown?.let { (at, turn, seen) -> put(this@ThroneArt.crown, at.x, at.y, turn, seen) }
        for (h in fight.hits) { val last = h == win; val w = (t - h) / if (last) 300 else 190; if (w < 0 || w >= 1) continue; val big = if (last) floatArrayOf(36f, 29f, 25f)[fight.rank - 1] else 18f; val at = if (last) Offset(22f, -44f) else Offset(0f, -64f)
            drawCircle(if (last) m.main else Color.White, big * (0.4f + 1.15f * Ease.OUT(w)) * u, at * u, 1 - w, Stroke((3 * (1 - w) + 0.6f) * dp)); star(if (last) 2 else 3, at, big * (1.5f - w * 0.7f), 20 + w * 29, 1 - w); star(1, at, big * (1 - w * 0.6f), 65 + w * 29, 1 - w) }
        if (fight.empty) { val w = (t - 640) / 330; if (w > 0 && w < 1) { val rx = (14 + 44 * Ease.OUT(w)) * u; val ry = (4 + 7 * Ease.OUT(w)) * u; drawOval(m.main, Offset(12 * u - rx, -ry), Size(2 * rx, 2 * ry), 1 - w, Stroke((3 * (1 - w) + 0.6f) * dp)) } }
        for (b in fight.bits) { val a = t - b.at; if (a < 0 || a > b.life) continue; val w = a / b.life; val x = b.x + b.vx * a * 1.25f; val y = b.y + (b.vy * a + a * a * 0.00022f) * 1.25f; val z = b.size * (1 - 0.4f * w) * point * if (wide) 0.8f else 1f; if (b.star) star(b.ink, Offset(x, y), z * 1.25f, b.turn * w, 1 - w * w) else put(dots[b.ink], x, y, 0f, 1 - w * w, z * 0.5f / DOT) } }
    private fun DrawScope.star(ink: Int, at: Offset, size: Float, turn: Float, alpha: Float) = put(stars[ink], at.x, at.y, turn, alpha, size / STAR)
    /** The first says what it is about, the second who has won. */
    fun DrawScope.title(i: Int, pop: Float) = put(ribbons[i], 0f, 0f, z = pop)

    companion object {
        private const val STAR = 16f; private const val DOT = 4f; private val HEM = Offset(-20f, 42f)
        private fun line(w: Float) = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        private inline fun path(make: Path.() -> Unit) = Path().apply(make)
        private fun bar(x: Float, y: Float, w: Float, h: Float, r: Float) = path { addRoundRect(RoundRect(Rect(x, y, x + w, y + h), CornerRadius(r))) }
        private fun disc(x: Float, y: Float, r: Float) = path { addOval(Rect(Offset(x, y), r)) }
        private fun steel(x0: Float, y0: Float, x1: Float, y1: Float) = Brush.linearGradient(*STEEL, start = Offset(x0, y0), end = Offset(x1, y1))
        internal fun metal(m: Metal, y0: Float, y1: Float) = Brush.verticalGradient(listOf(m.light, m.main, m.dark), y0, y1)
    }
}
