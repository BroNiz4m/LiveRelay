package app.liverelay.ui

import androidx.compose.ui.graphics.ImageBitmap
import app.liverelay.core.alerts.*
import kotlin.math.*

/*
 * The like goal: a chest that everybody fills together. It becomes a better one with every goal: wood, silver, gold, diamond
 * and legend.
 */

/** [b]: the box, [l]: its lines, [m]: the metal, light to dark, [rim]: the glass, [beam]: the light in it, [r]: the ribbon. */
private class Chest(val b: List<String>, val l: String, val m: List<String>, val rim: String, val beam: String, val r: List<String>)
private val CHESTS = listOf(
    Chest(listOf("#d39250", "#8a4d1e"), "#5d3010", listOf("#fff0b0", "#e2a52c", "#9a6208"), "#ffb35c", "#ffe9a8", listOf("#ffd58a", "#e2932c", "#b86a10", "#7a4306", "#3b1d00")),
    Chest(listOf("#7fa6e6", "#34569c"), "#213b73", listOf("#ffffff", "#c3cede", "#77859f"), "#cfdcf2", "#e2f0ff", listOf("#ffffff", "#c9d5e8", "#93a4c0", "#5a6b8a", "#22304f")),
    Chest(listOf("#ffdf6b", "#d48a00"), "#8d5600", listOf("#ff8a9c", "#d91b45", "#8a0a28"), "#ffc845", "#fff0a0", listOf("#fff0a8", "#ffc21f", "#e09a00", "#9a5a00", "#4d2f00")),
    Chest(listOf("#a479ff", "#4415b0"), "#2b0a7d", listOf("#f4feff", "#7fe0ff", "#2b93cc"), "#9fe8ff", "#d9f6ff", listOf("#e6fbff", "#7fdcff", "#38b2ee", "#0f6bbb", "#063a66")),
    Chest(listOf("#4a2a52", "#170a22"), "#0b0412", listOf("#ffe9a0", "#ff7a2b", "#c4152f"), "#ff7a4d", "#ffc98a", listOf("#ffc56b", "#ff4a2b", "#c81a2e", "#7c0a20", "#fff")))
private const val CX = 380f; private const val CY = 76f; private val CARD = Box4(230f, 106f, 300f, 46f); private val LOW = Box4(230f, 46f, 300f, 46f); private const val OPEN = 1_950f; private const val NEAR = 6_000f; private const val DONE = 6_900f; private const val IN = 26
/** What lies in it. */ private val HEAP = arrayOf(floatArrayOf(-20f, -8f, 6.5f, -0.4f), floatArrayOf(19f, -8f, 6.5f, 0.4f), floatArrayOf(-7f, -11f, 7.5f, -0.15f), floatArrayOf(8f, -11f, 7f, 0.2f), floatArrayOf(-28f, -3f, 6f, -0.5f), floatArrayOf(28f, -3f, 6f, 0.5f), floatArrayOf(-14f, -3f, 7f, 0.1f), floatArrayOf(14f, -3f, 7f, -0.1f), floatArrayOf(0f, -4f, 8f, 0f))
private val DICE = Dice(7); private val BITS = List(64) { Dot(x = 170 + DICE.roll() * 420, at = DICE.roll() * 900, v = 0.035f + DICE.roll() * 0.04f, w = DICE.roll() * 7, s = (DICE.roll() - 0.5f) * 7) }
private fun metal(x: Easel, c: Chest, y1: Float, y2: Float): Fade { val g = x.createLinearGradient(-40f, y1, 40f, y2); g.addColorStop(0f, c.m[0]); g.addColorStop(0.45f, c.m[1]); g.addColorStop(1f, c.m[2]); return g }
/** It stands on 0,30 and is 80 wide. [o]: 0 is closed, 1 is open. [glow]: how much light comes through the gap. */
private fun chest(x: Easel, c: Chest, o: Float, glow: Float, lock: Boolean, L: Float, t: Float) { x.save(); x.lineJoin = "round"
    fun box() { x.beginPath(); x.roundRect(-39f, -1f, 78f, 30f, 5f) }
    fun lid() { x.beginPath(); x.moveTo(-41f, 1f); x.lineTo(-41f, -10f); x.quadraticCurveTo(-41f, -27f, -24f, -27f); x.lineTo(24f, -27f); x.quadraticCurveTo(41f, -27f, 41f, -10f); x.lineTo(41f, 1f); x.closePath() }
    x.save(); x.shadowColor = "rgba(0,0,0,.45)"; x.shadowBlur = 11f; x.shadowOffsetY = 3f; x.lineWidth = 6f; x.strokeStyle = "#fff"; box(); x.stroke(); if (o < 0.5f) { lid(); x.stroke() }; x.restore(); if (o > 0f) { x.save()
    x.translate(0f, -5f); x.scale(1f, 0.25f + 0.75f * back(o)); x.beginPath(); x.moveTo(-38f, 2f); x.lineTo(-43f, -20f); x.quadraticCurveTo(-43f, -36f, -27f, -36f); x.lineTo(27f, -36f); x.quadraticCurveTo(43f, -36f, 43f, -20f)
    x.lineTo(38f, 2f); x.closePath(); x.lineWidth = 7f; x.strokeStyle = "#fff"; x.stroke(); x.lineWidth = 4.5f; x.strokeStyle = c.m[1]; x.stroke(); val g = x.createLinearGradient(0f, -36f, 0f, 2f); g.addColorStop(0f, c.l)
    g.addColorStop(1f, c.beam); x.fillStyle = g; x.fill(); x.restore() }; var g = x.createLinearGradient(0f, -1f, 0f, 29f); g.addColorStop(0f, c.b[0]); g.addColorStop(1f, c.b[1]); box(); x.fillStyle = g; x.fill(); x.save(); box()
    x.clip(); x.strokeStyle = c.l; x.lineWidth = 1.3f; x.globalAlpha *= 0.55f; for (y in floatArrayOf(9f, 19f)) { x.beginPath(); x.moveTo(-40f, y); x.lineTo(40f, y); x.stroke() }; x.restore(); x.fillStyle = metal(x, c, 0f, 28f)
    for (X in floatArrayOf(-31f, 23f)) { x.beginPath(); x.rect(X, -1f, 8f, 30f); x.fill(); x.lineWidth = 0.9f; x.strokeStyle = c.m[2]; x.stroke() }; x.beginPath(); x.rect(-39f, 24f, 78f, 5f); x.fill(); x.fillStyle = c.m[0]
    for (X in floatArrayOf(-27f, 27f)) for (y in floatArrayOf(6f, 18f)) { x.beginPath(); x.arc(X, y, 1.7f, 0f, TAU); x.fill() }; if (o > 0f) { x.save(); x.beginPath(); x.ellipse(0f, -1f, 38f, 6f, 0f, 0f, TAU)
    val q = x.createRadialGradient(0f, -1f, 2f, 0f, -1f, 38f); q.addColorStop(0f, "#fff"); q.addColorStop(0.5f, c.beam); q.addColorStop(1f, c.m[1]); x.fillStyle = q; x.fill(); x.restore()
    HEAP.forEachIndexed { i, (X, Y, z, r) -> val k = cl(o * 1.6f - i * 0.05f); if (k > 0f) { heart(x, X, Y + (1f - k) * 8f, z * k + 1.5f, "#fff", r)
    heart(x, X, Y + (1f - k) * 8f, z * k, listOf("#fe2c55", "#ff6e8e", c.m[1], "#ff8aa5")[i % 4], r) } }; var g = x.createLinearGradient(0f, -1f, 0f, 29f); g.addColorStop(0f, c.b[0]); g.addColorStop(1f, c.b[1]); x.fillStyle = g
    x.beginPath(); x.rect(-30.5f, 2f, 53f, 6f); x.fill(); x.fillStyle = metal(x, c, 0f, 28f); x.beginPath(); x.roundRect(-40f, 1f, 80f, 4.5f, 2f); x.fill(); x.lineWidth = 0.8f; x.strokeStyle = c.m[2]; x.stroke() }
    if (o <= 0f) { g = x.createLinearGradient(0f, -27f, 0f, 1f); g.addColorStop(0f, c.b[0]); g.addColorStop(1f, c.b[1]); lid(); x.fillStyle = g; x.fill(); x.save(); lid(); x.clip(); x.fillStyle = "rgba(255,255,255,.3)"; x.beginPath()
    x.ellipse(-6f, -24f, 30f, 5f, 0f, 0f, TAU); x.fill(); x.strokeStyle = c.l; x.globalAlpha *= 0.5f; x.lineWidth = 1.3f; x.beginPath(); x.moveTo(-41f, -14f); x.lineTo(41f, -14f); x.stroke(); x.restore(); x.save(); lid(); x.clip()
    x.fillStyle = metal(x, c, -27f, 0f); for (X in floatArrayOf(-31f, 23f)) { x.beginPath(); x.rect(X, -28f, 8f, 30f); x.fill(); x.lineWidth = 0.9f; x.strokeStyle = c.m[2]; x.stroke() }; x.restore(); lid(); x.lineWidth = 1.6f
    x.strokeStyle = c.m[2]; x.stroke(); x.fillStyle = metal(x, c, -3f, 3f); x.beginPath(); x.roundRect(-42f, -3f, 84f, 5.5f, 2f); x.fill(); if (glow > 0f) { x.save(); x.globalAlpha *= glow; x.shadowColor = c.beam; x.shadowBlur = 12f
    x.fillStyle = "#fff"; x.beginPath(); x.roundRect(-38f, -1.4f, 76f, 1.6f + 1.8f * glow, 1.5f); x.fill(); x.globalAlpha *= 0.75f; for (i in 0 until 7) { val a = (i - 3) * 0.36f; val l = 16f + 10f * sin(t / 110f + i * 1.9f)
    x.save(); x.translate(((i - 3) * 11).toFloat(), 0f); x.rotate(a); val q = x.createLinearGradient(0f, 0f, 0f, -l - 12f); q.addColorStop(0f, c.beam); q.addColorStop(1f, "rgba(255,255,255,0)"); x.fillStyle = q; x.beginPath()
    x.moveTo(-1.6f, 0f); x.lineTo(-5f, -l - 12f); x.lineTo(5f, -l - 12f); x.lineTo(1.6f, 0f); x.closePath(); x.fill(); x.restore() }; x.restore() } }
    if (L >= 3f) { for ((X, y) in arrayOf(floatArrayOf(0f, -17f), floatArrayOf(-27f, -17f), floatArrayOf(27f, -17f))) if (o <= 0f) { x.beginPath(); x.moveTo(X, y - 5f); x.lineTo(X + 5f, y); x.lineTo(X, y + 5f); x.lineTo(X - 5f, y)
    x.closePath(); x.fillStyle = if (L > 3f) "#ffd45e" else "#c9f5ff"; x.fill(); x.lineWidth = 1.1f; x.strokeStyle = "#fff"; x.stroke() } }; if (lock) padlock(x, 0f, 4f); x.restore() }
private fun padlock(x: Easel, X: Float, Y: Float, r: Float = 0f, z: Float = 1f) { x.save(); x.translate(X, Y); x.rotate(r); x.scale(z, z); x.lineCap = "round"; x.beginPath(); x.arc(0f, -6.5f, 5.5f, PIF, 0f); x.lineTo(5.5f, -1f)
    x.moveTo(-5.5f, -6.5f); x.lineTo(-5.5f, -1f); x.lineWidth = 5.5f; x.strokeStyle = "#fff"; x.stroke(); x.lineWidth = 2.8f; x.strokeStyle = "#8f9bb3"; x.stroke(); x.translate(0f, 4f); hp(x, 10.5f); x.lineWidth = 4f
    x.strokeStyle = "#fff"; x.stroke(); val g = x.createLinearGradient(0f, -10f, 0f, 10f); g.addColorStop(0f, "#ff8aa5"); g.addColorStop(1f, "#e01245"); x.fillStyle = g; x.fill(); x.beginPath(); x.arc(0f, -1.5f, 2f, 0f, TAU)
    x.rect(-0.9f, -1f, 1.8f, 5f); x.fillStyle = "#6b0520"; x.fill(); x.restore() }
private fun firework(x: Easel, X: Float, Y: Float, u: Float, c: String, r: Float) { if (u <= 0f || u >= 1f) return; x.save(); x.globalAlpha *= 1f - u * u; for (i in 0 until 16) { val a = i / 16f * TAU
    val d = out(u) * r * (if (i % 2 != 0) 1f else 0.66f); x.beginPath(); x.arc(X + cos(a) * d, Y + sin(a) * d + u * u * 14f, 2.4f * (1f - u) + 0.7f, 0f, TAU); x.fillStyle = if (i % 2 != 0) c else "#fff"; x.fill() }; x.restore() }
/** 10,000 as large letters of metal. */
private fun big(x: Easel, s: String, Y: Float, z: Float, c: Chest) { x.save(); x.translate(0f, Y); x.scale(z, z); x.font = "900 33px"; x.textAlign = "center"; x.lineJoin = "round"; x.shadowColor = "rgba(0,0,0,.45)"
    x.shadowBlur = 8f; x.shadowOffsetY = 3f; x.lineWidth = 9f; x.strokeStyle = "#fff"; x.strokeText(s, 0f, 0f); x.shadowBlur = 0f; x.lineWidth = 4.5f; x.strokeStyle = c.r[3]; x.strokeText(s, 0f, 0f)
    val g = x.createLinearGradient(0f, -15f, 0f, 15f); g.addColorStop(0f, "#fff"); g.addColorStop(0.4f, c.r[0]); g.addColorStop(0.55f, c.r[1]); g.addColorStop(1f, c.r[2]); x.fillStyle = g; x.fillText(s, 0f, 0f); x.restore() }
/** Nearly there, or reached. */
internal class GoalFilm(s: GoalShow) : Film(s.length.toFloat(), if (s.reached) HEIGHT else BOX, if (s.reached) 106f else 46f, if (s.reached) OPEN + 1_500 else 3_000f, if (s.reached) s.faces else emptyList()) {
    private val reached = s.reached; private val FACES = s.faces; private val n = s.goal.toFloat(); private val next = s.next.toFloat(); private val size = s.size.toFloat(); private val others = s.others.toFloat(); private val L = level(s.goal);
    /** How many likes are missing, and the number on the screen, which runs after it. */ var to = (s.goal - s.likes).toFloat(); var left = to
    private val c = CHESTS[L]; /** More fireworks for a better chest. */ private val shots = floatArrayOf(500f, 1_200f, 2_000f, 2_900f, 9_000f)[L]
    override fun draw(x: Easel, t: Float) = if (reached) done(x, t) else near(x, t)
    private fun faces(x: Easel, X: Float, Y: Float, a: Float) { x.save(); x.globalAlpha *= a; FACES.forEachIndexed { i, q -> x.face(q, X + i * 17, Y, 10.5f, "#fff") }; x.restore() }
    private fun near(x: Easel, t: Float) { val seen = cl(t / 200f) * cl((NEAR - t) / 240f); if (seen <= 0f) return; val u = t - 150f; val drop = io(cl(t / 380f)); x.save(); x.globalAlpha = seen; x.translate(0f, -(1f - drop) * 50f)
        x.glass(LOW.x, LOW.y, LOW.w, LOW.h, 16f, c.rim); left += (to - left) * 0.12f; val f = 1f - left / size; val X0 = LOW.x + 14f; val X1 = LOW.x + LOW.w - 62f; val Y = LOW.y + 33f
        val w = word(x, "Like goal", X0, LOW.y + 15f, "700 14px", "#fff"); word(x, fmt(n), X0 + w + 7f, LOW.y + 15f, "600 12.5px", c.beam); val hot = 1f - cl(left / size / 0.1f); val j = 1f + 0.07f * abs(sin(u / 150f)) * hot; x.save()
        x.translate(X1, LOW.y + 15f); x.scale(j, j); word(x, fmt(max(1f, left)) + " to go", 0f, 0f, "800 15px", if (hot > 0.5f) "#ffd45e" else "#fff", "right"); x.restore(); x.save(); x.beginPath(); x.roundRect(X0, Y - 4.5f, X1 - X0, 9f, 4.5f)
        x.fillStyle = "rgba(0,0,0,.42)"; x.fill(); x.lineWidth = 1f; x.strokeStyle = "rgba(255,255,255,.5)"; x.stroke(); x.clip(); val W = (X1 - X0) * mix(0.62f, 0.965f, cl((f - 0.9f) / 0.1f))
        val g = x.createLinearGradient(X0, 0f, X0 + W, 0f); g.addColorStop(0f, "#ff8aa5"); g.addColorStop(1f, "#fe2c55"); x.fillStyle = g; x.beginPath(); x.roundRect(X0, Y - 4.5f, W, 9f, 4.5f); x.fill()
        x.fillStyle = "rgba(255,255,255,.35)"; for (i in -1 until 16) { val a = X0 + i * 20 + u / 26f % 20f; if (a < X0 + W) { x.beginPath(); x.moveTo(a, Y + 5f); x.lineTo(a + 6f, Y - 5f); x.lineTo(a + 12f, Y - 5f)
        x.lineTo(a + 6f, Y + 5f); x.closePath(); x.fill() } }; x.restore(); val every = mix(420f, 170f, cl(u / 4500f)); var hit = 0f; for (i in 0 until 34) { val a = 300f + i * (420f - i * 5.4f); val q = (u - a) / 760f
        if (q >= 1f && q < 1.22f) hit = max(hit, 1f - (q - 1f) / 0.22f); if (q <= 0f || q >= 1f) continue; val e = cl((q - 0.55f) / 0.45f)
        val X = if (q < 0.55f) mix(X0 + 30f + P[i].r * 90f, X1 - 4f, q / 0.55f) else mix(X1 - 4f, X1 + 36f, e); val Yy = Y - sin(e * PIF * 0.8f) * (if (e > 0f) 30f else 0f); heart(x, X, Yy, 6.5f * cl(q * 6f), "#fff", 0f, 0.95f)
        heart(x, X, Yy, 5f * cl(q * 6f), if (i % 3 != 0) "#fe2c55" else "#ff8aa5") }; x.save(); x.translate(LOW.x + LOW.w - 24f, LOW.y + 22f); x.scale(0.74f, 0.74f); x.translate(0f, 20f); x.scale(1f + 0.09f * hit, 1f - 0.1f * hit)
        x.rotate(sin(u / 42f) * 0.05f * hot); x.translate(0f, -30f); if (hot > 0f) { val q = x.createRadialGradient(0f, 0f, 6f, 0f, 0f, 62f); q.addColorStop(0f, c.beam + "cc"); q.addColorStop(1f, c.beam + "00"); x.save()
        x.globalAlpha *= hot * 0.8f; x.fillStyle = q; x.fillRect(-62f, -62f, 124f, 124f); x.restore() }; chest(x, c, 0f, 0.25f + 0.75f * hot, true, L.toFloat(), u); x.restore(); x.restore() }
    private fun done(x: Easel, t: Float) { val seen = cl(t / 200f) * cl((DONE - t) / 280f); if (seen <= 0f) return; val u = t - 120f; val v = u - OPEN; val m = CARD.y + CARD.h / 2f - 1f; x.save(); x.globalAlpha = seen
        x.shade(CX, CY - 14f, 104f, "16,6,20", 0.5f); x.save()
        x.translate(CX, CY); if (v > 0f) { val k = cl(v / 200f) * (1f - cl((v - 3300f) / 900f)); x.save(); x.globalAlpha *= k * 0.85f; val g = x.createLinearGradient(0f, 0f, 0f, -80f); g.addColorStop(0f, c.beam)
        g.addColorStop(1f, "rgba(255,255,255,0)"); x.fillStyle = g; x.beginPath(); x.moveTo(-30f, -2f); x.lineTo(-86f, -80f); x.lineTo(86f, -80f); x.lineTo(30f, -2f); x.closePath(); x.fill(); x.restore(); x.save(); x.translate(0f, -16f)
        x.rotate(v / 2600f); x.globalAlpha *= k * 0.6f; for (i in 0 until 14) { x.rotate(TAU / 14f); val q = x.createLinearGradient(0f, 0f, 0f, -120f); q.addColorStop(0f, c.beam); q.addColorStop(1f, "rgba(255,255,255,0)")
        x.fillStyle = q; x.beginPath(); x.moveTo(0f, 0f); x.lineTo(-10f, -120f); x.lineTo(10f, -120f); x.closePath(); x.fill() }; x.restore()
        val F = arrayOf(floatArrayOf(-128f, -44f, 120f), floatArrayOf(132f, -36f, 420f), floatArrayOf(-158f, -8f, 820f), floatArrayOf(165f, -14f, 1150f), floatArrayOf(-96f, -52f, 1600f), floatArrayOf(104f, -50f, 1950f), floatArrayOf(-140f, -30f, 2500f), floatArrayOf(146f, -40f, 2800f))
        for ((A, B, a) in F) if (a < shots) firework(x, A, B, (v - a) / 900f, listOf(c.m[1], c.rim, "#ff6e8e")[(a % 3f).toInt()], (34 + L * 4).toFloat()) }; x.restore(); x.glass(CARD.x, CARD.y, CARD.w, CARD.h, 16f, c.rim)
        val live = 1f - cl(v / 140f); val fin = cl((v - 120f) / 240f); if (live > 0f) { x.save(); x.globalAlpha *= live; faces(x, CARD.x + 21f, m + 1f, 1f)
        if (others > 0f) word(x, "+" + fmt(others), CARD.x + 74f, m + 1f, "700 13px", "#fff"); val q = cl((u - 300f) / (OPEN - 400f)); val s = fmt(mix(n - size * 0.024f, n, q))
        val w = word(x, s, CARD.x + CARD.w - 14f, m + 1f, "800 21px", "#fff", "right"); heart(x, CARD.x + CARD.w - 27f - w, m + 1f, 7.5f, "#fff"); heart(x, CARD.x + CARD.w - 27f - w, m + 1f, 6f, "#fe2c55"); x.restore() }
        if (fin > 0f) { x.save(); x.globalAlpha *= fin; word(x, "We did it together!", CX, m - 8f, "700 15px", "#fff", "center"); word(x, "Next goal: " + fmt(next), CX, m + 9.5f, "600 12px", c.beam, "center")
        faces(x, CARD.x + 19f, m + 1f, 1f); if (others > 0f) { x.beginPath(); x.arc(CARD.x + CARD.w - 26f, m + 1f, 13f, 0f, TAU); x.fillStyle = "rgba(255,255,255,.2)"; x.fill(); x.lineWidth = 1.6f; x.strokeStyle = "#fff"; x.stroke()
        word(x, "+" + fmt(others), CARD.x + CARD.w - 26f, m + 1.5f, if (others > 99f) "800 9.5px" else "800 11px", "#fff", "center") }; x.restore() }; if (v > 60f) { x.save(); x.translate(0f, CARD.y - 104f)
        ribbon(x, "LIKE GOAL!", 0.7f + 0.3f * back(cl((v - 60f) / 280f)), c.r); x.restore() }; x.save(); x.translate(CX, CY); val f = cl(u / 360f); val land = u - 360f
        val sq = if (land > 0f && land < 220f) sin(land / 220f * PIF) * 0.16f else 0f; var hit = 0f; for (i in 0 until IN) { val a = 430f + i * (56f - i * 0.5f); val q = (u - a) / 520f
        if (q >= 1f && q < 1.3f) hit = max(hit, 1f - (q - 1f) / 0.3f) }; val hot = cl((u - 900f) / 900f); val w = if (v < 0f) sin(u / 21f) * 0.075f * hot else 0f; if (land > 0f && land < 420f) { for (i in 0 until 8) { val q = land / 420f
        val d = (if (i < 4) -1f else 1f) * (34 + i % 4 * 7 + out(q) * 22f); x.save(); x.globalAlpha *= 0.7f * (1f - q); x.beginPath(); x.arc(d, 27f - q * 7f, 5 + i % 3 * 2 + q * 4f, 0f, TAU); x.fillStyle = "#fff"; x.fill()
        x.restore() } }; x.save(); x.translate(0f, 30f - (1f - f * f) * 130f + (if (v > 0f && v < 260f) sin(v / 260f * PIF) * (-5f) else 0f)); x.rotate(w)
        x.scale(1f + sq + 0.07f * hit * (if (v < 0f) 1f else 0f) + (if (v > 0f) 0.1f * exp(-v / 160f) else 0f), 1f - sq - 0.08f * hit * (if (v < 0f) 1f else 0f) + (if (v > 0f) 0.16f * exp(-v / 160f) * cos(v / 60f) else 0f))
        x.translate(0f, -30f); chest(x, c, if (v > 0f) cl(v / 170f) else 0f, 0.2f + 0.8f * hot, u < 1700f, L.toFloat(), u); x.restore(); if (v < 0f) { for (i in 0 until IN) { val a = 430f + i * (56f - i * 0.5f); val q = (u - a) / 520f
        if (q <= 0f || q >= 1f) continue; val s = if (i % 2 != 0) 1f else -1f; val X = s * mix(150f + P[i].r * 26f, 0f, q); val Y = mix(58f - P[i].z * 50f, -6f, q) - sin(q * PIF) * 44f
        val z = (7f + P[i].z * 3f) * cl(q * 6f) * (1f - 0.4f * q); heart(x, X, Y, z + 1.8f, "#fff"); heart(x, X, Y, z, if (i % 3 != 0) "#fe2c55" else "#ff8aa5", s * 0.3f * (1f - q)) } }; run { val a = u - 1700f
        if (a > 0f && a < 900f) { val q = a / 900f; x.save(); x.globalAlpha *= 1f - q * q; padlock(x, q * 92f, 4f - sin(q * 2.4f) * 46f + q * q * 58f, q * 9f, 1.1f); x.restore(); burst(x, a / 300f, "#fff", 9f, 18f) } }
        if (v > 0f) { if (v < 150f) { x.save(); x.globalAlpha *= 1f - v / 150f; val g = x.createRadialGradient(0f, -8f, 10f, 0f, -8f, 92f); g.addColorStop(0f, "#fff"); g.addColorStop(0.45f, "rgba(255,255,255,.85)")
        g.addColorStop(1f, "rgba(255,255,255,0)"); x.fillStyle = g; x.fillRect(-92f, -100f, 184f, 184f); x.restore() }; for (i in 0 until 64 + L * 14) { val p = P[i % 40]; val q = P[(i * 7 + 3) % 40]; val a = v - i * (34 - L * 3)
        val T = 1500f; if (a < 0f || a > T) continue; val s = a / 1000f; val X = p.x * 2f * (150f + q.z * 60f) * s; val Y = -6f - (150f + q.r * 70f) * s + 118f * s * s; val al = 1f - a / T * (a / T) * (a / T); x.save()
        x.globalAlpha *= al; if (i % 4 == 3 && L > 0) sparkle(x, X, Y, 5f + q.z * 4f, if (i % 8 == 3) c.beam else "#fff") else if (i % 4 == 1 && L >= 3) { x.translate(X, Y); x.rotate(p.w + s * 4f); x.beginPath(); x.moveTo(-6f, -2f)
        x.lineTo(-3f, -6f); x.lineTo(3f, -6f); x.lineTo(6f, -2f); x.lineTo(0f, 7f); x.closePath(); x.fillStyle = if (L > 3) "#ffd45e" else "#a6ecff"; x.fill(); x.lineWidth = 1.3f; x.strokeStyle = "#fff"
        x.stroke() } else { val z = 5f + q.z * 5f; x.translate(X, Y); x.rotate(sin(a / 190f + p.w) * 0.5f); heart(x, 0f, 0f, z + 1.5f, "#fff"); heart(x, 0f, 0f, z, listOf("#fe2c55", "#ff6e8e", c.m[1])[i % 3]) }; x.restore() }
        if (L >= 2) BITS.forEachIndexed { i, b -> val a = v - 300f - b.at; if (a < 0f || a > 2600f) return@forEachIndexed; x.save(); x.translate(b.x - 380f + sin(a / 260f + b.w) * 12f, -74f + a * (b.v + 0.018f))
        x.rotate(b.w + b.s * a / 500f); x.scale(1f, cos(a / 150f + b.w)); x.globalAlpha *= min(1f, (2600f - a) / 500f); x.fillStyle = listOf(c.m[0], c.m[1], c.rim, "#fff")[i % 4]; x.fillRect(-4.5f, -2.7f, 9f, 5.4f); x.restore() }
        val r = back(cl((v - 90f) / 420f)); if (r > 0f) big(x, fmt(n), mix(-4f, -51f, r), (0.3f + 0.7f * r) * (1f + 0.025f * sin(v / 170f)), c) }; x.restore(); x.restore() }
    companion object { const val HEIGHT = 176f; const val BOX = 100f; /** 10,000 likes are wood, 20,000 silver and so on. */ fun level(goal: Long) = (goal / 10_000 - 1).toInt().coerceIn(0, 4) }
}
