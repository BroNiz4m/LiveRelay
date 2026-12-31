package app.liverelay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import app.liverelay.core.alerts.*
import kotlinx.coroutines.delay
import kotlin.math.*

object ComboGeometry { /** In units of a pop-up 300 wide. */ const val HEIGHT = 44f; /** The picture that swells, and the gifts that rain from 50 on. */ const val ROOM = 178f }
/** From 50 on a combo runs through all colours. */
internal const val SPECIAL_COMBO = 50L
private const val SWELL = 1_150f; private const val SETTLED = 1_500f; private const val RAINS = 3_800f
private val RAIN = List(44) { Dot(x = 205f + it * 83 % 350, at = (it * 157 % 2_300).toFloat(), z = 17f + it * 7 % 15, r = (it % 7 - 3) * 0.2f, sp = (it % 5 - 2) * 0.6f, v = 0.085f + it % 4 * 0.014f) }
private val COLORS = arrayOf(floatArrayOf(255f, 92f, 122f), floatArrayOf(255f, 178f, 63f), floatArrayOf(255f, 225f, 77f), floatArrayOf(87f, 217f, 138f), floatArrayOf(90f, 162f, 255f))
private fun stage(n: Long) = if (n >= SPECIAL_COMBO) 4 else if (n >= 20) 3 else if (n >= 10) 2 else 1
/** Forty steps for a whole round, so that nothing has to be made anew for each picture. */
private fun tone(n: Long, t: Long): String { if (n < 10) return "#6e9bff"; if (n < 20) return "#ff9a3d"; if (n < SPECIAL_COMBO) return "#ff4f86"; val q = t % 4_000 / 100 / 8f; val a = COLORS[q.toInt()]; val b = COLORS[(q.toInt() + 1) % 5]
    return "#" + (0..2).joinToString("") { mix(a[it], b[it], q % 1).roundToInt().toString(16).padStart(2, '0') } }

/**
 * Many gifts of one person in a row. Their picture stays: with 5, 10, 20 and 50 gifts it swells for a moment and is more
 * than before when it is back. The number is what counts, and the line at the lower edge is the time left for the next one.
 * [still]: a fixed moment from 0 to 1, for pictures; from 0.8 on the picture is large.
 */
@Composable internal fun ComboCard(c: AlertCard, up: Boolean, still: Float? = null) { val gift = c.gifts.first(); val s = stage(c.count); val phone = LocalHost.current.isPhone; val who = remember(c.id, c.name) { Place(c.id, c.name, 0) }
    val easel = rememberEasel(mapOf(c.id to picture(c.avatar)), picture(gift.icon)); val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Back from behind a fight it is as it was, and does not swell once more.
    val since = remember(c.id, s) { System.currentTimeMillis().let { if (it - (c.until - c.lasts) > 1_000) 0L else it } }; val changed = remember(c.id, c.count) { System.currentTimeMillis() }
    if (still == null) LaunchedEffect(c.id, s, c.count) { while (true) { val t = System.currentTimeMillis(); now.longValue = t; val busy = t - since < (if (s == 4) RAINS else SETTLED) + 200 || t - changed < 250
        // Ten pictures a second are enough for a line that takes twenty seconds, and spare the battery.
        if (busy) { val from = withFrameMillis { it }; do { val at = withFrameMillis { it } } while (at - from < if (phone) 24 else 8) } else delay(100) } }
    val act = GiftAct.of(gift.id, gift.name); val kind = when (act) { GiftAct.ROSE -> 1; GiftAct.ROSA -> 2; GiftAct.VOTE -> 3; else -> 0 }; val name = if (c.gifts.size == 1) gift.name else "Gift combo"; val number = "×${Fmt.n(c.count)}"
    Canvas(Modifier.fillMaxWidth().aspectRatio(300 / ComboGeometry.HEIGHT)) { val t = now.longValue; val u = if (still == null) (t - since).coerceIn(0, 100_000).toFloat() else if (still > 0.75f) 700f else 9_000f; val moving = (if (still == null) t else 1_000L) % 1_000_000
        val fresh = if (still == null) (t - changed).toFloat() else 9_000f; val left = if (still != null) still else if (c.lasts > 0) ((c.until - t).toFloat() / c.lasts).coerceIn(0f, 1f) else 0f; val seen = if (c.lasts > 0 && still == null) cl((t - since) / 160f).coerceAtLeast(if (s == 1) 0f else 1f) else 1f
        units(easel, -38f) { globalAlpha = seen; draw(this, who, name, number, if (still == null) tone(c.count, t) else tone(c.count, 1_200), s, kind, act, u, moving.toFloat(), fresh, left, up, c.simulated) } } }

private fun draw(x: Easel, who: Place, gift: String, number: String, c: String, s: Int, k: Int, act: GiftAct?, u: Float, t: Float, fresh: Float, left: Float, up: Boolean, test: Boolean) { val y = 60f; val way = if (up) -1f else 1f
    if (s == 4 && u < RAINS) for (r in RAIN) { val a = u - r.at; if (a < 0 || a > 1_500) continue; x.save(); x.globalAlpha *= cl(a / 120) * cl((1_500 - a) / 380); val fall = -16 + a * r.v * 1.35f; pic(x, r.x + sin(a / 300 + r.z) * 7, if (up) fall - 90 else fall, r.z, r.r + r.sp * a / 900); x.restore() }
    x.glass(230f, 38f, 300f, 44f, 16f, c); x.save(); x.beginPath(); x.roundRect(241f, 77.5f, 278 * left, 2.5f, 1.3f); x.fillStyle = c; x.fill(); x.restore()
    // The picture swells where it is, away from the edge of the screen. The name moves aside and the gift's name waits, so that who it is and how many stay readable.
    val big = floatArrayOf(0f, 84f, 100f, 118f, 128f)[s]; val grow = back(cl(u / 300)); val down = io(cl((u - SWELL) / 300)); val z = mix(mix(if (s == 1) 34f else 44f, big, grow), if (s > 1) 46f else 42f, down); val cx = mix(mix(257f, 230 + big * 0.42f, grow), 258f, down); val cy = mix(mix(y, y + way * (big / 2 - 20), grow), y, down); val swell = cl(u / 200) * (1 - down)
    val j = 1 + 0.35f * (1 - cl(fresh / 180)); x.font = "800 24px"; val room = 530 - 14 - x.measureText(number).width - 10; val at = mix(292f, cx + big * 0.64f + 5, swell); val w = word(x, who.name, at, y, "700 15px", "#fff", "left", (room - at).coerceAtLeast(30f))
    x.font = "600 12.5px"; val rest = room - at - w - 8; if (rest > x.measureText(gift).width) { x.save(); x.globalAlpha *= 1 - swell; word(x, gift, at + w + 8, y, "600 12.5px", "#e4eaf5"); x.restore() }
    x.save(); x.translate(516f, y); x.scale(j, j); x.rotate((j - 1) * -0.2f); word(x, number, 0f, 0f, "800 24px", c, "right"); x.restore()
    if (swell > 0) { x.save(); x.globalAlpha *= swell * 0.8f; glow(x, cx, cy, big * 0.95f, c, 1f); x.restore() }
    if (s >= 3 && u < 2_300 && act != null) { x.save(); x.translate(cx - Act.CX, cy - Act.CY); Act.of(act).front(x, u + 240); x.restore() }
    x.save(); x.translate(cx, cy); group(x, k, s, z, t); x.restore()
    if (swell < 1) { x.save(); x.globalAlpha *= 1 - swell; x.face(who, 279f, y + 12, 7.5f, "#fff"); x.restore() }
    if (test) { x.beginPath(); x.roundRect(at, 66f, 26f, 11f, 4f); x.fillStyle = "rgba(24,33,63,.75)"; x.fill(); x.font = "600 8.5px"; x.textAlign = "center"; x.fillStyle = "#fff"; x.fillText("Test", at + 13, 71.5f); x.textAlign = "left" } }
