package app.liverelay.ui

import androidx.compose.ui.graphics.ImageBitmap
import app.liverelay.core.alerts.*
import kotlin.math.*

/*
 * The gifts that are sent the most: how the large picture of each moves, and what flies with it; and the same gift many
 * times in a row, whose picture stays and becomes larger.
 */

/** Where the picture stands, seen from the middle, how large it is, and how it is turned and squeezed. */
internal class Pos(val x: Float, val y: Float, val z: Float, val r: Float = 0f, val sx: Float = 1f, val sy: Float = 1f)
/** Drawn around [CX], [CY]. [tone]: the light behind it. */
internal abstract class Act(val tone: String) { abstract fun at(t: Float): Pos; open fun behind(x: Easel, t: Float) {}; abstract fun front(x: Easel, t: Float)
    companion object { const val CX = 380f; const val CY = 96f; const val BIG = 112f; fun of(a: GiftAct) = when (a) { GiftAct.ROSE -> Rose; GiftAct.TWINKLE -> Twinkle; GiftAct.VOTE -> Vote; GiftAct.ROSA -> Rosa } } }
private const val CX = Act.CX; private const val CY = Act.CY; private const val BIG = Act.BIG; private val DICE = Dice(77); private fun chance() = DICE.roll()
private val PET = List(18) { Dot(a = -PIF * (0.05f + 0.9f * chance()), v = 0.10f + chance() * 0.10f, at = 260 + chance() * 420, z = 9 + chance() * 8, sp = chance() * 6 - 3, w = chance() * 7, r = chance()) }
private val RING = List(12) { Dot(a = it / 12f * TAU, z = 17 + chance() * 7, v = 0.03f + chance() * 0.05f, sp = chance() * 4 - 2) }
private val TW = List(16) { Dot(x = (chance() - 0.5f) * 230, y = (chance() - 0.5f) * 120, at = chance() * 900, z = 5 + chance() * 8) }
/** [Dot.s]: with which of its jumps. */
private val HOP = List(24) { Dot(s = (it % 3).toFloat(), a = -PIF * (0.08f + 0.84f * chance()), v = 0.09f + chance() * 0.12f, z = 4 + chance() * 5) }
private val PLUS = List(6) { Dot(x = -70 + it * 28 + chance() * 10, at = 330f + it * 130, s = if (it % 2 != 0) 18f else 22f) }
private val HEART = List(9) { Dot(x = (chance() - 0.5f) * 190, at = 420 + chance() * 650, z = 6 + chance() * 6) }
private fun petal(x: Easel, z: Float, c1: String, c2: String) { val g = x.createLinearGradient(0f, -z, 0f, z); g.addColorStop(0f, c1); g.addColorStop(1f, c2); x.beginPath(); x.moveTo(0f, z)
    x.bezierCurveTo(-z * 1.05f, z * 0.2f, -z * 0.75f, -z, 0f, -z * 0.72f); x.bezierCurveTo(z * 0.75f, -z, z * 1.05f, z * 0.2f, 0f, z); x.fillStyle = g; x.fill() }
private fun star(x: Easel, z: Float) { x.beginPath(); for (i in 0 until 8) { val a = i * PIF / 4f; val d = if (i % 2 != 0) z * 0.28f else z; x.lineTo(cos(a) * d, sin(a) * d) }; x.closePath(); x.fill() }
internal fun glow(x: Easel, X: Float, Y: Float, r: Float, c: String, a: Float) { val g = x.createRadialGradient(X, Y, 4f, X, Y, r); g.addColorStop(0f, c + "cc"); g.addColorStop(0.5f, c + "55"); g.addColorStop(1f, c + "00")
    x.save(); x.globalAlpha *= a; x.fillStyle = g; x.fillRect(X - r, Y - r, 2f * r, 2f * r); x.restore() }
/** The picture of the gift, [z] large. */
internal fun pic(x: Easel, X: Float, Y: Float, z: Float, rot: Float = 0f, sx: Float = 1f, sy: Float = 1f) { val i = x.gift ?: return; if (z <= 0.5f) return; x.save(); x.translate(X, Y); x.rotate(rot); x.scale(sx, sy); val q = z / max(i.width, i.height); x.picture(i, -i.width * q / 2, -i.height * q / 2, i.width * q, i.height * q); x.restore() }

private object Rose : Act("#ff4f86") {
    override fun at(t: Float): Pos { val u = back(cl(t / 420f)); return Pos(x = 0f, y = mix(64f, 0f, u), z = BIG * mix(0.25f, 1f, cl(u, 0f, 1.2f)), r = mix(-0.6f, 0f, u) + sin((t - 420f) / 170f) * 0.1f * cl((t - 420f) / 100f)) }
    override fun front(x: Easel, t: Float) { for (p in PET) { val a = t - p.at; if (a < 0f || a > 1500f) continue; val u = a / 1500f; val d = p.v * 620f * out(cl(a / 620f)); x.save()
        x.translate(CX + cos(p.a) * d * 1.25f + sin(a / 210f + p.w) * 9f * u, CY - 14f + sin(p.a) * d * 0.75f + a * a * 0.000085f); x.rotate(p.w + p.sp * a / 900f); x.scale(1f, 0.55f + 0.45f * cos(a / 190f + p.w))
        x.globalAlpha *= 1f - u * u * u; petal(x, p.z, if (p.r < 0.5f) "#ff9dbd" else "#ff6d98", if (p.r < 0.5f) "#ee2f68" else "#c9184c"); x.restore() } }
}
private object Twinkle : Act("#ffd84a") {
    override fun at(t: Float): Pos { val H = 430f; val k = if (t < 220f) 0f else (t - 220f) % H / H; val n = ((t - 220f) / H).toInt(); if (t < 220f) { val u = cl(t / 220f)
        return Pos(x = 0f, y = mix(-120f, 16f, u * u), z = BIG, r = 0.2f, sx = 0.94f, sy = 1.06f) }; val land = if (k < 0.2f) 1f - k / 0.2f else 0f
        return Pos(x = (if (n % 2 != 0) -1f else 1f) * mix(-9f, 9f, k), y = 16f - sin(k * PIF) * (if (n < 2) 34f else 18f), z = BIG, r = (if (n % 2 != 0) -1f else 1f) * 0.2f * cos(k * PIF), sx = 1f + 0.17f * land - 0.04f * (1f - land), sy = 1f - 0.2f * land + 0.05f * (1f - land)) }
    override fun behind(x: Easel, t: Float) { x.fillStyle = "#fff3a8"; for (s in TW) { val u = (t - 150f - s.at) / 620f; if (u <= 0f || u >= 1f) continue; x.save(); x.translate(CX + s.x, CY + s.y); x.rotate(u * 1.2f)
        x.globalAlpha *= sin(u * PIF); star(x, s.z * sin(u * PIF) + 1f); x.restore() } }
    override fun front(x: Easel, t: Float) { for (p in HOP) { val a = t - 220f - p.s * 430f; if (a < 0f || a > 560f) continue; val u = a / 560f; val d = p.v * 440f * out(u); x.save()
        x.translate(CX + cos(p.a) * d * 1.5f, CY + 52f + sin(p.a) * d * 0.8f + u * u * 26f); x.rotate(u * 4f); x.globalAlpha *= 1f - u * u; x.fillStyle = if (p.z > 7f) "#fff" else "#ffd21f"; star(x, p.z); x.restore() } }
}
private object Vote : Act("#ff8a1f") {
    override fun at(t: Float): Pos { val u = out(cl(t / 300f)); val b = cl((t - 300f) / 420f); val sh = if (t > 300f) sin(t / 26f) * 5f * (1f - b) else 0f
        return Pos(x = mix(-190f, 0f, u) + sh, y = mix(120f, 0f, u) - sh * 0.6f - abs(sin((t - 300f) / 210f)) * 7f * cl((t - 500f) / 150f), z = BIG * (1f + 0.12f * sin(cl((t - 280f) / 260f) * PIF)), r = 0f) }
    override fun behind(x: Easel, t: Float) { for (j in 4 downTo 0 + 1) { val tt = t - j * 34; if (tt < 0f || tt > 330f) continue; val s = at(tt); x.save(); x.globalAlpha *= 0.34f * (1f - j / 5f); pic(x, CX + s.x, CY + s.y, s.z)
        x.restore() }; val u = (t - 60f) / 420f; if (u > 0f && u < 1f) { x.save(); x.globalAlpha *= 1f - u; x.strokeStyle = "#ffd35c"; x.lineCap = "round"; for (i in -2 until 3) { x.lineWidth = 3f - abs(i.toFloat()) * 0.6f; x.beginPath()
        val o = i * 17; x.moveTo(CX - 150f + u * 110f + o * 0.6f, CY + 92f - u * 70f + o); x.lineTo(CX - 70f + u * 110f + o * 0.6f, CY + 42f - u * 70f + o); x.stroke() }; x.restore() } }
    override fun front(x: Easel, t: Float) { for (p in PLUS) { val u = (t - p.at) / 780f; if (u <= 0f || u >= 1f) continue; x.save(); x.globalAlpha *= 1f - u * u; x.font = "800 20px"; x.textAlign = "center"; x.strokeStyle = "#8a2a00"
        x.lineWidth = 4f; x.translate(CX + p.x * 1.35f, CY + 38f - u * 92f); val q = p.s / 20f * back(cl(u * 4f)) + 0.01f; x.scale(q, q); x.strokeText("+1", 0f, 0f); x.fillStyle = "#ffe37a"; x.fillText("+1", 0f, 0f); x.restore() } }
}
private object Rosa : Act("#ff5a5a") {
    override fun at(t: Float): Pos { val u = out(cl(t / 560f)); val p = cl((t - 620f) / 300f)
        return Pos(x = 0f, y = 0f, z = BIG * mix(0.08f, 1f, back(cl(t / 560f))) * (1f + 0.08f * sin(p * PIF)), r = mix(-2.6f, 0f, u) + sin((t - 560f) / 260f) * 0.05f * cl((t - 560f) / 200f)) }
    override fun behind(x: Easel, t: Float) { val o = out(cl((t - 220f) / 520f)); val l = cl((t - 1050f) / 900f); if (o <= 0f || l >= 1f) return; for (p in RING) { val d = mix(14f, 66f, o) + l * p.v * 900f; x.save()
        x.translate(CX + cos(p.a + t / 1500f) * d, CY + sin(p.a + t / 1500f) * d * (1f - 0.1f * l) + l * l * 46f); x.rotate(p.a + t / 1500f + PIF / 2f + p.sp * l); x.globalAlpha *= (1f - l * l) * cl(o * 2f)
        petal(x, p.z * o, "#ffb0a6", "#d3222f"); x.restore() } }
    override fun front(x: Easel, t: Float) { x.fillStyle = "#ff6f8d"; for (h in HEART) { val u = (t - h.at) / 900f; if (u <= 0f || u >= 1f) continue; x.save(); x.translate(CX + h.x + sin(u * 7f) * 6f, CY + 46f - u * 100f)
        x.globalAlpha *= (1f - u * u) * cl(u * 6f); heart(x, 0f, 0f, h.z * back(cl(u * 4f)), "#ff6f8d"); x.restore() } }
}

// ------------------------------------------------------------------ the same gift many times

private val HEADS = arrayOf(arrayOf(floatArrayOf(0f, -0.35f), floatArrayOf(-0.2f, -0.27f), floatArrayOf(0.2f, -0.27f), floatArrayOf(-0.33f, -0.13f), floatArrayOf(0.33f, -0.13f), floatArrayOf(-0.13f, -0.08f), floatArrayOf(0.13f, -0.08f)), arrayOf(floatArrayOf(-0.15f, -0.46f), floatArrayOf(0.15f, -0.46f), floatArrayOf(-0.36f, -0.32f), floatArrayOf(0.36f, -0.32f), floatArrayOf(0f, -0.34f), floatArrayOf(-0.47f, -0.13f), floatArrayOf(0.47f, -0.13f), floatArrayOf(-0.22f, -0.2f), floatArrayOf(0.22f, -0.2f), floatArrayOf(0f, -0.14f), floatArrayOf(-0.3f, -0.03f), floatArrayOf(0.3f, -0.03f)))
private val STARS = arrayOf(arrayOf(floatArrayOf(-0.34f, -0.2f, 0.34f), floatArrayOf(0.34f, -0.22f, 0.34f), floatArrayOf(-0.3f, 0.27f, 0.32f), floatArrayOf(0.32f, 0.25f, 0.34f), floatArrayOf(0f, 0f, 0.62f)), arrayOf(floatArrayOf(0f, -0.42f, 0.32f), floatArrayOf(-0.42f, -0.22f, 0.36f), floatArrayOf(0.42f, -0.24f, 0.36f), floatArrayOf(-0.44f, 0.22f, 0.34f), floatArrayOf(0.44f, 0.2f, 0.36f), floatArrayOf(-0.16f, 0.42f, 0.3f), floatArrayOf(0.2f, 0.42f, 0.32f), floatArrayOf(0f, 0f, 0.68f)))
private val VOTES = arrayOf(arrayOf(floatArrayOf(-0.3f, 0.3f, 0.42f), floatArrayOf(-0.08f, 0.12f, 0.52f), floatArrayOf(0.16f, -0.1f, 0.66f)), arrayOf(floatArrayOf(-0.42f, 0.4f, 0.36f), floatArrayOf(-0.26f, 0.26f, 0.44f), floatArrayOf(-0.08f, 0.12f, 0.52f), floatArrayOf(0.1f, -0.04f, 0.62f), floatArrayOf(0.28f, -0.2f, 0.74f)))
/** The paper around a bouquet: what stands behind the flowers, and in [front] of them. */
private fun paper(x: Easel, z: Float, front: Boolean) { x.save(); x.lineJoin = "round"
    fun p(c: Any) { x.closePath(); x.fillStyle = c; x.fill(); x.lineWidth = max(0.8f, z * 0.014f); x.strokeStyle = "rgba(150,30,80,.55)"; x.stroke() }
    if (!front) { x.beginPath(); x.moveTo(-z * 0.06f, z * 0.44f); x.lineTo(-z * 0.52f, -z * 0.1f); x.lineTo(-z * 0.36f, -z * 0.2f); x.lineTo(-z * 0.22f, -z * 0.1f); x.lineTo(0f, -z * 0.22f); x.lineTo(z * 0.22f, -z * 0.1f)
    x.lineTo(z * 0.36f, -z * 0.2f); x.lineTo(z * 0.52f, -z * 0.1f); x.lineTo(z * 0.06f, z * 0.44f); p("#ffd9e6") } else { x.beginPath(); x.moveTo(-z * 0.45f, z * 0.02f); x.quadraticCurveTo(-z * 0.14f, z * 0.05f, z * 0.1f, z * 0.2f)
    x.lineTo(z * 0.07f, z * 0.47f); x.lineTo(-z * 0.07f, z * 0.47f); p("#fff1f6"); x.beginPath(); x.moveTo(z * 0.45f, z * 0.02f); x.quadraticCurveTo(z * 0.14f, z * 0.05f, -z * 0.1f, z * 0.2f); x.lineTo(-z * 0.07f, z * 0.47f)
    x.lineTo(z * 0.07f, z * 0.47f); p("#ffc2d8"); val g = x.createLinearGradient(0f, z * 0.2f, 0f, z * 0.42f); g.addColorStop(0f, "#ff6fa3"); g.addColorStop(1f, "#d81f63"); for (d in floatArrayOf(-1f, 1f)) { x.beginPath()
    x.moveTo(0f, z * 0.29f); x.bezierCurveTo(d * z * 0.1f, z * 0.14f, d * z * 0.26f, z * 0.17f, d * z * 0.23f, z * 0.29f); x.bezierCurveTo(d * z * 0.24f, z * 0.38f, d * z * 0.09f, z * 0.38f, 0f, z * 0.29f); p(g); x.beginPath()
    x.moveTo(0f, z * 0.3f); x.lineTo(d * z * 0.13f, z * 0.5f); x.lineTo(d * z * 0.05f, z * 0.5f); p(g) }; x.beginPath(); x.arc(0f, z * 0.29f, z * 0.055f, 0f, TAU); p("#ff8fb8") }; x.restore() }
/** Everything of one step, about [z] high, around 0,0. [k]: 1 and 2 are flowers, 3 are votes, 0 is any other gift. [s]: from 5, 10, 20 or 50 gifts on. */
internal fun group(x: Easel, k: Int, s: Int, z: Float, t: Float) { val f = if (k == 1) 0.33f else 0.3f; val sw = sin(t / 260f) * 0.04f
    if (s == 1) { for ((a, b, q, r) in arrayOf(floatArrayOf(-0.29f, 0.08f, 0.66f, -0.34f), floatArrayOf(0.29f, 0.08f, 0.66f, 0.34f), floatArrayOf(0f, -0.05f, 0.8f, 0f))) pic(x, a * z, b * z, q * z, r + sw); return }
    val S = if (s > 3) 1 else s - 2; if (k == 1 || k == 2) { paper(x, z, false); HEADS[S].forEachIndexed { i, (a, b) -> pic(x, a * z, b * z + sin(t / 300f + i) * z * 0.006f, z * (if (S == 1) 0.4f else 0.44f), f + a * 1.1f + sw) }
    paper(x, z, true) } else if (k == 3) VOTES[S].forEachIndexed { i, (a, b, q) -> pic(x, a * z, b * z - abs(sin(t / 170f - i * 0.7f)) * z * 0.05f, q * z) } else STARS[S].forEachIndexed { i, (a, b, q) -> pic(x, a * z, b * z - abs(sin(t / 190f + i * 1.3f)) * z * 0.05f, q * z, sin(t / 230f + i * 2) * 0.16f) } }
